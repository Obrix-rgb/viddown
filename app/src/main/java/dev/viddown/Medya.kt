package dev.viddown

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

object Medya {
    fun yayinla(c: Context, f: File): String {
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
