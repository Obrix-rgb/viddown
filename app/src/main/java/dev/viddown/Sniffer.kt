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
    val sesMi: Boolean get() =
        Regex("(aud|ses|audio|_a\\.|ac3|dub)", RegexOption.IGNORE_CASE)
            .containsMatchIn(url)
    val masterMi: Boolean
        get() = Regex("(master|manifest|index|playlist)", RegexOption.IGNORE_CASE)
            .containsMatchIn(url) && !sesMi
    val ad: String get() {
        val s = path.substringAfterLast("/").substringBefore("?")
        return if (s.isBlank()) host else s
    }
}

object Sniffer {
    private val m = ConcurrentHashMap<String, Cap>()
    private val tut = setOf(
        "referer", "origin", "user-agent", "cookie", "authorization",
        "x-requested-with", "accept", "accept-language"
    )

    fun medyaMi(url: String): Boolean {
        val u = url.lowercase()
        if (u.startsWith("data:") || u.startsWith("blob:")) return false
        if (u.contains(".m3u8") || u.contains(".mpd")) return true
        return Regex("/(hls|dash|text|stream|vod)/[^?]{1,160}\\.(txt|m3u|mpd|json)")
            .containsMatchIn(u)
    }

    fun add(url: String, headers: Map<String, String>, sayfa: String = "") {
        if (!medyaMi(url)) return
        val u = Uri.parse(url)
        val anahtar = (u.host ?: "?") + "|" + (u.path ?: "")
        val yeni = Cap(
            url,
            headers.filterKeys { it.lowercase() in tut },
            u.host ?: "?", u.path ?: "", sayfa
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
    fun clear() = m.clear()
}

class PyProgress(
    val f: (Double, Double, Double, Double, Int, String) -> Unit
) {
    fun onProgress(
        pct: Double, mb: Double, total: Double,
        hiz: Double, eta: Int, asama: String
    ) {
        try {
            f(pct, mb, total, hiz, eta, asama)
        } catch (_: Throwable) {
        }
    }
}
