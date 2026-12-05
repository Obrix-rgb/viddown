package dev.viddown

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.io.File

/**
 * Arka planda ses calma.
 *
 * Yalnizca ses dosyalari (m4a/mp3/aac) icin: ekran kapaninca veya baska
 * uygulamaya gecince calma surer. Bildirimden duraklat/devam/kapat.
 */
class SesServisi : Service() {

    companion object {
        private const val KANAL = "ses"
        private const val BILDIRIM = 404
        const val EYLEM_DURAKLAT = "SES_DURAKLAT"
        const val EYLEM_DEVAM = "SES_DEVAM"
        const val EYLEM_KAPAT = "SES_KAPAT"

        @Volatile private var ornek: SesServisi? = null

        fun calistir(c: Context, yol: String, ad: String) {
            val i = Intent(c, SesServisi::class.java).apply {
                action = "SES_BASLAT"
                putExtra("yol", yol)
                putExtra("ad", ad)
            }
            try {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i)
                else c.startService(i)
            } catch (t: Throwable) { }
        }

        fun durdur(c: Context) {
            try {
                c.startService(Intent(c, SesServisi::class.java).setAction(EYLEM_KAPAT))
            } catch (t: Throwable) { }
        }

        fun caliyorMu(): Boolean = ornek?.mp?.isPlaying == true
    }

    private var mp: MediaPlayer? = null
    private var ad: String = "Ses"
    private lateinit var nm: NotificationManager

    override fun onCreate() {
        super.onCreate()
        ornek = this
        nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val c = NotificationChannel(KANAL, "Ses calma", NotificationManager.IMPORTANCE_LOW)
            c.setShowBadge(false)
            nm.createNotificationChannel(c)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            EYLEM_DURAKLAT -> {
                try { mp?.pause() } catch (t: Throwable) { }
                bildir()
            }
            EYLEM_DEVAM -> {
                try { mp?.start() } catch (t: Throwable) { }
                bildir()
            }
            EYLEM_KAPAT -> {
                kapat()
            }
            else -> {
                val yol = intent?.getStringExtra("yol") ?: ""
                ad = intent?.getStringExtra("ad") ?: "Ses"
                if (yol.isBlank()) {
                    kapat()
                } else {
                    cal(yol)
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun cal(yol: String) {
        try {
            mp?.release()
            mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                if (yol.startsWith("content://")) {
                    setDataSource(this@SesServisi, android.net.Uri.parse(yol))
                } else {
                    setDataSource(File(yol).absolutePath)
                }
                setOnCompletionListener { kapat() }
                prepare()
                start()
            }
            startForeground(BILDIRIM, bildirim())
            bildir()
        } catch (t: Throwable) {
            Kayit.ekle(this, "ses", "calinamadi: " + (t.message ?: ""))
            kapat()
        }
    }

    private fun bildirim(): Notification {
        val ac = PendingIntent.getActivity(
            this, 0, packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE
        )
        fun p(istek: Int, eylem: String): PendingIntent =
            PendingIntent.getService(
                this, istek,
                Intent(this, SesServisi::class.java).setAction(eylem),
                PendingIntent.FLAG_IMMUTABLE
            )
        val caliyor = try { mp?.isPlaying == true } catch (t: Throwable) { false }
        val b = NotificationCompat.Builder(this, KANAL)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(ad)
            .setContentText(if (caliyor) "Calıyor" else "Duraklatildi")
            .setContentIntent(ac)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        if (caliyor) {
            b.addAction(android.R.drawable.ic_media_pause, "Duraklat", p(1, EYLEM_DURAKLAT))
        } else {
            b.addAction(android.R.drawable.ic_media_play, "Devam", p(2, EYLEM_DEVAM))
        }
        b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Kapat", p(3, EYLEM_KAPAT))
        return b.build()
    }

    private fun bildir() {
        try {
            nm.notify(BILDIRIM, bildirim())
        } catch (t: Throwable) { }
    }

    private fun kapat() {
        try { mp?.stop() } catch (t: Throwable) { }
        try { mp?.release() } catch (t: Throwable) { }
        mp = null
        ornek = null
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } catch (t: Throwable) { }
    }

    override fun onDestroy() {
        try { mp?.release() } catch (t: Throwable) { }
        mp = null
        ornek = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
