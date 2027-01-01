package dev.viddown

import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object Arayuz {

    const val UA_MOBIL = "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    const val UA_MASAUSTU = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    /** 6.36: WebView'in GERCEK UA'si (`...; wv) ... Version/4.0 Chrome/141.x ...`). */
    fun webViewUA(c: Context): String = try {
        android.webkit.WebSettings.getDefaultUserAgent(c)
    } catch (t: Throwable) { UA_MOBIL }

    /**
     * 6.38: Tarayici verilerini temizler (cerezler + web deposu) — ANCAK
     * Sosyal sekmedeki hesaplarin (Instagram/TikTok/Facebook/YouTube) giris
     * cerezleri **saklanip geri yazilir**. Boylece "verileri temizle" demek
     * kullaniciyi tum hesaplardan cikarmaz.
     *
     * Amac: bayat `cf_clearance` gibi cerezler yuzunden olusan Cloudflare
     * dogrulama dongusunu uygulama icinden cozmek ("Ayarlar > Uygulama
     * verilerini sil" ile ayni etki, ama indirmeler/gecmis/ayarlar ve sosyal
     * oturumlar korunur).
     */
    private val SOSYAL_HOSTLAR = listOf(
        "https://www.instagram.com", "https://instagram.com",
        "https://www.tiktok.com", "https://tiktok.com",
        "https://www.facebook.com", "https://m.facebook.com",
        "https://www.youtube.com", "https://m.youtube.com",
        "https://twitter.com", "https://x.com"
    )

    fun webVeriTemizle(c: Context) {
        val cm = try { android.webkit.CookieManager.getInstance() } catch (t: Throwable) { null }
        // 1) sosyal oturum cerezlerini sakla
        val sakli = HashMap<String, String>()
        try {
            if (cm != null) {
                for (h in SOSYAL_HOSTLAR) {
                    val ck = cm.getCookie(h) ?: continue
                    if (ck.isNotBlank()) sakli[h] = ck
                }
            }
        } catch (t: Throwable) { }
        // 2) temizle
        try {
            cm?.removeAllCookies(null)
            cm?.flush()
        } catch (t: Throwable) { }
        try {
            android.webkit.WebStorage.getInstance().deleteAllData()
        } catch (t: Throwable) { }
        // 3) sosyal cerezleri geri yaz
        try {
            if (cm != null) {
                for ((h, ck) in sakli) {
                    cm.setCookie(h, ck)
                }
                cm.flush()
            }
        } catch (t: Throwable) { }
    }

    /** 6.36: WebView UA'sindan turetilen "normal mobil Chrome" UA'si.
     *
     *  Onceden sabit bir UA veriliyordu (`Android 14; Pixel 7 ... Chrome/124`).
     *  Oysa gercek motor yeni Chromium'dur ve isteklerle birlikte kendi
     *  `Sec-CH-UA` istemci ipuclarini (surum, model, platform surumu) gonderir.
     *  Sabit UA ile bu basliklar CELISIYORDU; Cloudflare Turnstile / yonetilen
     *  dogrulama bunu "sahte tarayici" sayip dogrulamayi gecirse bile sayfayi
     *  gostermiyor (adres `?__cf_chl_rt_tk=...` olarak kalip ekran bosaliyor).
     *
     *  Burada WebView'in kendi UA'sindan yalniz `; wv)` ve `Version/4.0 `
     *  parcalari cikarilir -> ayni Chromium ana surumuyle tutarli bir mobil
     *  Chrome UA'si kalir; boylece ipuclari ile UA celismez.
     */
    fun chromeUA(c: Context): String = try {
        val d = webViewUA(c)
        if (d.isNullOrBlank() || !d.contains("Chrome/")) UA_MOBIL
        else d.replace("; wv)", ")").replace(Regex("Version/[0-9.]+ "), "")
    } catch (t: Throwable) { UA_MOBIL }

    /** 6.36: masaustu modu icin UA — Chromium ana surumu WebView'inkiyle ayni. */
    fun masaustuUA(c: Context): String {
        var sur = "124"
        try {
            Regex("Chrome/([0-9]+)").find(webViewUA(c))
                ?.groupValues?.getOrNull(1)?.let { sur = it }
        } catch (t: Throwable) { }
        return "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/$sur.0.0.0 Safari/537.36"
    }

    /** 6.36: olay kaydi icin kisa UA ozeti ("Chrome/141"). */
    fun uaOzet(c: Context): String = try {
        Regex("Chrome/[0-9.]+ ").find(webViewUA(c) + " ")?.value?.trim() ?: "?"
    } catch (t: Throwable) { "?" }

    private const val C_CARD = 0xFF121C16.toInt()
    private const val C_CARD2 = 0xFF0E1712.toInt()
    private const val C_LINE = 0xFF22322A.toInt()
    private const val C_FG = 0xFFECF5EF.toInt()
    private const val C_DIM = 0xFF8FAC9B.toInt()
    private const val C_ACC = 0xFF3FBE76.toInt()
    private const val C_OK = 0xFF6FE3A2.toInt()

    fun tost(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_LONG).show()

    fun py(c: Context, ad: String, vararg a: Any?): JSONObject {
        if (!Python.isStarted()) Python.start(AndroidPlatform(c.applicationContext))
        val m = Python.getInstance().getModule("viddown_core")
        try {
            if (Yol.cerez.isNotBlank()) m.callAttr("ayar", Yol.cerez)
        } catch (t: Throwable) { }
        return JSONObject(m.callAttr(ad, *a).toString())
    }

    fun anlasilir(hata: String): String {
        val a = hata.lowercase()
        return when {
            a.contains("genericplatform") || a.contains("python.start") ->
                "Python motoru baslatilamadi. Uygulamayi tamamen kapatip yeniden ac."
            a.contains("unsupported url") || a.contains("is not a valid url") ->
                "Bu adres desteklenmiyor.\n\nVideo sayfasinin kendi adresini kullan."
            a.contains("bot") || a.contains("sign in") || a.contains("cookies") ->
                "Site bot kontrolu uyguluyor.\n\nAyarlar > Cerez bolumune " +
                "tarayicidan aldigin cookies.txt icerigini yapistir."
            a.contains("drm") -> "Icerik DRM korumali, indirilemez."
            a.contains("403") || a.contains("forbidden") ->
                "Sunucu erisimi reddetti. Sayfayi yenileyip videoyu tekrar oynat."
            a.contains("manifest degil") || a.contains("parca bulunamadi") ->
                "Yakalanan adres tek bir video parcasi. Videoyu 10-15 saniye " +
                "oynat, sonra Akislar listesinde [M] isaretli olani sec."
            a.contains("timeout") || a.contains("timed out") ->
                "Baglanti zaman asimina ugradi. Agi kontrol edip tekrar dene."
            // 6.30: DNS / ag kopmasi
            a.contains("no address associated") || a.contains("getaddrinfo") ||
                a.contains("name or service not known") || a.contains("errno 7") ||
                a.contains("network is unreachable") ->
                "Internet baglantisi koptu ya da alan adi cozulemedi.\n\n" +
                    "Wi-Fi/veriyi kontrol edip yeniden dene; inen parcalar saklanir."
            a.contains("ffmpeg") ->
                "Bu akista ses ayri geliyor ve birlestirme basarisiz oldu."
            else -> hata.take(700)
        }
    }

    /** Uzun basinca yapistirilan metni temizleyip adres olarak dondurur. */
    fun adresSor(c: Context, baslangic: String = "", tamam: (String) -> Unit) {
        val g = EditText(c).apply {
            setText(baslangic)
            hint = "https://..."
            textSize = 14f
            setSingleLine()
            setTextColor(0xFFECF5EF.toInt())
            setHintTextColor(0xFF8FAC9B.toInt())
            setPadding(dp(c, 12), dp(c, 12), dp(c, 12), dp(c, 12))
        }
        AlertDialog.Builder(c)
            .setTitle("Baglanti")
            .setView(g)
            .setPositiveButton("Tamam") { _, _ ->
                Link.duzelt(g.text.toString())?.let { tamam(it) }
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    /** Tek ekranda toplanan teshis bilgisi. */
    fun taniMetni(c: Context): String = Kayit.tani(c)

    fun taniPaylas(c: Context, konu: String = "viddown tani") {
        try {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, konu)
                putExtra(Intent.EXTRA_TEXT, taniMetni(c))
            }
            c.startActivity(Intent.createChooser(i, "Paylas"))
        } catch (t: Throwable) {
            tost(c, "Paylasilamadi: " + (t.message ?: ""))
        }
    }

    /** Metni paylas (hata ekrani, tani vb.). */
    fun paylas(c: Context, konu: String, metin: String) {
        try {
            val i = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, konu)
                putExtra(Intent.EXTRA_TEXT, metin)
            }
            c.startActivity(Intent.createChooser(i, "Paylas"))
        } catch (t: Throwable) {
            tost(c, "Paylasilamadi: " + (t.message ?: ""))
        }
    }

    fun kopyala(c: Context, metin: String, etiket: String = "viddown") {
        try {
            val p = c.getSystemService(Context.CLIPBOARD_SERVICE)
                as android.content.ClipboardManager
            p.setPrimaryClip(android.content.ClipData.newPlainText(etiket, metin))
            tost(c, "Kopyalandi")
        } catch (t: Throwable) {
            tost(c, "Kopyalanamadi")
        }
    }

    /**
     * Hata goruntuleyici: hatanin TAMAMINI kaydirilabilir, secilebilir
     * metin olarak gosterir; kopyala / paylas / cihaz bilgisi ekle.
     */
    fun hataGoster(c: Context, baslik: String, hata: String, oge: Is? = null) {
        val ham = if (hata.isBlank()) "(hata metni yok)" else hata
        val tv = TextView(c).apply {
            text = ham
            textSize = 12f
            typeface = android.graphics.Typeface.MONOSPACE
            setTextColor(C_FG)
            setTextIsSelectable(true)
            setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12))
        }
        val kay = ScrollView(c).apply {
            addView(tv)
            setPadding(0, 0, 0, 0)
        }
        val dlg = AlertDialog.Builder(c)
            .setTitle(baslik.ifBlank { "Hata" })
            .setView(kay)
            .setPositiveButton("Kopyala") { _, _ -> kopyala(c, ham, "viddown hata") }
            .setNeutralButton("Paylas") { _, _ ->
                val ek = StringBuilder()
                ek.append("viddown ").append(BuildConfig.VERSION_NAME).append("\n")
                if (oge != null) {
                    ek.append(oge.ad).append("\n").append(oge.url).append("\n")
                    ek.append("kalite: ").append(oge.kalite).append(" · mod: ")
                    ek.append(oge.mod).append("\n")
                }
                ek.append("ffmpeg: ").append(Yol.ffmpegMetin()).append("\n\n")
                ek.append(ham)
                val metin = ek.toString()
                // 6.15: paylas + GitHub'a hata/istek
                val secenek = arrayOf(
                    "Paylaş (uygulama)",
                    "GitHub'a hata bildir",
                    "GitHub'a özellik iste"
                )
                AlertDialog.Builder(c)
                    .setTitle("Ne yapalım?")
                    .setItems(secenek) { _, i ->
                        when (i) {
                            0 -> paylas(c, "viddown hata", metin)
                            1 -> GeriBildirim.ac(c, GeriBildirim.hataUrl(c, baslik, ham))
                            else -> GeriBildirim.sorDialog(c, false)
                        }
                    }
                    .setNegativeButton("Vazgeç", null)
                    .show()
            }
            .setNegativeButton("Kapat", null)
            .create()
        dlg.show()
    }

    /** Bos disk alani (MB). */
    /** "1:23" / "83" / "1:02:03" -> saniye */
    fun saniye(metin: String): Double {
        val t = metin.trim()
        if (t.isEmpty()) return 0.0
        return try {
            val p = t.split(":")
            when (p.size) {
                1 -> p[0].toDoubleOrNull() ?: 0.0
                2 -> (p[0].toIntOrNull() ?: 0) * 60.0 + (p[1].toDoubleOrNull() ?: 0.0)
                else -> (p[0].toIntOrNull() ?: 0) * 3600.0 +
                    (p[1].toIntOrNull() ?: 0) * 60.0 + (p[2].toDoubleOrNull() ?: 0.0)
            }
        } catch (e: Throwable) { 0.0 }
    }

    fun bosAlanMb(c: Context): Long = try {
        val st = android.os.StatFs(c.filesDir.absolutePath)
        st.availableBytes / 1048576L
    } catch (t: Throwable) { -1L }

    fun titret(v: android.view.View) {
        if (!Tercih.titresim) return
        try { v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
        catch (t: Throwable) { }
    }

    fun yukleniyor(c: Context, m: String): ProgressDialog =
        ProgressDialog(c).apply { setMessage(m); setCancelable(false); show() }

    fun hata(c: Context, baslik: String, mesaj: String) {
        AlertDialog.Builder(c)
            .setTitle(baslik)
            .setMessage(mesaj.take(1200))
            .setPositiveButton("Tamam", null)
            .show()
    }

    fun meta(x: Is): String {
        if (x.hata.isNotBlank()) return "Hata: " + x.hata.take(120)
        val s = StringBuilder()
        if (x.toplam > 0) s.append(String.format("%.1f / %.0f MB", x.mb, x.toplam))
        else if (x.mb > 0) s.append(String.format("%.1f MB", x.mb))
        if (x.hiz > 0) {
            if (s.isNotEmpty()) s.append("  ·  ")
            s.append(String.format("%.2f MB/s", x.hiz))
        }
        if (x.eta > 0) {
            if (s.isNotEmpty()) s.append("  ·  ")
            s.append(kalan(x.eta))
        }
        if (s.isEmpty()) s.append(x.asama)
        return s.toString()
    }

    private fun kalan(sn: Int): String = when {
        sn <= 0 -> ""
        sn < 60 -> "$sn sn"
        sn < 3600 -> "${sn / 60} dk ${sn % 60} sn"
        else -> "${sn / 3600} sa ${(sn % 3600) / 60} dk"
    }

    fun dosyaAc(c: Context, yol: String, altyazi: String = "") {
        if (yol.isBlank()) { tost(c, "Dosya yok"); return }
        try {
            val uri = if (yol.startsWith("content://")) Uri.parse(yol)
            else FileProvider.getUriForFile(c, c.packageName + ".fd", File(yol))
            val tip = Medya.mime(yol)
            if ((tip.startsWith("video/") || tip.startsWith("audio/")) &&
                c is android.app.Activity
            ) {
                // uygulama ici oynatici: altyazi ve hiz destegi var
                PlayerActivity.ac(c, yol, altyazi)
                return
            }
            c.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, tip)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (t: Throwable) {
            tost(c, "Acilamadi: " + (t.message ?: ""))
        }
    }

    // ------------------------------------------------ kalite secimi (modern)

    private fun cam(renk: Int, yaricapDp: Int, kenar: Boolean = false): GradientDrawable =
        GradientDrawable().apply {
            setColor(renk)
            cornerRadius = yaricapDp * 3f * 2f
            if (kenar) setStroke(2, C_LINE)
        }

    private fun metin(c: Context, s: String, boyut: Float, renk: Int, kalin: Boolean = false) =
        TextView(c).apply {
            text = s
            textSize = boyut
            setTextColor(renk)
            if (kalin) setTypeface(typeface, android.graphics.Typeface.BOLD)
        }

    private fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    /** Secilen dosya bicimi: mp4 / mkv / m4a. */
    @Volatile var mod: String = "mp4"

    // Kalite penceresinde secilen altyazi (tek seferlik is icin)
    @Volatile var secAltyaziDil: String = ""
    @Volatile var secAltyaziOto: Int = 0

    fun kaliteSec(f: Fragment, info: JSONObject, sec: (JSONObject, String?) -> Unit) {
        val c = f.requireContext()
        val dizi = info.optJSONArray("secenekler") ?: JSONArray()
        if (dizi.length() == 0) { hata(c, "Kalite", "Secenek bulunamadi."); return }
        // #35: paylasimdan "sadece ses" geldiyse m4a secili baslar.
        // #C: yoksa bu sitede son secilen bicim, o da yoksa genel varsayilan.
        mod = when {
            Istek.mod.isNotBlank() -> Istek.mod
            else -> Tercih.bicim(Istek.site)
        }
        Istek.mod = ""

        val dlg = BottomSheetDialog(c)
        dlg.setContentView(kaliteGovde(f, info, dizi, sec) { dlg.dismiss() })
        dlg.show()
    }

    private fun kaliteGovde(
        f: Fragment,
        info: JSONObject,
        dizi: JSONArray,
        sec: (JSONObject, String?) -> Unit,
        kapat: () -> Unit
    ): View {
        val c = f.requireContext()
        val kok = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 20))
        }

        val tutamac = View(c).apply {
            layoutParams = LinearLayout.LayoutParams(dp(c, 40), dp(c, 4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(c, 14)
            }
            background = cam(0xFF2E443A.toInt(), 2)
        }
        kok.addView(tutamac)

        val baslik = info.optString("baslik", "Video")
        kok.addView(metin(c, baslik, 16f, C_FG, true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        })

        val alt = StringBuilder()
        val sure = info.optDouble("sure", 0.0)
        if (sure > 0) alt.append(sureMetin(sure))
        if (info.optBoolean("drm")) {
            if (alt.isNotEmpty()) alt.append("  ·  ")
            alt.append("DRM")
        }
        if (info.optBoolean("live")) {
            if (alt.isNotEmpty()) alt.append("  ·  ")
            alt.append("canli")
        }
        if (alt.isNotEmpty()) {
            kok.addView(metin(c, alt.toString(), 11.5f, C_DIM).apply {
                setPadding(0, dp(c, 3), 0, dp(c, 12))
            })
        } else {
            kok.addView(View(c).apply {
                layoutParams = LinearLayout.LayoutParams(1, dp(c, 10))
            })
        }

        // ---- dosya bicimi secimi ----
        val bicimAd = metin(c, "Dosya bicimi", 10.5f, C_DIM).apply {
            setPadding(0, 0, 0, dp(c, 5))
        }
        kok.addView(bicimAd)

        val bicimSatir = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(c, 12))
        }
        val secenekler = listOf(
            Triple("mp4", "MP4", "her yerde oynar"),
            Triple("mkv", "MKV", "en uyumlu"),
            Triple("m4a", "Ses", "sadece ses")
        )
        val dugmeler = ArrayList<Pair<String, TextView>>()
        fun boya() {
            dugmeler.forEach { (kod, tv) ->
                val seciliMi = kod == mod
                tv.setTextColor(if (seciliMi) 0xFF06140C.toInt() else C_FG)
                tv.background = cam(if (seciliMi) C_OK else C_CARD2, 10, !seciliMi)
            }
        }
        secenekler.forEach { (kod, ad, ipucu) ->
            val tv = TextView(c).apply {
                text = ad
                textSize = 12f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                isClickable = true
                setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9))
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
                    marginEnd = dp(c, 7)
                }
                setOnClickListener {
                    mod = kod
                    boya()
                }
                contentDescription = ipucu
            }
            dugmeler.add(kod to tv)
            bicimSatir.addView(tv)
        }
        boya()
        kok.addView(bicimSatir)

        altYaziSatiri(c, kok, info)

        val kaydir = ScrollView(c)
        val liste = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        kaydir.addView(liste)

        for (i in 0 until dizi.length()) {
            val o = dizi.getJSONObject(i)
            val kart = MaterialCardView(c).apply {
                radius = dp(c, 14).toFloat()
                setCardBackgroundColor(C_CARD)
                strokeWidth = dp(c, 1)
                strokeColor = C_LINE
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(c, 8)
                }
            }
            val ic = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(c, 14), dp(c, 12), dp(c, 14), dp(c, 12))
            }
            val sol = LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            sol.addView(metin(c, o.optString("etiket", "?"), 14.5f, C_FG, true))

            val altSatir = StringBuilder()
            if (o.optString("hiz").isNotBlank()) altSatir.append(o.optString("hiz"))
            else if (o.optInt("kbps") > 0) altSatir.append(o.optInt("kbps")).append(" kbps")
            val ses = o.optString("ses")
            when (ses) {
                "ayri" -> {
                    if (altSatir.isNotEmpty()) altSatir.append("  ·  ")
                    altSatir.append("ses: ").append(o.optString("ses_dil", "ayri"))
                }
                "gomulu" -> {
                    if (altSatir.isNotEmpty()) altSatir.append("  ·  ")
                    altSatir.append("ses gomulu")
                }
                "yok" -> {
                    if (altSatir.isNotEmpty()) altSatir.append("  ·  ")
                    altSatir.append("SES YOK")
                }
            }
            if (altSatir.isNotEmpty()) sol.addView(metin(c, altSatir.toString(), 11f, C_DIM))
            ic.addView(sol)

            val mb = if (o.isNull("mb")) "" else "~" + o.optDouble("mb").toInt() + " MB"
            if (mb.isNotBlank()) {
                ic.addView(metin(c, mb, 11.5f, C_OK).apply {
                    setPadding(dp(c, 8), 0, 0, 0)
                })
            }
            kart.addView(ic)
            kart.setOnClickListener { sesSor(f, info, o, sec, kapat) }
            liste.addView(kart)
        }

        kok.addView(kaydir, LinearLayout.LayoutParams(-1, 0, 1f))

        val iptal = TextView(c).apply {
            text = "Vazgec"
            textSize = 13.5f
            setTextColor(C_DIM)
            gravity = Gravity.CENTER
            background = cam(C_CARD2, 12)
            isClickable = true
            setPadding(0, dp(c, 12), 0, dp(c, 12))
            setOnClickListener { kapat() }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(c, 6) }
        }
        kok.addView(iptal)
        return kok
    }

    /**
     * Alt yazi dili satiri (YouTube). Video aday dilleri `altyazilar`
     * alanindan gelir; secim tek seferlik is icin saklanir ve varsayilan
     * tercih olarak da kaydedilir.
     */
    private fun altYaziSatiri(c: Context, kok: LinearLayout, info: JSONObject) {
        secAltyaziDil = ""
        secAltyaziOto = 0
        val alts = info.optJSONArray("altyazilar") ?: JSONArray()
        if (alts.length() == 0) return
        val diller = ArrayList<Pair<String, Int>>()
        val adlar = ArrayList<String>()
        for (i in 0 until alts.length()) {
            val a = alts.optJSONObject(i) ?: continue
            diller.add(a.optString("dil") to a.optInt("oto", 0))
            adlar.add(a.optString("ad", a.optString("dil")))
        }
        if (diller.isEmpty()) return

        // Kayitli tercih bu videoda varsa hazir secili gelsin
        if (Tercih.altyaziDil.isNotBlank()) {
            var k = -1
            for (i in diller.indices) {
                if (diller[i].first == Tercih.altyaziDil &&
                    diller[i].second == Tercih.altyaziOto
                ) { k = i; break }
            }
            if (k < 0) for (i in diller.indices) {
                if (diller[i].first == Tercih.altyaziDil) { k = i; break }
            }
            if (k >= 0) {
                secAltyaziDil = diller[k].first
                secAltyaziOto = diller[k].second
            }
        }

        kok.addView(metin(c, "Alt yazi", 10.5f, C_DIM).apply {
            setPadding(0, 0, 0, dp(c, 5))
        })
        val altTv = TextView(c).apply {
            textSize = 12.5f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(dp(c, 14), dp(c, 9), dp(c, 14), dp(c, 9))
            isClickable = true
            background = cam(C_CARD2, 10, true)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(c, 12)
            }
        }
        val boya = {
            var ad = "Yok"
            if (secAltyaziDil.isNotBlank()) {
                val k = diller.indexOfFirst {
                    it.first == secAltyaziDil && it.second == secAltyaziOto
                }
                if (k >= 0 && k < adlar.size) ad = adlar[k]
            }
            altTv.text = ad + "  ▾"
            altTv.setTextColor(if (secAltyaziDil.isBlank()) C_DIM else C_OK)
            altTv.contentDescription = "Alt yazi dili: " + ad
        }
        altTv.setOnClickListener {
            val secenekler = ArrayList<String>()
            secenekler.add("Yok")
            secenekler.addAll(adlar)
            AlertDialog.Builder(c)
                .setTitle("Alt yazi dili")
                .setItems(secenekler.toTypedArray()) { _, w ->
                    if (w == 0) {
                        secAltyaziDil = ""
                        secAltyaziOto = 0
                    } else {
                        val d = diller[w - 1]
                        secAltyaziDil = d.first
                        secAltyaziOto = d.second
                    }
                    Tercih.altyaziDilKaydet(secAltyaziDil, secAltyaziOto)
                    boya()
                }
                .setNegativeButton("Kapat", null)
                .show()
        }
        boya()
        kok.addView(altTv)
    }

    private fun sureMetin(s: Double): String {
        val x = s.toInt()
        return "%d:%02d:%02d".format(x / 3600, (x % 3600) / 60, x % 60)
    }

    /** 6.21: "0:30" / "1:05:30" gibi kisa sure (dosya adi eki icin). */
    private fun kisaSure(s: Double): String {
        val x = s.toInt()
        val sa = x / 3600
        return if (sa > 0) "%d:%02d:%02d".format(sa, (x % 3600) / 60, x % 60)
        else "%d:%02d".format((x % 3600) / 60, x % 60)
    }

    private fun sesSor(
        f: Fragment, info: JSONObject, o: JSONObject,
        sec: (JSONObject, String?) -> Unit, kapat: () -> Unit
    ) {
        if (o.optString("ses") != "ayri") { kapat(); sec(o, null); return }
        val grup = o.optString("ses_grup")
        val gs = info.optJSONArray("ses_gruplari") ?: JSONArray()
        var bulunan: JSONArray? = null
        for (i in 0 until gs.length()) {
            val g = gs.getJSONObject(i)
            if (g.optString("grup") == grup) bulunan = g.optJSONArray("diller")
        }
        val dl = bulunan
        if (dl == null || dl.length() == 0) { kapat(); sec(o, null); return }

        val adlar = ArrayList<String>()
        val urls = ArrayList<String>()
        for (i in 0 until dl.length()) {
            val d = dl.getJSONObject(i)
            adlar.add(d.optString("ad", d.optString("dil")))
            urls.add(d.optString("url"))
        }
        kapat()
        AlertDialog.Builder(f.requireContext())
            .setTitle("Ses dili")
            .setItems(adlar.toTypedArray()) { _, i -> sec(o, urls[i]) }
            .setNegativeButton("Sessiz indir") { _, _ -> sec(o, null) }
            .show()
    }

    // ------------------------------------------------ isi kuyruga ver

    fun iseVer(
        f: Fragment,
        c: Cap?,
        info: JSONObject,
        o: JSONObject,
        ses: String?,
        basOverride: JSONObject? = null
    ) {
        val c2 = f.requireContext()
        val etiket = o.optString("etiket")
        val baslik0 = info.optString("baslik", "video")
        // 6.19: manifest adi ("master.txt", "index.m3u8") anlamsiz: URL'den
        // anlamli bir ad uret (dizi ise S01E05 eklenir).
        val baslik = if (baslik0.isBlank() || Ad.generikMi(baslik0))
            Ad.oner("", o.optString("url"), baslik0).ifBlank { baslik0 }
        else baslik0
        val siteAdi = c?.host ?: ""
        val hamAd = (baslik.substringBeforeLast(".").ifBlank { "video" }) +
            (if (etiket.isNotBlank()) " " + etiket else "")
        val onerilen = Tercih.dosyaAdi(hamAd, siteAdi, etiket)

        // Yinelenen kontrolu
        val eski = Depo.yinelenen(c2, o.optString("url"), onerilen)
        if (eski != null) {
            AlertDialog.Builder(c2)
                .setTitle("Bu video zaten indirilmis")
                .setMessage(
                    eski.ad + "\n\n" + Arayuz.meta(eski) +
                        "\n\nYine de indirmek istiyor musun?\n" +
                        "(Ayni filmi iki parca halinde indirmek icin " +
                        "\"Yine indir\"e bas, sonra baslangic/bitis yaz.)"
                )
                .setPositiveButton("Yine indir") { _, _ -> adSorVeBasla(f, c, info, o, ses, basOverride, onerilen, siteAdi) }
                .setNegativeButton("Vazgec", null)
                .show()
            return
        }
        adSorVeBasla(f, c, info, o, ses, basOverride, onerilen, siteAdi)
    }

    private fun adSorVeBasla(
        f: Fragment,
        c: Cap?,
        info: JSONObject,
        o: JSONObject,
        ses: String?,
        basOverride: JSONObject?,
        onerilen: String,
        siteAdi: String
    ) {
        val c2 = f.requireContext()
        val etiket = o.optString("etiket")

        val g = EditText(c2).apply {
            setText(onerilen)
            setSelectAllOnFocus(true)
            textSize = 14f
            setSingleLine()
            setTextColor(0xFFECF5EF.toInt())
            setHintTextColor(0xFF8FAC9B.toInt())
            setPadding(dp(c2, 12), dp(c2, 12), dp(c2, 12), dp(c2, 12))
            background = cam(C_CARD, 10, true)
        }

        // Kesit + altyazi secenekleri
        val govde = LinearLayout(c2).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(c2, 16), dp(c2, 8), dp(c2, 16), dp(c2, 4))
        }
        govde.addView(g)
        val satir = LinearLayout(c2).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(c2, 8), 0, 0)
        }
        val kesitBas = EditText(c2).apply {
            hint = "bas 0:00"
            textSize = 12f
            setSingleLine()
            setTextColor(0xFFECF5EF.toInt())
            setHintTextColor(0xFF8FAC9B.toInt())
            setPadding(dp(c2, 8), dp(c2, 8), dp(c2, 8), dp(c2, 8))
            background = cam(C_CARD, 10, true)
        }
        val kesitSon = EditText(c2).apply {
            hint = "son 0:00"
            textSize = 12f
            setSingleLine()
            setTextColor(0xFFECF5EF.toInt())
            setHintTextColor(0xFF8FAC9B.toInt())
            setPadding(dp(c2, 8), dp(c2, 8), dp(c2, 8), dp(c2, 8))
            background = cam(C_CARD, 10, true)
        }
        satir.addView(kesitBas, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(c2, 6) })
        satir.addView(kesitSon, LinearLayout.LayoutParams(0, -2, 1f))
        govde.addView(satir)
        govde.addView(TextView(c2).apply {
            text = "Bos birakirsan tamami iner. Ornek: bas 0:30 · son 2:15"
            textSize = 10f
            setTextColor(0xFF8FAC9B.toInt())
            setPadding(0, dp(c2, 4), 0, 0)
        })

        AlertDialog.Builder(c2)
            .setTitle("Dosya adi")
            .setView(govde)
            .setPositiveButton("Indir") { _, _ ->
                val bas = basOverride ?: JSONObject().apply {
                    c?.headers?.forEach { (k, v) -> put(k, v) }
                    if (!has("Referer") && c != null && c.sayfa.isNotBlank()) {
                        put("Referer", c.sayfa)
                    }
                }
                val basSn = saniye(kesitBas.text.toString())
                val sonSn = saniye(kesitSon.text.toString())
                // 6.21: kesit varsa adin sonuna aralik eklenir; yoksa ayni
                // filmin iki parcasi birbirinin uzerine yaziliyordu.
                var adGir = g.text.toString().ifBlank { "video" }
                if ((basSn > 0 || sonSn > 0) && !adGir.contains("[")) {
                    adGir = adGir + " [" + kisaSure(basSn) + "-" +
                        (if (sonSn > 0) kisaSure(sonSn) else "son") + "]"
                }
                val job = JSONObject().apply {
                    put(
                        "kind",
                        when (info.optString("tur")) {
                            "hls" -> "hls"
                            "dosya" -> "dosya"
                            else -> "yt"
                        }
                    )
                    put("url", o.optString("url"))
                    put("audio", ses ?: "")
                    put("headers", bas.toString())
                    put("ad", adGir)
                    put("kalite", etiket)
                    put("yukseklik", o.optInt("kalite", 0))
                    put("sure", info.optDouble("sure", 0.0))
                    put("mod", mod)
                    put("kapak", info.optString("kapak"))
                    put("site", siteAdi)
                    put("bas", basSn)
                    put("son", sonSn)
                    // Alt yazi: bu pencerede secilen dil (YouTube icin)
                    val altDil = secAltyaziDil.ifBlank { Tercih.altyaziDil }
                    put("altyazi_dil", altDil)
                    put("altyazi_oto", secAltyaziOto)
                    put("altyazi_dosya", if (Tercih.altyaziDosya || altDil.isNotBlank()) 1 else 0)
                }
                // #C: bu site icin secimi hatirla (sonraki bolum ayni gelir)
                run {
                    val hedef = siteAdi.ifBlank { Istek.site }
                    if (hedef.isNotBlank()) {
                        try {
                            Profil.kaliteKaydet(
                                hedef, mod, o.optInt("kalite", 0), etiket
                            )
                        } catch (t: Throwable) { }
                    }
                }
                val eklendi = DownloadService.ekle(c2, job)
                tost(c2, if (eklendi) "Kuyruga eklendi" else "Bu adres zaten kuyrukta")
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    // ------------------------------------------------ #A / #B / #F kuyruk

    private fun host(u: String): String = try {
        (android.net.Uri.parse(u).host ?: "").lowercase()
    } catch (t: Throwable) { "" }

    /** Tek bir isi (indirme talebi) hazirlar. Kalite site hafizasindan gelir. */
    fun otoJob(
        url: String,
        ad: String,
        site: String,
        mod: String = "",
        yuk: Int = -1,
        etiket: String = ""
    ): JSONObject {
        val s = site.ifBlank { host(url) }
        val bicim = mod.ifBlank { Tercih.bicim(url) }
        val y2 = if (yuk >= 0) yuk else Tercih.kalite(url)
        val ad2 = Tercih.dosyaAdi(ad, s, etiket)
        return JSONObject().apply {
            put("kind", "yt")
            put("url", url)
            put("audio", "")
            put("headers", JSONObject().apply {
                Profil.tamamla(this, url, "")
            }.toString())
            put("ad", ad2)
            put("kalite", etiket)
            put("yukseklik", y2)
            put("sure", 0.0)
            put("mod", bicim)
            put("kapak", "")
            put("site", s)
            put("bas", 0.0)
            put("son", 0.0)
            // yt-dlp sayfayi cozmezse sayfadaki akisi ara (dizi siteleri)
            put("sayfa_tara", 1)
            put("altyazi_dosya", if (Tercih.altyaziDosya) 1 else 0)
            put("altyazi_dil", Tercih.altyaziDil)
            put("altyazi_oto", Tercih.altyaziOto)
            // 6.20: eski cihaz (uydu alicisi/TV) uyumu
            put("uydu", if (Tercih.uyduUyum) 1 else 0)
        }
    }

    /** Basliksiz (takip / toplu) tek bir baglantiyi kuyruga atar. */
    fun otoKuyruk(c: Context, url: String, ad: String, site: String = ""): Boolean {
        return try {
            DownloadService.ekle(c.applicationContext, otoJob(url, ad, site))
        } catch (t: Throwable) { false }
    }

    /** #A: oynatma listesinin tum girdilerini ayri isler olarak kuyruga ekler. */
    fun listeKuyruk(f: Fragment, link: String, bas: JSONObject, sinir: Int = 0) {
        val c = f.requireContext()
        val app = c.applicationContext
        val pd = yukleniyor(c, "Liste aliniyor...")
        Thread {
            val r = try {
                py(app, "liste_info", link, bas.toString(),
                    app.filesDir.absolutePath, Yol.ffmpeg)
            } catch (t: Throwable) {
                JSONObject().put("hata", t.message ?: "hata")
            }
            var n = 0
            if (!r.has("hata")) {
                val ogeler = r.optJSONArray("ogeler") ?: JSONArray()
                val site = host(link)
                for (i in 0 until ogeler.length()) {
                    if (sinir > 0 && n >= sinir) break
                    val o = ogeler.optJSONObject(i) ?: continue
                    val u = o.optString("url")
                    val ad = o.optString("ad").ifBlank { "bolum " + (i + 1) }
                    if (u.isBlank()) continue
                    if (otoKuyruk(app, u, ad, site)) n++
                }
            }
            val hata = r.optString("hata")
            val adet = n
            f.activity?.runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (!f.isAdded) return@runOnUiThread
                if (hata.isNotBlank()) {
                    hataDlg(f.requireContext(), "Liste alinamadi", anlasilir(hata))
                } else {
                    tost(c, adet.toString() + " oge kuyruga eklendi")
                }
            }
        }.start()
    }

    /** #B: metindeki tum baglantilari tek tek cozup kuyruga ekler. */
    fun cokluKuyruk(f: Fragment, linkler: List<String>) {
        val c = f.requireContext()
        val app = c.applicationContext
        val dur = java.util.concurrent.atomic.AtomicBoolean(false)
        val pd = yukleniyor(c, "0/" + linkler.size + " cozuluyor...")
        try {
            pd.setButton(AlertDialog.BUTTON_NEGATIVE, "Durdur") { _, _ -> dur.set(true) }
        } catch (t: Throwable) { }
        Thread {
            var eklenen = 0
            var hatali = 0
            for ((i, ham) in linkler.withIndex()) {
                if (dur.get()) break
                f.activity?.runOnUiThread {
                    try { pd.setMessage("${i + 1}/${linkler.size} · $eklenen eklendi") }
                    catch (t: Throwable) { }
                }
                val link = Link.duzelt(ham) ?: ham
                val site = host(link)
                val r = try {
                    py(app, "ytdlp_info", link, "{}", app.filesDir.absolutePath, Yol.ffmpeg)
                } catch (t: Throwable) {
                    JSONObject().put("hata", t.message ?: "hata")
                }
                if (r.has("hata")) {
                    // yt-dlp tanimadi: sayfadaki akisi bulmayi dene
                    if (otoKuyruk(app, link, sayfaAdi(app, link), site)) eklenen++
                    else hatali++
                    continue
                }
                if (r.optBoolean("playlist")) {
                    val lr = try {
                        py(app, "liste_info", link, "{}", app.filesDir.absolutePath, Yol.ffmpeg)
                    } catch (t: Throwable) {
                        JSONObject().put("hata", t.message ?: "hata")
                    }
                    val ogeler = lr.optJSONArray("ogeler")
                    if (ogeler != null && ogeler.length() > 0) {
                        for (j in 0 until ogeler.length()) {
                            val o = ogeler.optJSONObject(j) ?: continue
                            val u = o.optString("url")
                            if (u.isBlank()) continue
                            if (otoKuyruk(app, u, o.optString("ad"), site)) eklenen++
                        }
                    } else {
                        if (otoKuyruk(app, link, r.optString("baslik"), site)) eklenen++
                        else hatali++
                    }
                } else {
                    if (otoKuyruk(app, link, r.optString("baslik"), site)) eklenen++
                    else hatali++
                }
            }
            val e2 = eklenen
            val h2 = hatali
            val d2 = dur.get()
            f.activity?.runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (!f.isAdded) return@runOnUiThread
                tost(
                    c,
                    (if (d2) "Durduruldu · " else "") + e2 + " baglanti kuyruga eklendi" +
                        (if (h2 > 0) " · " + h2 + " eklenemedi" else "")
                )
            }
        }.start()
    }

    /**
     * #3: Tek dokunusla indir — kalite penceresini atlar, sitenin son
     * kalitesini (yoksa genel varsayilani) kullanarak kuyruga ekler.
     */
    fun tekDokunusKuyruk(f: Fragment, link: String, info: JSONObject) {
        val c = f.requireContext()
        try {
            val baslik = info.optString("baslik").ifBlank {
                link.substringAfter("//").take(50)
            }
            val site = Istek.site.ifBlank { analysisHost(link) }
            val yuk = Tercih.kalite(link)
            val sec = info.optJSONArray("secenekler")
            val etiket = if (sec != null && sec.length() > 0) {
                sec.optJSONObject(0)?.optString("etiket") ?: ""
            } else ""
            val eklendi = DownloadService.ekle(
                c.applicationContext, otoJob(link, baslik, site, "", yuk, etiket))
            tost(c, if (eklendi) "Kuyruga eklendi (tek dokunus)"
            else "Bu adres zaten kuyrukta")
        } catch (t: Throwable) {
            tost(c, "Eklenemedi: " + (t.message ?: ""))
        }
    }

    private fun analysisHost(u: String): String = try {
        (android.net.Uri.parse(u).host ?: "").lowercase()
    } catch (t: Throwable) { "" }

    /** #A: analiz playlist ciktiysa "hepsi / sadece bu" sorar. */
    fun listeSor(
        f: Fragment,
        link: String,
        bas: JSONObject,
        info: JSONObject,
        ilkSec: () -> Unit
    ) {
        val c = f.requireContext()
        val adet = info.optInt("adet", 0)
        val ad = info.optString("liste_baslik").ifBlank {
            info.optString("baslik", "Liste")
        }
        AlertDialog.Builder(c)
            .setTitle("Oynatma listesi · " + adet + " oge")
            .setMessage(
                ad + "\n\nHer oge ayri bir is olarak eklenir: kendi ilerlemesi, " +
                    "iptali ve " + Tercih.kaliteMetni() + " kalitesi olur."
            )
            .setPositiveButton("Tumunu ekle (" + adet + ")") { _, _ ->
                listeKuyruk(f, link, bas)
            }
            .setNeutralButton("Ilk 10") { _, _ ->
                listeKuyruk(f, link, bas, 10)
            }
            .setNegativeButton("Sadece bu video") { _, _ -> ilkSec() }
            .show()
    }

    /** Sayfa basligini alir (yalnizca ad tahmini icin). */
    private fun sayfaAdi(c: Context, link: String): String =
        Ad.slugAd(link).ifBlank {
            link.substringAfter("//").substringAfter("/").ifBlank { "video" }
        }.take(60)

    private fun hataDlg(c: Context, bas: String, mesaj: String) {
        AlertDialog.Builder(c)
            .setTitle(bas)
            .setMessage(mesaj)
            .setNegativeButton("Kapat", null)
            .show()
    }
}
