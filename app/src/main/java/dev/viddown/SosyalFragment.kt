package dev.viddown

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.os.Bundle
import android.net.Uri
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * 6.25: "Sosyal" bolumu.
 *
 * Instagram / TikTok / Facebook icin uygulama ici giris + gezinme.
 * (6.28: YouTube girdisi kaldirildi — YouTube zaten baglanti ile iniyor;
 *  giris gerektiren videolar icin Tarayici sekmesi + cerez yolu var.)
 * Giris WebView'de yapilir; cerezler uygulamanin cerez deposunda kalir ve
 * `Cerez.kaydet()` ile yt-dlp'ye de verilir (gizli/uyelere ozel videolar).
 *
 * Indirme yollari:
 *  1) "Bu sayfayi indir"  -> sayfa adresi yt-dlp'ye gider (cerezi ile)
 *  2) Yakalanan akis      -> m3u8/mp4 (Sniffer) -> kalite penceresi
 *  3) Sayfadaki medya     -> DOM'daki <video>/<img> -> .mp4 / fotograf
 */
class SosyalFragment : Fragment(R.layout.fragment_sosyal) {

    private data class Servis(
        val ad: String,
        val url: String,
        val cerezHost: String,
        val aciklama: String
    )

    private data class Oge(val url: String, val tip: String, val w: Int, val h: Int)

    private val servisler = listOf(
        Servis(
            "Instagram", "https://www.instagram.com/", "instagram.com",
            "Reels, gönderi, fotoğraf ve hikâye"
        ),
        Servis(
            "TikTok", "https://www.tiktok.com/", "tiktok.com",
            "Videolar (profil, takip, beğeni)"
        ),
        Servis(
            "Facebook", "https://m.facebook.com/", "facebook.com",
            "Video, watch, gönderi ve albümler"
        )
    )

    private lateinit var listeKok: View
    private lateinit var webKok: View
    private lateinit var web: WebView
    private lateinit var adTV: TextView
    private lateinit var sayiTV: TextView
    private lateinit var balon: View

    @Volatile private var sayfaUrl = ""
    @Volatile private var sayfaBaslik = ""
    private var servis: Servis? = null
    @Volatile private var duruk = false
    /** 6.26: servise giris yapildi; ilk sayfa bitince gecmis temizlenir. */
    @Volatile private var ilkSayfa = false
    private val isler = Executors.newSingleThreadExecutor()

    /** Sayfa DOM'undan toplanan video/fotograf adaylari. */
    private val ogeListe = CopyOnWriteArrayList<Oge>()

    override fun onViewCreated(v: View, s: Bundle?) {
        listeKok = v.findViewById(R.id.sosListe)
        webKok = v.findViewById(R.id.sosWebKok)
        web = v.findViewById(R.id.sosWeb)
        adTV = v.findViewById(R.id.sosAd)
        sayiTV = v.findViewById(R.id.sosSayi)
        balon = v.findViewById(R.id.sosBalon)

        kartlariKur(v.findViewById(R.id.sosKartlar))

        v.findViewById<View>(R.id.sosGeri).setOnClickListener { geri() }
        // 6.27: her zaman servis listesine dön (sayfa geçmişi ne olursa olsun)
        v.findViewById<View>(R.id.sosServis).setOnClickListener { listeyeDon() }
        adTV.setOnClickListener { listeyeDon() }
        adTV.contentDescription = "Servis listesine dön"
        v.findViewById<View>(R.id.sosYenile).setOnClickListener {
            try { web.reload() } catch (t: Throwable) { }
        }

        // hizli baglanti: normal "Baglantidan indir" akisina devreder
        val link = v.findViewById<EditText>(R.id.sosLink)
        v.findViewById<View>(R.id.sosIndir).setOnClickListener {
            val ham = link.text.toString().trim()
            val u = Regex("https?://[^\\s\"'<>]+").find(ham)?.value ?: ham
            if (!Link.adresMi(u)) {
                Arayuz.tost(requireContext(), "Geçerli bir bağlantı gir")
                return@setOnClickListener
            }
            cerezleritazele()
            Istek.baglanti = Link.duzelt(u) ?: u
            link.setText("")
            (activity as? MainActivity)?.indirmelereGit()
        }

        webAyarla()
        balonKur()
    }

    // ------------------------------------------------ servis kartlari

