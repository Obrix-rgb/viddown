package dev.viddown

/** Adres normalleştirme + kaza kaydı. */
object Link {

    /**
     * Kullanıcının yapıştırdığı metinden geçerli bir http(s) adresi çıkarır.
     * "emi.nl/dizi/dark-matter/..." gibi şemasız girdileri kabul eder,
     * metnin içine gömülü adresi ayıklar.
     */
    fun duzelt(girdi: String?): String? {
        var s = (girdi ?: "").trim()
        if (s.isEmpty()) return null
        // metnin içinde http(s) varsa onu al
        Regex("https?://\\S+").find(s)?.let { return temizle(it.value) }
        // www. ile başlıyorsa
        if (s.startsWith("www.", true)) return "https://" + temizle(s)
        // "alanadi.tld/yol" biçimi: ilk parça nokta içeriyor ve boşluk yok
        val ilkParca = s.substringBefore("/").substringBefore(" ")
        if (!s.contains(" ") && ilkParca.contains(".") &&
            !ilkParca.endsWith(".") && ilkParca.length >= 4
        ) {
            return "https://" + temizle(s)
        }
        // arama sorgusu
        return "https://duckduckgo.com/?q=" +
            java.net.URLEncoder.encode(s, "UTF-8")
    }

    /** Girdi gerçekten bir adres mi? (arama sorgusu değil) */
    fun adresMi(girdi: String?): Boolean {
        val s = (girdi ?: "").trim()
        if (s.isEmpty()) return false
        if (Regex("https?://\\S+").containsMatchIn(s)) return true
        val ilk = s.substringBefore("/").substringBefore(" ")
        return ilk.contains(".") && !ilk.endsWith(".") && ilk.length >= 4
    }

    /** Yalnızca http(s) adres mi? */
    fun webMi(s: String?): Boolean {
        val u = duzelt(s) ?: return false
        return u.startsWith("http://") || u.startsWith("https://")
    }

    /** Sondaki noktalama/ayraçları temizler. */
    private fun temizle(s: String): String {
        var u = s.trim().trim('"', '\'', '<', '>', ')', ']', ',', ';')
        while (u.endsWith(".") || u.endsWith(",") || u.endsWith(")")) {
            u = u.dropLast(1)
        }
        return u
    }
}

/** Yakalanmayan hataları dosyaya yazar (uygulama öldükten sonra okunabilsin). */
object Kaza {
    private fun dosya(c: android.content.Context) =
        java.io.File(c.filesDir, "kaza.txt")

    @Synchronized
    fun yaz(c: android.content.Context, yer: String, t: Throwable) {
        try {
            val sw = java.io.StringWriter()
            t.printStackTrace(java.io.PrintWriter(sw))
            val metin = "[%s] %s\n%s\n\n".format(
                java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)
                    .format(java.util.Date()),
                yer, sw.toString().take(8000)
            )
            val f = dosya(c)
            // son 5 kaza kalsın
            val eski = if (f.isFile) f.readText() else ""
            val birlesik = (metin + eski).take(40000)
            f.writeText(birlesik)
        } catch (e: Throwable) { }
    }

    fun oku(c: android.content.Context): String {
        return try {
            val f = dosya(c)
            if (f.isFile) f.readText().take(6000) else ""
        } catch (t: Throwable) { "" }
    }

    fun sil(c: android.content.Context) {
        try { dosya(c).delete() } catch (t: Throwable) { }
    }
}
