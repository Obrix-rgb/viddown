package dev.viddown

import android.content.Context
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Dosya yollari ve **gercekten calisan** ffmpeg.
 *
 * ONEMLI (6.7): eskiden ffmpeg yolu "dosya var mi?" diye seciliyordu. Dosya
 * durup CALISTIRILAMADIGI icin yt-dlp "merging of multiple formats but ffmpeg
 * is not installed" deyip indirmeyi iptal ediyordu (YouTube 720p/1080p tam
 * olarak bunu gerektirir). Artik her aday `-version` ile denenir; sadece
 * calisan kullanilir, calismayan yol Python'a HIC verilmez.
 */
object Yol {
    @Volatile var cerez: String = ""
    @Volatile var ffmpeg: String = ""
    @Volatile var ffmpegSurum: String = ""
    @Volatile var ffmpegNot: String = ""
    @Volatile var ffmpegKaynak: String = ""      // gomulu | indirilen

    /** Gomulu ikili neden calismadi (tani ekrani icin, kisa). */
    @Volatile var gomuluHata: String = ""

    /** Son testin ham ciktisi (tani ekrani icin). */
    @Volatile var ffmpegTest: String = ""

    fun kur(c: Context) {
        cerez = File(c.filesDir, "cookies.txt").absolutePath
        ffmpeg = ""
        ffmpegSurum = ""
        ffmpegKaynak = ""
        ffmpegNot = ""

        val adaylar = ArrayList<Pair<File, String>>(3)
        adaylar.add(File(c.applicationInfo.nativeLibraryDir, "libffmpeg7.so") to "gomulu")
        adaylar.add(File(c.applicationInfo.nativeLibraryDir, "libffmpeg.so") to "gomulu")
        adaylar.add(File(File(c.filesDir, "ffmpeg"), "ffmpeg") to "indirilen")

        gomuluHata = ""
        var indirilenSilindi = false
        for ((f, kaynak) in adaylar) {
            if (!f.isFile || f.length() < 1048576L) continue
            if (testOnbellek(c, f)) {
                ffmpeg = f.absolutePath
                ffmpegKaynak = kaynak
                ffmpegSurum = surumAyikla(ffmpegTest)
                ffmpegNot = ""
                if (kaynak == "gomulu") {
                    // calismayan eski indirme varsa 49 MB'i bosa tutma
                    try {
                        val eski = File(File(c.filesDir, "ffmpeg"), "ffmpeg")
                        if (eski.isFile && !testOnbellek(c, eski)) eski.delete()
                    } catch (t: Throwable) { }
                }
                return
            }
            if (kaynak == "indirilen") {
                try { f.delete() } catch (t: Throwable) { }
                indirilenSilindi = true
            } else if (gomuluHata.isBlank()) {
                // testOnbellek() basarisizlikta ffmpegTest'i doldurur (test ciktisi)
                gomuluHata = ffmpegTest.take(200).replace("\n", " ").ifBlank { "hata" }
            }
        }
        ffmpegNot = when {
            gomuluHata.isNotBlank() && indirilenSilindi ->
                "gomulu ve indirilen ikili bu cihazda calistirilamiyor (Android kisiti)"
            gomuluHata.isNotBlank() -> "gomulu ffmpeg calistirilamadi: " + gomuluHata
            indirilenSilindi -> "indirilen ffmpeg calistirilamadi (Android kisiti) · silindi"
            else -> "yok"
        }
    }

    /** Ayni dosya icin test sonucunu diske de yaz (her acilista beklemesin). */
    private fun testOnbellek(c: Context, f: File): Boolean {
        val anahtar = f.absolutePath + ":" + f.length() + ":" + f.lastModified()
        val h = f.absolutePath.hashCode()
        val sp = c.getSharedPreferences("ff_cache", Context.MODE_PRIVATE)
        if (sp.getString("k_$h", "") == anahtar) {
            ffmpegTest = sp.getString("t_$h", "") ?: ""
            return sp.getBoolean("v_$h", false)
        }
        val (ok, _) = test(f)
        sp.edit().putString("k_$h", anahtar).putBoolean("v_$h", ok)
            .putString("t_$h", ffmpegTest.take(300)).apply()
        return ok
    }

    /** Bir ikiliyi gercekten calistirir: (calisti mi, cikti/hata metni). */
    fun test(f: File): Pair<Boolean, String> {
        return try {
            if (!f.isFile) {
                ffmpegTest = "dosya yok"
                return false to "dosya yok"
            }
            val p = ProcessBuilder(f.absolutePath, "-version")
                .redirectErrorStream(true).start()
            val metin = try {
                p.inputStream.bufferedReader().use { it.readText() }
            } catch (t: Throwable) { "" }
            val bitti = p.waitFor(20, TimeUnit.SECONDS)
            if (!bitti) {
                try { p.destroyForcibly() } catch (t: Throwable) { }
                ffmpegTest = "zaman asimi (20 sn)"
                false to "zaman asimi"
            } else {
                val kod = p.exitValue()
                val ok = kod == 0 && metin.contains("ffmpeg version")
                ffmpegTest = metin.take(900)
                ok to (if (ok) metin.take(200) else "cikis $kod: " + metin.take(180))
            }
        } catch (t: Throwable) {
            val m = (t.message ?: t.javaClass.simpleName ?: "hata")
            ffmpegTest = m
            false to m
        }
    }

    private fun surumAyikla(metin: String): String {
        return try {
            val m = Regex("ffmpeg version (\\S+)").find(metin)
            val s = (m?.groupValues?.get(1) ?: "").removeSuffix("-static")
            s.ifBlank { "var" }
        } catch (t: Throwable) { "var" }
    }

    /** Ayarlar ekrani icin kisa durum metni. */
    fun ffmpegMetin(): String {
        if (ffmpeg.isBlank()) {
            return when {
                gomuluHata.isNotBlank() || ffmpegNot.contains("Android") ->
                    "yok · bu cihazda calistirilamiyor (Android kisiti); " +
                        "birlestirme MediaMuxer ile yapiliyor"
                ffmpegNot.isNotBlank() -> "yok · " + ffmpegNot
                else -> "yok"
            }
        }
        return ffmpegSurum.ifBlank { "var" } + " (" + ffmpegKaynak + ")" +
            (if (ffmpegNot.isNotBlank()) " · " + ffmpegNot else "")
    }
}

class PyProgress(
    val f: (Double, Double, Double, Double, Int, String) -> Unit
) {
    fun onProgress(pct: Double, mb: Double, toplam: Double, hiz: Double, eta: Int, asama: String) {
        try { f(pct, mb, toplam, hiz, eta, asama) } catch (t: Throwable) { }
    }
}
