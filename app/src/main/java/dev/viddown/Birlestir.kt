package dev.viddown

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer

/**
 * Video + ses (veya sadece ses) parcalarini **ffmpeg olmadan** birlestirir.
 *
 * Neden: Android 10+ uygulamanin indirdigi bir programi calistirmasini
 * engelliyor (W^X). APK'ya gomulu ffmpeg bazi cihazlarda nativeLibraryDir
 * icinden de calismiyor; o zaman yt-dlp "merging of multiple formats but
 * ffmpeg is not installed" deyip indirmeyi iptal ediyordu.
 *
 * KRITIK (6.9): eskiden her hata "Error during stop(), muxer would have
 * stopped already" olarak doniyordu. Sebep: MediaMuxer'da tek bir ornek
 * reddedilince (kodek desteklenmiyor / tampon kucuk / zaman damgasi geri
 * gidiyor) muxer kilitleniyor, sonra stop() ayri bir hata firlatiyor ve
 * asil sebep kayboluyordu. Artik:
 *   1. zaman damgalari normalize edilir (ilk ornek 0, geri gidenler atlanir)
 *   2. kodek destegi ONCEDEN kontrol edilir (mp4a/avc1/hevc...)
 *   3. hata olursa muxer birakilir ve **TS birlestirme** yedegine dusulur:
 *      iki MPEG-TS dosyasi bayt bayt eklenir — gecerli, sesli, oynatilabilir.
 */
object Birlestir {

    class Sonuc(val yol: String, val hata: String, val yedek: Boolean = false) {
        val oldu: Boolean get() = hata.isBlank() && yol.isNotBlank()
    }

    private const val VARSAYILAN_BOYUT = 8 * 1024 * 1024

    /** MP4/M4A konteynerine yazilabilen kodekler. */
    private val VIDEO_OK = setOf("video/avc", "video/hevc", "video/mp4v-es", "video/av01")
    private val AUDIO_OK = setOf("audio/mp4a-latm", "audio/opus", "audio/flac", "audio/ac3",
        "audio/eac3")

    // ------------------------------------------------ genel giris

    /**
     * Iki parcayi birlestirir. Cikti uzantisi basarisizlikla degisebilir
     * (`hedef` "x.mp4" ise yedek yol "x.ts" olur).
     */
    fun birlestir(video: String, ses: String, hedef: String): Sonuc {
        val vF = File(video)
        val aF = File(ses)
        val vVar = vF.isFile && vF.length() > 0
        val aVar = aF.isFile && aF.length() > 0
        if (!vVar && !aVar) return Sonuc("", "parca dosyalari yok")
        // yalnizca ses
        if (!vVar) return sesPaketle(aF.absolutePath, hedef)

        // 1) MP4 konteynerine yazmayi dene
        val muxHedef = hedef
        val r = mux(vF.absolutePath, if (aVar) aF.absolutePath else "", muxHedef)
        if (r.oldu) return r

        // 2) Yedek: TS birlestirme ARTIK Python'da yapilir (bkz. DownloadService).
        //    Burada iki dosyayi bayt bayt eklemek SESI KAYBETTIRIYORDU
        //    (oynaticilar ilk programi acar) — o yuzden yapmiyoruz.
        if (!aVar && tsMi(vF)) {
            val tsHedef = hedef.removeSuffix(".mp4") + ".ts"
            return try {
                val f = File(tsHedef)
                if (f.exists()) f.delete()
                vF.copyTo(f, overwrite = true)
                Sonuc(f.absolutePath, "", yedek = true)
            } catch (t: Throwable) {
                Sonuc("", r.hata)
            }
        }
        return Sonuc("", r.hata)
    }

    /** Sadece ses parcasini m4a'ya paketler; olmazsa TS olarak birakir. */
    private fun sesPaketle(ses: String, hedef: String): Sonuc {
        val r = mux("", ses, hedef)
        if (r.oldu) return r
        val src = File(ses)
        if (tsMi(src)) {
            val tsHedef = hedef.removeSuffix(".mp4").removeSuffix(".m4a") + ".aac.ts"
            return try {
                val f = File(tsHedef)
                if (f.exists()) f.delete()
                src.copyTo(f, overwrite = true)
                Sonuc(f.absolutePath, "", yedek = true)
            } catch (t: Throwable) {
                Sonuc("", r.hata)
            }
        }
        return Sonuc("", r.hata)
    }

