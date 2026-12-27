package dev.viddown

import android.content.Context
import android.webkit.CookieManager
import java.io.File

/**
 * #3: Tarayici cerezlerini cookies.txt'e aktarma.
 *
 * WebView oturumunda biriken cerezler (Profil'in ogrendigi siteler) Netscape
 * formatina cevrilip `cookies.txt` dosyasina eklenir. Boylece YouTube gibi
 * "bot kontrolu" yapan sitelerde elle cerez yapistirmak gerekmez.
 */
object Cerez {

    private const val BASLIK = "# Netscape HTTP Cookie File"
    private const val BITIS = "1893456000"      // 2030: oturum cerezi yerine

    /**
     * 6.25: Sosyal bolumunde giris yapilan siteler. Profil bu alan adlarini
     * ogrenmis olmayabilir (giris istekleri medya istegi degil), o yuzden
     * her zaman listeye eklenir. Boylece yt-dlp hesaba girilmis oturumla
     * calisir (gizli/uyeleri ozel videolar gorunur).
     */
    private val SOSYAL = listOf(
        "instagram.com", "www.instagram.com", "i.instagram.com",
        "tiktok.com", "www.tiktok.com", "vm.tiktok.com", "vt.tiktok.com",
        "facebook.com", "www.facebook.com", "m.facebook.com", "web.facebook.com",
        "youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be",
        "x.com", "twitter.com", "www.tiktokv.com"
    )

    /** Profildeki + sosyal sitelerin cerezlerini Netscape satirlarina cevirir. */
    fun satirlar(): List<String> {
        val cm = try { CookieManager.getInstance() } catch (t: Throwable) { null } ?: return emptyList()
        val cikti = LinkedHashSet<String>()
        val hostlar = LinkedHashSet<String>()
        Profil.liste().take(80).forEach { k -> if (k.host.isNotBlank()) hostlar.add(k.host) }
        hostlar.addAll(SOSYAL)
        hostlar.forEach { host ->
            if (host.isBlank()) return@forEach
            val ham = try { cm.getCookie("https://" + host + "/") } catch (t: Throwable) { null }
            if (ham.isNullOrBlank()) return@forEach
            val d = "." + host.removePrefix("www.")
            ham.split(";").forEach { p ->
                val i = p.indexOf('=')
                if (i > 0) {
                    val ad = p.substring(0, i).trim()
                    val deger = p.substring(i + 1).trim()
                    if (ad.isNotBlank() && ad.length < 120) {
                        cikti.add(
                            listOf(d, "TRUE", "/", "FALSE", BITIS, ad, deger)
                                .joinToString("\t")
                        )
                    }
                }
            }
        }
        return cikti.toList()
    }

    /**
     * cookies.txt'e ekler; var olan satirlar korunur.
     * @return eklenen cerez sayisi
     */
    fun kaydet(c: Context): Int {
        val yeni = satirlar()
        if (yeni.isEmpty()) return 0
        val f = File(c.filesDir, "cookies.txt")
        val eski = try { if (f.isFile) f.readText() else "" } catch (t: Throwable) { "" }

        val anahtar = HashSet<String>()
        eski.lineSequence().forEach { s ->
            if (s.isNotBlank() && !s.startsWith("#")) {
                val p = s.split("\t")
                if (p.size >= 7) anahtar.add(p[0] + "|" + p[5])
            }
        }
        val eklenecek = yeni.filter {
            val p = it.split("\t")
            val k = if (p.size >= 7) p[0] + "|" + p[5] else it
            !anahtar.contains(k)
        }
        if (eklenecek.isEmpty()) return 0

        val govde = buildString {
            if (!eski.contains("Netscape HTTP Cookie File")) appendLine(BASLIK)
            if (eski.isNotBlank()) appendLine(eski.trimEnd())
            eklenecek.forEach { appendLine(it) }
        }
        return try {
            f.writeText(govde)
            try {
                f.setReadable(false, false)
                f.setReadable(true, true)
            } catch (t: Throwable) { }
            eklenecek.size
        } catch (t: Throwable) { 0 }
    }
}
