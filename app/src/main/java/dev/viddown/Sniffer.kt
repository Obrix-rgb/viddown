package dev.viddown

import android.net.Uri
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

data class Cap(
    val url: String,
    val headers: Map<String, String>,
    val host: String,
    val path: String,
    val sayfa: String = ""
) {
    val anahtar: String get() = host + "|" + path

    val sesMi: Boolean
        get() = Regex("(aud|ses|audio|_a\\.|ac3|dub)", RegexOption.IGNORE_CASE).containsMatchIn(url)

    val masterMi: Boolean
        get() = Regex("(master|manifest|index|playlist)", RegexOption.IGNORE_CASE).containsMatchIn(url) && !sesMi

    val ad: String
        get() {
            val s = path.substringAfterLast("/").substringBefore("?")
            return if (s.isBlank()) host else s
        }
}

/** Yakalanan ham istek (teshis icin). */
data class Ham(
    val url: String,
    val host: String,
    val yol: String,
    val tip: String
)

object Sniffer {
    /** Manifest/akis adayi gorulen uzantilar. */
    private val ADAY_UZANTI = Regex(
        "\\.(m3u8|mpd|m4s|ts|mp4|webm|mkv|mov|m4a|mp3|aac|vtt|key)(\\?|#|$)",
        RegexOption.IGNORE_CASE
    )

    /** Adresin icinde gecen anahtar kelimeler. */
    private val ANAHTAR = Regex(
        "(m3u8|mpd|manifest|playlist|chunklist|master|\\.hls|\\.dash|stream|" +
            "seg-|segment|/hls/|/dash/|/vod/|videoplayback|googlevideo|" +
            "index-v1|filelist)",
        RegexOption.IGNORE_CASE
    )

    /** Gurultu: resim, font, stil, reklam. */
    private val GURULTU = Regex(
        "\\.(png|jpg|jpeg|gif|webp|svg|ico|css|woff2?|ttf|eot)(\\?|#|$)",
        RegexOption.IGNORE_CASE
    )
    private val GURULTU_HOST = setOf(
        "fonts.googleapis.com", "fonts.gstatic.com", "www.googletagmanager.com",
        "www.google-analytics.com", "connect.facebook.net", "cdn.jsdelivr.net"
    )

    private val m = ConcurrentHashMap<String, Cap>()
    private val ham = CopyOnWriteArrayList<Ham>()
    private val tut = setOf(
        "referer", "origin", "user-agent", "cookie",
        "authorization", "x-requested-with", "accept", "accept-language"
    )

    /** Manifest mi? (indirilebilir) */
    fun medyaMi(url: String): Boolean {
        val u = url.lowercase()
        if (u.startsWith("data:") || u.startsWith("blob:")) return false
        if (GURULTU.containsMatchIn(u)) return false
        if (u.contains(".m3u8") || u.contains(".mpd")) return true
        if (u.contains("chunklist") || u.contains("manifest.mpd")) return true
        if (Regex("\\.(mp4|webm|mkv|mov)(\\?|$)").containsMatchIn(u)) return true
        return ADAY_UZANTI.containsMatchIn(u) && ANAHTAR.containsMatchIn(u)
    }

    /** Segment mi? (manifest degil) */
    fun segmentMi(url: String): Boolean {
        val u = url.lowercase().substringBefore("?").substringBefore("#")
        return Regex("\\.(ts|m4s|mp4|aac|m4a|vtt|key)$").containsMatchIn(u) &&
            !u.contains("m3u8")
    }

    /** Adres ilgi cekici mi? (teshis listesi icin) */
    fun ilgiliMi(url: String): Boolean {
        val u = url.lowercase()
        if (u.startsWith("data:") || u.startsWith("blob:")) return false
        if (u.startsWith("chrome-error")) return false
        if (GURULTU.containsMatchIn(u)) return false
        if (u.substringBefore("?") == "" ) return false
        return ADAY_UZANTI.containsMatchIn(u) || ANAHTAR.containsMatchIn(u)
    }

    /** Segment'ten ust dizindeki manifest adaylarini uretir. */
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
            // bir ust dizin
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

    fun add(url: String, headers: Map<String, String>, sayfa: String = "") {
        try {
            val u = Uri.parse(url)
            val host = u.host ?: return
            val yol = u.path ?: ""
            val tip = if (medyaMi(url)) "aday" else if (ilgiliMi(url)) "ilgili" else ""
            if (tip.isNotEmpty() && host !in GURULTU_HOST) {
                if (ham.size > 800) ham.removeAt(0)
                ham.add(Ham(url, host, yol, tip))
            }
            if (tip != "aday") return

            val anahtar = host + "|" + yol
            val yeni = Cap(
                url,
                headers.filterKeys { it.lowercase() in tut },
                host, yol, sayfa
            )
            val eski = m[anahtar]
            if (eski == null) {
                m[anahtar] = yeni
            } else {
                val b = LinkedHashMap<String, String>()
                b.putAll(eski.headers)
                b.putAll(yeni.headers)
                m[anahtar] = yeni.copy(
                    headers = b,
                    sayfa = if (sayfa.isBlank()) eski.sayfa else sayfa
                )
            }
            if (m.size > 400) m.keys.firstOrNull()?.let { m.remove(it) }
        } catch (t: Throwable) { }
    }

    fun list(): List<Cap> = m.values.toList()
    fun sayi(): Int = m.size

    /** Teshis: yakalanan tum ilgili istekler, tekrarsiz, son 200. */
    fun hamListe(): List<Ham> {
        val gorulen = HashSet<String>()
        val sonuc = ArrayList<Ham>()
        for (h in ham.asReversed()) {
            val k = h.host + h.yol
            if (gorulen.add(k)) sonuc.add(h)
            if (sonuc.size >= 200) break
        }
        return sonuc
    }

    fun hamSayi(): Int = hamListe().size

    fun sil(anahtar: String) { m.remove(anahtar) }
    fun clear() { m.clear(); ham.clear() }
}
