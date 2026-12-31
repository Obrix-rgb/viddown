package dev.viddown

/**
 * Reklam ve izleyici engelleyici.
 *
 * WebView icinde `shouldInterceptRequest` ile istek burada denetlenir;
 * engellenen adres icin bos yanit donulur. Hem reklam aglarini hem de
 * bilinen reklam yollarini (/ads/, /banner, popunder vb.) kapsar.
 */
object Engel {

    /** Tam alan adi eslesmesi (alt alan adlari dahil). */
    private val alanadlari = setOf(
        // Google / DoubleClick
        "doubleclick.net", "googleadservices.com", "googlesyndication.com",
        "google-analytics.com", "googletagmanager.com", "googletagservices.com",
        "adservice.google.com", "pagead2.googlesyndication.com",
        "partner.googleadservices.com", "2mdn.net", "admob.com",
        // Popunder / reklam aglari
        "popads.net", "popcash.net", "popmyads.com", "popunder.net",
        "adsterra.com", "exoclick.com", "exponential.com", "juicyads.com",
        "trafficjunky.com", "trafficstars.com", "propellerads.com",
        "propellerpops.com", "onclickads.net", "clickadu.com", "hilltopads.net",
        "adcash.com", "revcontent.com", "mgid.com", "zergnet.com",
        "outbrain.com", "taboola.com", "adnxs.com", "rubiconproject.com",
        "pubmatic.com", "criteo.com", "smartadserver.com", "adform.net",
        "media.net", "yieldmo.com", "teads.tv", "sharethrough.com",
        // Analitik / izleme
        "scorecardresearch.com", "quantserve.com", "hotjar.com", "mixpanel.com",
        "segment.io", "amplitude.com", "mouseflow.com", "clarity.ms",
        "facebook.net", "connect.facebook.net", "analytics.tiktok.com",
        "mc.yandex.ru", "top-fwz1.mail.ru", "statcounter.com",
        // Turkiye'de sik gorulen
        "adservetx.media.net", "ads.tremorhub.com", "vidverto.io",
        "tsyndicate.com", "adpushup.com", "adcolony.com", "unityads.unity3d.com",
        "applovin.com", "vungle.com", "ironsrc.com", "chartboost.com"
    )

    /** Yol icinde gecen reklam kalibi (alan adi guvenilir olsa bile). */
    private val yollar = listOf(
        "/ads/", "/ad/", "/adv/", "/advert", "/adserver", "/adframe",
        "/banner", "/popunder", "/popup", "/prebid", "/gpt.js",
        "/adsense", "/pagead/", "/adunit", "/ad_slot", "/adslot",
        "/sponsor", "/promoted", "/tracking/", "/pixel?", "/beacon?"
    )

    /** Asla engellenmemesi gerekenler (medya + sayfa + guvenlik dogrulamalari). */
    private val izinli = listOf(
        ".m3u8", ".mpd", ".mp4", ".webm", ".m4s", ".ts", ".vtt", ".srt",
        ".key", ".aac", ".m4a", ".mp3",
        // 6.33: Cloudflare / Turnstile / reCAPTCHA gibi guvenlik dogrulamalari.
        // Bunlar engellenirse "dogrulama basarili" ekraninda donar.
        "challenges.cloudflare.com", "challenge-platform", "cdn-cgi/challenge",
        "turnstile", "recaptcha", "captcha", "hcaptcha"
    )

    @Volatile var acik: Boolean = true

    // ---------------- uzaktan guncellenebilen ek liste ----------------

    /** Depodaki filtre.json (varsa) buradan okunur. */
    @Volatile private var ekAlan: Set<String> = emptySet()
    @Volatile private var ekYol: Set<String> = emptySet()
    @Volatile var surum: String = "yerlesik"
    @Volatile var guncelleme: Long = 0L

    const val FILTRE_URL =
        "https://raw.githubusercontent.com/Obrix-rgb/viddown/main/filtre.json"

