package dev.viddown

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** Durumlar */
object Durum {
    const val BEKLIYOR = "bekliyor"
    const val CALISIYOR = "calisiyor"
    const val DURAKLATILDI = "duraklatildi"
    const val TAMAM = "tamam"
    const val HATA = "hata"
    const val IPTAL = "iptal"
}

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

    @Volatile var durum: String = Durum.BEKLIYOR
    @Volatile var mod: String = "mp4"
    @Volatile var yildiz: Boolean = false
    @Volatile var deneme: Int = 0
    @Volatile var isJson: String = ""          // kuyruk kaliciligi icin ham is
    @Volatile var site: String = ""
    @Volatile var altyazi: String = ""

    val yuzuyor: Boolean get() = durum == Durum.CALISIYOR
    val hatali: Boolean get() = durum == Durum.HATA || hata.isNotBlank()

    fun json(): JSONObject = JSONObject().apply {
        put("id", id); put("ad", ad); put("url", url); put("tur", tur)
        put("kalite", kalite); put("resim", resim); put("pct", pct)
        put("mb", mb); put("toplam", toplam); put("asama", asama)
        put("hata", hata); put("dosya", dosya); put("bitti", bitti)
        put("durum", durum); put("mod", mod); put("yildiz", yildiz)
        put("deneme", deneme); put("site", site); put("altyazi", altyazi)
        if (isJson.isNotBlank()) put("is", isJson)
    }

    /** Anlik goruntu: DiffUtil'in degisikligi gormesi icin sart. */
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
        durum = this@Is.durum
        mod = this@Is.mod
        yildiz = this@Is.yildiz
        deneme = this@Is.deneme
        site = this@Is.site
        altyazi = this@Is.altyazi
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
            durum = o.optString("durum", if (bitti) Durum.TAMAM else Durum.BEKLIYOR)
            mod = o.optString("mod", "mp4")
            yildiz = o.optBoolean("yildiz")
            deneme = o.optInt("deneme", 0)
            site = o.optString("site")
            altyazi = o.optString("altyazi")
            isJson = o.optString("is")
        }
    }
}

object Isler {
    interface Dinleyici { fun degisti() }

    private val m = ConcurrentHashMap<String, Is>()
    private val din = CopyOnWriteArrayList<Dinleyici>()
    private val ui = Handler(Looper.getMainLooper())
    private var sonHaber = 0L

    fun ekle(x: Is) { m[x.id] = x; haber() }
    fun al(id: String): Is? = m[id]
    fun sil(id: String) { m.remove(id); haber() }
    fun temizle() { m.clear(); haber() }
    fun list(): List<Is> = m.values.sortedByDescending { it.id }
    fun dinle(d: Dinleyici) { if (!din.contains(d)) din.add(d) }
    fun birak(d: Dinleyici) { din.remove(d) }

    /** Cok sik cagrilir: 120 ms'de bir birlestir. */
    fun haber() {
        val t = System.currentTimeMillis()
        if (t - sonHaber < 120) {
            ui.removeCallbacks(gonder)
            ui.postDelayed(gonder, 120)
            return
        }
        sonHaber = t
        ui.post(gonder)
    }

    private val gonder = Runnable { din.toList().forEach { it.degisti() } }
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
        // ayni kayit varsa yildizi koru
        val eski = l.firstOrNull { it.id == x.id }
        if (eski != null) x.yildiz = x.yildiz || eski.yildiz
        l.removeAll { it.id == x.id }
        l.add(0, x)
        kaydet(c, l.take(300))
    }

    fun sil(c: Context, id: String) {
        kaydet(c, oku(c).filter { it.id != id })
    }

    fun yildizla(c: Context, id: String, yildiz: Boolean) {
        kaydet(c, oku(c).map { if (it.id == id) { it.yildiz = yildiz; it } else it })
    }

    /** Ayni video daha once indirildi mi? (url veya ad benzerligi) */
    fun yinelenen(c: Context, url: String, ad: String): Is? {
        val temizUrl = url.substringBefore("?").lowercase()
        return oku(c).firstOrNull {
            it.hata.isBlank() &&
                (it.url.substringBefore("?").lowercase() == temizUrl ||
                    (ad.length > 6 && it.ad.equals(ad, true)))
        }
    }

    fun disaAktar(c: Context): String = try {
        val a = JSONArray()
        oku(c).forEach { a.put(it.json()) }
        a.toString(2)
    } catch (t: Throwable) { "[]" }

    /** @return eklenen kayit sayisi */
    fun iceAktar(c: Context, metin: String): Int {
        return try {
            val a = JSONArray(metin)
            val mevcut = oku(c).toMutableList()
            var sayi = 0
            for (i in 0 until a.length()) {
                val x = Is.coz(a.getJSONObject(i))
                if (x.id.isBlank()) continue
                if (mevcut.none { it.id == x.id }) {
                    mevcut.add(x)
                    sayi++
                }
            }
            kaydet(c, mevcut.sortedByDescending { it.id }.take(300))
            sayi
        } catch (t: Throwable) { 0 }
    }
}

