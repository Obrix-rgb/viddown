package dev.viddown

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

class TarayiciFragment : Fragment(R.layout.fragment_tarayici) {

    private lateinit var web: WebView
    private lateinit var adres: EditText
    private lateinit var akis: View
    private lateinit var akisSayi: TextView
    @Volatile private var duruk = false
    private var masaustu = false
    /** 6.36: Cloudflare/guvenlik dogrulamasi surerken yakalayici devre disi kalir. */
    @Volatile private var dogrulamaAktif = false
    private var dogrulamaBasladi = 0L
    @Volatile private var sayfaUrl = ""
    /** 6.19: acik sayfanin basligi (dosya adi onerisi icin). */
    @Volatile private var sayfaBaslik = ""
    /** #19: sekme + kendi geri/ileri gecmisi. */
    private class Sekme(var url: String) {
        val gecmis = ArrayList<String>()
        var indeks = -1

        fun git(u: String) {
            if (u.isBlank()) return
            if (indeks >= 0 && indeks < gecmis.size && gecmis[indeks] == u) return
            while (gecmis.size > indeks + 1) gecmis.removeAt(gecmis.size - 1)
            gecmis.add(u)
            indeks = gecmis.size - 1
            while (gecmis.size > 60) { gecmis.removeAt(0); indeks-- }
        }
    }

    private val sekmeListesi = ArrayList<Sekme>()
    private var sekmeIndeks = 0
    private val tarayici = java.util.concurrent.Executors.newFixedThreadPool(2)
    private val taranan: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** #5: sayfa ici fetch adimini senkron beklemek icin. */
    @Volatile private var jsKap: java.util.concurrent.atomic.AtomicReference<String>? = null
    @Volatile private var jsKilit: java.util.concurrent.CountDownLatch? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onViewCreated(v: View, s: Bundle?) {
        adres = v.findViewById(R.id.adres)
        akis = v.findViewById(R.id.akis)
        akisSayi = v.findViewById(R.id.akisSayi)
        web = v.findViewById(R.id.web)

        v.findViewById<View>(R.id.git).setOnClickListener { yukle(adres.text.toString()) }
        // Adres cubuguna uzun bas: son ziyaret edilen sayfalar
        adres.setOnLongClickListener { gecmisPenceresi(); true }
        // 6.23: akis dugmesi yerine suruklenebilir baloncuk (tikla: akislar, uzun bas: istekler)
        akis.setOnClickListener { akisPencere() }
        balonKur(akis)

        v.findViewById<View>(R.id.masaustu).setOnClickListener {
            masaustu = !masaustu
            // 6.36: sabit UA yerine WebView'in kendi Chromium surumuyle tutarli UA
            web.settings.userAgentString =
                if (masaustu) Arayuz.masaustuUA(requireContext())
                else Arayuz.chromeUA(requireContext())
            web.settings.useWideViewPort = true
            web.reload()
            Arayuz.tost(requireContext(), if (masaustu) "Masaustu site" else "Mobil site")
        }
        v.findViewById<View>(R.id.sekme).setOnClickListener { sekmeler() }
        v.findViewById<View>(R.id.bul).setOnClickListener { sayfadaBul() }
        v.findViewById<View>(R.id.topla).setOnClickListener { bolumleriTopla() }
        v.findViewById<View>(R.id.takip).setOnClickListener {
            if (sayfaUrl.isBlank()) {
                Arayuz.tost(requireContext(), "Once bir dizi sayfasi ac")
            } else {
                Takip.eklePenceresi(this, sayfaUrl)
            }
        }
        if (Tercih.gizliMod) v.findViewById<View>(R.id.gizliEtiket).visibility = View.VISIBLE

        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            useWideViewPort = true
            loadWithOverviewMode = true
            // 6.36: sabit UA (= Chrome/124 + "Pixel 7") KALDIRILDI. Gercek motor
            // yeni Chromium'dur ve istege kendi Sec-CH-UA ipuclarini ekler; sabit
            // UA bu basliklarla celisiyordu -> Cloudflare dogrulamasi gecse bile
            // sayfa gosterilmiyordu. Artik UA, WebView'un kendi surumunden turetilir.
            userAgentString = if (masaustu) Arayuz.masaustuUA(requireContext())
            else Arayuz.chromeUA(requireContext())
        }
        web.addJavascriptInterface(Kopru(), "VD")
        web.setBackgroundColor(0xFF06140C.toInt())

        // 6.34: 6.32'nin WebChromeClient'i GERI ALINDI — JS alert/confirm
        // pencereleri ve konsol kaydi, sayfanin kendi akisini bozabiliyordu.
        // 6.30'daki gibi: WebChromeClient kurulmaz.
        try {
            val cm = android.webkit.CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(web, true)
        } catch (t: Throwable) { }

