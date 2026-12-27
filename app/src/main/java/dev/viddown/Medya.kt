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
            safKopyalaTo(c, Uri.parse(agac), f, f.name)
        } catch (t: Throwable) { "" }
    }

    /** Verilen SAF agacina kopyalar; yeni content:// adresini dondurur. */
    fun safKopyalaTo(c: Context, agacUri: Uri, f: File, ad: String = ""): String {
        return try {
            val docId = android.provider.DocumentsContract.getTreeDocumentId(agacUri)
                ?: return ""
            val kok = android.provider.DocumentsContract
                .buildDocumentUriUsingTree(agacUri, docId) ?: return ""
            val isim = if (ad.isNotBlank()) ad else f.name
            val yeni = android.provider.DocumentsContract.createDocument(
                c.contentResolver, kok, mime(isim), isim
            ) ?: return ""
            c.contentResolver.openOutputStream(yeni)?.use { out ->
                f.inputStream().use { it.copyTo(out) }
            }
            yeni.toString()
        } catch (t: Throwable) { "" }
    }

    /** Dosyayi yeniden adlandirir; yeni yolu (veya ayni content:// adresini) dondurur. */
    fun yenidenAdlandir(c: Context, yol: String, yeniAd: String): String {
        if (yol.isBlank()) return ""
        val ad = yeniAd.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim()
        if (ad.isBlank()) return ""
        return try {
            if (yol.startsWith("content://")) {
                val v = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, ad)
                }
                c.contentResolver.update(Uri.parse(yol), v, null, null)
                yol
            } else {
                val f = File(yol)
                if (!f.isFile) return ""
                val hedef = File(f.parentFile, ad)
                if (f.absolutePath == hedef.absolutePath) return yol
                if (hedef.exists()) hedef.delete()
                if (f.renameTo(hedef)) hedef.absolutePath else ""
            }
        } catch (t: Throwable) { "" }
    }

    /**
     * Kucuk bir metin dosyasini Downloads/Viddown/Yedek icine yazar.
     * @return content:// adresi veya bos
     */
    fun metinYaz(c: Context, ad: String, metin: String, altKlasor: String = "Yedek"): String {
        return try {
            if (Build.VERSION.SDK_INT < 29) return ""
            val v = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, ad)
                put(MediaStore.MediaColumns.MIME_TYPE, "application/json")
                put(
                    MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/Viddown/" + altKlasor
                )
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = c.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v)
                ?: return ""
            c.contentResolver.openOutputStream(uri)?.use {
                it.write(metin.toByteArray(Charsets.UTF_8))
            }
            val son = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            c.contentResolver.update(uri, son, null, null)
            uri.toString()
        } catch (t: Throwable) { "" }
    }

    /** Video ile ayni adi tasiyan .srt dosyasini bulur. */
    fun altyaziBul(c: Context, videoYolu: String, kayitli: String = ""): String {
        if (kayitli.isNotBlank()) {
            if (!kayitli.startsWith("content://") && File(kayitli).isFile) return kayitli
            if (kayitli.startsWith("content://")) return kayitli
        }
        if (videoYolu.startsWith("content://")) return ""
        return try {
            val v = File(videoYolu)
            val taban = v.nameWithoutExtension
            val d = v.parentFile ?: return ""
            val adaylar = d.listFiles()?.filter {
                it.isFile && it.name.startsWith(taban) &&
                    it.name.lowercase().endsWith(".srt")
            } ?: emptyList()
            adaylar.minByOrNull { it.name.length }?.absolutePath ?: ""
        } catch (t: Throwable) { "" }
    }

    /** Gorunen dosya adi: content:// ise DISPLAY_NAME, degilse yolun son parcasi. */
    fun gorunenAd(c: Context, yol: String): String {
        if (yol.isBlank()) return ""
        if (!yol.startsWith("content://")) {
            return try { File(yol).name } catch (t: Throwable) { "" }
        }
        return try {
            c.contentResolver.query(
                Uri.parse(yol), arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                null, null, null
            )?.use { im ->
                if (im.moveToFirst()) im.getString(0) ?: "" else ""
            } ?: ""
        } catch (t: Throwable) { "" }
    }

    /** content:// kaydini yerel gecici dosyaya cevirir. */
    fun yerelKopya(c: Context, yol: String): File? {
        if (!yol.startsWith("content://")) {
            val f = File(yol)
            return if (f.isFile) f else null
        }
        return try {
            val f = File(c.cacheDir, "tasi-" + System.currentTimeMillis() + ".tmp")
            c.contentResolver.openInputStream(Uri.parse(yol))?.use { g ->
                f.outputStream().use { g.copyTo(it) }
            }
            if (f.isFile && f.length() > 0) f else null
        } catch (t: Throwable) { null }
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

    /** Yayinlanan dosyanin boyutu (bayt); bilinmiyorsa -1. */
    fun boyut(c: Context, yol: String): Long {
        if (yol.startsWith("content://")) {
            try {
                c.contentResolver.query(
                    Uri.parse(yol),
                    arrayOf(android.provider.OpenableColumns.SIZE),
                    null, null, null
                )?.use { im ->
                    if (im.moveToFirst() && !im.isNull(0)) return im.getLong(0)
                }
            } catch (t: Throwable) { }
            return -1L
        }
        return try {
            val f = File(yol)
            if (f.isFile) f.length() else -1L
        } catch (t: Throwable) { -1L }
    }

    /**
     * Uygulama ici artik dosyalari siler.
     *
     * Indirme once `Android/data/dev.viddown/files/Download` icine yazilir,
     * sonra Downloads/Viddown'a (veya secilen klasore) KOPYALANIR. Kopyalama
     * basariliysa yerel dosya artik gereksizdir; eskiden silinmedigi icin
     * ayni video iki kez yer kapliyordu.
     *
     * Burada yalnizca kayitli gecmiste `dosya` yolu olarak GECMEYEN yerel
     * dosyalar silinir; gecerli kayitlara dokunulmaz.
     *
     * @return Pair(silinen dosya sayisi, kazanilan MB)
     */
    fun temizle(c: Context): Pair<Int, Long> {
        var sayi = 0
        var bayt = 0L
        val korunacak = HashSet<String>()
        try {
            Depo.oku(c).forEach { x ->
                if (x.dosya.isNotBlank() && !x.dosya.startsWith("content://")) {
                    korunacak.add(File(x.dosya).absolutePath)
                }
                // oynatici altyaziyi yerel dosyadan okur: silinmesin
                if (x.altyazi.isNotBlank() && !x.altyazi.startsWith("content://")) {
                    korunacak.add(File(x.altyazi).absolutePath)
                }
            }
        } catch (t: Throwable) { }

        // 6.17: duraklatilmis islerin parça klasörleri KORUNUR. Eskiden
        // 6 saatten eski .tmp_ klasörü siliniyordu ve "Devam" sifirdan
        // baslamak zorunda kaliyordu.
        val korunanKlasor = HashSet<String>()
        try {
            Bekleyen.oku(c).forEach { j ->
                val d = j.optString("devam")
                if (d.isNotBlank()) korunanKlasor.add(File(d).absolutePath)
            }
        } catch (t: Throwable) { }

        val simdi = System.currentTimeMillis()
        fun sil(f: File) {
            try {
                if (!f.isFile) return
                // Devam eden indirmeye dokunma: son 10 dakikada yazilmis dosyalar,
                // .part / .ytdl uzantilari ve 0 baytlik dosyalar atlanir.
                val ad = f.name.lowercase()
                if (ad.endsWith(".part") || ad.endsWith(".ytdl") ||
                    ad.endsWith(".tmp") || f.length() <= 0L
                ) return
                if (simdi - f.lastModified() < 10 * 60 * 1000L) return
                val n = f.length()
                if (f.delete()) { sayi++; bayt += n }
            } catch (t: Throwable) { }
        }

        // Gecici indirme klasorleri: yalnizca 6 saatten eskiyse temizle.
        // (Devam eden bir filmin parcalarini silmek dosyayi bozardi.)
        fun geciciSil(f: File) {
            try {
                if (f.absolutePath in korunanKlasor) return
                if (simdi - f.lastModified() < 6L * 60 * 60 * 1000) return
                f.listFiles()?.forEach { it.delete() }
                f.delete()
            } catch (t: Throwable) { }
        }

        // 1) uygulama ici indirme klasoru (Android/data/.../files/Download)
        try {
            val kok = c.getExternalFilesDir("Download") ?: File(c.filesDir, "Download")
            kok.listFiles()?.forEach { f ->
                if (f.isDirectory) {
                    if (f.name.startsWith(".tmp_") || f.name.startsWith(".yt_") ||
                        f.name.startsWith(".alt_")
                    ) geciciSil(f)
                } else if (f.absolutePath !in korunacak) {
                    sil(f)
                }
            }
        } catch (t: Throwable) { }

        // 2) uygulama veri klasoru koku (eski surumler buraya yazmis olabilir)
        try {
            c.filesDir.listFiles()?.forEach { f ->
                if (f.isFile && (f.extension.lowercase() in MEDYA_UZANTI) &&
                    f.absolutePath !in korunacak
                ) sil(f)
                if (f.isDirectory && (f.name.startsWith(".tmp_") ||
                        f.name.startsWith(".yt_") || f.name.startsWith(".alt_"))
                ) geciciSil(f)
            }
        } catch (t: Throwable) { }

        // 3) onbellek (oynatma/onizleme artiklari)
        try {
            c.cacheDir.listFiles()?.forEach { sil(it) }
        } catch (t: Throwable) { }

        return sayi to (bayt / 1048576L)
    }

    private val MEDYA_UZANTI = setOf(
        "mp4", "mkv", "webm", "ts", "m4a", "mp3", "aac", "opus", "vtt", "srt",
        // 6.25: fotograf (Instagram/TikTok/Facebook)
        "jpg", "jpeg", "png", "webp", "gif", "avif", "heic"
    )

    /** Uygulamanin kendi icinde tuttugu medya boyutu (MB). */
    fun icBoyutMb(c: Context): Long {
        var toplam = 0L
        try {
            val kok = c.getExternalFilesDir("Download") ?: File(c.filesDir, "Download")
            kok.listFiles()?.forEach { f ->
                toplam += if (f.isDirectory) {
                    (f.listFiles() ?: emptyArray()).sumOf { it.length() }
                } else f.length()
            }
            c.filesDir.listFiles()?.forEach { f ->
                if (f.isFile && f.extension.lowercase() in MEDYA_UZANTI) toplam += f.length()
            }
        } catch (t: Throwable) { }
        return toplam / 1048576L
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
        "srt" -> "application/x-subrip"
        "vtt" -> "text/vtt"
        // 6.25: fotograf
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "webp" -> "image/webp"
        "gif" -> "image/gif"
        "avif" -> "image/avif"
        "heic" -> "image/heic"
        else -> "application/octet-stream"
    }
}
