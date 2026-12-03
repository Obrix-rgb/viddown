package dev.viddown

import android.content.Context
import android.net.Uri

/**
 * Tum kullanici tercihleri tek yerde. SharedPreferences + bellek ici kopya
 * (her erisimde disk okumamak icin).
 */
object Tercih {
    private const val DOSYA = "tercih"

    private lateinit var sp: android.content.SharedPreferences

    // ---- bellek ici kopyalar ----
    @Volatile var aramaMotoru: String = "google"
    @Volatile var reklam: Boolean = true
    @Volatile var wifiOnly: Boolean = false
    @Volatile var paralel: Int = 1
    @Volatile var hizSiniriKb: Int = 0          // 0 = sinirsiz
    @Volatile var tema: String = "koyu"          // koyu | acik | amoled
    @Volatile var dosyaSablonu: String = "{ad}"
    @Volatile var otomatikKlasor: Boolean = true
    @Volatile var pilDostu: Boolean = true
    @Volatile var otoGuncelle: Boolean = true
    @Volatile var titresim: Boolean = true
    @Volatile var guncellemeSon: Long = 0L
    @Volatile var yokSayilanSurum: String = ""
    @Volatile var ytDlpSurum: String = ""
    @Volatile var gizliMod: Boolean = false

    fun yukle(c: Context) {
        sp = c.getSharedPreferences(DOSYA, Context.MODE_PRIVATE)
        aramaMotoru = sp.getString("arama", "google") ?: "google"
        reklam = sp.getBoolean("reklam", true)
        wifiOnly = sp.getBoolean("wifi", false)
        paralel = sp.getInt("paralel", 1).coerceIn(1, 4)
        hizSiniriKb = sp.getInt("hiz", 0)
        tema = sp.getString("tema", "koyu") ?: "koyu"
        dosyaSablonu = sp.getString("sablon", "{ad}") ?: "{ad}"
        otomatikKlasor = sp.getBoolean("klasor", true)
        pilDostu = sp.getBoolean("pil", true)
        otoGuncelle = sp.getBoolean("otoguncel", true)
        titresim = sp.getBoolean("titresim", true)
        guncellemeSon = sp.getLong("guncelleme_son", 0L)
        yokSayilanSurum = sp.getString("yok_say", "") ?: ""
        ytDlpSurum = sp.getString("ytdlp", "") ?: ""
        gizliMod = sp.getBoolean("gizli", false)
        Engel.acik = reklam
    }

    private fun yaz(blok: android.content.SharedPreferences.Editor.() -> Unit) {
        if (this::sp.isInitialized) sp.edit().apply(blok).apply()
    }

    fun aramaKaydet(c: Context, anahtar: String) {
        aramaMotoru = anahtar
        yaz { putString("arama", anahtar) }
    }

    fun reklamKaydet(acik: Boolean) {
        reklam = acik
        Engel.acik = acik
        yaz { putBoolean("reklam", acik) }
    }

    fun wifiKaydet(acik: Boolean) { wifiOnly = acik; yaz { putBoolean("wifi", acik) } }
    fun paralelKaydet(n: Int) { paralel = n.coerceIn(1, 4); yaz { putInt("paralel", paralel) } }
    fun hizKaydet(kb: Int) { hizSiniriKb = kb.coerceAtLeast(0); yaz { putInt("hiz", hizSiniriKb) } }
    fun temaKaydet(t: String) { tema = t; yaz { putString("tema", t) } }
    fun sablonKaydet(s: String) {
        dosyaSablonu = s.ifBlank { "{ad}" }
        yaz { putString("sablon", dosyaSablonu) }
    }
    fun klasorKaydet(a: Boolean) { otomatikKlasor = a; yaz { putBoolean("klasor", a) } }
    fun pilKaydet(a: Boolean) { pilDostu = a; yaz { putBoolean("pil", a) } }
    fun otoGuncelleKaydet(a: Boolean) { otoGuncelle = a; yaz { putBoolean("otoguncel", a) } }
    fun titresimKaydet(a: Boolean) { titresim = a; yaz { putBoolean("titresim", a) } }
    fun gizliKaydet(a: Boolean) { gizliMod = a; yaz { putBoolean("gizli", a) } }
    fun guncellemeZamani(t: Long) { guncellemeSon = t; yaz { putLong("guncelleme_son", t) } }
    fun yokSay(surum: String) { yokSayilanSurum = surum; yaz { putString("yok_say", surum) } }
    fun ytDlpKaydet(s: String) { ytDlpSurum = s; yaz { putString("ytdlp", s) } }

    // ---- arama motoru ----
    private val MOTORLAR = listOf(
        Triple("Google", "https://www.google.com/search?q=", "https://www.google.com"),
        Triple("DuckDuckGo", "https://duckduckgo.com/?q=", "https://duckduckgo.com"),
        Triple("Bing", "https://www.bing.com/search?q=", "https://www.bing.com"),
        Triple("Yandex", "https://yandex.com/search/?text=", "https://yandex.com")
    )

    fun motorAdlari(): Array<String> = MOTORLAR.map { it.first }.toTypedArray()
    fun motorAnahtarlari(): Array<String> = arrayOf("google", "ddg", "bing", "yandex")

    fun anaSayfa(): String = when (aramaMotoru) {
        "ddg" -> "https://duckduckgo.com"
        "bing" -> "https://www.bing.com"
        "yandex" -> "https://yandex.com"
        else -> "https://www.google.com"
    }

    fun aramaAdresi(sorgu: String): String {
        val i = motorAnahtarlari().indexOf(aramaMotoru).coerceAtLeast(0)
        return MOTORLAR[i].second + Uri.encode(sorgu)
    }

    /** Dosya adi sablonunu uygular: {ad} {site} {tarih} {kalite} */
    fun dosyaAdi(ad: String, site: String = "", kalite: String = ""): String {
        val temiz = ad.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim()
        var s = dosyaSablonu
            .replace("{ad}", temiz)
            .replace("{site}", site.replace(Regex("[\\\\/:*?\"<>|]"), ""))
            .replace("{kalite}", kalite)
            .replace("{tarih}", java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
                .format(java.util.Date()))
        s = s.replace(Regex("[ \t]+"), " ").trim().trim('.')
        return s.ifBlank { temiz.ifBlank { "video" } }
    }

    /** Otomatik klasor: site adi alt klasor olarak (Destekleniyorsa). */
    fun klasorAdi(site: String): String =
        if (!otomatikKlasor) "" else site.replace(Regex("[\\\\/:*?\"<>|]"), "")
            .trim().take(40)
}
