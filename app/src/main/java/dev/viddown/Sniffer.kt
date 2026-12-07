package dev.viddown

import android.net.Uri
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

data class Cap(
    val url: String,
    val headers: Map<String, String>,
    val host: String,
    val path: String,
    val sayfa: String = "",
    val kaynak: String = ""     // "ag" | "govde:..." | "js" | "elle"
) {
    val anahtar: String get() = host + "|" + path

    val sesMi: Boolean
        get() = Regex("(aud|ses|audio|_a\\.|ac3|dub)", RegexOption.IGNORE_CASE).containsMatchIn(url)

    val masterMi: Boolean
        get() = Regex("(master|manifest|index|playlist)", RegexOption.IGNORE_CASE)
            .containsMatchIn(url) && !sesMi

    val ad: String
        get() {
            val s = path.substringAfterLast("/").substringBefore("?")
            return if (s.isBlank()) host else s
        }
}

/** Yakalanan ham istek. */
data class Ham(
    val url: String,
    val host: String,
    val yol: String,
    val tip: String,
    val boyut: Int = 0
) {
    val ozet: String
        get() {
            val b = if (boyut > 0) " · " + (boyut / 1024) + " KB" else ""
            return host + "  ·  " + yol.takeLast(42) + b
        }
}

object Sniffer {
    private val ADAY_UZANTI = Regex(
        "\\.(m3u8|mpd|m4s|ts|mp4|webm|mkv|mov|m4a|mp3|aac|vtt|key)(\\?|#|$)",
        RegexOption.IGNORE_CASE
    )
    private val ANAHTAR = Regex(
        "(m3u8|mpd|manifest|playlist|chunklist|master|\\.hls|\\.dash|stream|" +
            "seg-|segment|/hls/|/dash/|/vod/|videoplayback|googlevideo|" +
            "index-v1|filelist|quality|kalite|source|sources|embed|player)",
        RegexOption.IGNORE_CASE
    )
    private val GURULTU = Regex(
        "\\.(png|jpg|jpeg|gif|webp|svg|ico|css|woff2?|ttf|eot)(\\?|#|$)",
        RegexOption.IGNORE_CASE
    )
    private val GURULTU_HOST = setOf(
        "fonts.googleapis.com", "fonts.gstatic.com", "www.googletagmanager.com",
        "www.google-analytics.com", "connect.facebook.net"
    )

    /** Manifesti gövde içinde arayan kalıp. */
    private val GOVDE_M3U8 = Regex(
        "(?:https?:)?(?:\\\\?/){2}[^\\s\"'<>\\\\,;]{4,240}?" +
            "\\.(?:m3u8|mpd)(?:\\?[^\\s\"'<>\\\\,;]{0,180})?",
        RegexOption.IGNORE_CASE
    )
    /** Kaçışlı (\\/ ile) JSON içindeki adresler. */
    private val GOVDE_MP4 = Regex(
        "(?:https?:)?(?:\\\\?/){2}[^\\s\"'<>\\\\,;]{4,240}?" +
            "\\.(?:mp4)(?:\\?[^\\s\"'<>\\\\,;]{0,180})?",
        RegexOption.IGNORE_CASE
    )

    private val m = ConcurrentHashMap<String, Cap>()
    private val ham = CopyOnWriteArrayList<Ham>()
    /** Yakalanan altyazi adresleri (VTT / sublist) — .srt'ye cevirmek icin. */
    private val altyazilar = CopyOnWriteArrayList<String>()
    private val alinan = HashSet<String>()      // yanıtı işlenmiş URL'ler
    /** Indirmeye tasinmamasi gereken basliklar. Digerleri AYNEN korunur. */
    private val at = setOf(
        "host", "content-length", "accept-encoding", "connection",
        "transfer-encoding", "content-type"
    )

    /** Yakalanan yanit govdelerinin ilk parcasi (teshis icin). */
    private val govdeler = ConcurrentHashMap<String, String>()

    fun govde(url: String): String? = govdeler[url]

    fun govdeSakla(url: String, metin: String) {
        if (govdeler.size > 120) govdeler.clear()
        govdeler[url] = metin.take(6000)
    }

    // ------------------------------------------------ sınıflandırma

