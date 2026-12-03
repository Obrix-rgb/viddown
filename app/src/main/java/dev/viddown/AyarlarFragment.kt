package dev.viddown

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import java.io.File

class AyarlarFragment : Fragment(R.layout.fragment_ayarlar) {

    override fun onViewCreated(v: View, s: Bundle?) {
        val ctx = requireContext()
        Yol.kur(ctx)
        val cerez = v.findViewById<EditText>(R.id.cerez)
        val cf = File(ctx.filesDir, "cookies.txt")
        if (cf.isFile) cerez.setText(cf.readText())

        v.findViewById<View>(R.id.cerezKaydet).setOnClickListener {
            val t = cerez.text.toString().trim()
            try {
                if (t.isEmpty()) {
                    cf.delete()
                    Arayuz.tost(ctx, "Cerez silindi")
                } else {
                    cf.writeText(t)
                    cf.setReadable(false, false)
                    cf.setReadable(true, true)
                    Arayuz.tost(ctx, "Cerez kaydedildi (" + t.length + " bayt)")
                }
                Yol.kur(ctx)
            } catch (e: Throwable) {
                Arayuz.tost(ctx, "Yazilamadi: " + (e.message ?: ""))
            }
        }

        v.findViewById<View>(R.id.klasor).setOnClickListener {
            val d = File(ctx.getExternalFilesDir("Download") ?: ctx.filesDir, "")
                .apply { mkdirs() }
            try {
                val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".fd", d)
                startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(u, "resource/folder")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            } catch (e: Throwable) {
                Arayuz.tost(ctx, d.absolutePath)
            }
        }

        val kaza = v.findViewById<TextView>(R.id.kaza)
        val kazaSil = v.findViewById<View>(R.id.kazaSil)
        fun kazaYenile() {
            val k = Kaza.oku(ctx)
            kaza.text = if (k.isBlank()) "Kayitli hata yok." else k
            kazaSil.visibility = if (k.isBlank()) View.GONE else View.VISIBLE
        }
        kazaYenile()
        kazaSil.setOnClickListener {
            Kaza.sil(ctx)
            kazaYenile()
            Arayuz.tost(ctx, "Silindi")
        }

        v.findViewById<View>(R.id.taniPaylas).setOnClickListener {
            Arayuz.taniPaylas(ctx, "viddown tani")
        }

        val ff = File(ctx.applicationInfo.nativeLibraryDir, "libffmpeg.so").isFile
        v.findViewById<TextView>(R.id.hakkinda).text = buildString {
            appendLine("viddown " + BuildConfig.VERSION_NAME)
            appendLine()
            appendLine("Aktarim: /Android/data/dev.viddown/files/Download")
            appendLine("Tamamlananlar ayrica Downloads/Viddown klasorune kopyalanir.")
            appendLine()
            appendLine(
                if (ff) "ffmpeg: var (ayri ses birlestirilebilir)"
                else "ffmpeg: yok - sesi ayri HLS akislari birlestirilemez"
            )
            appendLine("yt-dlp: var")
            appendLine()
            append("Desteklenmeyen: DRM korumali servisler (Netflix, Exxen, BluTV).")
        }
    }
}