    /**
     * Tek dosyadaki tum izleri (video+ses) MP4'e remux eder.
     *
     * DUZELTME (6.12): eski surumde izler SIRAYLA okunuyordu. Bir izin sonuna
     * gelindiginde extractor'in okuma konumu dosyanin sonunda kaliyor, ikinci
     * iz (ses) hic okunmuyordu. Muxer'a ses izi eklenip ornek yazilmadigi icin
     * stop() patliyor ve dosya .ts olarak kaliyordu ("MP4 sectim, .ts indi").
     * Artik tum izler birlikte secilir, ornekler gelis sirasina gore
     * (sampleTrackIndex) yazilir.
     */
    fun remux(girdi: String, hedef: String): Sonuc {
        val a = remuxDene(girdi, hedef, zamanDuzelt = false)
        if (a.oldu) return a
        val b = remuxDene(girdi, hedef, zamanDuzelt = true)
        if (b.oldu) return b
        return Sonuc("", a.hata + " | " + b.hata)
    }

    private fun remuxDene(girdi: String, hedef: String, zamanDuzelt: Boolean): Sonuc {
        val f = File(girdi)
        if (!f.isFile || f.length() == 0L) return Sonuc("", "girdi yok")
        var ex: MediaExtractor? = null
        var mux: MediaMuxer? = null
        var basladi = false
        try {
            val exx = MediaExtractor().apply { setDataSource(girdi) }
            ex = exx
            val izler = ArrayList<Pair<Int, MediaFormat>>()
            for (i in 0 until exx.trackCount) {
                val mf = try { exx.getTrackFormat(i) } catch (t: Throwable) { continue }
                val mime = mf.getString(MediaFormat.KEY_MIME) ?: ""
                when {
                    mime.startsWith("video/") && mime in VIDEO_OK -> izler.add(i to mf)
                    mime.startsWith("audio/") && mime in AUDIO_OK -> izler.add(i to mf)
                }
            }
            if (izler.isEmpty()) return Sonuc("", "MP4'e yazilabilir iz yok")

            val h = File(hedef)
            h.parentFile?.mkdirs()
            if (h.exists()) h.delete()
            val mxx = MediaMuxer(h.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            mux = mxx

            val eslesme = HashMap<Int, Int>()
            var enBuyuk = 1024 * 1024
            for ((i, mf) in izler) {
                eslesme[i] = mxx.addTrack(mf)
                exx.selectTrack(i)
                enBuyuk = maxOf(enBuyuk, boyut(mf))
            }
            mxx.start()
            basladi = true

            var buf = ByteBuffer.allocateDirect(enBuyuk)
            val bilgi = MediaCodec.BufferInfo()
            val taban = HashMap<Int, Long>()
            val sonZ = HashMap<Int, Long>()
            val sayi = HashMap<Int, Int>()
            var toplam = 0L
            while (true) {
                var n: Int
                try {
                    n = exx.readSampleData(buf, 0)
                } catch (t: Throwable) {
                    val yeni = try {
                        ByteBuffer.allocateDirect(minOf(buf.capacity() * 2, 96 * 1024 * 1024))
                    } catch (e: Throwable) { buf }
                    if (yeni.capacity() == buf.capacity()) {
                        return Sonuc("", "ornek tampona sigmadi (" + buf.capacity() + ")")
                    }
                    buf = yeni
                    continue
                }
                if (n < 0) break
                val ti = exx.sampleTrackIndex
                val cikis = eslesme[ti]
                if (cikis != null) {
                    val z0 = exx.sampleTime
                    if (!taban.containsKey(ti)) {
                        taban[ti] = z0
                        sonZ[ti] = -1L
                    }
                    var z = z0 - (taban[ti] ?: 0L)
                    if (z < 0) z = 0
                    if (zamanDuzelt) {
                        val onceki = sonZ[ti] ?: -1L
                        if (z <= onceki) z = onceki + 1
                    }
                    sonZ[ti] = z
                    bilgi.set(0, n, z, exx.sampleFlags)
                    try {
                        mxx.writeSampleData(cikis, buf, bilgi)
                    } catch (t: Throwable) {
                        return Sonuc(
                            "", "ornek yazilamadi: " +
                                (t.message ?: t.javaClass.simpleName) +
                                " (iz " + ti + ", #" + (sayi[ti] ?: 0) + ")"
                        )
                    }
                    toplam += n.toLong()
                    sayi[ti] = (sayi[ti] ?: 0) + 1
                }
                if (!exx.advance()) break
            }
            if (toplam <= 0) return Sonuc("", "hic ornek yazilamadi")
            for ((i, _) in izler) {
                if ((sayi[i] ?: 0) == 0) return Sonuc("", "iz bos kaldi: " + i)
            }
            mxx.stop()
            basladi = false
            if (!h.isFile || h.length() <= 0) return Sonuc("", "cikti bos")
            return Sonuc(h.absolutePath, "")
        } catch (t: Throwable) {
            return Sonuc("", "remux: " + (t.message ?: t.javaClass.simpleName).take(200))
        } finally {
            if (basladi) { try { mux?.stop() } catch (x: Throwable) { } }
            try { ex?.release() } catch (t: Throwable) { }
            try { mux?.release() } catch (t: Throwable) { }
            try {
                val h = File(hedef)
                if (h.isFile && h.length() <= 0) h.delete()
            } catch (t: Throwable) { }
        }
    }

    /** MPEG-TS mi? (ilk bayt 0x47 ve 188'in katlarinda tekrar ediyor) */
    private fun tsMi(f: File): Boolean {
        return try {
            RandomAccessFile(f, "r").use { raf ->
                val n = minOf(f.length(), 188L * 6).toInt()
                if (n < 188) return false
                val b = ByteArray(n)
                raf.readFully(b)
                if (b[0] != 0x47.toByte()) return false
                var ok = 0
                var i = 0
                while (i + 188 < n) {
                    if (b[i] == 0x47.toByte()) ok++
                    i += 188
                }
                ok >= 3
            }
        } catch (t: Throwable) { false }
    }

    /** MPEG-TS dosyalarini bayt bayt birlestirir (gecerli tek TS uretir). */
    fun tsBirlestir(parcalar: List<File>, hedef: String): Sonuc {
        return try {
            val f = File(hedef)
            f.parentFile?.mkdirs()
            if (f.exists()) f.delete()
            FileOutputStream(f).use { out ->
                for (p in parcalar) {
                    if (!p.isFile || p.length() == 0L) continue
                    p.inputStream().use { it.copyTo(out, 1 shl 20) }
                }
            }
            if (!f.isFile || f.length() == 0L) Sonuc("", "birlestirilen dosya bos")
            else Sonuc(f.absolutePath, "")
        } catch (t: Throwable) {
            Sonuc("", "ts birlestirme: " + (t.message ?: t.javaClass.simpleName).take(200))
        }
    }

    // ------------------------------------------------ MediaMuxer

    private fun mux(video: String, ses: String, hedef: String): Sonuc {
        var vEx: MediaExtractor? = null
        var aEx: MediaExtractor? = null
        var mux: MediaMuxer? = null
        var basladi = false
        var kismi = ""
        try {
            if (video.isNotBlank()) {
                vEx = MediaExtractor().apply { setDataSource(video) }
            }
            if (ses.isNotBlank()) {
                aEx = MediaExtractor().apply { setDataSource(ses) }
            }
            val vi = if (vEx != null) izBul(vEx, "video/") else -1
            val ai = if (aEx != null) izBul(aEx, "audio/") else -1
            if (vEx != null && vi < 0) return Sonuc("", "video izi yok (TS icinde bulunamadi)")
            if (aEx != null && ai < 0) return Sonuc("", "ses izi yok (TS icinde bulunamadi)")

            val vf = if (vi >= 0) vEx!!.getTrackFormat(vi) else null
            val af = if (ai >= 0) aEx!!.getTrackFormat(ai) else null
            if (vf == null && af == null) return Sonuc("", "iz bulunamadi")

            // kodek destegi: MP4'e yazilamayan kodek varsa hemen yedege dus
            val vm = vf?.getString(MediaFormat.KEY_MIME) ?: ""
            val am = af?.getString(MediaFormat.KEY_MIME) ?: ""
            if (vm.isNotBlank() && vm !in VIDEO_OK) {
                return Sonuc("", "video kodegi MP4'e yazilamiyor: $vm")
            }
            if (am.isNotBlank() && am !in AUDIO_OK) {
                return Sonuc("", "ses kodegi MP4'e yazilamiyor: $am")
            }

            if (vi >= 0) vEx!!.selectTrack(vi)
            if (ai >= 0) aEx!!.selectTrack(ai)

            val f = File(hedef)
            f.parentFile?.mkdirs()
            if (f.exists()) f.delete()

            mux = MediaMuxer(f.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            try {
                val d = if (vf != null && vf.containsKey(MediaFormat.KEY_ROTATION))
                    vf.getInteger(MediaFormat.KEY_ROTATION) else 0
                if (d != 0) mux.setOrientationHint(d)
            } catch (t: Throwable) { }

            val vt = if (vf != null) mux.addTrack(vf) else -1
            val at = if (af != null) mux.addTrack(af) else -1
            mux.start()
            basladi = true

            // Zaman damgalari: her izin ilk ornegi 0'a cekilir, geri giden
            // ornekler atlanir. (TS'ten gelen damgalar 0'dan baslamayabilir;
            // MediaMuxer bunu reddedip "muxer would have stopped already" verir.)
            var vn = 0L
            var an = 0L
            val vBas = if (vi >= 0) vEx!!.sampleTime else 0L
            if (vi >= 0) {
                val s = kopyala(vEx!!, vt, mux, boyut(vf!!), vBas)
                vn = s.first
                kismi = s.second
                if (s.second.isNotBlank()) return Sonuc("", s.second)
            }
            if (ai >= 0) {
                val aBas = aEx!!.sampleTime
                val s = kopyala(aEx!!, at, mux, boyut(af!!), aBas)
                an = s.first
                if (s.second.isNotBlank()) return Sonuc("", s.second)
            }
            if (vn <= 0 && an <= 0) return Sonuc("", "hic ornek yazilamadi")

            try {
                mux.stop()
            } catch (t: Throwable) {
                return Sonuc("", "stop: " + (t.message ?: "bilinmeyen"))
            }
            basladi = false
            if (!f.isFile || f.length() <= 0) return Sonuc("", "cikti dosyasi bos")
            return Sonuc(f.absolutePath, "")
        } catch (t: Throwable) {
            val m = t.message ?: t.javaClass.simpleName ?: "hata"
            if (kismi.isNotBlank()) return Sonuc("", kismi)
            return Sonuc("", "mux: " + m.take(220))
        } finally {
            if (basladi) {
                try { mux?.stop() } catch (x: Throwable) { }
            }
            try { vEx?.release() } catch (t: Throwable) { }
            try { aEx?.release() } catch (t: Throwable) { }
            try { mux?.release() } catch (t: Throwable) { }
            // basarisiz/yarim cikti birakma
            try {
                val f = File(hedef)
                if (f.isFile && f.length() <= 0) f.delete()
            } catch (t: Throwable) { }
        }
    }

    private fun izBul(ex: MediaExtractor, tur: String): Int {
        for (i in 0 until ex.trackCount) {
            val m = try {
                ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: ""
            } catch (t: Throwable) { "" }
            if (m.startsWith(tur)) return i
        }
        return -1
    }

    private fun boyut(f: MediaFormat): Int = try {
        if (f.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE))
            f.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE).coerceIn(256 * 1024, 64 * 1024 * 1024)
        else VARSAYILAN_BOYUT
    } catch (t: Throwable) { VARSAYILAN_BOYUT }

