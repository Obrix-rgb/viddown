package dev.viddown

import org.json.JSONObject

/**
 * 6.19: Dosya adi onerisi (film / dizi / YouTube).
 *
 * Eskiden tarayici yakalamasinda ad, manifest dosyasinin adindan geliyordu
 * (`master.txt`, `index.m3u8`, `videoplayback`). Bu yuzden hdfilmcehennemi vb.
 * sitelerde HER film ayni adi aliyordu ("master 1080p") — hem indirmeler
 * birbirine karisiyordu hem de "Bu video zaten indirilmis" uyarisi YANLIS
 * video icin cikiyordu.
 *
 * Artik ad sayfa basligindan / adresin son parcasindan uretilir:
 *   · dizi:    "Dexter S01E05"
 *   · film:    "Tarihin En BUYUK Borc Krizi (2008)"
 *   · YouTube: baslik oldugu gibi kalir
 */
object Ad {

    /** Manifest/dosya adi gibi anlamsiz adlar. */
    private val GENERIK = Regex(
        "^(master|index|playlist|chunklist|videoplayback|videoplay|video|" +
            "stream|media|manifest|output|file|m3u8|m3u|hls|hd|full|sub|" +
            "sublist|play|live|segment|init|source|original|download|" +
            "video[-_ ]?\\d+|\\d{3,})" +
            "([ _\\-].*)?$",
        RegexOption.IGNORE_CASE
    )

    /** Sezon/bolum kaliplari (TR + S01E05 + 1x05). */
    private val SEZON = listOf(
        Regex("(?i)\\bs(\\d{1,2})[ ._\\-]*e(\\d{1,3})\\b"),
        Regex("(?i)\\b(\\d{1,2})\\s*[xX]\\s*(\\d{1,3})\\b"),
        Regex("(?i)\\b(\\d{1,2})\\s*\\.?\\s*sezon\\b[^0-9]{0,14}?" +
            "(\\d{1,3})\\s*\\.?\\s*(?:b[öo]l[üu]m|b[öo]l?\\.?)"),
        Regex("(?i)\\bsezon\\s*(\\d{1,2})\\b[^0-9]{0,14}?" +
            "(?:b[öo]l[üu]m)\\s*(\\d{1,3})\\b")
    )

    /** Sayfa basligindaki dolgu kelimeler. */
    private val DOLGU = Regex(
        "(?i)\\b(full\\s+hd|hd\\s+film\\s+izle|film\\s+izle|dizi\\s+izle|" +
            "izle|tek\\s+par[cç]a|t[üu]rk[çc]e\\s+dublaj|turkce\\s+dublaj|" +
            "altyaz[ıi]l[ıi]|720p|1080p|480p|360p|2160p|hd|4k|bedava|" +
            "yeni\\s+sezon|final)\\b"
    )

    private val SITE_SONEK = Regex(
        "(?i)(izle|film|dizi|hdfilm|full|hd|com|org|net|mobi|tv|to|io|" +
            "art|\\.)"
    )

    /** Ad anlamsiz mi? ("master.txt", "index.m3u8", "video", "12345"...) */
    fun generikMi(ad: String): Boolean {
        val t = ad.trim().lowercase()
        if (t.isBlank()) return true
        val kok = t.substringBeforeLast('.').ifBlank { t }
        if (kok.length <= 3) return true
        return GENERIK.matches(kok)
    }

    /** "1. Sezon 5. Bolum" / "S01E05" / "1x05" -> (sezon, bolum) */
    fun sezonBolum(s: String): Pair<Int, Int>? {
        var en: Pair<Int, Int>? = null
        var enIdx = Int.MAX_VALUE
        for (r in SEZON) {
            val m = r.find(s) ?: continue
            if (m.range.first < enIdx) {
                val a = m.groupValues[1].toIntOrNull() ?: continue
                val b = m.groupValues[2].toIntOrNull() ?: continue
                enIdx = m.range.first
                en = a to b
            }
        }
        return en
    }