        web.webViewClient = object : WebViewClient() {

            override fun shouldInterceptRequest(
                v: WebView, r: WebResourceRequest
            ): WebResourceResponse? = try {
                engelle(r)
            } catch (t: Throwable) {
                // tek bir istek yuzunden uygulama olmesin
                null
            }

            private fun engelle(r: WebResourceRequest): WebResourceResponse? {
                val u = r.url.toString()

                // 6.36: guvenlik dogrulamasi (Cloudflare) surerken HIC bir istege
                // karismayiz: ne engelleme, ne ek ag istegi, ne de yakalama.
                // Dogrulama sayfasi kendi script/fetch'lerini engelsiz yurutmeli.
                if (dogrulamaAktif) return null

                // --- reklam / izleyici engelleme ---
                // 6.33: SAYFANIN KENDISI (ana cerceve) ASLA engellenmez.
                // Eskiden yalnizca adrese bakiliyordu; yolunda "/ad/" gecen
                // ya da engel listesindeki bir alan adinda duran SAYFA
                // bos yanitla yukleniyor ve ekranda siyah/bos sayfa kaliyordu
                // ("hicbir site acilmiyor").
                if (!r.isForMainFrame && Engel.engelleMi(u)) {
                    return Engel.bosYanit()
                }
                val bas = (r.requestHeaders ?: emptyMap()).filterKeys { k ->
                    k.lowercase() != "accept-encoding"
                }
                // DIKKAT: bu metot ana thread'de calismaz. v.url gibi WebView
                // metotlarini burada cagirmak "A WebView method was called on
                // thread" hatasi firlatir ve tum yakalama olur.
                Sniffer.add(u, r.requestHeaders ?: emptyMap(), sayfaUrl)
                // #2: site profili ogren (UA / Referer / Cookie)
                if (Sniffer.medyaMi(u)) {
                    Profil.ogren(u, r.requestHeaders ?: emptyMap(), sayfaUrl)
                }

                // Ic denetim: govdesinde m3u8 saklanan JSON/API yanitlari.
                // WebView'in islemesini ENGELLEMEYIZ; ayri bir kopya arka planda taranir.
                if (r.method == "GET") {
                    val tipTahmin = r.requestHeaders?.entries
                        ?.firstOrNull { it.key.equals("Accept", true) }?.value
                    if (Sniffer.inceleMi(u, tipTahmin)) {
                        if (Sniffer.medyaMi(u)) masterOnbellek(u, bas, sayfaUrl)
                        else arkaTara(u, bas, sayfaUrl)
                    }
                }
                return null
            }

            @Deprecated("Deprecated in Java")
            override fun shouldInterceptRequest(v: WebView, url: String): WebResourceResponse? {
                try { Sniffer.add(url, emptyMap(), sayfaUrl) } catch (t: Throwable) { }
                return null
            }

            override fun onPageStarted(v: WebView?, u: String?, f: android.graphics.Bitmap?) {
                if (u != null && !u.startsWith("about:")) {
                    adresDegisti(u)
                }
                jsEnjekte(v, u)
                // 6.36: dogrulama sayfasi basladi -> yakalayiciyi durdur, taniyi yaz
                if (dogrulamaSayfasiMi(u)) dogrulamaBasla(u)
                else if (u != null && !u.startsWith("about:")) dogrulamaAktif = false
            }

            override fun onPageFinished(v: WebView?, u: String?) {
                if (u != null && u.isNotBlank() && !u.startsWith("about:")) {
                    adresDegisti(u)
                    // Gezinme gecmisi: baslik WebView'den, adres cubugundan bagimsiz
                    if (!dogrulamaSayfasiMi(u)) {
                        try {
                            val b = v?.title ?: ""
                            sayfaBaslik = b ?: ""
                            TarayiciGecmisi.ekle(u, if (b.isNullOrBlank()) "" else b)
                        } catch (t: Throwable) { }
                    }
                }
                jsEnjekte(v, u)
                sayac()
                if (dogrulamaSayfasiMi(u)) {
                    dogrulamaZamanla()
                } else {
                    dogrulamaAktif = false
                    cerezYaz()
                }
            }

            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url.toString()
                if (u.startsWith("http") || u.startsWith("about:")) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, r.url)) } catch (t: Throwable) { }
                return true
            }

        }

        if (Tercih.gizliMod) {
            try {
                android.webkit.CookieManager.getInstance().setAcceptCookie(false)
                web.settings.cacheMode = WebSettings.LOAD_NO_CACHE
                web.clearHistory()
            } catch (t: Throwable) { }
        } else {
            // gizli moddan cikilinca cerezler yeniden kabul edilsin
            try {
                android.webkit.CookieManager.getInstance().setAcceptCookie(true)
            } catch (t: Throwable) { }
        }

        if (s == null) {
            val geri = oturumGeriYukle()
            if (!geri) web.loadUrl(Tercih.anaSayfa())
        } else {
            web.restoreState(s)
        }
        // 6.37: dogrulama adresi JS ile gelir; adres duzenli yoklanir
        donguBasla()
    }

    override fun onDestroyView() {
        donguDur()
        super.onDestroyView()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        if (this::web.isInitialized) web.saveState(out)
    }

    // ------------------------------------------------ 6.35: JS enjeksiyonu

    /**
     * Bu bir Cloudflare / guvenlik dogrulama sayfasi mi?
     * (`?__cf_chl_rt_tk=...`, `/cdn-cgi/challenge-platform/...`, Captcha iframe'leri)
     */
    private fun dogrulamaSayfasiMi(u: String?): Boolean {
        if (u.isNullOrBlank()) return false
        val s = u.lowercase()
        return s.contains("__cf_chl") || s.contains("/cdn-cgi/challenge") ||
            s.contains("challenges.cloudflare.com") || s.contains("captcha") ||
            s.contains("recaptcha") || s.contains("hcaptcha") ||
            s.contains("turnstile")
    }

    /**
     * 6.35: Yakalayıcı JS'i enjekte eder — ANCAK güvenlik doğrulama sayfasında
     * ENJEKTE ETMEZ. JS_KANCA `XMLHttpRequest.prototype.open`, fetch ve
     * `responseText` gibi yerleşik metotları sarar; Cloudflare'in Turnstile'ı
     * bu tür değişiklikleri "bot" sayıp doğrulamayı geçirse bile sayfayı
     * göstermeden bırakabiliyor. Doğrulama bitip gerçek sayfaya geçilince
     * enjeksiyon normal olarak yapılır.
     */
    private fun jsEnjekte(v: WebView?, u: String?) {
        if (v == null) return
        if (dogrulamaSayfasiMi(u)) {
            try { Kayit.ekle(requireContext(), "web", "dogrulama sayfasi: JS enjekte edilmedi") } catch (t: Throwable) { }
            return
        }
        try {
            v.evaluateJavascript(JS_KANCA, null)
            v.evaluateJavascript(JS_ADRES, null)
            v.evaluateJavascript(JS_UZUN, null)
        } catch (t: Throwable) { }
    }

    // ------------------------------------------------ 6.38: dogrulama (Cloudflare)

    /** Dogrulama dongusu: ayni host'ta kac kurtarma adimi denendigini tutar. */
    private var dogrulamaHost = ""
    private var dogrulamaAdim = 0
    private var dogrulamaPencere = 0L
    @Volatile private var dogrulamaZamanliyor = false

    /**
     * 6.38: Dogrulama suresince HICBIR SEY SILINMEZ, sayfa yenilenmez.
     *
     * 6.37'nin hatasi: 9 saniye dolunca `cf_clearance` silinip sayfa yeniden
     * yukleniyordu. Oysa Cloudflare'in "precursor/interstitial" dogrulamasi
     * bikac saniyeden uzun surebiliyor (Turnstile iframe'i, yavas ag). Kendi
     * elimizle cerezi silip yenilemek dogrulamayi bastan baslatip SONSUZ
     * DONGUYE sokuyordu ("guncellemeden sonra yine acilmadi").
     *
     * Tek otomatik islem: **UA degismis ise** (bir surumde UA degistiyse eski
     * `cf_clearance` gecersiz olur) o host'un cf cerezleri silinip bir kez
     * yenilenir. Bunun disinda karar kullaniciya sorulur.
     */
    private fun dogrulamaBasla(u: String?) {
        if (u.isNullOrBlank()) return
        val host = uriHost(u)
        if (host.isBlank()) return
        dogrulamaAktif = true
        if (host != dogrulamaHost) {
            dogrulamaHost = host
            dogrulamaAdim = 0
            dogrulamaPencere = 0L
            dogrulamaBasladi = System.currentTimeMillis()
            try { Kayit.ekle(requireContext(), "web", "dogrulama sayfasi: " + host) } catch (t: Throwable) { }
            saatKontrol(u)
        }
        dogrulamaZamanla()
    }

    /**
     * Dogrulama adresi JS ile (`history.replaceState("?__cf_chl_rt_tk=…")`)
     * gelsin — o anda `onPageFinished` HIC tetiklenmez. Adres 1,5 sn'de bir yoklanir.
     */
    private val donguGorevi = object : Runnable {
        override fun run() {
            try {
                if (isAdded && this@TarayiciFragment::web.isInitialized) {
                    val u = try { web.url } catch (t: Throwable) { null }
                    if (!u.isNullOrBlank()) {
                        if (dogrulamaSayfasiMi(u)) {
                            dogrulamaBasla(u)
                        } else if (dogrulamaAktif) {
                            // dogrulama gecti: normal sayfaya donduk
                            cfUAKaydet(dogrulamaHost)
                            dogrulamaAktif = false
                            dogrulamaHost = ""
                            dogrulamaAdim = 0
                            cerezYaz()
                        }
                    }
                }
            } catch (t: Throwable) { }
            try {
                if (this@TarayiciFragment::web.isInitialized) web.postDelayed(this, 1500L)
            } catch (t: Throwable) { }
        }
    }

    private fun donguBasla() {
        try {
            if (!this::web.isInitialized) return
            web.removeCallbacks(donguGorevi)
            web.postDelayed(donguGorevi, 1500L)
        } catch (t: Throwable) { }
    }

    private fun donguDur() {
        try {
            if (this::web.isInitialized) web.removeCallbacks(donguGorevi)
        } catch (t: Throwable) { }
    }

    // ---- cf_clearance hangi UA ile alinmisti? (UA degisince cerez gecersizlesir) ----

    private fun cfPrefs() = requireContext().getSharedPreferences("cf_ua", android.content.Context.MODE_PRIVATE)

    private fun cfUAKaydet(host: String) {
        if (host.isBlank()) return
        try {
            cfPrefs().edit().putString(host, Arayuz.chromeUA(requireContext())).apply()
        } catch (t: Throwable) { }
    }

    /** Bu host icin sakli UA, simdiki UA'dan farkli mi? */
    private fun cfUADegisti(host: String): Boolean {
        if (host.isBlank()) return false
        return try {
            val eski = cfPrefs().getString(host, null)
            eski != null && eski != Arayuz.chromeUA(requireContext())
        } catch (t: Throwable) { false }
    }

    /** Dogrulama surdukce 5 sn'de bir bakar; 18 sn'de bitmediyse kullaniciya sorar. */
    private fun dogrulamaZamanla() {
        if (dogrulamaZamanliyor) return
        dogrulamaZamanliyor = true
        try {
            web.postDelayed({
                dogrulamaZamanliyor = false
                try {
                    if (!isAdded || !this@TarayiciFragment::web.isInitialized) return@postDelayed
                    val u = try { web.url } catch (t: Throwable) { null }
                    if (u.isNullOrBlank() || !dogrulamaSayfasiMi(u)) {
                        dogrulamaAktif = false
                        dogrulamaAdim = 0
                        return@postDelayed
                    }
                    val host = uriHost(u)
                    val gecen = System.currentTimeMillis() - dogrulamaBasladi
                    if (gecen < 18000L) {
                        dogrulamaZamanla()
                        return@postDelayed
                    }
                    // 18 sn'de hala dogrulama sayfasi:
                    if (dogrulamaAdim == 0 && cfUADegisti(host)) {
                        // 6.38: tek otomatik islem — UA degistiyse eski cf cerezleri silinir
                        dogrulamaAdim = 1
                        cfCerezSil(host)
                        try { Kayit.ekle(requireContext(), "web", "dogrulama: UA degismis, cf cerezleri silinip yenilendi (" + host + ")") } catch (t: Throwable) { }
                        try { web.reload() } catch (t: Throwable) { }
                        dogrulamaPencere = 0L
                        dogrulamaZamanla()
                        return@postDelayed
                    }
                    // Onay penceresi 45 sn'de bir en fazla bir kez acilir (sonsuz degil)
                    val simdi = System.currentTimeMillis()
                    if (simdi - dogrulamaPencere > 45000L) {
                        dogrulamaPencere = simdi
                        dogrulamaSecenekleri(host)
                    }
                    dogrulamaZamanla()
                } catch (t: Throwable) { }
            }, 5000L)
        } catch (t: Throwable) { dogrulamaZamanliyor = false }
    }

    /** Dogrulama kendiliginden gecemedi: kullaniciya karar verir. */
    private fun dogrulamaSecenekleri(host: String) {
        try {
            AlertDialog.Builder(requireContext())
                .setTitle("Site dogrulamasi gecmedi")
                .setMessage(
                    host + " sitesinin guvenlik doğrulaması (Cloudflare) tamamlanmadı.\n\n" +
                        "Çoğunlukla eski çerez/önbellek yüzünden olur. Tarayıcı verilerini " +
                        "temizleyip yenilemeyi deneyebilirsin — indirmeler, geçmiş ve ayarlar silinmez; " +
                        "Sosyal sekmedeki hesapların girişi korunur."
                )
                .setPositiveButton("Tarayici verilerini temizle ve yenile") { _, _ ->
                    try {
                        Arayuz.webVeriTemizle(requireContext())
                        Kayit.ekle(requireContext(), "web", "tarayici verileri temizlendi (dogrulama): " + host)
                    } catch (t: Throwable) { }
                    try { cfPrefs().edit().remove(host).apply() } catch (t: Throwable) { }
                    dogrulamaAdim = 0
                    dogrulamaPencere = 0L
                    dogrulamaBasladi = System.currentTimeMillis()
                    dogrulamaAktif = true
                    try { web.reload() } catch (t: Throwable) { }
                }
                .setNeutralButton("Disarida ac") { _, _ -> baglantiAc("https://" + host + "/") }
                .setNegativeButton("Bekle", null)
                .show()
        } catch (t: Throwable) { }
    }

    /** Cloudflare'in oturum cerezleri: bayat `cf_clearance` dogrulama dongusu yapar. */
    private fun cfCerezSil(host: String) {
        if (host.isBlank()) return
        try {
            val cm = android.webkit.CookieManager.getInstance()
            val eski = cm.getCookie("https://" + host) ?: ""
            for (ad in listOf("cf_clearance", "__cf_bm", "cf_chl_2", "cf_chl_prog", "cf_chl_rc_m")) {
                if (eski.contains(ad + "=")) {
                    cm.setCookie("https://" + host, ad + "=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; path=/")
                }
            }
            cm.flush()
        } catch (t: Throwable) { }
    }

    /** Cerezleri diske yaz (uygulama olurse oturum kaybolmasin). */
    private fun cerezYaz() {
        try { android.webkit.CookieManager.getInstance().flush() } catch (t: Throwable) { }
    }

    /** Cihaz saati sunucudan ne kadar sapmis? (ms, pozitif = cihaz ileri) */
    private fun saatKontrol(u: String?) {
        val ctx = context?.applicationContext ?: return
        val host = uriHost(u ?: return)
        if (host.isBlank()) return
        tarayici.execute {
            try {
                var bag: HttpURLConnection? = null
                var farkMs: Long? = null
                try {
                    bag = (URL("https://" + host + "/").openConnection() as HttpURLConnection).apply {
                        requestMethod = "HEAD"
                        connectTimeout = 8000
                        readTimeout = 8000
                        instanceFollowRedirects = false
                        useCaches = false
                        setRequestProperty("User-Agent", Arayuz.chromeUA(ctx))
                    }
                    val t = bag.getHeaderField("Date")
                    if (!t.isNullOrBlank()) {
                        val bicim = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", java.util.Locale.US)
                        bicim.timeZone = java.util.TimeZone.getTimeZone("GMT")
                        val sunucu = bicim.parse(t)?.time ?: 0L
                        if (sunucu > 0L) farkMs = System.currentTimeMillis() - sunucu
                    }
                } catch (t: Throwable) {
                } finally {
                    try { bag?.disconnect() } catch (t: Throwable) { }
                }
                val f = farkMs ?: return@execute
                val sn = f / 1000
                val abs = kotlin.math.abs(sn)
                try {
                    Kayit.ekle(ctx, "web", "saat: cihaz sunucudan $abs sn " +
                        (if (sn >= 0) "ileri" else "geri") + " (" + host + ")")
                } catch (t: Throwable) { }
                if (abs > 300) {
                    try {
                        web.post {
                            if (!isAdded) return@post
                            Arayuz.tost(
                                requireContext(),
                                "Cihaz saati ~${abs / 60} dk hatali gorunuyor — site dogrulamasi gecmez. Ayarlar > Tarih ve saat > otomatik yap."
                            )
                        }
                    } catch (t: Throwable) { }
                }
            } catch (t: Throwable) { }
        }
    }

    // ------------------------------------------------ ağ denetimi

    /** Ayni istegin bir kopyasini indirip govdesini tarar. WebView'i bloklamaz. */
    /** master.txt / playlist gibi adresleri YAKALANDIGI ANDA indirir.
     *  Boylece token suresi dolmadan icerik elimizde olur. */
    private fun masterOnbellek(url: String, basliklar: Map<String, String>, sayfa: String) {
        if (Sniffer.govde(url) != null) return
        arkaTara(url, basliklar, sayfa)
    }

    private fun arkaTara(url: String, basliklar: Map<String, String>, sayfa: String) {
        if (!taranan.add(url)) return
        if (taranan.size > 500) { taranan.clear(); taranan.add(url) }
        try {
            tarayici.execute {
                try { incele(url, basliklar, sayfa) } catch (t: Throwable) { }
            }
        } catch (t: Throwable) { }
    }

    private fun incele(url: String, basliklar: Map<String, String>, sayfa: String) {
        var bag: HttpURLConnection? = null
        try {
            bag = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10000
                readTimeout = 12000
                instanceFollowRedirects = true
                requestMethod = "GET"
                setRequestProperty("Accept-Encoding", "identity")
                basliklar.forEach { (k, v) ->
                    if (!k.equals("Host", true) && !k.equals("Content-Length", true) &&
                        !k.equals("Accept-Encoding", true)
                    ) {
                        try { setRequestProperty(k, v) } catch (t: Throwable) { }
                    }
                }
                if (basliklar.keys.none { it.equals("Referer", true) } && sayfa.isNotBlank()) {
                    setRequestProperty("Referer", sayfa)
                }
            }
            val kod = bag.responseCode
            if (kod >= 400) return
            val tip = bag.contentType ?: ""
            val metinMi = tip.contains("json", true) || tip.startsWith("text/", true) ||
                tip.contains("plain", true) || tip.endsWith(".m3u8", true) ||
                tip.contains("mpegurl", true) || tip.contains("dash", true)
            if (!metinMi && tip.isNotBlank()) return

            val akis = bag.inputStream ?: return
            val veri = akis.use { it.readNBytes(1_500_000) }
            if (veri.isEmpty()) return
            val govde = String(veri, java.nio.charset.Charset.forName(charsetOf(tip)))
            if (govde.contains("#EXTM3U", true) || govde.trimStart().startsWith("{")) {
                Sniffer.govdeSakla(url, govde)
            }
            val bulunan = try { Sniffer.govdeTara(url, govde, sayfa, basliklar) } catch (t: Throwable) { 0 }
            if (bulunan > 0) {
                activity?.runOnUiThread { if (isAdded) sayac() }
            }
        } catch (t: Throwable) {
            // sessiz: bu sadece teshis taramasi
        } finally {
            try { bag?.disconnect() } catch (t: Throwable) { }
        }
    }

    private fun charsetOf(tip: String): String =
        Regex("charset=([^;]+)", RegexOption.IGNORE_CASE)
            .find(tip)?.groupValues?.get(1)?.trim()?.ifBlank { "UTF-8" } ?: "UTF-8"

    // ------------------------------------------------ gezinme

    private fun yukle(g: String) {
        val ham = g.trim()
        if (ham.isEmpty()) return
        // Gercek adres degilse arama motorunda ara
        val s = if (Link.adresMi(ham)) Link.duzelt(ham)!! else Tercih.aramaAdresi(ham)
        try { web.loadUrl(s) } catch (t: Throwable) {
            Arayuz.tost(requireContext(), "Adres yuklenemedi")
        }
    }

    /** Disaridan adres yukle (ornek: analiz hatasindan sonra). */
    fun adresYukle(u: String) {
        if (!this::web.isInitialized) return
        val s = Link.duzelt(u) ?: return
        try { web.loadUrl(s) } catch (t: Throwable) { }
    }

    /** Sayfa icinde metin ara (basit find-in-page). */
    private fun sayfadaBul() {
        val c = requireContext()
        val g = EditText(c).apply {
            hint = "Sayfada ara"
            textSize = 14f
            setSingleLine()
            setTextColor(0xFFECF5EF.toInt())
            setHintTextColor(0xFF8FAC9B.toInt())
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        AlertDialog.Builder(c)
            .setTitle("Sayfada bul")
            .setView(g)
            .setPositiveButton("Ara") { _, _ ->
                val q = g.text.toString().trim()
                if (q.isNotEmpty()) {
                    web.findAllAsync(q)
                    Arayuz.tost(c, "Araniyor: " + q)
                }
            }
            .setNeutralButton("Temizle") { _, _ -> web.clearMatches() }
            .setNegativeButton("Kapat", null)
            .show()
    }

    /** Sayfadaki bolum/video baglantilarini toplayip kuyruga ekleme secenegi sunar. */
    private fun bolumleriTopla() {
        if (!this::web.isInitialized) return
        Arayuz.tost(requireContext(), "Baglantilar toplaniyor...")
        web.evaluateJavascript(JS_BAGLANTI) { sonuc ->
            if (!isAdded) return@evaluateJavascript
            val liste = jsonDizi(sonuc)
            if (liste.isEmpty()) {
                Arayuz.tost(requireContext(), "Baglanti bulunamadi")
                return@evaluateJavascript
            }
            val etiketler = liste.take(60).map { u ->
                val kisa = u.substringAfter("://").substringAfter("/")
                    .trimEnd('/').replace("%C3%B6", "ö")
                if (kisa.isBlank()) u.take(60) else kisa.take(60)
            }.toTypedArray()
            AlertDialog.Builder(requireContext())
                .setTitle("Bolum baglantilari (" + liste.size + ")")
                .setItems(etiketler) { _, i ->
                    web.loadUrl(liste[i])
                }
                .setPositiveButton("Kuyruga ekle") { _, _ ->
                    topluKuyruk(liste)
                }
                .setNeutralButton("Hepsini kopyala") { _, _ ->
                    val cm = requireContext()
                        .getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(
                        android.content.ClipData.newPlainText(
                            "viddown", liste.joinToString("\n")
                        )
                    )
                    Arayuz.tost(requireContext(), liste.size.toString() + " baglanti kopyalandi")
                }
                .setNegativeButton("Kapat", null)
                .show()
        }
    }

    /**
     * evaluateJavascript'in dondurdugu degeri string listesine cevirir.
     *
     * KRITIK (6.15): WebView, JS'in dondurdugu degeri **JSON olarak kodlar**.
     * JS `JSON.stringify(dizi)` dondurunce Kotlin'e gelen sey bir JSON
     * DIZISI degil, kacisli bir JSON STRING'idir ("[\"https://...\"]").
     * Eski kod dogrudan JSONArray(sonuc) yapiyordu -> JSONException ->
     * "Baglanti bulunamadi". "Bolumleri topla" tamamen bu yuzden calismiyordu.
     */
    private fun jsonDizi(sonuc: String?): List<String> {
        val s = (sonuc ?: "").trim()
        if (s.isEmpty() || s == "null") return emptyList()
        return try {
            var ilk: Any? = org.json.JSONTokener(s).nextValue()
            if (ilk is String) {
                val ic = ilk.trim()
                if (ic.isEmpty() || ic == "null") return emptyList()
                ilk = org.json.JSONTokener(ic).nextValue()
            }
            val dizi = ilk as? org.json.JSONArray ?: return emptyList()
            (0 until dizi.length()).mapNotNull {
                try {
                    val v = dizi.optString(it, "").trim()
                    if (v.isBlank()) null else v
                } catch (t: Throwable) { null }
            }
        } catch (t: Throwable) { emptyList() }
    }

    /** Toplanan bolum baglantilarini sirayla cozup kuyruga ekler. */
    private fun topluKuyruk(liste: List<String>) {
        val c = requireContext()
        val secenek = arrayOf("MP4", "MKV", "Sadece ses")
        AlertDialog.Builder(c)
            .setTitle(liste.size.toString() + " bolum kuyruga eklenecek")
            .setItems(secenek) { _, i ->
                val mod = when (i) {
                    1 -> "mkv"
                    2 -> "m4a"
                    else -> "mp4"
                }
                val pd = Arayuz.yukleniyor(c, "Baslatiliyor...")
                try {
                    pd.setButton(AlertDialog.BUTTON_NEGATIVE, "Durdur") { _, _ ->
                        Toplu.durdur()
                        Arayuz.tost(c, "Durduruluyor...")
                    }
                } catch (t: Throwable) { }
                Toplu.baslat(c.applicationContext, liste, mod, 0, object : Toplu.Dinleyici {
                    override fun durum(mesaj: String, oran: Int) {
                        activity?.runOnUiThread {
                            try { pd.setMessage(mesaj) } catch (t: Throwable) { }
                            if (oran >= 100) {
                                try { pd.dismiss() } catch (t: Throwable) { }
                                Arayuz.tost(c, mesaj)
                            }
                        }
                    }
                })
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    /** Sekmeler: her sekme kendi geri/ileri gecmisini tutar (5 taneye kadar). */
    private fun sekmeler() {
        val c = requireContext()
        val dlg = AlertDialog.Builder(c)
            .setTitle("Sekmeler")
            .setNegativeButton("Kapat", null)
            .create()
        val govde = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
        }
        if (sekmeListesi.isEmpty()) {
            val k = Sekme(sayfaUrl)
            k.git(sayfaUrl)
            sekmeListesi.add(k)
        }
        sekmeListesi.forEachIndexed { i, k ->
            val satir = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val tv = TextView(c).apply {
                text = (if (i == sekmeIndeks) "● " else "○ ") + k.url.takeLast(40)
                textSize = 12f
                setTextColor(if (i == sekmeIndeks) 0xFF6FE3A2.toInt() else 0xFFECF5EF.toInt())
                setPadding(0, dp(10), 0, dp(10))
                isClickable = true
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
                contentDescription = "Sekme " + (i + 1) + ": " + k.url
                setOnClickListener {
                    gecisYap(i)
                    dlg.dismiss()
                }
            }
            fun oku(m: String, islev: () -> Unit): TextView = TextView(c).apply {
                text = m
                textSize = 15f
                setPadding(dp(10), dp(8), dp(10), dp(8))
                setTextColor(if (islevGecerli(m, i)) 0xFF6FE3A2.toInt() else 0xFF2E443A.toInt())
                isClickable = true
                contentDescription = if (m == "◀") "Sekmede geri" else "Sekmede ileri"
                setOnClickListener {
                    if (!islevGecerli(m, i)) return@setOnClickListener
                    val kk = sekmeListesi.getOrNull(i) ?: return@setOnClickListener
                    val yeni = if (m == "◀") kk.indeks - 1 else kk.indeks + 1
                    if (yeni in kk.gecmis.indices) {
                        kk.indeks = yeni
                        kk.url = kk.gecmis[yeni]
                        if (i == sekmeIndeks) web.loadUrl(kk.url) else gecisYap(i)
                        dlg.dismiss()
                    }
                }
            }
            satir.addView(tv)
            satir.addView(oku("◀") { })
            satir.addView(oku("▶") { })
            val kapat = TextView(c).apply {
                text = "✕"
                textSize = 13f
                setPadding(dp(10), dp(8), dp(4), dp(8))
                setTextColor(0xFFF08C8C.toInt())
                isClickable = true
                contentDescription = "Sekmeyi kapat"
                setOnClickListener {
                    if (sekmeListesi.size <= 1) {
                        Arayuz.tost(c, "Son sekme kapatilamaz")
                    } else {
                        sekmeListesi.removeAt(i)
                        if (sekmeIndeks >= sekmeListesi.size) sekmeIndeks = sekmeListesi.size - 1
                        web.loadUrl(sekmeListesi[sekmeIndeks].url)
                        dlg.dismiss()
                        sekmeler()
                    }
                }
            }
            satir.addView(kapat)
            govde.addView(satir)
        }
        val ekle = TextView(c).apply {
            text = "+ Yeni sekme"
            textSize = 12.5f
            setTextColor(0xFF8FAC9B.toInt())
            setPadding(0, dp(12), 0, dp(6))
            isClickable = true
            contentDescription = "Yeni sekme ac"
            setOnClickListener {
                if (sekmeListesi.size >= 5) {
                    Arayuz.tost(c, "En fazla 5 sekme")
                } else {
                    val u = Tercih.anaSayfa()
                    val k = Sekme(u)
                    k.git(u)
                    sekmeListesi.add(k)
                    sekmeIndeks = sekmeListesi.size - 1
                    web.loadUrl(u)
                    dlg.dismiss()
                }
            }
        }
        govde.addView(ekle)
        val sc = android.widget.ScrollView(c).apply { addView(govde) }
        dlg.setView(sc)
        dlg.show()
    }

    /** Bu sekmede ◀ / ▶ mumkun mu? */
    private fun islevGecerli(m: String, i: Int): Boolean {
        val k = sekmeListesi.getOrNull(i) ?: return false
        return if (m == "◀") k.indeks > 0 else k.indeks < k.gecmis.size - 1
    }

    private fun gecisYap(i: Int) {
        if (i !in sekmeListesi.indices) return
        if (sekmeIndeks in sekmeListesi.indices) sekmeListesi[sekmeIndeks].url = sayfaUrl
        sekmeIndeks = i
        web.loadUrl(sekmeListesi[i].url)
        oturumKaydet()
    }

    fun geri(): Boolean {
        if (this::web.isInitialized && web.canGoBack()) {
            web.goBack()
            return true
        }
        return false
    }

    /**
     * Adres degisti: adres cubugunu guncelle ve ESKI SAYFANIN akislarini temizle.
     * Ayni sayfa icindeki hash/query degisiminde temizlemez.
     */
    private fun adresDegisti(yeni: String) {
        if (yeni.startsWith("about:") || yeni.startsWith("chrome-error")) return
        val eskiYol = yol(sayfaUrl)
        val yeniYol = yol(yeni)
        sayfaUrl = yeni
        if (this::adres.isInitialized && adres.text.toString() != yeni) adres.setText(yeni)
        // 6.36: dogrulama adresi (?__cf_chl_rt_tk=...) sekme listesine/geri gecmisine
        // YAZILMAZ — sekme etiketi anlamsiz token olmasin, "geri" de dogrulama
        // dongusune dusmesin; gercek sayfa adresi korunur.
        if (!dogrulamaSayfasiMi(yeni)) {
            if (sekmeIndeks in sekmeListesi.indices) {
                val k = sekmeListesi[sekmeIndeks]
                k.url = yeni
                k.git(yeni)
            } else if (sekmeListesi.isEmpty()) {
                val k = Sekme(yeni)
                k.git(yeni)
                sekmeListesi.add(k)
            }
        }

        if (eskiYol.isNotEmpty() && yeniYol.isNotEmpty() && eskiYol != yeniYol) {
            // farkli sayfa: eski akislari at
            Sniffer.clear()
            taranan.clear()
            sayfaBaslik = ""
        }
        oturumKaydet()
        sayac()
    }

    private fun yol(u: String): String = try {
        android.net.Uri.parse(u).path ?: ""
    } catch (t: Throwable) { "" }

    private fun sayac() {
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            activity?.runOnUiThread { if (isAdded) sayac() }
            return
        }
        if (this::akisSayi.isInitialized) {
            val a = Sniffer.sayi()
            val h = Sniffer.hamSayi()
            // 6.23: sayi baloncugun sol ustunde; 0 ise gizli
            akisSayi.visibility = if (a > 0) View.VISIBLE else View.GONE
            akisSayi.text = if (a > 99) "99+" else a.toString()
            akisSayi.contentDescription = "$a akis"
            akis.contentDescription = if (a > 0) "Yakalanan akislar: $a" else "Yakalanan istekler: $h"
        }
    }

    // ---- 6.23: suruklenebilir akis baloncugu ----

    private fun balonSp(): android.content.SharedPreferences? =
        context?.getSharedPreferences("balon", android.content.Context.MODE_PRIVATE)

    /** Baloncuğu anne kutusunun sinirlari icinde tutar (sol/ust/sag/alt). */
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
        if (!sp.contains("x")) return   // ilk acilis: varsayilan konum (sag alt)
        val gw = (p.width - v.width).coerceAtLeast(1)
        val gh = (p.height - v.height).coerceAtLeast(1)
        val s = balonSinirla(v, sp.getFloat("x", 1f) * gw - v.left, sp.getFloat("y", 1f) * gh - v.top)
        v.translationX = s[0]
        v.translationY = s[1]
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun balonKur(v: View) {
        val esik = 8 * resources.displayMetrics.density
        var basX = 0f
        var basY = 0f
        var tx0 = 0f
        var ty0 = 0f
        var tasindi = false
        val uzunBas = Runnable { if (!tasindi) { try { hamPencere() } catch (t: Throwable) { } } }
        v.setOnTouchListener { gor, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    basX = e.rawX
                    basY = e.rawY
                    tx0 = gor.translationX
                    ty0 = gor.translationY
                    tasindi = false
                    gor.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90).start()
                    gor.postDelayed(uzunBas, 550L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - basX
                    val dy = e.rawY - basY
                    if (!tasindi && kotlin.math.hypot(dx.toDouble(), dy.toDouble()) > esik.toDouble()) {
                        tasindi = true
                        gor.removeCallbacks(uzunBas)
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
                    gor.removeCallbacks(uzunBas)
                    gor.animate().scaleX(1f).scaleY(1f).setDuration(90).start()
                    if (!tasindi) gor.performClick() else balonKaydet(gor)
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    gor.removeCallbacks(uzunBas)
                    gor.animate().scaleX(1f).scaleY(1f).setDuration(90).start()
                    true
                }
                else -> false
            }
        }
        // anne kutusu yeniden olculunce (klavye, yon degisimi) baloncuk disari tasmasin
        (v.parent as? View)?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (!isAdded) return@addOnLayoutChangeListener
            val s = balonSinirla(v, v.translationX, v.translationY)
            v.translationX = s[0]
            v.translationY = s[1]
        }
        v.post { if (isAdded) balonYerlestir(v) }
    }

    private inner class Kopru {
        @JavascriptInterface
        fun url(u: String, sayfa: String) {
            if (!Sniffer.medyaMi(u) && !Sniffer.ilgiliMi(u)) return
            activity?.runOnUiThread {
                try { Sniffer.add(u, emptyMap(), sayfa) } catch (t: Throwable) { }
                sayac()
            }
        }

        /** Sayfa icinden alinan m3u8 metni. */
        @JavascriptInterface
        fun akisMetni(url: String, taban: String, metin: String) {
            val act = activity ?: return
            val ctx = act.applicationContext
            Thread {
                val h = JSONObject()
                try { h.put("Referer", taban) } catch (t: Throwable) { }
                val r = try {
                    Arayuz.py(ctx, "hls_metin", metin, url, h.toString(), url)
                } catch (t: Throwable) {
                    JSONObject().put("hata", t.message ?: "hata")
                }
                act.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    if (r.has("hata")) {
                        Arayuz.hata(
                            requireContext(), "Manifest cozulemedi",
                            Arayuz.anlasilir(r.optString("hata")) +
                                "\n\nMetnin ilk 400 karakteri: " + metin.take(400)
                        )
                    } else {
                        val f = this@TarayiciFragment
                        Ad.basligiDuzelt(r, sayfaBaslik, sayfaUrl)
                        Arayuz.kaliteSec(f, r) { sec, ses ->
                            Arayuz.iseVer(f, null, r, sec, ses, h)
                        }
                    }
                }
            }.start()
        }

        /** Sayfa icinde fetch() ile alinan govde. */
        @JavascriptInterface
        fun govdeYanit(url: String, durum: String, metin: String) {
            activity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                AlertDialog.Builder(requireContext())
                    .setTitle("JS fetch: " + durum)
                    .setMessage(metin.take(3000).ifBlank { "(bos)" })
                    .setPositiveButton("Kopyala") { _, _ -> kopyala(metin.take(20000)) }
                    .setNeutralButton("Akis olarak dene") { _, _ ->
                        val c = Cap(url, emptyMap(), "", "", sayfaUrl)
                        coz(c)
                    }
                    .setNegativeButton("Kapat", null)
                    .show()
            }
        }

        /** #21: sayfadaki baglantiya uzun basildi. */
        @JavascriptInterface
        fun uzunBas(url: String) {
            if (url.isBlank() || !url.startsWith("http")) return
            activity?.runOnUiThread {
                if (isAdded) baglantiMenusu(url)
            }
        }

        /** #5: sayfa ici fetch'in ham yaniti (senkron zincir icin). */
        @JavascriptInterface
        fun jsHam(url: String, durum: String, metin: String) {
            val k = jsKap
            val l = jsKilit
            if (k != null && l != null) {
                k.set(if (durum.equals("HATA", true)) "" else metin)
                try { l.countDown() } catch (t: Throwable) { }
            } else {
                // zincir beklemiyorsa eski davranis: icerigi goster
                activity?.runOnUiThread {
                    if (!isAdded) return@runOnUiThread
                    AlertDialog.Builder(requireContext())
                        .setTitle("JS fetch: " + durum)
                        .setMessage(metin.take(3000).ifBlank { "(bos)" })
                        .setPositiveButton("Kopyala") { _, _ -> kopyala(metin.take(20000)) }
                        .setNegativeButton("Kapat", null)
                        .show()
                }
            }
        }

        /** SPA gezinmesi: history.pushState / replaceState / popstate. */
        @JavascriptInterface
        fun sayfaDegisti(yeniAdres: String) {
            if (yeniAdres.isBlank()) return
            // DIKKAT: bu metot WebView'un JS thread'inden gelir
            activity?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                adresDegisti(yeniAdres)
                // 6.37: Cloudflare adresi `history.replaceState` ile yaziliyor ->
                // adres cubugunda gorunur ama `onPageFinished` tetiklenmez.
                // Bu yuzden dogrulamayi buradan da yakalariz.
                if (dogrulamaSayfasiMi(yeniAdres)) dogrulamaBasla(yeniAdres)
            }
        }

        @JavascriptInterface
        fun topla(liste: String) {
            activity?.runOnUiThread {
                liste.split("\n").forEach {
                    if (it.isNotBlank()) {
                        try { Sniffer.add(it.trim(), emptyMap(), sayfaUrl) } catch (t: Throwable) { }
                    }
                }
                sayac()
            }
        }
    }

    // ------------------------------------------------ oturum + gezinme gecmisi

    /** Son ziyaret edilen sayfalar (adres cubuguna uzun basinca). */
    private fun gecmisPenceresi() {
        val c = requireContext()
        val l = TarayiciGecmisi.ara(adres.text.toString(), 40)
        if (l.isEmpty()) {
            Arayuz.tost(c, "Gecmis bos. Gezdigin sayfalar burada birikir.")
            return
        }
        val adlar = l.map { it.gorunen.take(80) + "\n" + it.host }.toTypedArray()
        AlertDialog.Builder(c)
            .setTitle("Son sayfalar (" + l.size + ")")
            .setItems(adlar) { _, i ->
                val u = l[i].url
                adres.setText(u)
                web.loadUrl(u)
            }
            .setNeutralButton("Tumunu temizle") { _, _ ->
                AlertDialog.Builder(c)
                    .setTitle("Tarayici gecmisi silinsin mi?")
                    .setMessage(
                        TarayiciGecmisi.sayi().toString() +
                            " sayfa kaydi silinecek. Indirme gecmisi etkilenmez."
                    )
                    .setPositiveButton("Sil") { _, _ ->
                        TarayiciGecmisi.temizle()
                        Arayuz.tost(c, "Tarayici gecmisi temizlendi")
                    }
                    .setNegativeButton("Vazgec", null)
                    .show()
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    /** Sekmeleri ve aktif sekmeyi diskten geri kurar. */
    private fun oturumGeriYukle(): Boolean {
        val l = Oturum.sekmeler()
        if (l.isEmpty()) return false
        sekmeListesi.clear()
        l.forEach { u ->
            val k = Sekme(u)
            k.git(u)
            sekmeListesi.add(k)
        }
        sekmeIndeks = Oturum.aktifSekme().coerceIn(0, sekmeListesi.size - 1)
        web.loadUrl(sekmeListesi[sekmeIndeks].url)
        return true
    }

    /** Sekme listesini ve aktif sekmeyi diske yazar. */
    private fun oturumKaydet() {
        try {
            if (!this::web.isInitialized) return
            val l = sekmeListesi.map { if (it.url.isBlank()) sayfaUrl else it.url }
                .filter { it.startsWith("http") }
            if (l.isEmpty()) return
            Oturum.tarayiciKaydet(l, sekmeIndeks)
        } catch (t: Throwable) { }
    }

    override fun onPause() {
        oturumKaydet()
        donguDur()
        // 6.24: uygulama arka plana gecerken de calan video/ses dursun
        if (!isHidden) medyaDurdur(true)
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (!isHidden) {
            medyaDurdur(false)
            donguBasla()
        }
    }

    /**
     * 6.24: sekmeler `hide/show` ile degistigi icin onPause cagrilmiyor.
     * Tarayicidan cikinca (Indirmeler/Geçmiş/Ayarlar) WebView'in calan
     * video/sesini durdur; geri donunce timerlari tekrar ac.
     */
    override fun onHiddenChanged(hidden: Boolean) {
        super.onHiddenChanged(hidden)
        medyaDurdur(hidden)
        if (hidden) donguDur() else donguBasla()
    }

    private fun medyaDurdur(durdur: Boolean) {
        if (!this::web.isInitialized) return
        // 6.36: dogrulama surerken sayfayi duraklatma (JS zamani/ag istegi kesilmesin)
        if (durdur && dogrulamaAktif) return
        duruk = durdur
        try {
            if (durdur) {
                // Once JS ile calan tum <video>/<audio> ogelerini duraklat,
                // sonra WebView'i duraklat (biraz gecikmeyle ki JS yine kosabilsin).
                web.evaluateJavascript(
                    "(function(){function p(w){try{var l=w.document.querySelectorAll('video,audio');" +
                        "for(var i=0;i<l.length;i++){try{l[i].pause()}catch(e){}}}catch(e){}" +
                        "try{for(var j=0;j<w.frames.length;j++){p(w.frames[j])}}catch(e){}}" +
                        "p(window);return '1'})()",
                    null
                )
                web.postDelayed({
                    if (!this::web.isInitialized) return@postDelayed
                    if (!duruk) return@postDelayed   // hizli donuste tekrar duraklatma
                    try {
                        web.onPause()
                        // DIKKAT (6.32): web.pauseTimers() GLOBALDIR — tum
                        // WebView'lerin (Sosyal, oteki sekmeler) JS zamanlayicilarini
                        // da durdurur. Bir WebView duraklatinca Sosyal'deki sayfa
                        // (Cloudflare dogrulamasi, betikler) siyah ekranda kalıyordu.
                        // Onun icin yalnizca bu WebView'in onPause()'u cagrilir.
                    } catch (t: Throwable) { }
                }, 140L)
            } else {
                web.onResume()
            }
        } catch (t: Throwable) { }
    }

    // ------------------------------------------------ listeler

    /** Sade akis penceresi: en iyi aday buyuk kart, gerisi tek satir. */
    private fun akisPencere() {
        val hepsi = Sniffer.list().filter { !Sniffer.altyaziMi(it.url) }
        if (hepsi.isEmpty()) { hamPencere(); return }

        // En iyi aday: master > govdeden bulunan > ilk
        val en = hepsi.firstOrNull { it.masterMi }
            ?: hepsi.firstOrNull { it.kaynak.startsWith("govde") }
            ?: hepsi.first()

        val c = requireContext()
        val govde = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(18))
        }

        govde.addView(TextView(c).apply {
            text = "Video bulundu"
            textSize = 17f
            setTextColor(0xFFECF5EF.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })

        val hostSatir = TextView(c).apply {
            text = en.host + buAdet(hepsi.size) + "  ·  uzun bas: kopyala"
            textSize = 11.5f
            setTextColor(0xFF8FAC9B.toInt())
            setPadding(0, dp(4), 0, dp(10))
            isClickable = true
            setOnLongClickListener { kopyala(en.url); true }
        }
        govde.addView(hostSatir)

        // ---- indirmeden ONCE: sure / kalite / boyut ----
        val bilgi = TextView(c).apply {
            text = "Sorgulaniyor..."
            textSize = 12f
            setTextColor(0xFF8FAC9B.toInt())
            setPadding(0, 0, 0, dp(12))
        }
        govde.addView(bilgi)

        val indir = TextView(c).apply {
            text = "Indir"
            textSize = 15f
            setTextColor(0xFF06140C.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = android.view.Gravity.CENTER
            background = cam(0xFF6FE3A2.toInt())
            isClickable = true
            setPadding(0, dp(15), 0, dp(15))
            setOnClickListener { dlgKapat(); coz(en) }
        }
        govde.addView(indir)

        val secenekKutu = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        govde.addView(secenekKutu)

        val dlg = com.google.android.material.bottomsheet.BottomSheetDialog(c)
        dlg.setContentView(govde)
        dlgKapat = { try { dlg.dismiss() } catch (t: Throwable) { } }

        // Bilgiyi arka planda al: akis cozulmeden once sure/kalite/boyut
        val act = activity
        val app = requireContext().applicationContext
        Thread {
            val r = try {
                val b = JSONObject()
                en.headers.forEach { (k, v) -> b.put(k, v) }
                Profil.tamamla(b, en.url, sayfaUrl)
                if (!b.has("Referer") && sayfaUrl.isNotBlank()) b.put("Referer", sayfaUrl)
                cerezEkle(b, en.url, sayfaUrl)
                Arayuz.py(app, "akis_bilgi", en.url, b.toString(),
                    app.filesDir.absolutePath)
            } catch (t: Throwable) {
                JSONObject().put("hata", t.message ?: "hata")
            }
            act?.runOnUiThread {
                if (!isAdded) return@runOnUiThread
                if (r.has("hata")) {
                    bilgi.text = "Bilgi alinamadi: " + r.optString("hata").take(90)
                    return@runOnUiThread
                }
                bilgi.text = bilgiMetni(r)
                // Altyazi: master'da SUBTITLES grubu varsa listeye ekle
                try {
                    val alts = r.optJSONArray("altyazilar")
                    if (alts != null) {
                        for (i in 0 until alts.length()) {
                            val a = alts.optJSONObject(i) ?: continue
                            val u = a.optString("url")
                            if (u.isNotBlank()) Sniffer.altyaziEkle(u)
                        }
                    }
                } catch (t: Throwable) { }
                val sec = r.optJSONArray("secenekler") ?: return@runOnUiThread
                secenekKutu.addView(TextView(c).apply {
                    text = "Kalite sec (dogrudan indir)"
                    textSize = 10.5f
                    setTextColor(0xFF8FAC9B.toInt())
                    setPadding(0, 0, 0, dp(4))
                })
                for (i in 0 until sec.length()) {
                    val o = sec.optJSONObject(i) ?: continue
                    val u = o.optString("url")
                    if (u.isBlank()) continue
                    val uz = o.optString("uzanti")
                    val satir = TextView(c).apply {
                        val coz = o.optString("cozunurluk")
                        val sr = if (o.optDouble("sure", 0.0) > 0) o.optDouble("sure", 0.0)
                                 else r.optDouble("sure", 0.0)
                        text = o.optString("etiket") +
                            (if (coz.isNotBlank()) "  ·  " + coz else "") + "  ·  " +
                            (if (o.optInt("kbps") > 0)
                                "%.1f Mbps".format(o.optInt("kbps") / 1000.0) else "-") +
                            (if (o.optDouble("mb") > 0)
                                "  ·  ~%.0f MB".format(o.optDouble("mb")) else "") +
                            (if (sr > 0) "  ·  " + sureMetin(sr) else "") +
                            (if (uz.isNotBlank()) "  ·  " + uz else "")
                        textSize = 12.5f
                        setTextColor(0xFFECF5EF.toInt())
                        background = cam(0xFF121C16.toInt())
                        isClickable = true
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                        setOnClickListener {
                            dlgKapat()
                            if (o.optInt("ses_only") == 1) sesIndir(u, en, o.optString("etiket"))
                            else coz(Cap(u, en.headers, en.host, en.path, en.sayfa, en.kaynak))
                        }
                        setOnLongClickListener { kopyala(u); true }
                    }
                    secenekKutu.addView(satir, LinearLayout.LayoutParams(-1, -2).apply {
                        bottomMargin = dp(5)
                    })
                }
                // ---- altyazilar: .srt olarak indir ----
                val alts2 = Sniffer.altyaziListe()
                if (alts2.isNotEmpty()) {
                    secenekKutu.addView(TextView(c).apply {
                        text = "Altyazıları .srt indir (" + alts2.size + ")"
                        textSize = 12.5f
                        setTextColor(0xFF6FE3A2.toInt())
                        gravity = android.view.Gravity.CENTER
                        isClickable = true
                        setPadding(0, dp(12), 0, dp(6))
                        setOnClickListener { dlgKapat(); altyaziIndir(alts2) }
                    })
                }
            }
        }.start()

        if (hepsi.size > 1) {
            govde.addView(TextView(c).apply {
                text = "Baska akis dene (" + (hepsi.size - 1) + ")"
                textSize = 12.5f
                setTextColor(0xFF8FAC9B.toInt())
                gravity = android.view.Gravity.CENTER
                isClickable = true
                setPadding(0, dp(12), 0, dp(8))
                setOnClickListener { dlgKapat(); digerAkislar(hepsi) }
            })
        }

        govde.addView(TextView(c).apply {
            text = "Sorun mu var? Tum istekleri gor"
            textSize = 11f
            setTextColor(0xFF8FAC9B.toInt())
            gravity = android.view.Gravity.CENTER
            isClickable = true
            setPadding(0, dp(8), 0, 0)
            setOnClickListener { dlgKapat(); hamPencere() }
        })

        dlg.show()
    }

    /** "2:00:10 · 1080p · 8.0 Mbps · ~1.1 GB" */
    private fun bilgiMetni(r: JSONObject): String {
        val parca = ArrayList<String>()
        if (r.optBoolean("canli")) parca.add("CANLI")
        if (r.optBoolean("drm")) parca.add("DRM")
        if (r.optBoolean("aes")) parca.add("AES-128")
        val sure = r.optDouble("sure", 0.0)
        if (sure > 0) parca.add(sureMetin(sure))
        val sec = r.optJSONArray("secenekler")
        if (sec != null && sec.length() > 0) {
            val et = ArrayList<String>()
            var enAz = -1.0
            var enCok = -1.0
            for (i in 0 until sec.length()) {
                val o = sec.optJSONObject(i) ?: continue
                val e = o.optString("etiket")
                if (e.isNotBlank() && !et.contains(e)) et.add(e)
                val mb = o.optDouble("mb", 0.0)
                if (mb > 0) {
                    if (enCok < 0 || mb > enCok) enCok = mb
                    if (enAz < 0 || mb < enAz) enAz = mb
                }
            }
            if (et.isNotEmpty()) parca.add(et.take(4).joinToString(" / "))
            if (enCok > 0) {
                parca.add(
                    if (enAz == enCok) "~%.0f MB".format(enCok)
                    else "~%.0f-%.0f MB".format(enAz, enCok)
                )
            }
        } else if (r.optDouble("boyut_mb", 0.0) > 0) {
            parca.add("~%.0f MB".format(r.optDouble("boyut_mb")))
        }
        val uz = r.optString("uzanti")
        if (uz.isNotBlank()) parca.add(uz)
        val alt = r.optJSONArray("altyazilar")
        if (alt != null && alt.length() > 0) parca.add(alt.length().toString() + " altyazı")
        return parca.joinToString("  ·  ")
    }

    private fun sureMetin(s: Double): String {
        val t = s.toInt()
        return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, (t % 3600) / 60, t % 60)
        else "%d:%02d".format(t / 60, t % 60)
    }

    private var dlgKapat: () -> Unit = { }

    private fun buAdet(n: Int): String =
        if (n > 1) "  ·  $n akis" else ""

    // ------------------------------------------------ 6.31: baglantilar

    /** 6.31: baglantiyi tarayicida acar (yoksa panoya kopyalar). */
    private fun baglantiAc(u: String) {
        try {
            requireContext().startActivity(
                Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u))
            )
        } catch (t: Throwable) {
            kopyala(u)
            Arayuz.tost(requireContext(), "Tarayici acilamadi — adres kopyalandi")
        }
    }

    /** 6.31: mavi, tiklaninca tarayicida acilan tiklama span'i. */
    private fun urlSpan(url: String): android.text.style.ClickableSpan =
        object : android.text.style.ClickableSpan() {
            override fun onClick(w: View) { baglantiAc(url) }
            override fun updateDrawState(ds: android.text.TextPaint) {
                ds.color = 0xFF7FB6F0.toInt()
                ds.isUnderlineText = false
            }
        }

    /** 6.31: mavi, tiklaninca tarayicida acilan adres gorunumu. */
    private fun baglantiGorunumu(tv: TextView, url: String) {
        val s = android.text.SpannableString(url)
        s.setSpan(
            urlSpan(url), 0, url.length,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        tv.text = s
        tv.movementMethod = android.text.method.LinkMovementMethod.getInstance()
        tv.setLinkTextColor(0xFF7FB6F0.toInt())
        tv.setTextColor(0xFF7FB6F0.toInt())
    }

    /** 6.31: dialog icinde gosterilecek mavi baglanti + aciklama. */
    private fun baglantiKutu(c: android.content.Context, url: String, ek: String = ""): TextView {
        val tv = TextView(c)
        val sb = android.text.SpannableStringBuilder()
        sb.append(url)
        sb.setSpan(
            urlSpan(url), 0, url.length,
            android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        )
        if (ek.isNotBlank()) sb.append("\n\n").append(ek)
        tv.text = sb
        tv.setTextSize(13f)
        tv.setTextColor(0xFFC9DED1.toInt())
        tv.setPadding(dp(20), dp(6), dp(20), dp(6))
        tv.movementMethod = android.text.method.LinkMovementMethod.getInstance()
        tv.setLinkTextColor(0xFF7FB6F0.toInt())
        return tv
    }

    // ------------------------------------------------ 6.31: akis listesi (1DM tarzi)

    private class AkisSatir(val cap: Cap) {
        var mb: Double = -1.0
        var sure: Double = -1.0
        var parca: Int = -1
        var kalite: String = ""
        var coz: String = ""
        var dil: String = ""
        var durum: String = "Sorgulanıyor..."
        var bitti: Boolean = false
    }

    /** Siralama: 0 boyut, 1 sure, 2 ad, 3 parca, 4 varsayilan */
    private var akisSira = 0
    private val akisSiraAd = arrayOf(
        "Boyut (büyük → küçük)", "Süre (uzun → kısa)",
        "Ad (A → Z)", "Parça sayısı (çok → az)", "Varsayılan (en iyi aday önce)"
    )

    private fun akisSiraBir(x: AkisSatir, y: AkisSatir): Int {
        fun azalan(a: Double, b: Double): Int =
            if (a < 0 && b < 0) 0 else if (a < 0) 1 else if (b < 0) -1 else b.compareTo(a)
        return when (akisSira) {
            0 -> azalan(x.mb, y.mb)
            1 -> azalan(x.sure, y.sure)
            2 -> x.cap.ad.lowercase().compareTo(y.cap.ad.lowercase())
            3 -> azalan(x.parca.toDouble(), y.parca.toDouble())
            else -> 0
        }
    }

    /** Akis listesi: her satirda boyut / sure / kalite / parca + mavi adres. */
    private fun digerAkislar(liste: List<Cap>) {
        val c = requireContext()
        val act = activity
        val app = c.applicationContext
        val satirlar = ArrayList<AkisSatir>()
        liste.take(14).forEach { satirlar.add(AkisSatir(it)) }

        val kok = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(12))
        }
        kok.addView(TextView(c).apply {
            text = "Akışlar (" + liste.size + ")"
            textSize = 17f
            setTextColor(0xFFECF5EF.toInt())
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        kok.addView(TextView(c).apply {
            text = "Dokun: akışı seç  ·  mavi adres: tarayıcıda aç  ·  uzun bas: kopyala"
            textSize = 11f
            setTextColor(0xFF8FAC9B.toInt())
            setPadding(0, dp(4), 0, dp(10))
        })

        val kutu = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(c).apply { addView(kutu) }
        kok.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.50).toInt()
            )
        )

        var dlg: android.app.AlertDialog? = null
        fun kapat() { try { dlg?.dismiss() } catch (t: Throwable) { } }

        fun ciz() {
            val sy = try { scroll.scrollY } catch (t: Throwable) { 0 }
            kutu.removeAllViews()
            val sirali = satirlar.sortedWith(
                java.util.Comparator { a, b -> akisSiraBir(a, b) }
            )
            sirali.forEach { s ->
                val cap = s.cap
                val satir = LinearLayout(c).apply {
                    orientation = LinearLayout.VERTICAL
                    background = cam(0xFF121C16.toInt())
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                }
                // baslik: dokun -> akisi sec
                satir.addView(TextView(c).apply {
                    text = (if (cap.masterMi) "[M] " else "") + cap.ad
                    textSize = 13.5f
                    setTextColor(0xFFECF5EF.toInt())
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                    setOnClickListener { kapat(); coz(cap) }
                    setOnLongClickListener { kopyala(cap.url); true }
                })
                // mavi adres: dokun -> tarayicida ac
                satir.addView(TextView(c).apply {
                    textSize = 10.5f
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                    setPadding(0, dp(2), 0, dp(1))
                    baglantiGorunumu(this, cap.url)
                })
                // bilgi satiri: ~996.5 MB · 5805 parça · 1080p · 1h36m46s · Dil: Türkçe
                val par = ArrayList<String>()
                if (s.mb > 0) par.add("~%.1f MB".format(s.mb))
                else if (s.bitti && s.durum.isNotBlank() && s.durum != "Sorgulanıyor...") par.add(s.durum)
                else if (!s.bitti) par.add(s.durum)
                if (s.parca > 0) par.add(s.parca.toString() + " parça")
                if (s.kalite.isNotBlank()) par.add(s.kalite)
                if (s.coz.isNotBlank()) par.add(s.coz)
                if (s.sure > 0) par.add(sureMetin(s.sure))
                if (s.dil.isNotBlank()) par.add("Dil: " + s.dil)
                if (par.isEmpty()) par.add(cap.host)
                satir.addView(TextView(c).apply {
                    text = par.joinToString("  ·  ")
                    textSize = 10.5f
                    setTextColor(0xFF8FAC9B.toInt())
                    setPadding(0, dp(1), 0, 0)
                })
                kutu.addView(satir, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(6)
                })
            }
            try { scroll.post { scroll.scrollTo(0, sy) } } catch (t: Throwable) { }
        }

        // alt dugmeler: Sirala · Tumu kopyala · Kapat
        val alt = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        fun dugme(metin: String, tik: () -> Unit): TextView = TextView(c).apply {
            text = metin
            textSize = 12.5f
            setTextColor(0xFF6FE3A2.toInt())
            gravity = android.view.Gravity.CENTER
            isClickable = true
            setPadding(dp(6), dp(10), dp(6), dp(10))
            setOnClickListener { tik() }
        }
        alt.addView(dugme("Sırala: " + akisSiraAd[akisSira]) {
            val secim = arrayOfNulls<Int>(1)
            AlertDialog.Builder(c)
                .setTitle("Sırala")
                .setSingleChoiceItems(akisSiraAd, akisSira) { _, i -> secim[0] = i }
                .setPositiveButton("Tamam") { _, _ ->
                    secim[0]?.let { akisSira = it }
                    ciz()
                }
                .setNegativeButton("Vazgeç", null)
                .show()
        }, LinearLayout.LayoutParams(0, -2, 1.6f))
        alt.addView(dugme("Tümü kopyala") {
            kopyala(liste.joinToString("\n") { it.url })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        alt.addView(dugme("Kapat") { kapat() }, LinearLayout.LayoutParams(0, -2, 1f))
        kok.addView(alt)

        dlg = AlertDialog.Builder(c)
            .setView(kok)
            .create()
        try { dlg!!.window?.setBackgroundDrawableResource(R.drawable.kart_kutu) } catch (t: Throwable) { }
        dlg!!.show()
        dlgKapat = { kapat() }
        ciz()

        // Bilgileri arka planda sirayla al (sure / kalite / tahmini boyut / parca)
        Thread {
            for (s in satirlar) {
                val r = try {
                    val b = JSONObject()
                    s.cap.headers.forEach { (k, v) -> b.put(k, v) }
                    Profil.tamamla(b, s.cap.url, s.cap.sayfa.ifBlank { sayfaUrl })
                    if (!b.has("Referer") && sayfaUrl.isNotBlank()) b.put("Referer", sayfaUrl)
                    cerezEkle(b, s.cap.url, sayfaUrl)
                    Arayuz.py(app, "akis_bilgi", s.cap.url, b.toString(),
                        app.filesDir.absolutePath)
                } catch (t: Throwable) {
                    JSONObject().put("hata", t.message ?: "hata")
                }
                if (r.has("hata")) {
                    s.bitti = true
                    s.durum = "—"
                    act?.runOnUiThread { if (isAdded) ciz() }
                    continue
                }
                s.bitti = true
                s.durum = ""
                s.sure = r.optDouble("sure", 0.0)
                s.parca = r.optInt("parca", r.optInt("parca_sayisi", 0))
                try {
                    val dil = r.optJSONArray("diller")
                    if (dil != null && dil.length() > 0) s.dil = dil.optString(0)
                } catch (t: Throwable) { }
                try {
                    val sec = r.optJSONArray("secenekler")
                    if (sec != null && sec.length() > 0) {
                        val o = sec.optJSONObject(0)
                        if (o != null) {
                            if (o.optString("etiket").isNotBlank() && o.optString("etiket") != "?")
                                s.kalite = o.optString("etiket")
                            s.coz = o.optString("cozunurluk")
                            s.mb = o.optDouble("mb", 0.0)
                        }
                    }
                } catch (t: Throwable) { }
                if (s.mb <= 0) s.mb = r.optDouble("boyut_mb", 0.0)
                act?.runOnUiThread { if (isAdded) ciz() }
            }
        }.start()
    }

    private fun dp(v: Int): Int =
        (v * resources.displayMetrics.density).toInt()

    private fun cam(renk: Int): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            setColor(renk)
            cornerRadius = dp(14).toFloat()
        }

    private fun kart(c: Cap) {
        val ek = buildString {
            if (c.kaynak.isNotBlank()) append("kaynak: ").append(c.kaynak)
            if (c.sayfa.isNotBlank()) { if (isNotEmpty()) append("\n"); append("sayfa: ").append(c.sayfa.take(100)) }
        }
        AlertDialog.Builder(requireContext())
            .setTitle(c.host)
            .setView(baglantiKutu(requireContext(), c.url, ek))
            .setPositiveButton("Indir") { _, _ -> coz(c) }
            .setNeutralButton("JS ile getir") { _, _ -> jsGetir(c) }
            .setNegativeButton("Kapat", null)
            .show()
    }

    /** Sayfanin kendi fetch()'i ile m3u8 metnini alir ve cozer.
     *  Cerez/TLS/HTTP2 tarayiciyla ayni oldugu icin 404/403 almaz. */
    private fun jsMasterAl(c: Cap) {
        if (!this::web.isInitialized) return
        Arayuz.tost(requireContext(), "Sayfa icinden manifest aliniyor...")
        val u = org.json.JSONObject.quote(c.url)
        val t = org.json.JSONObject.quote(
            if (c.sayfa.isNotBlank()) c.sayfa else sayfaUrl
        )
        val js = "(function(){var u=$u,t=$t;" +
            "fetch(u,{credentials:'include'}).then(function(r){" +
            "return r.text().then(function(x){try{VD.akisMetni(u,t,x)}catch(e){}})}).catch(" +
            "function(e){try{VD.akisMetni(u,t,'HATA:'+String(e))}catch(x){}});})()"
        try { web.evaluateJavascript(js, null) } catch (e: Throwable) {
            Arayuz.tost(requireContext(), "Calistirilamadi")
        }
    }

    /** Sayfanin kendi fetch()'i ile adresi getirir: cerez/TLS/HTTP2 aynen tarayici. */
    private fun jsGetir(c: Cap) {
        if (!this::web.isInitialized) return
        Arayuz.tost(requireContext(), "Sayfa icinden aliniyor...")
        val js = "(function(){var u=" + org.json.JSONObject.quote(c.url) + ";" +
            "fetch(u,{credentials:'include'}).then(function(r){return r.text().then(function(t){" +
            "try{VD.govdeYanit(u,String(r.status),t)}catch(e){}})}).catch(function(e){" +
            "try{VD.govdeYanit(u,'HATA',String(e))}catch(x){}});})()"
        try { web.evaluateJavascript(js, null) } catch (t: Throwable) {
            Arayuz.tost(requireContext(), "Calistirilamadi")
        }
    }

    /** Yakalanan adresin govdesini indirip gosterir (teshis). */
    private fun icerikGor(c: Cap) {
        val ctx = requireContext().applicationContext
        val pd = Arayuz.yukleniyor(requireContext(), "Icerik aliniyor...")
        Thread {
            val sakli = Sniffer.govde(c.url)
            var metin = sakli ?: ""
            if (metin.isBlank()) {
                metin = try {
                    val u = java.net.URL(c.url).openConnection() as HttpURLConnection
                    u.connectTimeout = 12000
                    u.readTimeout = 15000
                    c.headers.forEach { (k, v) -> try { u.setRequestProperty(k, v) } catch (t: Throwable) { } }
                    val bag = u
                    val kod = bag.responseCode
                    val ak = if (kod in 200..299) bag.inputStream else bag.errorStream
                    val veri = ak?.use { it.readNBytes(40000) } ?: ByteArray(0)
                    "HTTP " + kod + "  (" + veri.size + " bayt)\n\n" +
                        String(veri, java.nio.charset.Charset.forName("UTF-8"))
                } catch (t: Throwable) {
                    "Hata: " + (t.message ?: "")
                }
            }
            val son = metin
            activity?.runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (!isAdded) return@runOnUiThread
                AlertDialog.Builder(requireContext())
                    .setTitle("Icerik: " + c.ad)
                    .setMessage(son.take(3000))
                    .setPositiveButton("Kopyala") { _, _ -> kopyala(son.take(20000)) }
                    .setNegativeButton("Kapat", null)
                    .show()
            }
        }.start()
    }

    private fun hamPencere() {
        val hs = Sniffer.hamListe()
        val ctx = requireContext()
        if (hs.isEmpty()) {
            AlertDialog.Builder(ctx)
                .setTitle("Hicbir istek yakalanmadi")
                .setMessage("Sayfayi tarayip gizli akis adresi arayayim mi?")
                .setPositiveButton("Sayfayi tara") { _, _ -> sayfaTara() }
                .setNeutralButton("Adres gir") { _, _ -> manuelSor() }
                .setNegativeButton("Kapat", null)
                .show()
            return
        }
        val alts = Sniffer.altyaziListe()
        val onek = if (alts.isNotEmpty()) 1 else 0
        val etiketler = ArrayList<String>()
        if (onek == 1) etiketler.add("\u2b07 Altyazıları .srt indir (" + alts.size + ")")
        hs.take(120).forEach {
            etiketler.add((if (it.tip == "aday") "\u2605 " else "\u00b7 ") + it.ozet)
        }

        AlertDialog.Builder(ctx)
            .setTitle("Yakalanan istekler (" + hs.size + ")")
            .setItems(etiketler.toTypedArray()) { _, i ->
                if (onek == 1 && i == 0) altyaziIndir(alts) else istekSec(hs[i - onek])
            }
            .setNeutralButton("Tumu kopyala") { _, _ ->
                kopyala(hs.joinToString("\n") { it.url })
            }
            .setPositiveButton("Adres gir") { _, _ -> manuelSor() }
            .setNegativeButton("Kapat", null)
            .show()
    }

    /** Ayri ses akisini (hdfilmcehennemi vb.) m4a olarak kuyruga atar. */
    private fun sesIndir(url: String, en: Cap, etiket: String) {
        val c = requireContext()
        try {
            val bas = JSONObject()
            en.headers.forEach { (k, v) -> bas.put(k, v) }
            Profil.tamamla(bas, url, sayfaUrl)
            if (!bas.has("Referer") && sayfaUrl.isNotBlank()) bas.put("Referer", sayfaUrl)
            cerezEkle(bas, url, sayfaUrl)
            val ad = (en.path.substringAfterLast("/").substringBefore(".")
                .ifBlank { "ses" }) + " ses"
            val job = JSONObject().apply {
                put("kind", "hls")
                put("url", url)
                put("audio", "")
                put("ses_only", 1)
                put("headers", bas.toString())
                put("ad", ad.take(90))
                put("kalite", etiket)
                put("yukseklik", 0)
                put("sure", 0.0)
                put("mod", "m4a")
                put("kapak", "")
                put("site", en.host)
                put("bas", 0.0)
                put("son", 0.0)
                put("altyazi_dosya", 0)
            }
            DownloadService.ekle(c.applicationContext, job)
            Arayuz.tost(c, "Ses indirme kuyruga eklendi")
        } catch (t: Throwable) {
            Arayuz.tost(c, "Eklenemedi: " + (t.message ?: ""))
        }
    }

    /** Yakalanan VTT/sublist adreslerini indirip .srt'ye cevirir. */
    private fun altyaziIndir(liste: List<String>) {
        if (liste.isEmpty()) return
        val c = requireContext()
        val app = c.applicationContext
        val pd = Arayuz.yukleniyor(c, "Altyazi indiriliyor (" + liste.size + ")...")
        Thread {
            val bas = JSONObject()
            try {
                Profil.tamamla(bas, liste[0], sayfaUrl)
                if (!bas.has("Referer") && sayfaUrl.isNotBlank()) bas.put("Referer", sayfaUrl)
            } catch (t: Throwable) { }
            val r = try {
                Arayuz.py(
                    app, "altyazi_toplu", JSONArray(liste).toString(), bas.toString(),
                    app.filesDir.absolutePath, "altyazi"
                )
            } catch (t: Throwable) {
                JSONObject().put("hata", t.message ?: "hata")
            }
            // Downloads/Viddown'a da kopyala
            var tasinan = 0
            try {
                val ds = r.optJSONArray("dosyalar")
                if (ds != null) {
                    for (i in 0 until ds.length()) {
                        val y = ds.optString(i)
                        if (y.isBlank()) continue
                        val f = java.io.File(y)
                        if (f.isFile) {
                            val u = Medya.yayinla(app, f)
                            if (u.isNotBlank()) tasinan++
                        }
                    }
                }
            } catch (t: Throwable) { }
            val adet = r.optInt("adet", 0)
            val hata = r.optString("hata")
            activity?.runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (!isAdded) return@runOnUiThread
                if (adet > 0) {
                    Arayuz.tost(
                        c,
                        adet.toString() + " altyazi .srt kaydedildi" +
                            (if (tasinan > 0) " · Downloads/Viddown" else "")
                    )
                } else {
                    var ayrinti = hata
                    if (ayrinti.isBlank()) {
                        try {
                            val hs = r.optJSONArray("hatalar")
                            if (hs != null) {
                                val sb = StringBuilder()
                                for (i in 0 until hs.length()) {
                                    sb.append(hs.optString(i)).append("\n")
                                }
                                ayrinti = sb.toString().trim()
                            }
                        } catch (t: Throwable) { }
                    }
                    Arayuz.hata(
                        c, "Altyazi indirilemedi",
                        ayrinti.ifBlank { "bilinmeyen hata" }.take(600)
                    )
                }
            }
        }.start()
    }

    private fun istekSec(h: Ham) {
        if (Sniffer.altyaziMi(h.url)) {
            AlertDialog.Builder(requireContext())
                .setTitle("Altyazi")
                .setView(baglantiKutu(requireContext(), h.url))
                .setPositiveButton("Altyazi (.srt) indir") { _, _ -> altyaziIndir(listOf(h.url)) }
                .setNeutralButton("Kopyala") { _, _ -> kopyala(h.url) }
                .setNegativeButton("Kapat", null)
                .show()
            return
        }
        AlertDialog.Builder(requireContext())
            .setTitle(h.host)
            .setView(baglantiKutu(requireContext(), h.url))
            .setPositiveButton("yt-dlp ile") { _, _ ->
                ytdlp(Cap(h.url, emptyMap(), h.host, h.yol, sayfaUrl))
            }
            .setNeutralButton("HLS dene") { _, _ ->
                coz(Cap(h.url, emptyMap(), h.host, h.yol, sayfaUrl))
            }
            .setNegativeButton("Kopyala") { _, _ -> kopyala(h.url) }
            .show()
    }

    private fun manuelSor() {
        val c = requireContext()
        val g = EditText(c).apply {
            hint = "https://... m3u8 / mpd / sayfa"
            textSize = 12f
            setSingleLine()
        }
        AlertDialog.Builder(c)
            .setTitle("Adres")
            .setView(g)
            .setPositiveButton("Dene") { _, _ ->
                val u = g.text.toString().trim()
                if (u.startsWith("http")) {
                    Sniffer.elle(u, sayfaUrl)
                    coz(Cap(u, emptyMap(), "", "", sayfaUrl))
                } else Arayuz.tost(c, "http ile baslamali")
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    private fun kopyala(s: String) {
        val cm = requireContext().getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("viddown", s))
        Arayuz.tost(requireContext(), "Kopyalandi")
    }

    private fun sayfaTara() {
        if (!this::web.isInitialized) return
        Arayuz.tost(requireContext(), "Sayfa taraniyor...")
        try {
            web.evaluateJavascript(JS_TARA, null)
            // iframe'lerde de dene
            web.evaluateJavascript(
                "(function(){try{document.querySelectorAll('iframe').forEach(function(f){" +
                    "try{f.contentWindow.postMessage('__vd_tara','*')}catch(e){}});}catch(e){}})()",
                null
            )
        } catch (t: Throwable) { }
        web.postDelayed({
            if (isAdded) {
                sayac()
                if (Sniffer.sayi() > 0) akisPencere()
                else Arayuz.tost(requireContext(), "Sayfada akis adresi bulunamadi")
            }
        }, 2500)
    }

    // ------------------------------------------------ uzun bas menusu (#21)

    private fun uriHost(u: String): String = try {
        android.net.Uri.parse(u).host ?: ""
    } catch (t: Throwable) { "" }

    private fun yeniSekme(u: String) {
        if (sekmeListesi.size >= 5) {
            Arayuz.tost(requireContext(), "En fazla 5 sekme")
            return
        }
        if (sekmeIndeks in sekmeListesi.indices) sekmeListesi[sekmeIndeks].url = sayfaUrl
        val k = Sekme(u)
        k.git(u)
        sekmeListesi.add(k)
        sekmeIndeks = sekmeListesi.size - 1
        web.loadUrl(u)
        oturumKaydet()
    }

    /** Bir baglantiya uzun basilinca cikan menu. */
    private fun baglantiMenusu(url: String) {
        val c = requireContext()
        val medya = Sniffer.medyaMi(url)
        val secenekler = ArrayList<String>()
        secenekler.add(if (medya) "Bu akisi indir" else "Bu baglantiyi indir")
        if (!medya) secenekler.add("yt-dlp ile sayfayi coz")
        secenekler.add("Yeni sekmede ac")
        secenekler.add("Dis tarayicida ac")
        secenekler.add("Baglantiyi kopyala")
        AlertDialog.Builder(c)
            .setTitle(if (medya) "Akis baglantisi" else "Baglanti")
            .setMessage(url.take(220))
            .setItems(secenekler.toTypedArray()) { _, i ->
                val sec = secenekler[i]
                when {
                    sec.startsWith("Bu akisi") -> {
                        Sniffer.elle(url, sayfaUrl)
                        coz(Cap(url, emptyMap(), uriHost(url), yol(url), sayfaUrl, "elle"))
                    }
                    sec.startsWith("Bu baglantiyi") -> {
                        Sniffer.elle(url, sayfaUrl)
                        ytdlp(Cap(url, emptyMap(), uriHost(url), yol(url), url, "elle"))
                    }
                    sec.startsWith("yt-dlp") ->
                        ytdlp(Cap(url, emptyMap(), uriHost(url), yol(url), url, "elle"))
                    sec.startsWith("Yeni sekmede") -> yeniSekme(url)
                    sec.startsWith("Dis tarayicida") -> baglantiAc(url)
                    else -> kopyala(url)
                }
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    // ------------------------------------------------ indirme

    /** WebView oturumunun cerezlerini basliklara ekler. */
    private fun cerezEkle(bas: JSONObject, url: String, sayfa: String) {
        try {
            val cm = android.webkit.CookieManager.getInstance()
            val c1 = cm.getCookie(url)
            if (!c1.isNullOrBlank() && !bas.has("Cookie")) bas.put("Cookie", c1)
            if (sayfa.isNotBlank()) {
                val c2 = cm.getCookie(sayfa)
                if (!c2.isNullOrBlank() && !bas.has("Cookie")) bas.put("Cookie", c2)
            }
        } catch (t: Throwable) { }
    }

    private fun coz(c: Cap) {
        val act = activity ?: return
        val ctx = requireContext().applicationContext
        val pd = Arayuz.yukleniyor(requireContext(), "Cozuluyor...")
        val ref = if (c.sayfa.isNotBlank()) c.sayfa else sayfaUrl
        Istek.site = c.host.ifBlank { uriHost(ref) }
        val sayfaHedef = when {
            c.sayfa.isNotBlank() && !Sniffer.medyaMi(c.sayfa) -> c.sayfa
            ref.isNotBlank() && !Sniffer.medyaMi(ref) -> ref
            else -> ""
        }

        Thread {
            // Aday listesi: ayni akisin farkli adlari tek tek denenir.
            val adaylar = ArrayList<Cap>()
            fun ekle(cap: Cap) {
                if (adaylar.any { it.url == cap.url }) return
                adaylar.add(cap)
            }
            ekle(c)
            if (Sniffer.segmentMi(c.url) || !c.url.contains(".m3u8")) {
                Sniffer.manifestAdaylari(c.url).forEach {
                    ekle(Cap(it, c.headers, c.host, "", ref))
                }
            }
            Sniffer.masterBul(c.host).forEach { ekle(it) }
            Sniffer.list().filter { it.host == c.host && it.url != c.url }.forEach { ekle(it) }

            /** Adayin basliklari: yakalanan + site profili + cerez. */
            fun basliklarOf(cap: Cap): JSONObject {
                val b = JSONObject()
                cap.headers.forEach { (k, v) -> b.put(k, v) }
                Profil.tamamla(b, cap.url, ref)
                if (!b.has("Referer") && ref.isNotBlank()) b.put("Referer", ref)
                if (!b.has("Origin") && ref.isNotBlank()) {
                    try {
                        b.put("Origin", android.net.Uri.parse(ref).let {
                            it.scheme + "://" + it.authority
                        })
                    } catch (t: Throwable) { }
                }
                cerezEkle(b, cap.url, ref)
                return b
            }

            var sonuc: JSONObject? = null
            var sonBas = JSONObject()
            var sonHata = ""
            var denenen = ""
            var adim = ""

            fun asama(ad: String) {
                adim = ad
                act.runOnUiThread {
                    try { pd.setMessage("Deneniyor: " + ad) } catch (t: Throwable) { }
                }
            }

            fun notAl(r: JSONObject) {
                val h = r.optString("hata")
                if (h.isNotBlank()) {
                    sonHata = h
                    denenen = (denenen + "\n· " + adim + ": " + h.take(80)).take(600)
                }
            }

            // 1) ONCE yakalanmis govde: ag istegi yok, suresi dolmus olamaz
            asama("onbellekten manifest")
            for (a in adaylar) {
                val govde = Sniffer.govde(a.url) ?: continue
                if (!govde.contains("#EXTM3U", true)) continue
                val b = basliklarOf(a)
                val r = try {
                    Arayuz.py(ctx, "hls_metin", govde, a.url, b.toString(), a.url)
                } catch (t: Throwable) {
                    JSONObject().put("hata", t.message ?: "metin hatasi")
                }
                if (!r.has("hata")) { sonuc = r; sonBas = b; break }
                notAl(r)
            }

            // 2) sonra ag uzerinden
            if (sonuc == null) {
                asama("HLS (ag)")
                for (a in adaylar) {
                    val b = basliklarOf(a)
                    val r = try {
                        Arayuz.py(
                            ctx, "hls_info", a.url, b.toString(),
                            ctx.filesDir.absolutePath
                        )
                    } catch (t: Throwable) {
                        JSONObject().put("hata", t.message ?: "hls hatasi")
                    }
                    if (!r.has("hata")) { sonuc = r; sonBas = b; break }
                    notAl(r)
                }
            }

            // 3) akis adresini dogrudan yt-dlp'ye ver
            if (sonuc == null) {
                asama("yt-dlp (akis)")
                val b = basliklarOf(c)
                val r = try {
                    Arayuz.py(
                        ctx, "ytdlp_info", c.url, b.toString(),
                        ctx.filesDir.absolutePath, Yol.ffmpeg
                    )
                } catch (t: Throwable) {
                    JSONObject().put("hata", t.message ?: "hata")
                }
                if (!r.has("hata")) { sonuc = r; sonBas = b } else notAl(r)
            }

            // 4) sayfanin kendi fetch()'i: cerez/TLS tarayiciyla birebir ayni
            if (sonuc == null) {
                asama("sayfa ici fetch")
                val metin = jsMetinAl(c.url, ref)
                if (metin.contains("#EXTM3U", true)) {
                    val b = basliklarOf(c)
                    val r = try {
                        Arayuz.py(ctx, "hls_metin", metin, c.url, b.toString(), c.url)
                    } catch (t: Throwable) {
                        JSONObject().put("hata", t.message ?: "hata")
                    }
                    if (!r.has("hata")) { sonuc = r; sonBas = b } else notAl(r)
                } else if (metin.isNotBlank()) {
                    val bulunan = Regex(
                        "https?://[^\\s\"'<>\\\\]+?\\.m3u8[^\\s\"'<>\\\\]*"
                    ).find(metin)?.value
                    if (bulunan != null) {
                        val b = basliklarOf(Cap(bulunan, c.headers, uriHost(bulunan), "", ref))
                        val r = try {
                            Arayuz.py(
                                ctx, "hls_info", bulunan, b.toString(),
                                ctx.filesDir.absolutePath
                            )
                        } catch (t: Throwable) {
                            JSONObject().put("hata", t.message ?: "hata")
                        }
                        if (!r.has("hata")) { sonuc = r; sonBas = b } else notAl(r)
                    } else {
                        sonHata = "sayfa ici fetch: manifest bulunamadi"
                        denenen += "\n· sayfa ici fetch: manifest yok"
                    }
                } else {
                    sonHata = "sayfa ici fetch yanit vermedi"
                    denenen += "\n· sayfa ici fetch: bos"
                }
            }

            // 5) sayfanin kendisini yt-dlp'ye ver
            if (sonuc == null && sayfaHedef.isNotBlank()) {
                asama("yt-dlp (sayfa)")
                val b = basliklarOf(
                    Cap(sayfaHedef, c.headers, uriHost(sayfaHedef), "", sayfaHedef)
                )
                val r = try {
                    Arayuz.py(
                        ctx, "ytdlp_info", sayfaHedef, b.toString(),
                        ctx.filesDir.absolutePath, Yol.ffmpeg
                    )
                } catch (t: Throwable) {
                    JSONObject().put("hata", t.message ?: "hata")
                }
                if (!r.has("hata")) { sonuc = r; sonBas = b } else notAl(r)
            }

            // 6) sayfanin HTML'ini tara (python)
            if (sonuc == null && sayfaHedef.isNotBlank()) {
                asama("sayfa HTML taramasi")
                val b = basliklarOf(Cap(sayfaHedef, emptyMap(), "", "", sayfaHedef))
                val tarama = try {
                    Arayuz.py(
                        ctx, "sayfa_tara", sayfaHedef, b.toString(),
                        ctx.filesDir.absolutePath
                    )
                } catch (t: Throwable) {
                    JSONObject().put("hata", t.message ?: "hata")
                }
                val adresler = tarama.optJSONArray("adresler")
                if (adresler != null) {
                    for (i in 0 until adresler.length()) {
                        if (sonuc != null) break
                        val u = adresler.optString(i)
                        if (u.isBlank()) continue
                        val bb = basliklarOf(Cap(u, emptyMap(), uriHost(u), "", sayfaHedef))
                        val r = try {
                            Arayuz.py(
                                ctx, "hls_info", u, bb.toString(),
                                ctx.filesDir.absolutePath
                            )
                        } catch (t: Throwable) {
                            JSONObject().put("hata", t.message ?: "")
                        }
                        if (!r.has("hata")) { sonuc = r; sonBas = bb }
                    }
                }
                if (sonuc == null) {
                    denenen += "\n· sayfa taramasi: akis bulunamadi"
                    if (sonHata.isBlank()) sonHata = "sayfada akis bulunamadi"
                }
            }

            val son = sonuc
            val basSon = sonBas
            val hataMetni = sonHata
            val notlar = denenen

            act.runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (!isAdded) return@runOnUiThread
                if (son == null) {
                    AlertDialog.Builder(requireContext())
                        .setTitle("Cozulemedi")
                        .setMessage(
                            Arayuz.anlasilir(hataMetni.ifBlank { "akis bulunamadi" }) +
                                "\n\nDenenen adimlar:" + notlar +
                                "\n\nSon care: videoyu sayfada 10-15 saniye oynat, " +
                                "sonra Akislar listesinde [M] isaretli olani sec."
                        )
                        .setPositiveButton("Tarayici uzerinden dene") { _, _ ->
                            jsMasterAl(c)
                        }
                        .setNeutralButton("Tum istekler") { _, _ -> hamPencere() }
                        .setNegativeButton("Kapat", null)
                        .show()
                } else {
                    Profil.basarili(c.url)
                    // 6.19: manifest adi ("master.txt") yerine sayfa basligi
                    // ("Dexter 1. Sezon 5. Bolum" -> "Dexter S01E05")
                    Ad.basligiDuzelt(
                        son, sayfaBaslik, sayfaHedef.ifBlank { sayfaUrl }
                    )
                    Arayuz.kaliteSec(this, son) { sec, ses ->
                        Arayuz.iseVer(this, c, son, sec, ses, basSon)
                    }
                }
            }
        }.start()
    }

    /** Sayfanin kendi fetch()'i ile metin alir; zinciri bekletmeden surdurur. */
    private fun jsMetinAl(url: String, sayfa: String, bekleMs: Long = 15000): String {
        if (!this::web.isInitialized) return ""
        val kilit = java.util.concurrent.CountDownLatch(1)
        val kap = java.util.concurrent.atomic.AtomicReference("")
        jsKap = kap
        jsKilit = kilit
        activity?.runOnUiThread {
            try {
                val js = "(function(){var u=" + JSONObject.quote(url) + ";" +
                    "fetch(u,{credentials:'include'}).then(function(r){return r.text().then(" +
                    "function(t){try{VD.jsHam(u,String(r.status),t)}catch(e){}})}).catch(" +
                    "function(e){try{VD.jsHam(u,'HATA',String(e))}catch(x){}});})()"
                web.evaluateJavascript(js, null)
            } catch (t: Throwable) {
                kilit.countDown()
            }
        }
        try {
            kilit.await(bekleMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        } catch (t: Throwable) { }
        jsKap = null
        jsKilit = null
        return kap.get()
    }

    /** yt-dlp: sayfa adresini dogrudan verir. */
    private fun ytdlp(c: Cap) {
        val act = activity ?: return
        val ctx = requireContext().applicationContext
        val hedef = if (c.sayfa.isNotBlank()) c.sayfa else
            (if (c.url.startsWith("http") && !Sniffer.medyaMi(c.url)) c.url else sayfaUrl)
        if (hedef.isBlank()) { Arayuz.tost(requireContext(), "Sayfa adresi yok"); return }
        Istek.site = uriHost(hedef).ifBlank { c.host }

        val pd = Arayuz.yukleniyor(requireContext(), "yt-dlp deneniyor...")
        Thread {
            val bas = JSONObject()
            c.headers.forEach { (k, x) -> bas.put(k, x) }
            bas.put("Referer", hedef)
            Profil.tamamla(bas, hedef, hedef)
            cerezEkle(bas, hedef, hedef)
            val r = try {
                Arayuz.py(
                    ctx, "ytdlp_info", hedef, bas.toString(),
                    ctx.filesDir.absolutePath, Yol.ffmpeg
                )
            } catch (t: Throwable) {
                JSONObject().put("hata", t.message ?: "hata")
            }
            act.runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (!isAdded) return@runOnUiThread
                if (r.has("hata")) {
                    Arayuz.hata(
                        requireContext(), "yt-dlp cozemedi",
                        Arayuz.anlasilir(r.optString("hata"))
                    )
                } else if (r.optBoolean("playlist")) {
                    Arayuz.listeSor(this, hedef, bas, r) {
                        Profil.basarili(hedef)
                        Arayuz.kaliteSec(this, r) { sec, ses ->
                            Arayuz.iseVer(this, c, r, sec, ses, bas)
                        }
                    }
                } else {
                    Profil.basarili(hedef)
                    Arayuz.kaliteSec(this, r) { sec, ses ->
                        Arayuz.iseVer(this, c, r, sec, ses, bas)
                    }
                }
            }
        }.start()
    }

    companion object {
        /** #21: baglantiya uzun basma (dokunma) yakalayicisi. */
        const val JS_UZUN = """
        (function(){
          if(window.__vdUzun) return; window.__vdUzun = 1;
          var zaman=null, hedef='', x0=0, y0=0, engel=0;
          function temiz(){ if(zaman){ clearTimeout(zaman); zaman=null; } }
          document.addEventListener('touchstart', function(e){
            try{
              var t = e.target;
              while(t && t.nodeType===1 && t.tagName!=='A'){ t = t.parentNode; }
              if(!t || t.nodeType!==1 || t.tagName!=='A' || !t.href){ temiz(); return; }
              hedef = t.href;
              x0 = e.touches[0].clientX; y0 = e.touches[0].clientY;
              temiz();
              zaman = setTimeout(function(){
                zaman = null; engel = Date.now();
                try{ VD.uzunBas(hedef); }catch(q){}
              }, 620);
            }catch(q){}
          }, true);
          document.addEventListener('touchmove', function(e){
            if(!zaman) return;
            try{
              var dx = Math.abs(e.touches[0].clientX - x0);
              var dy = Math.abs(e.touches[0].clientY - y0);
              if(dx>14 || dy>14) temiz();
            }catch(q){}
          }, true);
          document.addEventListener('touchend', function(){ temiz(); }, true);
          document.addEventListener('touchcancel', function(){ temiz(); }, true);
          document.addEventListener('click', function(e){
            if(engel && Date.now()-engel < 900){
              e.preventDefault(); e.stopPropagation();
            }
          }, true);
        })();
        """

        /**
         * Sayfadaki bolum/video baglantilarini toplar.
         *
         * 6.15: daha genis eslesme — bolum/sezon/episode/season/izle-watch
         * desenlerine ek olarak metni "Bolum/Sezon" olan baglantilar,
         * data-url / data-href / data-src / option value gibi JS'in
         * kendisiyle gezinme yaptigi gizli adresler de toplanir.
         */
        const val JS_BAGLANTI = """
        (function(){
          var out = [], gor = {};
          function ekle(h){
            try{
              if(!h) return;
              h = String(h).trim();
              if(!/^https?:/i.test(h)) return;
              // gorsel/betik/stil dosyalari isimize yaramaz
              if(/\.(css|js|png|jpe?g|gif|svg|webp|ico|woff2?|ttf|eot)(\?|#|$)/i.test(h)) return;
              if(gor[h]) return;
              gor[h] = 1;
              out.push(h);
            }catch(e){}
          }
          function mutlak(v){
            try{ return new URL(v, location.href).href; }catch(e){ return ''; }
          }
          var yolDeseni = /(bolum|b%C3%B6l%C3%BCm|bölüm|episode|sezon|season|\/izle|izle-|watch|\/video\/|\/dizi\/|\/film\/)/i;
          var metinDeseni = /(b[öo]l[üu]m|sezon|episode|season)/i;
          try{
            document.querySelectorAll('a[href]').forEach(function(a){
              var h = a.href || '';
              var t = (a.textContent || '').replace(/\s+/g, ' ').trim();
              if(yolDeseni.test(h) || metinDeseni.test(t)) ekle(h);
            });
          }catch(e){}
          try{
            document.querySelectorAll('[data-url],[data-href],[data-src],[data-link],[data-episode]').forEach(function(e){
              var v = e.getAttribute('data-url') || e.getAttribute('data-href')
                    || e.getAttribute('data-src') || e.getAttribute('data-link')
                    || e.getAttribute('data-episode');
              if(v && yolDeseni.test(v)) ekle(mutlak(v));
            });
          }catch(e){}
          try{
            document.querySelectorAll('option[value]').forEach(function(o){
              var v = o.value || '';
              if(yolDeseni.test(v)) ekle(mutlak(v));
            });
          }catch(e){}
          return JSON.stringify(out.slice(0, 300));
        })();
        """

        /** SPA gezinmesini yakalar: pushState/replaceState/popstate/hashchange. */
        const val JS_ADRES = """
        (function(){
          if(window.__vdAdres) return; window.__vdAdres = 1;
          function bildir(){
            try{
              var u = location.href;
              if(u && u !== window.__vdSon){
                window.__vdSon = u;
                VD.sayfaDegisti(u);
              }
            }catch(e){}
          }
          try{
            var p = history.pushState;
            history.pushState = function(){ var r = p.apply(this, arguments); bildir(); return r; };
          }catch(e){}
          try{
            var q = history.replaceState;
            history.replaceState = function(){ var r = q.apply(this, arguments); bildir(); return r; };
          }catch(e){}
          try{ window.addEventListener('popstate', bildir); }catch(e){}
          try{ window.addEventListener('hashchange', bildir); }catch(e){}
          try{
            setInterval(function(){
              if(window.top === window && location.href !== window.__vdSon) bildir();
            }, 1200);
          }catch(e){}
          bildir();
        })();
        """

        const val JS_TARA = """
        (function(){
          var bul = [];
          function ekle(x){ if(x) bul.push(String(x)); }
          try{
            var h = document.documentElement.outerHTML || '';
            var re = /(?:https?:)?\/\/[^\s"'<>\\]{0,200}\.(?:m3u8|mpd|mp4)(?:\?[^\s"'<>\\]{0,120})?/gi;
            var m; while((m = re.exec(h)) !== null){ ekle(m[0]); }
          }catch(e){}
          try{
            document.querySelectorAll('iframe,video,source').forEach(function(f){
              if(f.src) ekle(f.src);
              if(f.currentSrc) ekle(f.currentSrc);
              try{
                var d = f.contentDocument;
                if(d){
                  var h2 = d.documentElement.outerHTML || '';
                  var re3 = /(?:https?:)?\/\/[^\s"'<>\\]{0,200}\.(?:m3u8|mpd|mp4)/gi;
                  var m3; while((m3 = re3.exec(h2)) !== null){ ekle(m3[0]); }
                }
              }catch(e){}
            });
          }catch(e){}
          try{ VD.topla(bul.join('\n')); }catch(e){}
        })();
        """

        const val JS_KANCA = """
        (function(){
          if(window.__vd) return; window.__vd = 1;
          function r(u){ if(!u) return; try{ VD.url(String(u), location.href); }catch(e){} }
          try{ var o = XMLHttpRequest.prototype.open;
               XMLHttpRequest.prototype.open = function(m,u){ r(u); return o.apply(this, arguments); }; }catch(e){}
          try{ var f = window.fetch;
               window.fetch = function(i){ try{ r(typeof i==='string'?i:(i&&i.url)?i.url:''); }catch(e){} return f.apply(this, arguments); }; }catch(e){}
          try{ new PerformanceObserver(function(l){ l.getEntries().forEach(function(e){ r(e.name); }); }).observe({entryTypes:['resource']}); }catch(e){}
          try{
            var d = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype,'src');
            if(d && d.set){ Object.defineProperty(HTMLMediaElement.prototype,'src',{ set:function(v){ r(v); try{ return d.set.call(this,v); }catch(e){} } }); }
          }catch(e){}
          try{
            var ap = HTMLMediaElement.prototype.addEventListener;
            HTMLMediaElement.prototype.addEventListener = function(t,fn,o){
              if(t==='loadedmetadata'||t==='canplay'){ try{ r(this.currentSrc||this.src||''); }catch(e){} }
              return ap.call(this,t,fn,o);
            };
          }catch(e){}
          try{
            var XO = XMLHttpRequest.prototype.open;
            XMLHttpRequest.prototype.open = function(m,u){ r(u); this.__vd = u; return XO.apply(this,arguments); };
            var XS = Object.getOwnPropertyDescriptor(XMLHttpRequest.prototype,'responseText');
            if(XS && XS.get){
              Object.defineProperty(XMLHttpRequest.prototype,'responseText',{
                get:function(){
                  var t='';
                  try{ t = XS.get.call(this) || ''; }catch(e){}
                  try{ if(t && this.__vd && t.indexOf('m3u8') >= 0){ VD.topla(t.substring(0,20000)); } }catch(e){}
                  return t;
                }
              });
            }
          }catch(e){}
          try{
            new MutationObserver(function(m){ m.forEach(function(x){
              x.addedNodes && x.addedNodes.forEach && x.addedNodes.forEach(function(n){
                try{
                  if(n.tagName==='VIDEO'||n.tagName==='AUDIO'){ r(n.src||n.currentSrc||''); }
                  if(n.tagName==='SOURCE'){ r(n.src||''); }
                  if(n.querySelectorAll){
                    n.querySelectorAll('video,audio,source,iframe').forEach(function(s){ r(s.src||s.currentSrc||''); });
                  }
                }catch(e){}
              });
            }); }).observe(document.documentElement,{childList:true,subtree:true});
          }catch(e){}
          setInterval(function(){
            try{ performance.getEntriesByType('resource').forEach(function(e){ r(e.name); }); }catch(e){}
            try{
              var l = [];
              document.querySelectorAll('video,audio,source').forEach(function(v){ var s=v.currentSrc||v.src; if(s) l.push(s); });
              document.querySelectorAll('iframe').forEach(function(v){ if(v.src) l.push(v.src); });
              if(l.length) VD.topla(l.join('\n'));
            }catch(e){}
          }, 2500);
        })();
        """
    }
}
