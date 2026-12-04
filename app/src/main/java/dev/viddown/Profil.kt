package dev.viddown

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Site profilleri.
 *
 * Her alan adi icin son gorulen User-Agent, Referer ve cerez saklanir.
 * Boylece ayni siteden ikinci indirmede basliklar tahmin edilmez: sitenin
 * kendi tarayici oturumundan bir kez ogrenilir, sonra tekrar kullanilir.
 */
object Profil {

    class Kayit(
        var host: String = "",
        var ua: String = "",
        var referer: String = "",
        var cerez: String = "",
        var son: Long = 0L,
        var sayi: Int = 0,
        var mod: String = "",
        var yukseklik: Int = 0,
        var etiket: String = ""
    )

    private const val DOSYA = "profiller.json"
    private val m = ConcurrentHashMap<String, Kayit>()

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
                val h = o.optString("host").trim().lowercase()
                if (h.isBlank()) continue
                m[h] = Kayit(
                    h,
                    o.optString("ua"),
                    o.optString("referer"),
                    o.optString("cerez"),
                    o.optLong("son"),
                    o.optInt("sayi"),
                    o.optString("mod"),
                    o.optInt("yukseklik"),
                    o.optString("etiket")
                )
            }
        } catch (t: Throwable) { }
    }

    private fun yaz(hemen: Boolean = false) {
        val c = ctx ?: return
        val t = System.currentTimeMillis()
        if (!hemen && t - sonYaz < 4000) return
        sonYaz = t
        try {
            val a = JSONArray()
            m.values.sortedByDescending { it.son }.take(150).forEach { k ->
                a.put(JSONObject().apply {
                    put("host", k.host)
                    put("ua", k.ua)
                    put("referer", k.referer)
                    put("cerez", k.cerez.take(6000))
                    put("son", k.son)
                    put("sayi", k.sayi)
                    put("mod", k.mod)
                    put("yukseklik", k.yukseklik)
                    put("etiket", k.etiket)
                })
            }
            File(c.filesDir, DOSYA).writeText(a.toString())
        } catch (t: Throwable) { }
    }

    fun host(u: String): String = try {
        (Uri.parse(u).host ?: "").lowercase()
    } catch (t: Throwable) { "" }

    /** Yakalanan istek basliklarindan siteyi ogrenir. */
    fun ogren(url: String, basliklar: Map<String, String>, sayfa: String) {
        try {
            val h = host(url)
            if (h.isBlank()) return
            val k = m[h] ?: Kayit(h)
            var degisti = false
            basliklar.forEach { (ad, deger) ->
                if (deger.isNotBlank()) {
                    when (ad.lowercase()) {
                        "user-agent" -> if (deger != k.ua) {
                            k.ua = deger.take(400); degisti = true
                        }
                        "cookie" -> if (deger.length <= 6000 && deger != k.cerez) {
                            k.cerez = deger; degisti = true
                        }
                        "referer" -> if (deger.startsWith("http") && deger != k.referer) {
                            k.referer = deger.take(600); degisti = true
                        }
                    }
                }
            }
            if (sayfa.startsWith("http") && k.referer.isBlank()) {
                k.referer = sayfa.take(600)
                degisti = true
            }
            if (degisti) {
                k.son = System.currentTimeMillis()
                m[h] = k
                yaz()
            }
        } catch (t: Throwable) { }
    }

    /** Indirme basarili oldu: profili guclendir. */
    fun basarili(url: String) {
        try {
            val h = host(url)
            if (h.isBlank()) return
            val k = m[h] ?: return
            k.sayi++
            k.son = System.currentTimeMillis()
            m[h] = k
            yaz(true)
        } catch (t: Throwable) { }
    }

    /** Bu adres icin bilinen basliklar. Bos olabilir. */
    fun basliklar(url: String, sayfa: String = ""): JSONObject {
        val b = JSONObject()
        try {
            val k = m[host(url)] ?: return b
            if (k.ua.isNotBlank()) b.put("User-Agent", k.ua)
            if (k.referer.isNotBlank()) b.put("Referer", k.referer)
            else if (sayfa.startsWith("http")) b.put("Referer", sayfa)
            if (k.cerez.isNotBlank()) b.put("Cookie", k.cerez)
        } catch (t: Throwable) { }
        return b
    }

    /** Ham baslik JSON'una eksik alanlari ekler. */
    fun tamamla(b: JSONObject, url: String, sayfa: String) {
        try {
            val k = m[host(url)] ?: return
            if (k.ua.isNotBlank() && !b.has("User-Agent")) b.put("User-Agent", k.ua)
            if (k.cerez.isNotBlank() && !b.has("Cookie")) b.put("Cookie", k.cerez)
            if (k.referer.isNotBlank() && !b.has("Referer")) b.put("Referer", k.referer)
            if (!b.has("Referer") && sayfa.startsWith("http")) b.put("Referer", sayfa)
        } catch (t: Throwable) { }
    }

    fun liste(): List<Kayit> = m.values.sortedByDescending { it.son }

    // ---------------- #C: site basina son kalite ----------------

    /** Bu sitede son secilen dosya bicimi (yoksa bos). */
    fun mod(url: String): String = try { m[host(url)]?.mod ?: "" } catch (t: Throwable) { "" }

    /** Bu sitede son secilen kalite etiketi (yoksa bos). */
    fun etiket(url: String): String = try {
        m[host(url)]?.etiket ?: ""
    } catch (t: Throwable) { "" }

    /** Bu sitede son secilen yukseklik (0 = en iyi). */
    fun yukseklik(url: String): Int = try {
        m[host(url)]?.yukseklik ?: 0
    } catch (t: Throwable) { 0 }

    /** Kalite secimini siteye baglar; sonraki bolum otomatik ayni gelir. */
    fun kaliteKaydet(url: String, mod: String, yukseklik: Int, etiket: String) {
        try {
            val h = host(url)
            if (h.isBlank()) return
            val k = m[h] ?: Kayit(h)
            k.mod = mod
            k.yukseklik = yukseklik
            k.etiket = etiket
            k.son = System.currentTimeMillis()
            m[h] = k
            yaz(true)
        } catch (t: Throwable) { }
    }

    fun sil(host: String) {
        m.remove(host)
        yaz(true)
    }

    fun temizle() {
        m.clear()
        yaz(true)
    }
}
