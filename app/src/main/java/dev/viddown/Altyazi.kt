package dev.viddown

import java.io.File

/**
 * Basit SRT/VTT cozucu.
 *
 * Gomulu altyazi yerine video dosyasinin yanindaki `.srt` dosyasi okunur ve
 * zamanina gore ekranda gosterilir. Boylece altyazi rengi/boyutu kontrol
 * edilebilir ve VideoView'in altyazi destegi olmayan surumlerinde de calisir.
 */
object Altyazi {

    class Satir(val bas: Long, val son: Long, val metin: String)

    /** "00:01:02,500" / "00:01:02.500" / "01:02.500" -> ms */
    fun zaman(s: String): Long {
        val t = s.trim().replace(',', '.')
        val parcalar = t.split(':')
        return try {
            when (parcalar.size) {
                3 -> {
                    val sa = parcalar[0].toDouble()
                    val dk = parcalar[1].toDouble()
                    val sn = parcalar[2].toDouble()
                    ((sa * 3600 + dk * 60 + sn) * 1000).toLong()
                }
                2 -> {
                    val dk = parcalar[0].toDouble()
                    val sn = parcalar[1].toDouble()
                    ((dk * 60 + sn) * 1000).toLong()
                }
                else -> (t.toDouble() * 1000).toLong()
            }
        } catch (e: Throwable) { -1L }
    }

    /** Metni satirlara cevirir; bozuk bloklar atlanir. */
    fun coz(metin: String): List<Satir> {
        val cikti = ArrayList<Satir>()
        val temiz = metin.replace("\r\n", "\n").replace('\r', '\n')
        for (blok in temiz.split(Regex("\n\\s*\n"))) {
            val satirlar = blok.split('\n').filter { it.isNotBlank() }
            if (satirlar.isEmpty()) continue
            var idx = -1
            for (i in satirlar.indices) {
                if (satirlar[i].contains("-->")) { idx = i; break }
            }
            if (idx < 0) continue
            val zamanParca = satirlar[idx].split("-->")
            if (zamanParca.size < 2) continue
            val bas = zaman(zamanParca[0])
            // ikinci parcada konum bilgisi olabilir: "00:00:04,000 align:start"
            val son = zaman(zamanParca[1].trim().split(" ")[0])
            if (bas < 0 || son < 0) continue
            val govde = satirlar.drop(idx + 1).joinToString("\n")
                .replace(Regex("<[^>]+>"), "")
                .trim()
            if (govde.isBlank()) continue
            cikti.add(Satir(bas, son, govde))
        }
        cikti.sortBy { it.bas }
        return cikti
    }

    fun dosyadan(yol: String): List<Satir> {
        return try {
            if (yol.startsWith("content://")) return emptyList()
            val f = File(yol)
            if (!f.isFile || f.length() > 4 * 1024 * 1024) return emptyList()
            coz(f.readText())
        } catch (t: Throwable) { emptyList() }
    }

    /** Verilen zamanda gosterilecek satir (yoksa null). */
    fun anda(satirlar: List<Satir>, ms: Long): Satir? {
        var bas = 0
        var son = satirlar.size - 1
        while (bas <= son) {
            val orta = (bas + son) / 2
            val s = satirlar[orta]
            when {
                ms < s.bas -> son = orta - 1
                ms > s.son -> bas = orta + 1
                else -> return s
            }
        }
        return null
    }
}
