package dev.viddown

import android.net.Uri
import java.util.concurrent.ConcurrentHashMap

data class Cap(
    val url: String,
    val headers: Map<String, String>,
    val host: String,
    val path: String
)

object Sniffer {
    private val m = ConcurrentHashMap<String, Cap>()
    private val tut = setOf(
        "referer", "origin", "user-agent", "cookie", "authorization",
        "x-requested-with", "accept", "accept-language"
    )

    fun medyaMi(url: String): Boolean {
        val u = url.lowercase()
        if (u.contains(".m3u8") || u.contains(".mpd")) return true
        return Regex("/(hls|dash|text|stream)/[^?]{1,140}\\.(txt|m3u|mpd)")
            .containsMatchIn(u)
    }

    fun add(url: String, headers: Map<String, String>) {
        if (!medyaMi(url)) return
        val u = Uri.parse(url)
        val key = u.host + "|" + u.path
        if (m[key] != null && m[key]!!.url == url) return
        m[key] = Cap(url, headers.filterKeys { it.lowercase() in tut },
            u.host ?: "?", u.path ?: "")
        if (m.size > 250) m.keys.firstOrNull()?.let { m.remove(it) }
    }

    fun list(): List<Cap> = m.values.toList()
    fun sayi(): Int = m.size
    fun clear() = m.clear()
}

class PyProgress(val f: (Double, Double, Double, Double, Int, String) -> Unit) {
    fun onProgress(pct: Double, mb: Double, total: Double,
                   hiz: Double, eta: Int, asama: String) {
        try { f(pct, mb, total, hiz, eta, asama) } catch (_: Throwable) {}
    }
}
