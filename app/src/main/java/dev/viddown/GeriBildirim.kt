package dev.viddown

import android.content.Context
import android.content.Intent
import android.net.Uri

/**
 * 6.15: GitHub üzerinden **hata bildirme** ve **özellik isteme**.
 *
 * GitHub'da herkese açık repolarda oturum açmaya gerek kalmadan "yeni issue"
 * formu önceden doldurulabiliyor: `issues/new?title=...&body=...&labels=...`.
 * Uygulama tarayıcıyı bu adresle açar; kullanıcı GitHub hesabıyla giriş
 * yapıp "Submit new issue" der. Sunucu/hesap gerekmez, anahtar saklamayız.
 */
object GeriBildirim {

    const val REPO = "Obrix-rgb/viddown"
    private const val TABAN = "https://github.com/Obrix-rgb/viddown/issues/new"

    /** Uygulama + cihaz bilgisi (hata/istek metnine eklenir, silebilir). */
    fun tani(c: Context): String = buildString {
        appendLine("Uygulama: viddown " + BuildConfig.VERSION_NAME +
            " (" + BuildConfig.VERSION_CODE + ")")
        appendLine("Android: " + android.os.Build.VERSION.RELEASE +
            " (SDK " + android.os.Build.VERSION.SDK_INT + ") · " +
            android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL)
        appendLine("ffmpeg: " + Yol.ffmpegMetin())
        appendLine("Boş alan: " + Arayuz.bosAlanMb(c) + " MB")
    }

    /** Son 12 olay kaydı (kısa). */
    fun olaylar(c: Context): String =
        Kayit.oku(c, 12).lines().take(12).joinToString("\n")

    /** Hata bildirimi adresi. */
    fun hataUrl(c: Context, baslik: String = "", hata: String = ""): String {
        val b = baslik.ifBlank { "Hata: " }.take(80)
        val govde = buildString {
            appendLine("### Ne oldu")
            appendLine("(kısa açıklama: hangi site, hangi adım)")
            appendLine()
            if (hata.isNotBlank()) {
                appendLine("### Hata metni")
                appendLine("```")
                appendLine(hata.take(1200))
                appendLine("```")
                appendLine()
            }
            appendLine("### Ortam (otomatik)")
            appendLine("```")
            appendLine(tani(c).trimEnd())
            val o = olaylar(c)
            if (o.isNotBlank()) {
                appendLine()
                appendLine(o)
            }
            appendLine("```")
        }
        return kur(b, govde, "bug")
    }

    /** Özellik isteği adresi. */
    fun istekUrl(c: Context, baslik: String = ""): String {
        val b = baslik.ifBlank { "İstek: " }.take(80)
        val govde = buildString {
            appendLine("### Ne istiyorsun")
            appendLine("(kısa açıklama)")
            appendLine()
            appendLine("### Neden işine yarar")
            appendLine("(isteğe bağlı)")
            appendLine()
            appendLine("### Ortam (otomatik)")
            appendLine("```")
            appendLine(tani(c).trimEnd())
            appendLine("```")
        }
        return kur(b, govde, "enhancement")
    }

    private fun kur(baslik: String, govde: String, etiket: String): String {
        return Uri.parse(TABAN).buildUpon()
            .appendQueryParameter("title", baslik)
            .appendQueryParameter("body", govde)
            .appendQueryParameter("labels", etiket)
            .build()
            .toString()
    }

    /** Tarayıcıda açar; tarayıcı yoksa adresi panoya kopyalar. */
    fun ac(c: Context, url: String) {
        try {
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            c.startActivity(i)
        } catch (t: Throwable) {
            Arayuz.kopyala(c, url, "viddown github")
            Arayuz.tost(c, "Tarayıcı açılamadı — adres kopyalandı")
        }
    }

    /** Kısa önseçim diyaloğu: başlık sorar, sonra GitHub'ı açar. */
    fun sorDialog(c: Context, hata: Boolean, oncelikliMetin: String = "") {
        val g = android.widget.EditText(c).apply {
            setSingleLine(true)
            hint = if (hata) "Kısa başlık (ör. hdfilmcehennemi'nde ses yok)"
            else "Kısa başlık (ör. sezonu tek seferde indirme)"
            textSize = 14f
        }
        android.app.AlertDialog.Builder(c)
            .setTitle(if (hata) "GitHub'a hata bildir" else "GitHub'a özellik iste")
            .setMessage(
                "Uygulama bilgisi (sürüm, Android, cihaz, son olaylar) forma " +
                    "otomatik eklenir; silebilirsin. Gönderme GitHub'da tarayıcıdan yapılır."
            )
            .setView(g)
            .setPositiveButton("GitHub'da aç") { _, _ ->
                val b = g.text.toString().trim()
                if (hata) {
                    ac(c, hataUrl(c, b, oncelikliMetin))
                } else {
                    ac(c, istekUrl(c, b))
                }
            }
            .setNeutralButton("Boş formu aç") { _, _ ->
                if (hata) ac(c, hataUrl(c)) else ac(c, istekUrl(c))
            }
            .setNegativeButton("Vazgeç", null)
            .show()
    }
}
