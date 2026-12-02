package dev.viddown

import android.net.Uri
import java.util.concurrent.ConcurrentHashMap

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

object Sniffer {
    private val m = ConcurrentHashMap<String, Cap>()
    private val tut = setOf(
        "referer", "origin", "user-agent", "cookie",
        "authorization", "x-requested-with", "accept", "accept-language"
    )

    fun medyaMi(url: String): Boolean {
        val u = url.lowercase()
        if (u.startsWith("data:") || u.startsWith("blob:")) return false
        if (u.contains(".m3u8") || u.contains(".mpd")) return true
        if (u.contains("chunklist") || u.contains("manifest")) return true
        // dogrudan mp4/webm dosyalari (progressive)
        if (Regex("\\.(mp4|webm|mkv|mov)(\\?|$)").containsMatchIn(u)) return true
        return Regex("/(hls|dash|text|stream|vod)/[^?]{1,160}\\.(txt|m3u|mpd|json)")
            .containsMatchIn(u)
    }

    /** Yakalanan adres tek bir segment mi (manifest degil)? */
    fun segmentMi(url: String): Boolean {
        val u = url.lowercase().substringBefore("?")
        return Regex("\\.(ts|m4s|mp4|aac|m4a|vtt|key)$").containsMatchIn(u) &&
            !u.contains("m3u8")
    }

    /** Segment adresinden ust dizindeki manifest adaylarini uretir. */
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
                "manifest.mpd", "index.mpd"
            ).forEach { adaylar.add("$taban/$it") }
        } catch (t: Throwable) { }
        return adaylar.toList()
    }

    fun add(url: String, headers: Map<String, String>, sayfa: String = "") {
        if (!medyaMi(url)) return
        val u = Uri.parse(url)
        val anahtar = (u.host ?: "?") + "|" + (u.path ?: "")
        val yeni = Cap(
            url,
            headers.filterKeys { it.lowercase() in tut },
            u.host ?: "?",
            u.path ?: "",
            sayfa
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
        if (m.size > 300) m.keys.firstOrNull()?.let { m.remove(it) }
    }

    fun list(): List<Cap> = m.values.toList()
    fun sayi(): Int = m.size
    fun sil(anahtar: String) { m.remove(anahtar) }
    fun clear() = m.clear()
}
