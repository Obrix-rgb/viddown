package dev.viddown

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Olay kaydi: indirme basladi/bitti/hata, guncelleme, vb. */
object Kayit {
    private const val DOSYA = "olay.log"
    private const val EN_FAZLA = 400

    private fun dosya(c: Context) = File(c.filesDir, DOSYA)

    @Synchronized
    fun ekle(c: Context, etiket: String, mesaj: String) {
        try {
            val f = dosya(c)
            val satir = "%s  [%s]  %s\n".format(
                SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date()),
                etiket, mesaj.replace("\n", " ").take(400)
            )
            // dosya cok buyurse basta kirp
            if (f.isFile && f.length() > 200_000) {
                val satirlar = f.readLines().takeLast(EN_FAZLA)
                f.writeText(satirlar.joinToString("\n") + "\n")
            }
            f.appendText(satir)
        } catch (t: Throwable) { }
    }

    fun oku(c: Context, adet: Int = 120): String {
        return try {
            val f = dosya(c)
            if (!f.isFile) "" else f.readLines().takeLast(adet).reversed().joinToString("\n")
        } catch (t: Throwable) { "" }
    }

    fun sil(c: Context) {
        try { dosya(c).delete() } catch (t: Throwable) { }
    }

    /** Tum teshis verisi: ayarlar + sniffer + olaylar + cokme. */
    fun tani(c: Context): String = buildString {
        appendLine("viddown " + BuildConfig.VERSION_NAME)
        appendLine("Android " + android.os.Build.VERSION.SDK_INT +
            " · " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL)
        appendLine("yt-dlp: " + (Tercih.ytDlpSurum.ifBlank { "?" }))
        appendLine("ffmpeg: " + if (Yol.ffmpeg.isNotBlank()) "var" else "yok")
        appendLine("cerez: " + if (Yol.cerez.isNotBlank() && File(Yol.cerez).isFile) "var" else "yok")
        appendLine("paralel: " + Tercih.paralel + " · hiz: " +
            (if (Tercih.hizSiniriKb == 0) "sinirsiz" else Tercih.hizSiniriKb.toString() + " KB/s"))
        appendLine("reklam: " + (if (Engel.acik) "acik (" + Engel.sayi() + ")" else "kapali"))
        appendLine("bos alan: " + Arayuz.bosAlanMb(c) + " MB")
        appendLine()
        appendLine("--- akislar (" + Sniffer.sayi() + ") ---")
        Sniffer.list().take(30).forEach { appendLine(it.kaynak + " | " + it.url.take(200)) }
        appendLine()
        appendLine("--- istekler (" + Sniffer.hamSayi() + ") ---")
        Sniffer.hamListe().take(60).forEach { appendLine(it.tip + " | " + it.url.take(200)) }
        appendLine()
        appendLine("--- olaylar ---")
        appendLine(oku(c, 60))
        appendLine()
        appendLine("--- cokme ---")
        appendLine(Kaza.oku(c).take(2000))
    }
}