    private fun kartlariKur(kap: LinearLayout) {
        kap.removeAllViews()
        val c = requireContext()
        servisler.forEach { s ->
            val logged = girisVarMi(s.cerezHost)
            val kart = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.kart_kutu)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                isClickable = true
                setOnClickListener { ac(s) }
                contentDescription = s.ad + " hesabına gir"
            }
            kart.addView(TextView(c).apply {
                text = s.ad
                textSize = 16f
                setTextColor(0xFFECF5EF.toInt())
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            kart.addView(TextView(c).apply {
                text = s.aciklama
                textSize = 11.5f
                setTextColor(0xFF8FAC9B.toInt())
                setPadding(0, dp(3), 0, dp(6))
            })
            kart.addView(TextView(c).apply {
                text = if (logged) "● Hesap bağlı — dokun ve gez" else "○ Hesap bağlı değil — dokunup giriş yap"
                textSize = 11.5f
                setTextColor(if (logged) 0xFF6FDF9B.toInt() else 0xFFEDCB77.toInt())
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            kap.addView(kart, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) })
        }
    }

    /** WebView cerezlerinde oturum var mi? (site basina bilinen cerez adlari) */
    private fun girisVarMi(host: String): Boolean {
        val cm = try { CookieManager.getInstance() } catch (t: Throwable) { null } ?: return false
        val cerez = try { cm.getCookie("https://" + host + "/") } catch (t: Throwable) { null } ?: ""
        if (cerez.isBlank()) return false
        val adlar = when {
            host.contains("instagram") -> listOf("sessionid")
            host.contains("tiktok") -> listOf("sessionid", "sid_tt", "uid_tt")
            host.contains("facebook") -> listOf("c_user")
            host.contains("youtube") -> listOf("SAPISID", "__Secure-3PSID", "LOGIN_INFO",
                "__Secure-1PSID")
            else -> emptyList()
        }
        return adlar.any { a ->
            Regex("(^|;\\s*)" + Regex.escape(a) + "=").containsMatchIn(cerez)
        }
    }

    // ------------------------------------------------ servis ac / kapat

    private fun ac(s: Servis) {
        servis = s
        adTV.text = s.ad
        sayfaUrl = ""
        sayfaBaslik = ""
        ogeListe.clear()
        balonGuncelle()
        listeKok.visibility = View.GONE
        webKok.visibility = View.VISIBLE

        // 6.26: ONEMLI — listeye donerken medyaDurdur(true) cagriliyor; WebView
        // duraklatilmis (onPause + pauseTimers) kaliyor. Yeni servis acilirken
        // tekrar acilmazsa sayfa hic yuklenmiyor ve ESKI servisin sayfasi
        // ekranda kaliyordu ("Instagram'a girdim, YouTube'a basinca yine
        // Instagram geliyor"). Once WebView'i uyandir.
        medyaDurdur(false)
        try { web.stopLoading() } catch (t: Throwable) { }
        // Onceki servisin SAYFA GECMISI kalmasin: Geri'ye basinca baska bir
        // servisin sayfasina donmesin.
        try { web.clearHistory() } catch (t: Throwable) { }
        ilkSayfa = true
        try { web.loadUrl(s.url) } catch (t: Throwable) { }
        Kayit.ekle(requireContext(), "sosyal", s.ad + " acildi" +
            (if (girisVarMi(s.cerezHost)) " (hesap bagli)" else " (giris yok)"))
    }

    /**
     * Yakalanan akislardan yalnizca sosyal sitelere ait olanlar.
     * Sniffer tum uygulamada ortak: Tarayici sekmesindeki yakalamalar
     * burada gösterilmez (ve silinmez).
     */
    private fun sosyalAkislar(): List<Cap> =
        Sniffer.list().filter { c ->
            !Sniffer.altyaziMi(c.url) && (sosyalMi(c.url) || sosyalMi(c.sayfa))
        }

    private fun sosyalMi(u: String): Boolean {
        val s = u.lowercase()
        if (s.isBlank()) return false
        val anahtarlar = arrayOf(
            "instagram", "cdninstagram", "tiktok", "fbcdn", "facebook",
            "googlevideo", "youtube", "ytimg", "twimg", "twitter", "x.com"
        )
        return anahtarlar.any { s.contains(it) }
    }

    /** 6.27: MainActivity'den Android geri tusu icin. */
    fun geriMi(): Boolean = geri()

