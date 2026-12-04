package dev.viddown

import android.content.Context
import java.io.File

/**
 * Depolama kurallari.
 *
 * Iki kural, indirme bitince calisir:
 *  1) Ayni diziden son N bolum kalsin (Tercih.diziTut > 0 ise)
 *  2) Bos alan esigin altina dusunce en eski (yildizsiz) kayitlar silinsin
 *
 * Yildizli kayitlar hicbir zaman otomatik silinmez.
 */
object Temizlik {

    /** "Dizi 3. Bolum" / "S01E03" gibi ekleri atip dizi adini cikarir. */
    fun diziAdi(ad: String): String {
        var s = ad
        val kaliplar = listOf(
            Regex("(?i)\\bS\\d{1,2}\\s*[.·]?\\s*E\\d{1,4}\\b.*$"),
            Regex("(?i)\\b\\d{1,2}\\s*[.·]\\s*Sezon\\b.*$"),
            Regex("(?i)\\b\\d{1,4}\\s*[.·]?\\s*[Bb]ol[uü]m\\b.*$"),
            Regex("(?i)\\b[Ee]pisode\\s*\\d+.*$"),
            Regex("(?i)\\b[Bb]olum\\s*\\d+.*$"),
            Regex("(?i)\\s*[-–]\\s*\\d{1,4}\\s*$"),
            Regex("(?i)\\s*\\(\\d{1,4}\\)\\s*$"),
            Regex("(?i)\\b\\d{1,3}x\\d{1,4}\\b.*$")
        )
        kaliplar.forEach { s = s.replace(it, "") }
        s = s.replace(Regex("[\\s._\\-]+"), " ").trim().trim('.', '-', '–')
        if (s.length < 3) s = ad.take(24)
        return s.lowercase()
    }

    /** Indirme bittikten sonra cagrilir. @return silinen kayit sayisi */
    fun kur(c: Context): Int {
        var silinen = 0
        try {
            val n = Tercih.diziTut
            if (n > 0) silinen += diziKural(c, n)
            val esik = Tercih.bosEsikMb
            if (esik > 0) silinen += alanKural(c, esik.toLong())
        } catch (t: Throwable) {
            Kayit.ekle(c, "temizlik", "hata: " + (t.message ?: ""))
        }
        return silinen
    }

    /** Her dizi icin son N kayit kalsin. */
    private fun diziKural(c: Context, n: Int): Int {
        val l = Depo.oku(c)
        if (l.isEmpty()) return 0
        val gruplar = LinkedHashMap<String, MutableList<Is>>()
        l.forEach { x ->
            if (x.dosya.isBlank() || x.hata.isNotBlank()) return@forEach
            val anahtar = (x.site.ifBlank { "?" }) + "|" + diziAdi(x.ad)
            gruplar.getOrPut(anahtar) { ArrayList() }.add(x)
        }
        var sayi = 0
        for (g in gruplar.values) {
            // Depo en yeniyi basa koyar; ilk N'i tut
            for (x in g.drop(n)) {
                if (x.yildiz) continue
                if (sil(c, x)) sayi++
            }
        }
        return sayi
    }

    /** Bos alan esigin altindaysa en eski yildizsiz kayitlari siler. */
    private fun alanKural(c: Context, esikMb: Long): Int {
        var bos = Arayuz.bosAlanMb(c)
        if (bos < 0 || bos > esikMb) return 0
        var sayi = 0
        val adaylar = Depo.oku(c).filter {
            it.dosya.isNotBlank() && it.hata.isBlank() && !it.yildiz
        }.reversed()      // Depo: en yeni basta -> reversed = en eski basta
        for (x in adaylar) {
            if (bos > esikMb + 200) break
            val mb = x.mb.toLong()
            if (sil(c, x)) {
                sayi++
                bos = Arayuz.bosAlanMb(c)
                if (mb <= 0 && sayi > 50) break
            }
        }
        return sayi
    }

    private fun sil(c: Context, x: Is): Boolean {
        return try {
            Medya.sil(c, x.dosya, x.ad)
            Isler.sil(x.id)
            Depo.sil(c, x.id)
            Kayit.ekle(c, "temizlik", "silindi: " + x.ad.take(60))
            true
        } catch (t: Throwable) { false }
    }

    /** Elle: kural uygula ve sonucu dondur. */
    fun elleUygula(c: Context): String {
        val n = kur(c)
        return if (n == 0) "Silinecek kayit yok (kurallar: " + kuralMetni() + ")"
        else n.toString() + " kayit silindi · " + kuralMetni()
    }

    fun kuralMetni(): String {
        val a = if (Tercih.diziTut > 0) "dizi basina son " + Tercih.diziTut + " bolum"
        else "bolum siniri yok"
        val b = if (Tercih.bosEsikMb > 0) "bos alan " + Tercih.bosEsikMb + " MB altina dusunce"
        else "alan kurali kapali"
        return a + " · " + b
    }

    /** Toplam indirilen boyut (MB). */
    fun arsivMb(c: Context): Long = Depo.oku(c).sumOf { it.mb.toLong() }

    /** Klasordeki gercek dosya boyutu (MB). */
    fun klasorMb(c: Context): Long = try {
        val d = File(c.getExternalFilesDir("Download") ?: c.filesDir, "")
        (d.listFiles() ?: emptyArray()).filter { it.isFile }.sumOf { it.length() } / 1048576L
    } catch (t: Throwable) { 0L }
}
