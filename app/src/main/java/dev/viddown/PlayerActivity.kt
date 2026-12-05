package dev.viddown

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.MediaController
import android.widget.TextView
import android.widget.VideoView
import androidx.core.content.FileProvider
import java.io.File

/** Yerel oynatici: hiz, 10 sn atlama, altyazi, arka planda ses. */
class PlayerActivity : Activity() {

    private lateinit var video: VideoView
    private lateinit var hizDugme: TextView
    private lateinit var altyaziDugme: TextView
    private lateinit var altyaziKutu: TextView
    private var hizlar = floatArrayOf(1f, 1.25f, 1.5f, 2f, 0.75f)
    private var hizIndeks = 0

    private var satirlar: List<Altyazi.Satir> = emptyList()
    private var altyaziAcik = true
    private val ui = Handler(Looper.getMainLooper())
    private val tik = object : Runnable {
        override fun run() {
            altyaziCiz()
            ui.postDelayed(this, 250)
        }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val yol = intent.getStringExtra("yol") ?: run { finish(); return }
        val kayitliAltyazi = intent.getStringExtra("altyazi") ?: ""

        val kok = FrameLayout(this).apply { setBackgroundColor(0xFF000000.toInt()) }

        video = VideoView(this)
        kok.addView(video, FrameLayout.LayoutParams(-1, -1))

        val mc = MediaController(this)
        mc.setAnchorView(video)
        video.setMediaController(mc)

        val uri: Uri = if (yol.startsWith("content://")) Uri.parse(yol)
        else FileProvider.getUriForFile(this, packageName + ".fd", File(yol))
        video.setVideoURI(uri)

        // Altyazi katmani (VideoView'in ustunde, kontrollerin altinda)
        altyaziKutu = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 15f
            gravity = Gravity.CENTER
            setShadowLayer(4f, 0f, 2f, 0xFF000000.toInt())
            setPadding(dp(16), dp(6), dp(16), dp(6))
            visibility = View.GONE
            setBackgroundColor(0x66000000)
        }
        kok.addView(
            altyaziKutu,
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                bottomMargin = dp(96)
                marginStart = dp(12)
                marginEnd = dp(12)
            }
        )

        // ust bar
        val ust = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val geri = dugme("‹ Kapat", { finish() })
        ust.addView(geri, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        val spat = View(this)
        ust.addView(spat, LinearLayout.LayoutParams(0, 1, 1f))

        hizDugme = dugme("1x", { })
        hizDugme.setOnClickListener {
            hizIndeks = (hizIndeks + 1) % hizlar.size
            val h = hizlar[hizIndeks]
            hizDugme.text = if (h == h.toInt().toFloat()) "${h.toInt()}x" else "${h}x"
            try {
                val alan = VideoView::class.java.getDeclaredField("mMediaPlayer")
                alan.isAccessible = true
                val mp = alan.get(video) as? android.media.MediaPlayer
                if (mp != null) {
                    mp.playbackParams = mp.playbackParams.setSpeed(h)
                } else {
                    Arayuz.tost(this, "Hiz desteklenmiyor")
                }
            } catch (t: Throwable) {
                Arayuz.tost(this, "Hiz desteklenmiyor")
            }
            if (!video.isPlaying) video.start()
        }
        ust.addView(hizDugme, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })

        val geri10 = dugme("−10 sn", {
            video.seekTo((video.currentPosition - 10000).coerceAtLeast(0))
        })
        val ileri10 = dugme("+10 sn", {
            video.seekTo((video.currentPosition + 10000).coerceAtMost(video.duration))
        })
        ust.addView(geri10, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        ust.addView(ileri10, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })

        // altyazi dosyasi: kayitli yol, yoksa video adiyla ayni .srt
        val srt = Medya.altyaziBul(this, yol, kayitliAltyazi)
        if (srt.isNotBlank()) satirlar = Altyazi.dosyadan(srt)

        altyaziDugme = dugme("CC", {
            if (satirlar.isEmpty()) {
                Arayuz.tost(this, "Altyazi dosyasi bulunamadi (.srt)")
            } else {
                altyaziAcik = !altyaziAcik
                altyaziKutu.visibility = View.GONE
                Arayuz.tost(this, if (altyaziAcik) "Altyazi acik" else "Altyazi kapali")
            }
        })
        altyaziDugme.setOnLongClickListener {
            // farkli altyazi dosyasi sec
            altyaziSor(yol)
            true
        }
        altyaziDugme.visibility = if (satirlar.isEmpty()) View.GONE else View.VISIBLE
        ust.addView(altyaziDugme, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })

        // ses dosyasi ise arka planda calma
        val sesMi = Regex("\\.(m4a|mp3|aac|opus|ogg)$", RegexOption.IGNORE_CASE)
            .containsMatchIn(yol.substringBefore("?"))
        if (sesMi) {
            val arka = dugme("⏻ Arka plan", {
                SesServisi.calistir(
                    this, yol,
                    File(yol.substringAfterLast("/")).name
                )
                finish()
            })
            ust.addView(arka, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        }

        kok.addView(ust, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

        val alt = TextView(this).apply {
            text = File(yol.substringAfterLast("/")).name +
                (if (satirlar.isNotEmpty()) "  ·  altyazi: " + satirlar.size + " satir" else "")
            setTextColor(0xFF8FB39C.toInt())
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(12))
        }
        kok.addView(alt, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        setContentView(kok)
        video.setOnPreparedListener { it.isLooping = false; video.start() }
    }

    /** Video ile ayni adi tasiyan diger .srt dosyalarini secer. */
    private fun altyaziSor(videoYolu: String) {
        if (videoYolu.startsWith("content://")) return
        val d = File(videoYolu).parentFile ?: return
        val adaylar = d.listFiles()?.filter {
            it.isFile && (it.name.lowercase().endsWith(".srt") ||
                it.name.lowercase().endsWith(".vtt"))
        } ?: emptyList()
        if (adaylar.isEmpty()) {
            Arayuz.tost(this, "Klasorde .srt bulunamadi")
            return
        }
        val adlar = adaylar.map { it.name }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle("Altyazi sec")
            .setItems(adlar) { _, i ->
                satirlar = Altyazi.dosyadan(adaylar[i].absolutePath)
                altyaziAcik = true
                altyaziDugme.visibility =
                    if (satirlar.isEmpty()) View.GONE else View.VISIBLE
                Arayuz.tost(this, satirlar.size.toString() + " satir yuklendi")
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun altyaziCiz() {
        if (satirlar.isEmpty() || !altyaziAcik) {
            if (altyaziKutu.visibility != View.GONE) altyaziKutu.visibility = View.GONE
            return
        }
        val ms = try { video.currentPosition.toLong() } catch (t: Throwable) { 0L }
        val s = Altyazi.anda(satirlar, ms)
        if (s == null) {
            if (altyaziKutu.visibility != View.GONE) altyaziKutu.visibility = View.GONE
        } else {
            if (altyaziKutu.text != s.metin) altyaziKutu.text = s.metin
            if (altyaziKutu.visibility != View.VISIBLE) altyaziKutu.visibility = View.VISIBLE
        }
    }

    override fun onResume() {
        super.onResume()
        ui.post(tik)
    }

    override fun onPause() {
        ui.removeCallbacks(tik)
        super.onPause()
    }

    private fun dugme(m: String, islev: () -> Unit): TextView = TextView(this).apply {
        text = m
        textSize = 12f
        setTextColor(0xFFE4F2E9.toInt())
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(8), dp(12), dp(8))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(0xCC14211A.toInt())
            cornerRadius = dp(12).toFloat()
        }
        isClickable = true
        setOnClickListener { islev() }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        fun ac(a: Activity, yol: String, altyazi: String = "") {
            a.startActivity(
                Intent(a, PlayerActivity::class.java)
                    .putExtra("yol", yol)
                    .putExtra("altyazi", altyazi)
            )
        }
    }
}