    private fun geri(): Boolean {
        if (!this::web.isInitialized) return false
        // 6.27: servis listesindeysek geri tusu normal davransin (sekme degistirsin)
        if (servis == null) return false
        // 6.26: ilk sayfa hala yukleniyorsa web.canGoBack() onceki servise
        // dondurmesin; dogrudan listeye don.
        if (ilkSayfa) {
            ilkSayfa = false
            try { web.stopLoading() } catch (t: Throwable) { }
        } else if (web.canGoBack()) {
            web.goBack()
            return true
        }
        listeyeDon()
        return true
    }

    /**
     * 6.27: servis listesine don (her zaman). Sayfa gecmisi ne olursa olsun
     * `☰ Servisler` düğmesi, başlık ve Android geri tuşu buraya gelir.
     */
    private fun listeyeDon() {
        try { if (this::web.isInitialized) web.stopLoading() } catch (t: Throwable) { }
        // servis listesine don
        cerezleritazele()
        medyaDurdur(true)
        ilkSayfa = false
        if (this::webKok.isInitialized) webKok.visibility = View.GONE
        if (this::listeKok.isInitialized) listeKok.visibility = View.VISIBLE
        servis = null
        sayfaUrl = ""
        sayfaBaslik = ""
        ogeListe.clear()
        balonGuncelle()
        // kartlari tazele (giris durumu degismis olabilir)
        (view?.findViewById<LinearLayout>(R.id.sosKartlar))?.let { kartlariKur(it) }
    }

    private fun cerezleritazele() {
        val ctx = context?.applicationContext ?: return
        try { CookieManager.getInstance().flush() } catch (t: Throwable) { }
        try { Cerez.kaydet(ctx) } catch (t: Throwable) { }
    }