    private fun sezonCikar(s: String): String {
        var t = s
        for (r in SEZON) t = r.replace(t, " ")
        return t
    }

    /** Sayfa basligini dosya adina cevirir. */
    fun temizle(ham: String): String {
        var s = ham.replace(Regex("[\\r\\n\\t]+"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (s.isBlank()) return ""
        // "| siteadi" / "» siteadi" kuyrugu
        s = s.replace(Regex("\\s*[|»•]\\s*.*$"), "")
        // " - hdfilmcehennemi" gibi site eki (sag taraf kisaysa ve site gibi duruyorsa)
        while (true) {
            val i = s.lastIndexOf(" - ")
            if (i < 4) break
            val sag = s.substring(i + 3).trim()
            if (sag.isNotEmpty() && sag.length <= 24 && SITE_SONEK.containsMatchIn(sag)) {
                s = s.substring(0, i).trim()
            } else break
        }
        s = DOLGU.replace(s, " ")
        s = s.replace(Regex("\\s+"), " ").trim()
            .trim('-', '|', ':', ',', '.', '–', '—', '_', '/').trim()
        // bastaki/sondaki tek kelimeler "izle" vb kalmis olabilir
        s = s.replace(Regex("(?i)^(izle|film|dizi|hd)\\s+"), "")
            .replace(Regex("(?i)\\s+(izle|film|dizi|hd)$"), "").trim()
        return s
    }

    /** URL'nin son anlamli parcasindan ad uretir (slug). */
    fun slugAd(url: String): String {
        try {
            val u = java.net.URI(url)
            val parcalar = (u.path ?: "").split('/').filter { it.isNotBlank() }
            val uygun = parcalar.filter { p -> p.length > 3 && !p.all { it.isDigit() } }
            var sec = uygun.lastOrNull() ?: ""
            // "/dizi/dexter/season-1/episode-5" -> "dexter season-1 episode-5"
            if (sec.isNotBlank() && uygun.size >= 2 && Regex(
                    "(?i)^(episode|ep|bolum|bölüm|sezon|season|e)\\b"
                ).containsMatchIn(sec)
            ) {
                sec = uygun[uygun.size - 2] + "-" + sec
            }
            sec = sec.substringBefore("?").replace(Regex("(?i)\\.(html?|php|aspx?)$"), "")
            if (sec.isBlank()) return ""
            val kelimeler = sec.split('-', '_', '+', '%', '.')
                .filter { it.isNotBlank() }
            return kelimeler.joinToString(" ") { w ->
                if (w.length > 2) w.substring(0, 1).uppercase() + w.substring(1)
                else w
            }
        } catch (t: Throwable) {
            return ""
        }
    }

    /**
     * En iyi dosya adini uretir: sayfa basligi -> URL slug -> mevcut ad.
     * Dizi ise sonuna "S01E05" eklenir; film ise adi oldugu gibi kalir.
     */
    fun oner(sayfaBaslik: String, url: String, mevcut: String = ""): String {
        val adaylar = listOf(sayfaBaslik, slugAd(url), mevcut)
            .map { it.trim() }.filter { it.isNotBlank() }
        for (ham in adaylar) {
            if (generikMi(ham)) continue
            val se = sezonBolum(ham)
            val govde = temizle(if (se != null) sezonCikar(ham) else ham)
            if (govde.isBlank()) continue
            val ad = if (se != null) {
                val s = se.first.coerceIn(1, 99)
                val b = se.second.coerceIn(0, 999)
                "%s S%02dE%02d".format(govde, s, b)
            } else govde
            return ad.take(110).trim()
        }
        return mevcut.trim().take(110)
    }

    /** JSON bilgi nesnesinin "baslik" alani anlamsizsa duzeltir. */
    fun basligiDuzelt(info: JSONObject, sayfaBaslik: String, url: String) {
        try {
            val b = info.optString("baslik")
            if (b.isBlank() || generikMi(b)) {
                val yeni = oner(sayfaBaslik, url, b)
                if (yeni.isNotBlank()) info.put("baslik", yeni)
            }
        } catch (t: Throwable) { }
    }
}