/** Kuyruk kaliciligi: uygulama kapaninca bekleyen isler kaybolmaz. */
object Bekleyen {
    private fun dosya(c: Context) = File(c.filesDir, "bekleyen.json")

    fun kaydet(c: Context, isler: List<JSONObject>) {
        try {
            val a = JSONArray()
            isler.forEach { a.put(it) }
            dosya(c).writeText(a.toString())
        } catch (t: Throwable) { }
    }

    fun oku(c: Context): List<JSONObject> {
        val f = dosya(c)
        if (!f.isFile) return emptyList()
        return try {
            val a = JSONArray(f.readText())
            (0 until a.length()).mapNotNull {
                try { a.getJSONObject(it) } catch (e: Throwable) { null }
            }
        } catch (t: Throwable) { emptyList() }
    }

    fun temizle(c: Context) {
        try { dosya(c).delete() } catch (t: Throwable) { }
    }
}

object Istek {
    @Volatile var baglanti: String? = null
    @Volatile var sayfa: String? = null
    @Volatile var mod: String = ""      // paylasimdan "sadece ses" gibi
    @Volatile var site: String = ""     // su anki cozumlemenin alan adi
}

object Yol {
    @Volatile var cerez: String = ""
    @Volatile var ffmpeg: String = ""
    @Volatile var ffmpegSurum: String = "gomulu"
    @Volatile var ffmpegNot: String = ""

    /** Indirilen ikilinin calisip calismadigi (boyut+degisme zamani anahtari). */
    @Volatile private var dogrulamaAnahtar: String = ""
    @Volatile private var dogrulamaSonuc: Boolean = false

    fun kur(c: Context) {
        cerez = File(c.filesDir, "cookies.txt").absolutePath
        // APK icine gomulu YENI ffmpeg (yurutulebilir konum: nativeLibraryDir)
        val gomulu7 = File(c.applicationInfo.nativeLibraryDir, "libffmpeg7.so")
        val gomulu = File(c.applicationInfo.nativeLibraryDir, "libffmpeg.so")
        if (gomulu7.isFile && gomulu7.length() > 1048576L) {
            ffmpeg = gomulu7.absolutePath
            ffmpegSurum = "gomulu 7.x"
            ffmpegNot = ""
            // eski indirilmis kopya varsa yer kaplamasin
            try {
                val eski = File(File(c.filesDir, "ffmpeg"), "ffmpeg")
                if (eski.isFile && !calisiyorMu(eski)) eski.delete()
            } catch (t: Throwable) { }
            return
        }

        val indirilen = File(File(c.filesDir, "ffmpeg"), "ffmpeg")

        if (indirilen.isFile && indirilen.length() > 1048576L) {
            val anahtar = indirilen.length().toString() + ":" + indirilen.lastModified()
            if (anahtar != dogrulamaAnahtar) {
                dogrulamaAnahtar = anahtar
                dogrulamaSonuc = calisiyorMu(indirilen)
            }
            if (dogrulamaSonuc) {
                ffmpeg = indirilen.absolutePath
                ffmpegSurum = "guncel"
                ffmpegNot = ""
                return
            }
            // Android 10+ yazilabilir veri klasorunden exec'i engelliyor.
            // 48 MB'i bosa tutmayalim.
            try { indirilen.delete() } catch (t: Throwable) { }
            ffmpegNot = "indirilen ffmpeg bu cihazda calistirilamadi (Android kisiti) · silindi"
        } else {
            ffmpegNot = ""
            dogrulamaAnahtar = ""
        }

        ffmpeg = if (gomulu.isFile) gomulu.absolutePath else ""
        ffmpegSurum = "gomulu"
    }

    /** Ikili gercekten calisiyor mu? (exec kisiti sessizce bozmasin) */
    private fun calisiyorMu(f: File): Boolean {
        return try {
            if (!f.canExecute()) return false
            val p = ProcessBuilder(f.absolutePath, "-version")
                .redirectErrorStream(true).start()
            val bitti = p.waitFor(6, java.util.concurrent.TimeUnit.SECONDS)
            if (!bitti) {
                try { p.destroyForcibly() } catch (t: Throwable) { }
                false
            } else {
                p.exitValue() == 0
            }
        } catch (t: Throwable) { false }
    }
}

class PyProgress(
    val f: (Double, Double, Double, Double, Int, String) -> Unit
) {
    fun onProgress(pct: Double, mb: Double, toplam: Double, hiz: Double, eta: Int, asama: String) {
        try { f(pct, mb, toplam, hiz, eta, asama) } catch (t: Throwable) { }
    }
}