    override fun onPause() {
        cerezleritazele()
        if (!isHidden) medyaDurdur(true)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden && servis != null) medyaDurdur(false)
    }

    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        if (hidden) cerezleritazele()
        medyaDurdur(hidden)
    }

    override fun onDestroyView() {
        try { cerezleritazele() } catch (t: Throwable) { }
        try { web.removeAllViews() } catch (t: Throwable) { }
        try { web.destroy() } catch (t: Throwable) { }
        super.onDestroyView()
    }

    /** Sekme degisince / arka plana gecince WebView'deki video ve sesi durdur. */
    private fun medyaDurdur(durdur: Boolean) {
        if (!this::web.isInitialized) return
        duruk = durdur
        try {
            if (durdur) {
                web.evaluateJavascript(
                    "(function(){function p(w){try{var l=w.document.querySelectorAll('video,audio');" +
                        "for(var i=0;i<l.length;i++){try{l[i].pause()}catch(e){}}}catch(e){}" +
                        "try{for(var j=0;j<w.frames.length;j++){p(w.frames[j])}}catch(e){}}" +
                        "p(window);return '1'})()",
                    null
                )
                web.postDelayed({
                    if (!this::web.isInitialized) return@postDelayed
                    if (!duruk) return@postDelayed
                    try {
                        web.onPause()
                        // 6.32: pauseTimers/resumeTimers GLOBALDIR (tum WebView'ler).
                        // Tarayici sekmesindeki bir duraklatma Sosyal'deki sayfayi
                        // (Cloudflare dogrulamasi) siyah ekranda birakabiliyordu.
                    } catch (t: Throwable) { }
                }, 140L)
            } else {
                web.onResume()
            }
        } catch (t: Throwable) { }
    }

    // ------------------------------------------------ WebView

    @SuppressLint("SetJavaScriptEnabled")
    private fun webAyarla() {
        val cm = try { CookieManager.getInstance() } catch (t: Throwable) { null }
        try {
            cm?.setAcceptCookie(true)
            cm?.setAcceptThirdPartyCookies(web, true)
        } catch (t: Throwable) { }

        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            useWideViewPort = true
            loadWithOverviewMode = true
            // mobil UA: sosyal sitelerin mobil arayuzu daha hafif ve daha cok
            // medya yakalanir
            // 6.36: sabit UA yerine WebView'un kendi Chromium surumunden turetilen
            // UA (Sec-CH-UA ipuclari ile celismesin; Instagram/Facebook girisleri
            // de "sahte tarayici" sayilmasin)
            userAgentString = Arayuz.chromeUA(requireContext())
        }
        web.setBackgroundColor(0xFF06140C.toInt())

        // 6.32: JS alert/confirm pencereleri (giris dogrulamalari orada bekleyebilir)
        web.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onJsAlert(
                v: WebView?, u: String?, mesaj: String?, sonuc: android.webkit.JsResult?
            ): Boolean {
                try {
                    AlertDialog.Builder(requireContext())
                        .setTitle("Sayfa")
                        .setMessage(mesaj ?: "")
                        .setPositiveButton("Tamam") { _, _ -> try { sonuc?.confirm() } catch (t: Throwable) { } }
                        .setCancelable(false)
                        .show()
                } catch (t: Throwable) { try { sonuc?.cancel() } catch (x: Throwable) { } }
                return true
            }
        }

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                v: WebView, r: WebResourceRequest
            ): WebResourceResponse? {
                try {
                    Sniffer.add(r.url.toString(), r.requestHeaders ?: emptyMap(), sayfaUrl)
                } catch (t: Throwable) { }
                return null
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (!isAdded) return
                // 6.26: servisin ILK sayfasi (yonlendirmeler dahil) bitti:
                // gecmisi temizle -> Geri dogrudan servis listesine doner.
                if (ilkSayfa) {
                    ilkSayfa = false
                    try { view.clearHistory() } catch (t: Throwable) { }
                }
                sayfaUrl = url
                sayfaBaslik = view.title ?: ""
                balonGuncelle()
                // sayfadaki <video>/<img> adaylarini topla
                sayfadakiMedya()
            }
        }
    }

    // ------------------------------------------------ medya toplama

    /** DOM'daki video/fotograf adaylarini toplar; Sniffer'e dokunmaz. */
    private fun sayfadakiMedya() {
        if (!this::web.isInitialized) return
        web.evaluateJavascript(JS_TOPLA) { sonuc ->
            if (!isAdded) return@evaluateJavascript
            val dizi = jsonNesneler(sonuc)
            ogeListe.clear()
            for (i in 0 until dizi.length()) {
                val o = dizi.optJSONObject(i) ?: continue
                val u = o.optString("u").trim()
                val tip = o.optString("t", "foto")
                if (u.isBlank()) continue
                if (!(u.startsWith("http://") || u.startsWith("https://"))) continue
                ogeListe.add(Oge(u, tip, o.optInt("w"), o.optInt("h")))
            }
            balonGuncelle()
        }
    }

    private fun jsonNesneler(sonuc: String?): JSONArray {
        val s = (sonuc ?: "").trim()
        if (s.isEmpty() || s == "null") return JSONArray()
        return try {
            var ilk: Any? = org.json.JSONTokener(s).nextValue()
            if (ilk is String) {
                val ic = ilk.trim()
                if (ic.isEmpty() || ic == "null") return JSONArray()
                ilk = org.json.JSONTokener(ic).nextValue()
            }
            ilk as? JSONArray ?: JSONArray()
        } catch (t: Throwable) { JSONArray() }
    }

    private fun balonGuncelle() {
        if (!this::sayiTV.isInitialized) return
        val n = sosyalAkislar().size + ogeListe.size
        sayiTV.visibility = if (n > 0) View.VISIBLE else View.GONE
        sayiTV.text = if (n > 99) "99+" else n.toString()
        balon.contentDescription = "Yakalanan medya: $n"
    }

    // ------------------------------------------------ baloncuk (suruklenebilir)

    private fun balonSp(): android.content.SharedPreferences? =
        context?.getSharedPreferences("balon_sosyal", android.content.Context.MODE_PRIVATE)

    private fun balonSinirla(v: View, tx: Float, ty: Float): FloatArray {
        val p = v.parent as? View ?: return floatArrayOf(tx, ty)
        val pw = p.width
        val ph = p.height
        if (pw <= 0 || ph <= 0 || v.width <= 0 || v.height <= 0) return floatArrayOf(tx, ty)
        val gw = (pw - v.width).coerceAtLeast(0).toFloat()
        val gh = (ph - v.height).coerceAtLeast(0).toFloat()
        val x = (v.left + tx).coerceIn(0f, gw)
        val y = (v.top + ty).coerceIn(0f, gh)
        return floatArrayOf(x - v.left, y - v.top)
    }

    private fun balonKaydet(v: View) {
        val p = v.parent as? View ?: return
        val gw = (p.width - v.width).coerceAtLeast(1)
        val gh = (p.height - v.height).coerceAtLeast(1)
        val fx = ((v.left + v.translationX) / gw).coerceIn(0f, 1f)
        val fy = ((v.top + v.translationY) / gh).coerceIn(0f, 1f)
        balonSp()?.edit()?.putFloat("x", fx)?.putFloat("y", fy)?.apply()
    }

    private fun balonYerlestir(v: View) {
        val p = v.parent as? View ?: return
        if (p.width <= 0 || v.width <= 0) {
            p.post { if (isAdded) balonYerlestir(v) }
            return
        }
        val sp = balonSp() ?: return
        if (!sp.contains("x")) return
        val gw = (p.width - v.width).coerceAtLeast(1)
        val gh = (p.height - v.height).coerceAtLeast(1)
        val s = balonSinirla(v, sp.getFloat("x", 1f) * gw - v.left, sp.getFloat("y", 1f) * gh - v.top)
        v.translationX = s[0]
        v.translationY = s[1]
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun balonKur() {
        val v = balon
        val esik = 8 * resources.displayMetrics.density
        var basX = 0f
        var basY = 0f
        var tx0 = 0f
        var ty0 = 0f
        var tasindi = false
        v.setOnTouchListener { gor, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    basX = e.rawX
                    basY = e.rawY
                    tx0 = gor.translationX
                    ty0 = gor.translationY
                    tasindi = false
                    gor.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - basX
                    val dy = e.rawY - basY
                    if (!tasindi && kotlin.math.hypot(dx.toDouble(), dy.toDouble()) > esik.toDouble()) {
                        tasindi = true
                        gor.animate().cancel()
                    }
                    if (tasindi) {
                        val s = balonSinirla(gor, tx0 + dx, ty0 + dy)
                        gor.translationX = s[0]
                        gor.translationY = s[1]
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    gor.animate().scaleX(1f).scaleY(1f).setDuration(90).start()
                    if (!tasindi) {
                        gor.performClick()
                        medyaPenceresi()
                    } else {
                        balonKaydet(gor)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    gor.animate().scaleX(1f).scaleY(1f).setDuration(90).start()
                    true
                }
                else -> false
            }
        }
        (v.parent as? View)?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (!isAdded) return@addOnLayoutChangeListener
            val s = balonSinirla(v, v.translationX, v.translationY)
            v.translationX = s[0]
            v.translationY = s[1]
        }
        v.post { if (isAdded) balonYerlestir(v) }
    }

    // ------------------------------------------------ medya penceresi

    private fun medyaPenceresi() {
        val c = requireContext()
        val kok = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(16))
        }

        kok.addView(TextView(c).apply {
            text = "Yakalanan medya"
            textSize = 17f
            setTextColor(0xFFECF5EF.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })

        // 1) sayfayi yt-dlp ile indir (giris cereziyle)
        val sayfaSatir = TextView(c).apply {
            text = "Bu sayfayı indir (hesap oturumuyla)"
            textSize = 13.5f
            setTextColor(0xFF6FE3A2.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setBackgroundResource(R.drawable.kart_kutu)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            isClickable = true
            setOnClickListener {
                if (sayfaUrl.isBlank() || !Link.adresMi(sayfaUrl)) {
                    Arayuz.tost(c, "Sayfa adresi yok")
                    return@setOnClickListener
                }
                cerezleritazele()
                Istek.baglanti = sayfaUrl
                (activity as? MainActivity)?.indirmelereGit()
            }
        }
        kok.addView(sayfaSatir, LinearLayout.LayoutParams(-1, -2))

        val akislar = sosyalAkislar()
        if (akislar.isNotEmpty()) {
            kok.addView(bolumBasligi(c, "Akışlar (" + akislar.size + ")"))
            akislar.take(8).forEach { cap ->
                kok.addView(satir(c, cap.host + "  ·  " + cap.ad.take(36),
                    "Akış · akış bilgisiyle indir") { akisIndir(cap) })
            }
        }

        if (ogeListe.isNotEmpty()) {
            kok.addView(bolumBasligi(c, "Sayfadaki medya (" + ogeListe.size + ")"))
            ogeListe.take(12).forEach { o ->
                val ad = if (o.tip == "video") "Video" else "Fotoğraf"
                val boyut = if (o.w > 0 && o.h > 0) "  ·  " + o.w + "×" + o.h else ""
                kok.addView(
                    satir(c, ad + boyut, host(o.url) + "  ·  " + o.url.takeLast(34)) {
                        if (o.tip == "video") dosyaIndir(o.url)
                        else resimIndir(o)
                    }
                )
            }
        }

        if (akislar.isEmpty() && ogeListe.isEmpty()) {
            kok.addView(TextView(c).apply {
                text = "Bu sayfada medya yakalanmadı. Videoyu/fotoğrafı aç (gerekirse kaydır) " +
                    "ve baloncuğa yeniden dokun."
                textSize = 12f
                setTextColor(0xFF8FAC9B.toInt())
                setPadding(dp(2), dp(12), dp(2), dp(4))
            })
        }

        AlertDialog.Builder(c)
            .setView(kok)
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun bolumBasligi(c: android.content.Context, s: String): TextView =
        TextView(c).apply {
            text = s
            textSize = 11f
            setTextColor(0xFF8FAC9B.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(4), dp(12), dp(4), dp(6))
        }

    private fun satir(
        c: android.content.Context,
        baslik: String,
        alt: String,
        tiklama: () -> Unit
    ): TextView = TextView(c).apply {
        text = baslik + "\n" + alt
        textSize = 12.5f
        setTextColor(0xFFECF5EF.toInt())
        setLineSpacing(dp(2).toFloat(), 1f)
        setBackgroundResource(R.drawable.kart_kutu)
        setPadding(dp(12), dp(9), dp(12), dp(9))
        isClickable = true
        setOnClickListener { tiklama() }
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
    }

    // ------------------------------------------------ indirme

    private fun host(u: String): String = try {
        (Uri.parse(u).host ?: "").lowercase().removePrefix("www.")
    } catch (t: Throwable) { "" }

    private fun basliklar(): JSONObject {
        val h = JSONObject()
        try { if (sayfaUrl.isNotBlank()) h.put("Referer", sayfaUrl) } catch (t: Throwable) { }
        try {
            val u = Uri.parse(sayfaUrl)
            val org = (u.scheme ?: "https") + "://" + (u.authority ?: "")
            if (org.length > 10) h.put("Origin", org)
        } catch (t: Throwable) { }
        return h
    }

    private fun onerilenAdSon(ek: String): String {
        val b = Ad.oner(sayfaBaslik, sayfaUrl, "").ifBlank { "medya" }
        return Tercih.dosyaAdi(b + ek, host(sayfaUrl), "")
    }

    /** Fotograf (Instagram/TikTok/Facebook) — kind=resim. */
    private fun resimIndir(o: Oge) {
        val c = context?.applicationContext ?: return
        val ek = if (o.w > 0 && o.h > 0) " foto " + o.w + "x" + o.h else " foto"
        val ad = onerilenAdSon(ek)
        val job = JSONObject().apply {
            put("kind", "resim")
            put("url", o.url)
            put("mod", "resim")
            put("audio", "")
            put("headers", basliklar().toString())
            put("ad", ad)
            put("kalite", "")
            put("yukseklik", 0)
            put("sure", 0.0)
            put("kapak", "")
            put("site", host(sayfaUrl))
            put("bas", 0.0)
            put("son", 0.0)
        }
        val ok = try { DownloadService.ekle(c, job) } catch (t: Throwable) { false }
        Arayuz.tost(requireContext(),
            if (ok) "Fotoğraf kuyruğa eklendi" else "Bu fotoğraf zaten kuyrukta")
    }

    /** Sayfadaki dogrudan video adresi (.mp4) — kind=dosya. */
    private fun dosyaIndir(u: String) {
        val c = context?.applicationContext ?: return
        val job = JSONObject().apply {
            put("kind", "dosya")
            put("url", u)
            put("mod", "mp4")
            put("audio", "")
            put("headers", basliklar().toString())
            put("ad", onerilenAdSon(""))
            put("kalite", "")
            put("yukseklik", 0)
            put("sure", 0.0)
            put("kapak", "")
            put("site", host(sayfaUrl))
            put("bas", 0.0)
            put("son", 0.0)
        }
        val ok = try { DownloadService.ekle(c, job) } catch (t: Throwable) { false }
        Arayuz.tost(requireContext(),
            if (ok) "Video kuyruğa eklendi" else "Bu adres zaten kuyrukta")
    }

    /** Yakalanan HLS/DASH akisi: akis bilgisi + kalite penceresi. */
    private fun akisIndir(cap: Cap) {
        val act = activity ?: return
        val app = requireContext().applicationContext
        val pd = Arayuz.yukleniyor(requireContext(), "Akış bilgisi alınıyor...")
        isler.execute {
            val r = try {
                val b = JSONObject()
                cap.headers.forEach { (k, v) -> b.put(k, v) }
                if (!b.has("Referer") && sayfaUrl.isNotBlank()) b.put("Referer", sayfaUrl)
                if (!b.has("Origin") && sayfaUrl.isNotBlank()) {
                    try {
                        val u = Uri.parse(sayfaUrl)
                        b.put("Origin", (u.scheme ?: "https") + "://" + (u.authority ?: ""))
                    } catch (t: Throwable) { }
                }
                try {
                    val ck = CookieManager.getInstance().getCookie(cap.url)
                    if (!ck.isNullOrBlank()) b.put("Cookie", ck)
                } catch (t: Throwable) { }
                Arayuz.py(app, "akis_bilgi", cap.url, b.toString(),
                    app.filesDir.absolutePath)
            } catch (t: Throwable) {
                JSONObject().put("hata", t.message ?: "hata")
            }
            act.runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (!isAdded) return@runOnUiThread
                if (r.has("hata") || r.optJSONArray("secenekler") == null) {
                    val h = r.optString("hata")
                    Arayuz.tost(requireContext(),
                        "Akış çözülemedi" + (if (h.isNotBlank()) ": " + h.take(70) else ""))
                    return@runOnUiThread
                }
                Arayuz.kaliteSec(this, r) { sec, ses ->
                    Arayuz.iseVer(this, cap, r, sec, ses)
                }
            }
        }
    }

    private fun dp(x: Int): Int = (x * resources.displayMetrics.density).toInt()

    companion object {
        /**
         * Sayfadaki video ve fotograflari toplar. Donus: JSON dizi
         * [{"u": adres, "t": "video"|"foto", "w": gen, "h": yuk}]
         */
        private const val JS_TOPLA = """
(function(){
  var out=[], gorulen={};
  function ekle(u,t,w,h){
    if(!u) return;
    u=String(u);
    if(u.indexOf('blob:')===0||u.indexOf('data:')===0) return;
    if(u.indexOf('http')!==0) return;
    if(gorulen[u]) return;
    gorulen[u]=1;
    out.push({u:u,t:t,w:w||0,h:h||0});
  }
  function p(w){
    try{
      var v=w.document.querySelectorAll('video');
      for(var i=0;i<v.length;i++){
        var e=v[i];
        ekle(e.currentSrc||e.src,'video',e.videoWidth||0,e.videoHeight||0);
        var ss=e.querySelectorAll('source');
        for(var j=0;j<ss.length;j++) ekle(ss[j].src,'video',0,0);
        var po=e.poster||''; if(po) ekle(po,'foto',0,0);
      }
      var im=w.document.querySelectorAll('img');
      for(var k=0;k<im.length;k++){
        var g=im[k], ww=g.naturalWidth||g.width||0, hh=g.naturalHeight||g.height||0;
        if(ww<200&&hh<200) continue;
        ekle(g.currentSrc||g.src,'foto',ww,hh);
      }
      try{
        var og=w.document.querySelector('meta[property="og:image"]');
        if(og&&og.content) ekle(og.content,'foto',0,0);
        var ogv=w.document.querySelector('meta[property="og:video"]');
        if(ogv&&ogv.content) ekle(ogv.content,'video',0,0);
        var ogv2=w.document.querySelector('meta[property="og:video:url"]');
        if(ogv2&&ogv2.content) ekle(ogv2.content,'video',0,0);
      }catch(e){}
      var a=w.document.querySelectorAll('a[href]');
      for(var m=0;m<a.length&&m<500;m++){
        var hr=a[m].href||'';
        var ku=hr.toLowerCase();
        if(ku.indexOf('.mp4')>=0||ku.indexOf('.webm')>=0) ekle(hr,'video',0,0);
      }
    }catch(e){}
  }
  p(window);
  try{for(var f=0;f<window.frames.length;f++){p(window.frames[f]);}}catch(e){}
  return JSON.stringify(out);
})()
"""
    }
}