    /**
     * Ornekleri yazar. (yazilan, hata) dondurur — hata bos ise basarili.
     * llk ornek zamani [bas]'a gore 0'a cekilir; geri giden damgalar atlanir.
     */
    private fun kopyala(
        ex: MediaExtractor, iz: Int, mux: MediaMuxer, boyut: Int, bas: Long
    ): Pair<Long, String> {
        var buf = ByteBuffer.allocateDirect(boyut)
        val bilgi = MediaCodec.BufferInfo()
        var toplam = 0L
        var son = -1L
        var ornek = 0
        while (true) {
            var n: Int
            try {
                n = ex.readSampleData(buf, 0)
            } catch (t: Throwable) {
                val yeni = try {
                    ByteBuffer.allocateDirect(minOf(buf.capacity() * 2, 96 * 1024 * 1024))
                } catch (e: Throwable) { buf }
                if (yeni.capacity() == buf.capacity()) {
                    return Pair(toplam, "ornek tampona sigmadi (" + buf.capacity() + ")")
                }
                buf = yeni
                try {
                    n = ex.readSampleData(buf, 0)
                } catch (e: Throwable) {
                    return Pair(toplam, "ornek okunamadi: " + (e.message ?: ""))
                }
            }
            if (n < 0) break
            var z = ex.sampleTime - bas
            if (z < 0) z = 0
            // 6.20: Eskiden z <= son olan kareler ATILIYORDU. B-kareli
            // akista (YouTube H.264) MediaExtractor ornekleri kodlama
            // sirasinda PTS ile verir; PTS dizisi artan olmadigi icin
            // karelerin ~%45'i eleniyor ve bozuk mp4 olusuyordu. Artik
            // MediaMuxer'in istedigi ARTAN damga zorlanir, kare atilmaz.
            if (z <= son) z = son + 1
            son = z
            bilgi.set(0, n, z, ex.sampleFlags)
            try {
                mux.writeSampleData(iz, buf, bilgi)
            } catch (t: Throwable) {
                return Pair(
                    toplam,
                    "ornek yazilamadi: " + (t.message ?: t.javaClass.simpleName) +
                        " (#" + ornek + ")"
                )
            }
            toplam += n.toLong()
            ornek++
            if (!ex.advance()) break
        }
        return Pair(toplam, "")
    }
}