    fun medyaMi(url: String): Boolean {
        val u = url.lowercase()
        if (u.startsWith("data:") || u.startsWith("blob:")) return false
        if (GURULTU.containsMatchIn(u)) return false
        if (u.contains(".m3u8") || u.contains(".mpd")) return true
        if (u.contains("chunklist")) return true
        // .txt manifestleri: master.txt / sublist_2.txt / index.txt (playmix vb.)
        val yol = u.substringBefore("?").substringAfterLast("/")
        if (yol.endsWith(".txt") && (yol.contains("master") || yol.contains("sublist") ||
                yol.contains("playlist") || yol.contains("index") || yol.contains("chunklist"))
        ) return true
        if (Regex("\\.(mp4|webm|mkv|mov)(\\?|$)").containsMatchIn(u)) return true
        return ADAY_UZANTI.containsMatchIn(u) && ANAHTAR.containsMatchIn(u)
    }

    /** Altyazi (VTT / sublist) adresi mi? */
    fun altyaziMi(url: String): Boolean {
        val u = url.lowercase().substringBefore("?")
        if (u.endsWith(".vtt") || u.endsWith(".webvtt") || u.endsWith(".srt")) return true
        val yol = u.substringAfterLast("/")
        return yol.startsWith("sublist") && yol.endsWith(".txt")
    }

    fun segmentMi(url: String): Boolean {
        val u = url.lowercase().substringBefore("?").substringBefore("#")
        return Regex("\\.(ts|m4s|mp4|aac|m4a|vtt|key)$").containsMatchIn(u) &&
            !u.contains("m3u8")
    }

    fun ilgiliMi(url: String): Boolean {
        val u = url.lowercase()
        if (u.startsWith("data:") || u.startsWith("blob:")) return false
        if (u.startsWith("chrome-error") || u.startsWith("about:")) return false
        if (GURULTU.containsMatchIn(u)) return false
        return ADAY_UZANTI.containsMatchIn(u) || ANAHTAR.containsMatchIn(u)
    }

    /**
     * Gövdesi okunmaya değer mi? Uzantısız / json görünümlü istekler.
     * (Türk dizi siteleri manifesti JSON içinde saklıyor.)
     */
    fun inceleMi(url: String, tip: String?): Boolean {
        val u = url.lowercase()
        if (u.startsWith("data:") || u.startsWith("blob:")) return false
        if (u.startsWith("chrome-error") || u.startsWith("about:")) return false
        if (GURULTU.containsMatchIn(u)) return false
        val t = (tip ?: "").lowercase()
        if (t.startsWith("video/") || t.startsWith("audio/") || t.startsWith("image/")) return false
        if (t.contains("font") || t.contains("css")) return false
        if (u.endsWith(".js") || u.endsWith(".jsx")) return false
        // json / metin / uzantısız
        if (t.contains("json") || t.startsWith("text/") || t.contains("plain")) return true
        if (u.contains("sublist") || u.contains("master") || u.contains("chunklist")) return true
        val yol = u.substringBefore("?").substringAfterLast("/")
        if (yol.endsWith(".m3u8") || yol.endsWith(".mpd")) return true
        if (!yol.contains(".") && !t.startsWith("image")) return true
        return ANAHTAR.containsMatchIn(u)
    }

    fun manifestAdaylari(url: String): List<String> {
        val adaylar = LinkedHashSet<String>()
        try {
            val u = Uri.parse(url)
            val parcalar = (u.path ?: "").trimEnd('/').split("/").toMutableList()
            if (parcalar.size < 2) return emptyList()
            parcalar.removeAt(parcalar.size - 1)
            val taban = "${u.scheme}://${u.authority}" + parcalar.joinToString("/", "/")
            listOf(
                "master.m3u8", "index.m3u8", "playlist.m3u8", "main.m3u8",
                "master.txt", "index.txt", "manifest.mpd", "index.mpd"
            ).forEach { adaylar.add("$taban/$it") }
            if (parcalar.size > 1) {
                val p2 = parcalar.toMutableList()
                p2.removeAt(p2.size - 1)
                val t2 = "${u.scheme}://${u.authority}" + p2.joinToString("/", "/")
                listOf("master.m3u8", "index.m3u8", "manifest.mpd")
                    .forEach { adaylar.add("$t2/$it") }
            }
        } catch (t: Throwable) { }
        return adaylar.toList()
    }

    // ------------------------------------------------ kayıt

    private fun ekleCap(url: String, headers: Map<String, String>, sayfa: String, kaynak: String) {
        val u = Uri.parse(url)
        val host = u.host ?: return
        val yol = u.path ?: ""
        val anahtar = host + "|" + yol
        val yeni = Cap(
            url,
            headers.filterKeys { it.lowercase() !in at },
            host, yol, sayfa, kaynak
        )
        val eski = m[anahtar]
        if (eski == null) {
            m[anahtar] = yeni
        } else {
            val b = LinkedHashMap<String, String>()
            b.putAll(eski.headers)
            b.putAll(yeni.headers)
            // kaynak etiketi daha değerliyse koru
            val k = if (eski.kaynak.startsWith("govde")) eski.kaynak else kaynak
            m[anahtar] = yeni.copy(
                headers = b,
                sayfa = if (sayfa.isBlank()) eski.sayfa else sayfa,
                kaynak = k
            )
        }
        if (m.size > 400) m.keys.firstOrNull()?.let { m.remove(it) }
    }

