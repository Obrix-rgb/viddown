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

    /**
     * 6.22: Adresin KIMLIGI (karsilastirma anahtari).
     *
     * Eskiden sorgu kismi tamamen atiliyordu (`url.substringBefore("?")`).
     * YouTube'da video kimligi tam da sorgudadir (`?v=5fsczyAZ7tQ`) — bu
     * yuzden TUM YouTube videolari `https://www.youtube.com/watch` olarak
     * goruluyor ve ilk indirdigin video "zaten indirildi" diye her yeni
     * videoda karsina cikiyordu (ekranda da ESKI videonun adi yaziyordu).
     *
     * Artik: sema/host/kunye korunur (host kucultulur), sorgu parametreleri
     * icinden yalniz IMZA/TOKEN gibi ucucu olanlar atilir, kimligi tasiyanlar
     * (`v`, `list`, `id`, ...) aynen kalir. Parca (#) atilir.
     */
    private val UCUCU = setOf(
        "token", "sig", "signature", "s", "o", "expires", "expire", "exp", "n",
        "ip", "pot", "ei", "key", "hash", "h", "t", "time_continue", "start",
        "end", "range", "rs", "spc", "svpuc", "cver", "rn", "rbuf", "sq", "c",
        "mh", "mm", "mn", "ms", "mv", "mvi", "pl", "initcwndbps", "ref",
        "referrer", "fbclid", "gclid", "yclid", "si", "feature", "pp",
        "ab_channel", "utm_source", "utm_medium", "utm_campaign", "utm_term",
        "utm_content", "is", "sp"
    )

    fun urlKimlik(url: String): String {
        var u = url.trim()
        if (u.isBlank()) return ""
        val diyez = u.indexOf('#')
        if (diyez >= 0) u = u.substring(0, diyez)
        val soru = u.indexOf('?')
        var taban = if (soru >= 0) u.substring(0, soru) else u
        val sorgu = if (soru >= 0) u.substring(soru + 1) else ""
        // sema://host kucultulur, kunye korunur
        var host = ""
        var yol = ""
        val semaSon = taban.indexOf("://")
        if (semaSon >= 0) {
            val bas = taban.substring(0, semaSon + 3).lowercase()
            val kalan = taban.substring(semaSon + 3)
            val egik = kalan.indexOf('/')
            host = (if (egik >= 0) kalan.substring(0, egik) else kalan)
                .lowercase().removePrefix("www.")
            yol = (if (egik >= 0) kalan.substring(egik) else "").trimEnd('/')
            taban = bas + host + yol
        } else {
            taban = taban.trimEnd('/')
        }
        // 6.22: YouTube'da AYNI videoya giden farkli adresler (youtu.be/ID,
        // /shorts/ID, /embed/ID, m.youtube.com/watch?v=ID, &t=45s) tek kimlik.
        if (host == "youtu.be" || host == "youtube.com" || host.endsWith(".youtube.com")) {
            val vid = youtubeKimlik(host, yol, sorgu)
            if (vid.isNotBlank()) return "https://youtube.com/watch?v=" + vid
        }
        if (sorgu.isBlank()) return taban
        val parcalar = sorgu.split('&').filter { it.isNotBlank() }
            .filter { p -> p.substringBefore('=').lowercase() !in UCUCU }
            .sortedBy { it.substringBefore('=').lowercase() }
        return if (parcalar.isEmpty()) taban else taban + "?" + parcalar.joinToString("&")
    }

    /** YouTube video kimligi (ID) — yoksa "" */
    private fun youtubeKimlik(host: String, yol: String, sorgu: String): String {
        val v = sorgu.split('&').firstOrNull {
            it.startsWith("v=", true)
        }?.substringAfter('=')
        if (v != null && v.length in 6..20) return v
        if (host == "youtu.be" || host.endsWith(".youtu.be")) {
            val id = yol.trimStart('/').substringBefore('/')
            if (id.length in 6..20) return id
        }
        val p = yol.split('/').filter { it.isNotBlank() }
        if (p.size >= 2 && (p[0].equals("shorts", true) ||
                p[0].equals("embed", true) || p[0].equals("live", true) ||
                p[0].equals("v", true))) {
            val id = p[1]
            if (id.length in 6..20) return id
        }
        return ""
    }

    /**
     * Ayni video daha once indirildi mi?
     *
     * 6.19: ad benzerligi tek basina "yinelenen" sayiliyordu; tarayici
     * yakalamasinda ad manifest adindan ("master.txt") geldigi icin farkli
     * filmler eslesiyordu. 6.22: adres karsilastirmasi da kimlik tasiyan
     * sorgu parametrelerini koruyor (YouTube ?v=...) ve ad eslesmesi artik
     * YALNIZ ayni sitede aranıyor.
     */
    fun yinelenen(c: Context, url: String, ad: String): Is? {
        val kim = urlKimlik(url)
        val adT = ad.trim()
        return oku(c).firstOrNull {
            if (it.hata.isNotBlank()) return@firstOrNull false
            val k = urlKimlik(it.url)
            if (kim.isNotBlank() && k == kim) return@firstOrNull true
            if (adT.length < 8 || Ad.generikMi(adT)) return@firstOrNull false
            if (!it.ad.trim().equals(adT, ignoreCase = true)) return@firstOrNull false
            // ad ayni: ayni site mi? (baska sitenin ayni adli videosu engellenmesin)
            val h1 = hostAl(k)
            val h2 = hostAl(kim)
            h1.isNotBlank() && h1 == h2
        }
    }

    private fun hostAl(kimlik: String): String {
        val i = kimlik.indexOf("://")
        if (i < 0) return ""
        val kalan = kimlik.substring(i + 3)
        var son = kalan.length
        val e = kalan.indexOf('/')
        if (e >= 0) son = e
        val q = kalan.indexOf('?')
        if (q >= 0 && q < son) son = q
        return kalan.substring(0, son).lowercase()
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