    /** Uygulama acilisinda cihazdaki filtre dosyasini yukler. */
    fun yukle(c: android.content.Context) {
        try {
            val f = java.io.File(c.filesDir, "filtre.json")
            if (!f.isFile) return
            uygula(org.json.JSONObject(f.readText()))
            guncelleme = f.lastModified()
        } catch (t: Throwable) { }
    }

    private fun uygula(o: org.json.JSONObject) {
        val a = HashSet<String>()
        val y = HashSet<String>()
        val aa = o.optJSONArray("alanadlari")
        if (aa != null) {
            for (i in 0 until aa.length()) {
                val s = aa.optString(i).trim().lowercase()
                if (s.isNotBlank()) a.add(s)
            }
        }
        val yy = o.optJSONArray("yollar")
        if (yy != null) {
            for (i in 0 until yy.length()) {
                val s = yy.optString(i).trim().lowercase()
                if (s.isNotBlank()) y.add(s)
            }
        }
        ekAlan = a
        ekYol = y
        val s = o.optString("surum")
        if (s.isNotBlank()) surum = s
        guncelleme = System.currentTimeMillis()
    }

    /** filter.json'u indirir, dogrular ve cihaza yazar. */
    fun guncelle(
        c: android.content.Context,
        adres: String = FILTRE_URL
    ): org.json.JSONObject {
        var kapat: java.net.HttpURLConnection? = null
        try {
            val b = (java.net.URL(adres).openConnection()
                as java.net.HttpURLConnection).apply {
                connectTimeout = 15000
                readTimeout = 20000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "viddown/" + BuildConfig.VERSION_NAME)
                setRequestProperty("Accept", "application/json")
            }
            kapat = b
            val kod = b.responseCode
            if (kod !in 200..299) {
                return org.json.JSONObject().put("hata", "HTTP " + kod)
            }
            val metin = b.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            val o = org.json.JSONObject(metin)
            uygula(o)
            java.io.File(c.filesDir, "filtre.json").writeText(metin)
            return org.json.JSONObject()
                .put("surum", surum)
                .put("alan", ekAlan.size)
                .put("yol", ekYol.size)
        } catch (t: Throwable) {
            return org.json.JSONObject().put(
                "hata", (t.message ?: t.javaClass.simpleName).take(200)
            )
        } finally {
            try { kapat?.disconnect() } catch (t: Throwable) { }
        }
    }

    /** Ek liste kac kayit iceriyor? */
    fun ekSayi(): Int = ekAlan.size + ekYol.size

    private val adet = java.util.concurrent.atomic.AtomicInteger(0)

    fun sayi(): Int = adet.get()

    fun sifirla() { adet.set(0) }

    /** Engellenmeli mi? */
    fun engelleMi(url: String): Boolean {
        if (!acik) return false
        val u = url.lowercase()
        if (u.startsWith("data:") || u.startsWith("blob:")) return false
        // medya varliklarina asla dokunma
        if (izinli.any { u.contains(it) }) return false

        val host = try {
            android.net.Uri.parse(url).host?.lowercase() ?: return false
        } catch (t: Throwable) {
            return false
        }

        var engel = false
        for (d in alanadlari) {
            if (host == d || host.endsWith("." + d)) { engel = true; break }
        }
        if (!engel) {
            for (d in ekAlan) {
                if (host == d || host.endsWith("." + d)) { engel = true; break }
            }
        }
        if (!engel) {
            val yol = u.substringAfter(host, "")
            for (y in yollar) {
                if (yol.contains(y)) { engel = true; break }
            }
            if (!engel) {
                for (y in ekYol) {
                    if (yol.contains(y)) { engel = true; break }
                }
            }
        }
        if (engel) adet.incrementAndGet()
        return engel
    }

    /** Bos govde: istek sessizce iptal edilir. */
    fun bosYanit(): android.webkit.WebResourceResponse =
        android.webkit.WebResourceResponse(
            "text/plain", "utf-8",
            java.io.ByteArrayInputStream(ByteArray(0))
        )
}
