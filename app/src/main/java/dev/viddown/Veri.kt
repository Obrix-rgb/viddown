package dev.viddown

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

class Is(
    val id: String,
    var ad: String = "video",
    var url: String = "",
    var tur: String = "",
    var kalite: String = "",
    var resim: String = ""
) {
    @Volatile var pct: Double = 0.0
    @Volatile var mb: Double = 0.0
    @Volatile var toplam: Double = 0.0
    @Volatile var hiz: Double = 0.0
    @Volatile var eta: Int = 0
    @Volatile var asama: String = "Hazirlaniyor"
    @Volatile var hata: String = ""
    @Volatile var dosya: String = ""
    @Volatile var bitti: Boolean = false

    fun json(): JSONObject = JSONObject().apply {
        put("id", id); put("ad", ad); put("url", url); put("tur", tur)
        put("kalite", kalite); put("resim", resim); put("pct", pct)
        put("mb", mb); put("toplam", toplam); put("asama", asama)
        put("hata", hata); put("dosya", dosya); put("bitti", bitti)
    }

    /** Anlik goruntu: DiffUtil'in degisikligi gormesi icin sart.
     *  Ayni nesne referansi karsilastirilirsa "degismedi" sanilir. */
    fun kopya(): Is = Is(id, ad, url, tur, kalite, resim).apply {
        pct = this@Is.pct
        mb = this@Is.mb
        toplam = this@Is.toplam
        hiz = this@Is.hiz
        eta = this@Is.eta
        asama = this@Is.asama
        hata = this@Is.hata
        dosya = this@Is.dosya
        bitti = this@Is.bitti
    }

    companion object {
        fun coz(o: JSONObject): Is = Is(
            o.optString("id"),
            o.optString("ad", "video"),
            o.optString("url"),
            o.optString("tur"),
            o.optString("kalite"),
            o.optString("resim")
        ).apply {
            pct = o.optDouble("pct", 0.0)
            mb = o.optDouble("mb", 0.0)
            toplam = o.optDouble("toplam", 0.0)
            asama = o.optString("asama", "-")
            hata = o.optString("hata")
            dosya = o.optString("dosya")
            bitti = o.optBoolean("bitti")
        }
    }
}

object Isler {
    interface Dinleyici { fun degisti() }

    private val m = ConcurrentHashMap<String, Is>()
    private val din = CopyOnWriteArrayList<Dinleyici>()
    private val ui = Handler(Looper.getMainLooper())

    fun ekle(x: Is) { m[x.id] = x; haber() }
    fun al(id: String): Is? = m[id]
    fun sil(id: String) { m.remove(id); haber() }
    fun list(): List<Is> = m.values.sortedByDescending { it.id }
    fun dinle(d: Dinleyici) { if (!din.contains(d)) din.add(d) }
    fun birak(d: Dinleyici) { din.remove(d) }
    fun haber() { ui.post { din.toList().forEach { it.degisti() } } }
}

object Depo {
    private fun dosya(c: Context) = File(c.filesDir, "gecmis.json")

    fun oku(c: Context): List<Is> {
        val f = dosya(c)
        if (!f.isFile) return emptyList()
        return try {
            val a = JSONArray(f.readText())
            (0 until a.length()).map { Is.coz(a.getJSONObject(it)) }
        } catch (t: Throwable) { emptyList() }
    }

    fun kaydet(c: Context, liste: List<Is>) {
        try {
            val a = JSONArray()
            liste.forEach { a.put(it.json()) }
            dosya(c).writeText(a.toString())
        } catch (t: Throwable) { }
    }

    fun ekle(c: Context, x: Is) {
        val l = oku(c).toMutableList()
        l.removeAll { it.id == x.id }
        l.add(0, x)
        kaydet(c, l.take(200))
    }

    fun sil(c: Context, id: String) {
        kaydet(c, oku(c).filter { it.id != id })
    }
}

object Istek {
    /** Paylasim/analizden gelen adres (indirmeler sekmesi isler). */
    @Volatile var baglanti: String? = null
    /** Tarayicida acilacak sayfa. */
    @Volatile var sayfa: String? = null
}

object Yol {
    @Volatile var cerez: String = ""
    @Volatile var ffmpeg: String = ""

    fun kur(c: Context) {
        cerez = File(c.filesDir, "cookies.txt").absolutePath
        val ff = File(c.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        ffmpeg = if (ff.isFile) ff.absolutePath else ""
    }
}

class PyProgress(
    val f: (Double, Double, Double, Double, Int, String) -> Unit
) {
    fun onProgress(pct: Double, mb: Double, toplam: Double, hiz: Double, eta: Int, asama: String) {
        try { f(pct, mb, toplam, hiz, eta, asama) } catch (t: Throwable) { }
    }
}
