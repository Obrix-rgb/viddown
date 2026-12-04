package dev.viddown

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Tarayici gezinme gecmisi.
 *
 * WebView'in kendi geri/ileri gecmisi yalnizca bellekte ve o sekme kapandiginda
 * kayboluyordu. Burada ziyaret edilen SAYFALAR diske yazilir:
 *  - Geçmiş sekmesinde "Tarayici" bolumunde listelenir
 *  - Adres cubuguna uzun basinca son sayfalar cikar
 *
 * Gizli moddaysa hicbir sey kaydedilmez. Medya adresleri (m3u8/mp4/ts) ve
 * about:/data:/blob: gibi adresler atlanir; boylece gecmis sismez.
 */
object TarayiciGecmisi {

    class Kayit(
        var url: String = "",
        var baslik: String = "",
        var zaman: Long = 0L,
        var sayi: Int = 1
    ) {
        val host: String
            get() = try {
                (android.net.Uri.parse(url).host ?: "").removePrefix("www.")
            } catch (t: Throwable) { "" }

        val gorunen: String
            get() = baslik.ifBlank { url.removePrefix("https://").removePrefix("http://") }
    }

    private const val DOSYA = "tarayici-gecmis.json"
    private const val AZAMI = 1500
    private const val AYNI_MS = 25_000L      // ayni adres bu sure icinde tekrar gelirse yazma

    private val liste = CopyOnWriteArrayList<Kayit>()
    private val havuz = Executors.newSingleThreadExecutor { r ->
        Thread(r, "vd-gecmis").apply { isDaemon = true }
    }

    @Volatile private var hazir = false
    @Volatile private var ctx: Context? = null
    @Volatile private var sonYaz = 0L

    fun yukle(c: Context) {
        ctx = c.applicationContext
        if (hazir) return
        hazir = true
        try {
            val f = File(c.filesDir, DOSYA)
            if (!f.isFile) return
            val a = JSONArray(f.readText())
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val u = o.optString("url")
                if (!u.startsWith("http")) continue
                liste.add(
                    Kayit(
                        u,
                        o.optString("baslik"),
                        o.optLong("zaman"),
                        o.optInt("sayi", 1)
                    )
                )
            }
        } catch (t: Throwable) { }
    }

    private val ana = android.os.Handler(android.os.Looper.getMainLooper())
    @Volatile private var bekliyor = false

    private fun yaz(hemen: Boolean = false) {
        val c = ctx ?: return
        val t = System.currentTimeMillis()
        if (!hemen && t - sonYaz < 3000) {
            // Son degisiklik kaybolmasin: 3 sn sonra bir kez daha yaz.
            if (!bekliyor) {
                bekliyor = true
                ana.postDelayed({
                    bekliyor = false
                    yazSimdi(c)
                }, 3200)
            }
            return
        }
        sonYaz = t
        yazSimdi(c)
    }

    private fun yazSimdi(c: Context) {
        val kopya = liste.toList()
        try {
            havuz.execute {
                try {
                    val a = JSONArray()
                    kopya.forEach { k ->
                        a.put(JSONObject().apply {
                            put("url", k.url)
                            put("baslik", k.baslik.take(200))
                            put("zaman", k.zaman)
                            put("sayi", k.sayi)
                        })
                    }
                    File(c.filesDir, DOSYA).writeText(a.toString())
                } catch (t: Throwable) { }
            }
        } catch (t: Throwable) { }
    }

    /** Bir sayfa ziyaretini kaydeder. Gizli modda ve medya adreslerinde sessizce doner. */
    fun ekle(url: String, baslik: String = "") {
        try {
            if (Tercih.gizliMod) return
            val u = url.trim()
            if (!u.startsWith("http")) return
            val k = u.lowercase()
            if (k.startsWith("chrome-error") || k.startsWith("about:")) return
            if (k.contains(".m3u8") || k.contains(".mpd") || k.contains(".m4s") ||
                k.contains(".ts?") || k.endsWith(".ts") || k.contains(".mp4?") ||
                k.endsWith(".mp4") || k.contains(".webm") || k.contains(".mkv")
            ) return
            if (Sniffer.medyaMi(u)) return

            val var0 = liste.firstOrNull()
            if (var0 != null && var0.url == u &&
                System.currentTimeMillis() - var0.zaman < AYNI_MS
            ) {
                if (baslik.isNotBlank() && var0.baslik != baslik) {
                    var0.baslik = baslik
                    yaz()
                }
                return
            }

            val eski = liste.firstOrNull { it.url == u }
            if (eski != null) {
                liste.remove(eski)
                eski.zaman = System.currentTimeMillis()
                eski.sayi++
                if (baslik.isNotBlank()) eski.baslik = baslik.take(200)
                liste.add(0, eski)
            } else {
                liste.add(
                    0,
                    Kayit(u, baslik.take(200), System.currentTimeMillis(), 1)
                )
                while (liste.size > AZAMI) liste.removeAt(liste.size - 1)
            }
            yaz()
        } catch (t: Throwable) { }
    }

    fun liste(): List<Kayit> = liste.toList()

    fun sayi(): Int = liste.size

    /** Adres cubugu icin: sorguya uyan son kayitlar (sorgu bossa son ziyaretler). */
    fun ara(sorgu: String, adet: Int = 30): List<Kayit> {
        val s = sorgu.trim()
        if (s.isBlank()) return liste.take(adet)
        return liste.filter {
            it.url.contains(s, true) || it.baslik.contains(s, true)
        }.take(adet)
    }

    fun sil(url: String) {
        liste.removeAll { it.url == url }
        yaz(true)
    }

    fun temizle() {
        liste.clear()
        yaz(true)
    }
}
