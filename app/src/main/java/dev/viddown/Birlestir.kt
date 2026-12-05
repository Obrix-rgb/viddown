package dev.viddown

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Video + ses parcalarini **ffmpeg olmadan** birlestirir.
 *
 * Neden: Android 10+ sistemlerde uygulama, indirdigi bir programi
 * calistiramaz (W^X). APK'ya gomulu ffmpeg bazi cihazlarda
 * `nativeLibraryDir` icinden de calismiyor; o zaman yt-dlp
 * "merging of multiple formats but ffmpeg is not installed" hatasi verip
 * indirmeyi iptal ediyordu (YouTube 720p/1080p tam olarak bunu gerektiriyor).
 *
 * Cozum: videoyu ve sesi ayri indirip Android'in kendi `MediaMuxer`'i ile
 * BIRLESTIRMEK. Yeniden kodlama yok — parcalar oldugu gibi kopyalanir, yani
 * kalite kaybi ve ek islem suresi yok.
 */
object Birlestir {

    class Sonuc(val yol: String, val hata: String) {
        val oldu: Boolean get() = hata.isBlank() && yol.isNotBlank()
    }

    private const val VARSAYILAN_BOYUT = 8 * 1024 * 1024

    fun birlestir(video: String, ses: String, hedef: String): Sonuc {
        if (!File(video).isFile) return Sonuc("", "video parcasi yok")
        if (!File(ses).isFile) return Sonuc("", "ses parcasi yok")

        var vEx: MediaExtractor? = null
        var aEx: MediaExtractor? = null
        var mux: MediaMuxer? = null
        var basladi = false
        return try {
            vEx = MediaExtractor().apply { setDataSource(video) }
            aEx = MediaExtractor().apply { setDataSource(ses) }
            val vi = izBul(vEx, "video/")
            val ai = izBul(aEx, "audio/")
            if (vi < 0) return Sonuc("", "video izi bulunamadi (kodek desteklenmiyor olabilir)")
            if (ai < 0) return Sonuc("", "ses izi bulunamadi")

            vEx.selectTrack(vi)
            aEx.selectTrack(ai)
            val vf = vEx.getTrackFormat(vi)
            val af = aEx.getTrackFormat(ai)

            val f = File(hedef)
            if (f.exists()) f.delete()
            f.parentFile?.mkdirs()

            mux = MediaMuxer(f.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            // dikey video varsa yon bilgisini koru
            try {
                val d = if (vf.containsKey(MediaFormat.KEY_ROTATION))
                    vf.getInteger(MediaFormat.KEY_ROTATION) else 0
                if (d != 0) mux.setOrientationHint(d)
            } catch (t: Throwable) { }

            val vt = mux.addTrack(vf)
            val at = mux.addTrack(af)
            mux.start()
            basladi = true

            val vn = kopyala(vEx, vt, mux, boyut(vf))
            val an = kopyala(aEx, at, mux, boyut(af))
            if (vn <= 0 && an <= 0) {
                return Sonuc("", "hic ornek yazilamadi")
            }
            mux.stop()
            basladi = false
            if (!f.isFile || f.length() <= 0) return Sonuc("", "cikti dosyasi bos")
            Sonuc(f.absolutePath, "")
        } catch (t: Throwable) {
            val m = (t.message ?: t.javaClass.simpleName ?: "hata")
            if (basladi) {
                try { mux?.stop() } catch (x: Throwable) { }
            }
            try { File(hedef).delete() } catch (x: Throwable) { }
            Sonuc("", "birlestirme: " + m.take(300))
        } finally {
            try { vEx?.release() } catch (t: Throwable) { }
            try { aEx?.release() } catch (t: Throwable) { }
            try { mux?.release() } catch (t: Throwable) { }
        }
    }

    private fun izBul(ex: MediaExtractor, tur: String): Int {
        for (i in 0 until ex.trackCount) {
            val m = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (m.startsWith(tur)) return i
        }
        return -1
    }

    private fun boyut(f: MediaFormat): Int = try {
        if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE))
            f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceIn(256 * 1024, 64 * 1024 * 1024)
        else VARSAYILAN_BOYUT
    } catch (t: Throwable) { VARSAYILAN_BOYUT }

    /** Tum ornekleri sirayla muxer'a yazar; yazilan bayt sayisini dondurur. */
    private fun kopyala(ex: MediaExtractor, iz: Int, mux: MediaMuxer, boyut: Int): Long {
        var buf = ByteBuffer.allocateDirect(boyut)
        val bilgi = MediaCodec.BufferInfo()
        var toplam = 0L
        while (true) {
            var n: Int
            try {
                n = ex.readSampleData(buf, 0)
            } catch (t: Throwable) {
                // ornek tampondan buyuk: tamponu buyutup son bir kez dene
                val yeni = ByteBuffer.allocateDirect(minOf(buf.capacity() * 2, 96 * 1024 * 1024))
                if (yeni.capacity() == buf.capacity()) throw t
                buf = yeni
                n = ex.readSampleData(buf, 0)
            }
            if (n < 0) break
            val zaman = ex.sampleTime
            bilgi.set(0, n, zaman, ex.sampleFlags)
            mux.writeSampleData(iz, buf, bilgi)
            toplam += n.toLong()
            if (!ex.advance()) break
        }
        return toplam
    }
}