    fun altyaziListe(): List<String> = altyazilar.toList()

    fun altyaziEkle(url: String) {
        try {
            if (!altyaziMi(url)) return
            if (altyazilar.size < 40 && !altyazilar.contains(url)) altyazilar.add(url)
        } catch (t: Throwable) { }
    }

    fun add(url: String, headers: Map<String, String>, sayfa: String = "") {
        try {
            val u = Uri.parse(url)
            val host = u.host ?: return
            val yol = u.path ?: ""
            if (host in GURULTU_HOST) return
            altyaziEkle(url)
            val aday = medyaMi(url)
            val ilgili = aday || ilgiliMi(url)
            if (ilgili) {
                if (ham.size > 900) ham.removeAt(0)
                val ozetAnahtar = host + yol
                if (ham.none { it.host + it.yol == ozetAnahtar }) {
                    ham.add(Ham(url, host, yol, if (aday) "aday" else "ilgili"))
                }
            }
            if (!aday) return
            ekleCap(url, headers, sayfa, "ag")
        } catch (t: Throwable) { }
    }

    /** JS köprüsünden gelen adres. */
    fun js(url: String, sayfa: String) {
        try {
            altyaziEkle(url)
            if (!medyaMi(url)) return
            ekleCap(url, emptyMap(), sayfa, "js")
        } catch (t: Throwable) { }
    }

    /** Elle girilen adres. */
    fun elle(url: String, sayfa: String) {
        try { ekleCap(url, emptyMap(), sayfa, "elle") } catch (t: Throwable) { }
    }

    /**
     * Yanıt gövdesini tarar; m3u8/mpd/mp4 adreslerini çıkarır.
     * @return bulunan adres sayısı
     */
    fun govdeTara(
        url: String,
        govde: String,
        sayfa: String,
        basliklar: Map<String, String> = emptyMap()
    ): Int {
        if (govde.isEmpty()) return 0
        val anahtar = url + "#" + govde.length
        if (!alinan.add(anahtar)) return 0
        if (alinan.size > 600) alinan.clear()

        val metin = govde.replace("\\/", "/").replace("\\u0026", "&")
        var sayi = 0
        val bulunan = LinkedHashSet<String>()

        for (m3 in GOVDE_M3U8.findAll(metin)) {
            var a = m3.value
            if (a.startsWith("//")) a = "https:" + a
            else if (a.startsWith("/")) a = temel(url, a)
            if (a.startsWith("http")) bulunan.add(a)
        }
        if (bulunan.isEmpty()) {
            for (m4 in GOVDE_MP4.findAll(metin)) {
                var a = m4.value
                if (a.startsWith("//")) a = "https:" + a
                else if (a.startsWith("/")) a = temel(url, a)
                if (a.startsWith("http")) bulunan.add(a)
            }
        }
        // doğrudan #EXTM3U içeren gövde
        if (metin.contains("#EXTM3U", true)) bulunan.add(url)

        for (a in bulunan.take(12)) {
            ekleCap(a, basliklar, sayfa, "govde:" + Uri.parse(url).host)
            sayi++
        }
        return sayi
    }

    private fun temel(taban: String, yol: String): String {
        return try {
            val u = Uri.parse(taban)
            "${u.scheme}://${u.authority}$yol"
        } catch (t: Throwable) { yol }
    }

    /** Belirli host icin manifest olma ihtimali en yuksek adaylar. */
    fun masterBul(host: String): List<Cap> =
        m.values.filter { it.host == host && it.masterMi }

    /** Altyazi/segment listesi gibi video olmayan girdiler. */
    fun altyaziMi(url: String): Boolean {
        val u = url.lowercase()
        return u.contains("sublist") || u.contains("subtitle") ||
            Regex("(^|[/._-])sub([._-]|s?[0-9])").containsMatchIn(u) ||
            u.endsWith(".vtt") || u.endsWith(".srt")
    }

    fun list(): List<Cap> = m.values.sortedByDescending { it.kaynak.startsWith("govde") }
    fun sayi(): Int = m.size

    fun hamListe(): List<Ham> = ham.asReversed().toList()
    fun hamSayi(): Int = ham.size

    fun sil(anahtar: String) { m.remove(anahtar) }
    fun clear() { m.clear(); ham.clear(); alinan.clear() }
}
