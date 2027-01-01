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
    @Volatile var paralel: Int = 3                        // 1..10 eszamanli
    @Volatile var hizSiniriKb: Int = 0          // 0 = sinirsiz
    // 6.42: ayni akistan es zamanli indirilen parca sayisi (0 = varsayilan 8)
    @Volatile var parcaIsci: Int = 8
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
    @Volatile var varsayilanMod: String = "mp4"      // mp4 | mkv | m4a
    @Volatile var varsayilanYukseklik: Int = 0        // 0 = en iyi
    @Volatile var hostParalel: Int = 0                // ayni siteden eszamanli: 0 = sinirsiz, en cok 10
    @Volatile var diziTut: Int = 0                    // 0 = kapali; N = son N bolum
    @Volatile var bosEsikMb: Int = 0                  // 0 = kapali; altina dusunce temizle
    @Volatile var tekDokunus: Boolean = false          // kalite sormadan indir
    @Volatile var altyaziDosya: Boolean = true         // ayri .srt/.vtt kaydet
    @Volatile var altyaziDil: String = ""            // "" = yok; "tr" gibi
    @Volatile var altyaziOto: Int = 0                // 1 = otomatik altyazi
    @Volatile var uyduUyum: Boolean = false            // 6.20: eski cihaz (Main profil, <=30fps, <=1080p)
    @Volatile var sonYedek: Long = 0L                  // otomatik yedek zamani
    @Volatile var arkaPlanTakip: Boolean = true        // WorkManager ile 6 saatte bir
    @Volatile var toplamBayt: Long = 0L                // bu cihazda indirilen toplam veri
    @Volatile var toplamAdet: Int = 0                  // kac dosya
    @Volatile var zorunluSurum: String = ""            // guncelleme zorunluysa surum etiketi
    @Volatile var zorunluAdres: String = ""            // APK indirme adresi
    @Volatile var zorunluNot: String = ""              // surum notu (kisa)

    fun yukle(c: Context) {
        sp = c.getSharedPreferences(DOSYA, Context.MODE_PRIVATE)
        aramaMotoru = sp.getString("arama", "google") ?: "google"
        reklam = sp.getBoolean("reklam", true)
        wifiOnly = sp.getBoolean("wifi", false)
        paralel = sp.getInt("paralel", 3).coerceIn(1, 10)
        hizSiniriKb = sp.getInt("hiz", 0)
        parcaIsci = sp.getInt("parca", 8).coerceIn(2, 24)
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
        varsayilanMod = sp.getString("vars_mod", "mp4") ?: "mp4"
        varsayilanYukseklik = sp.getInt("vars_yuk", 0)
        hostParalel = sp.getInt("host_par", 0).coerceIn(0, 10)
        diziTut = sp.getInt("dizi_tut", 0)
        bosEsikMb = sp.getInt("bos_esik", 0)
        tekDokunus = sp.getBoolean("tek_dokunus", false)
        uyduUyum = sp.getBoolean("uydu", false)
        altyaziDosya = sp.getBoolean("altyazi_dosya", true)
        altyaziDil = sp.getString("altyazi_dil", "") ?: ""
        altyaziOto = sp.getInt("altyazi_oto", 0)
        sonYedek = sp.getLong("son_yedek", 0L)
        arkaPlanTakip = sp.getBoolean("arka_takip", true)
        toplamBayt = sp.getLong("toplam_bayt", 0L)
        toplamAdet = sp.getInt("toplam_adet", 0)
        zorunluSurum = sp.getString("zorunlu_surum", "") ?: ""
        zorunluAdres = sp.getString("zorunlu_adres", "") ?: ""
        zorunluNot = sp.getString("zorunlu_not", "") ?: ""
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
    fun paralelKaydet(n: Int) { paralel = n.coerceIn(1, 10); yaz { putInt("paralel", paralel) } }
    fun hizKaydet(kb: Int) { hizSiniriKb = kb.coerceAtLeast(0); yaz { putInt("hiz", hizSiniriKb) } }
    fun parcaKaydet(n: Int) { parcaIsci = n.coerceIn(2, 24); yaz { putInt("parca", parcaIsci) } }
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
    fun varsayilanModKaydet(m: String) {
        varsayilanMod = m
        yaz { putString("vars_mod", m) }
    }
    fun varsayilanYukKaydet(h: Int) {
        varsayilanYukseklik = h.coerceAtLeast(0)
        yaz { putInt("vars_yuk", varsayilanYukseklik) }
    }
    fun hostParalelKaydet(n: Int) {
        hostParalel = n.coerceIn(0, 10)
        yaz { putInt("host_par", hostParalel) }
    }
    fun diziTutKaydet(n: Int) {
        diziTut = if (n <= 0) 0 else n
        yaz { putInt("dizi_tut", diziTut) }
    }
    fun tekDokunusKaydet(a: Boolean) { tekDokunus = a; yaz { putBoolean("tek_dokunus", a) } }
    fun uyduKaydet(a: Boolean) { uyduUyum = a; yaz { putBoolean("uydu", a) } }
    fun altyaziKaydet(a: Boolean) { altyaziDosya = a; yaz { putBoolean("altyazi_dosya", a) } }

    fun altyaziDilKaydet(dil: String, oto: Int) {
        altyaziDil = dil
        altyaziOto = oto
        yaz { putString("altyazi_dil", dil); putInt("altyazi_oto", oto) }
    }
    fun yedekZamani(t: Long) { sonYedek = t; yaz { putLong("son_yedek", t) } }
    fun arkaTakipKaydet(a: Boolean) { arkaPlanTakip = a; yaz { putBoolean("arka_takip", a) } }

    /** Basarili bir indirme tamamlandiginda toplam sayaclari buyutur. */
    fun indirmeEklendi(bayt: Long) {
        if (bayt <= 0) return
        toplamBayt += bayt
        toplamAdet += 1
        yaz { putLong("toplam_bayt", toplamBayt); putInt("toplam_adet", toplamAdet) }
    }

    /** Zorunlu guncelleme bilgisini sakla (cevrimdisi kalinca da kapali kalsin). */
    fun zorunluKaydet(surum: String, adres: String, not: String) {
        zorunluSurum = surum
        zorunluAdres = adres
        zorunluNot = not
        yaz {
            putString("zorunlu_surum", surum)
            putString("zorunlu_adres", adres)
            putString("zorunlu_not", not)
        }
    }

    fun bosEsikKaydet(mb: Int) {
        bosEsikMb = if (mb <= 0) 0 else mb
        yaz { putInt("bos_esik", bosEsikMb) }
    }

    /** Site hatirlanan bicim yoksa genel varsayilana duser. */
    fun bicim(url: String): String {
        val p = if (url.isNotBlank()) Profil.mod(url) else ""
        return if (p.isNotBlank()) p else varsayilanMod
    }

    /** Site hatirlanan yukseklik yoksa genel varsayilana duser. */
    fun kalite(url: String): Int {
        val p = if (url.isNotBlank()) Profil.yukseklik(url) else 0
        if (p > 0) return p
        return varsayilanYukseklik
    }

    fun kaliteMetni(): String {
        val m = when (varsayilanMod) {
            "mkv" -> "MKV"
            "m4a" -> "Ses"
            else -> "MP4"
        }
        val y = if (varsayilanYukseklik > 0) varsayilanYukseklik.toString() + "p"
        else "en iyi"
        return y + " · " + m
    }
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
