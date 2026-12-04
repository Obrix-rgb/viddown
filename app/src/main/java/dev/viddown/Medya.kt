package dev.viddown

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

object Medya {
    /** Kullanici tarafindan secilen klasor (SAF). */
    @Volatile var agac: String = ""

    /** SAF klasorune kopyalar. */
    fun safKopyala(c: Context, f: File): String {
        if (agac.isBlank()) return ""
        return try {
            val agacUri = Uri.parse(agac) ?: return ""
            val docId = android.provider.DocumentsContract.getTreeDocumentId(agacUri)
                ?: return ""
            val kok = android.provider.DocumentsContract
                .buildDocumentUriUsingTree(agacUri, docId) ?: return ""
            val yeni = android.provider.DocumentsContract.createDocument(
                c.contentResolver, kok, "video/*", f.name
            ) ?: return ""
            c.contentResolver.openOutputStream(yeni)?.use { out ->
                f.inputStream().use { it.copyTo(out) }
            }
            yeni.toString()
        } catch (t: Throwable) { "" }
    }

    fun yayinla(c: Context, f: File): String {
        val saf = safKopyala(c, f)
        if (saf.isNotBlank()) return saf
        if (Build.VERSION.SDK_INT < 29) return ""
        if (!f.isFile) return ""
        return try {
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
                put(MediaStore.MediaColumns.MIME_TYPE, mime(f.name))
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/Viddown"
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
                ?: return ""
            c.contentResolver.openOutputStream(uri)?.use { out ->
                f.inputStream().use { it.copyTo(out) }
            }
            val son = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            c.contentResolver.update(uri, son, null, null)
            uri.toString()
        } catch (t: Throwable) { "" }
    }

    /** Dosyayi cihazdan siler: content:// ise MediaStore, degilse disk. */
    fun sil(c: Context, yol: String, ad: String = ""): Boolean {
        var oldu = false
        try {
            if (yol.startsWith("content://")) {
                val n = c.contentResolver.delete(Uri.parse(yol), null, null)
                oldu = n > 0
            } else if (yol.isNotBlank()) {
                val f = File(yol)
                if (f.isFile) oldu = f.delete()
            }
        } catch (t: Throwable) { }
        // aktarim klasorundeki kopya
        try {
            val d = c.getExternalFilesDir("Download")
            if (d != null && ad.isNotBlank()) {
                val guvenli = ad.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim()
                d.listFiles()?.forEach { f ->
                    if (f.isFile && (f.name == guvenli || f.nameWithoutExtension == guvenli ||
                            f.name.startsWith(guvenli.take(40)))
                    ) {
                        if (f.delete()) oldu = true
                    }
                }
            }
        } catch (t: Throwable) { }
        // MediaStore kaydini da temizle (yetim dosya kalmasin)
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29 && ad.isNotBlank()) {
                val sec = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                c.contentResolver.delete(
                    sec,
                    MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?",
                    arrayOf("%" + ad.take(40) + "%")
                )
            }
        } catch (t: Throwable) { }
        return oldu
    }

    fun mime(ad: String): String = when (ad.substringAfterLast(".").lowercase()) {
        "mp4", "m4v" -> "video/mp4"
        "ts" -> "video/mp2t"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "m4a", "aac" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "opus", "ogg" -> "audio/ogg"
        else -> "application/octet-stream"
    }
}
