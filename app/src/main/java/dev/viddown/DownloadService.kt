package dev.viddown

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.chaquo.python.Python
import org.json.JSONObject
import java.io.File

class DownloadService : Service() {

    companion object {
        private const val KANAL = "indirmeler"
        private const val BILDIRIM = 101
        @Volatile private var calisiyor = false
        private val kuyruk = ArrayDeque<String>()
        private val kilit = Any()

        fun ekle(c: Context, job: JSONObject) {
            synchronized(kilit) { kuyruk.addLast(job.toString()) }
            val i = Intent(c, DownloadService::class.java)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i)
            else c.startService(i)
        }

        fun bekleyen(): Int = synchronized(kilit) { kuyruk.size }

        private fun cek(): String? = synchronized(kilit) {
            if (kuyruk.isEmpty()) null else kuyruk.removeFirst()
        }
    }

    private lateinit var nm: NotificationManager
    private var sonT = 0L

    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val c = NotificationChannel(KANAL, "Indirmeler", NotificationManager.IMPORTANCE_LOW)
            c.setShowBadge(false)
            nm.createNotificationChannel(c)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Yol.kur(this)
        startForeground(BILDIRIM, bildirim("Hazirlaniyor", "", 0.0))
        if (!calisiyor) {
            calisiyor = true
            Thread { dongu() }.start()
        }
        return START_STICKY
    }

    private fun dongu() {
        try {
            while (true) {
                val ham = cek() ?: break
                try {
                    isYap(ham)
                } catch (t: Throwable) {
                    // tek is bazinda hata, kuyruk devam eder
                }
            }
        } catch (t: Throwable) {
        } finally {
            calisiyor = false
            try {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            } catch (t: Throwable) { }
        }
    }

    private fun isYap(ham: String) {
        val j = try { JSONObject(ham) } catch (t: Throwable) { return }
        val kapak = j.optString("kapak")

        val islem = Is(
            id = "i" + System.currentTimeMillis() + "-" + (0..999).random(),
            ad = j.optString("ad", "video"),
            url = j.optString("url"),
            tur = j.optString("kind"),
            kalite = j.optString("kalite"),
            resim = if (kapak.startsWith("http")) kapak else ""
        )
        Isler.ekle(islem)
        bildirGuncelle("Indiriliyor", islem.ad, 0.0)

        val klasor = File(getExternalFilesDir("Download") ?: filesDir, "").apply { mkdirs() }
        var hata = ""
        var yerel = ""

        try {
            val mod = Python.getInstance().getModule("viddown_core")
            try {
                if (Yol.cerez.isNotBlank()) mod.callAttr("ayar", Yol.cerez)
            } catch (t: Throwable) { }
            val prog = PyProgress { pct, mb, top, hiz, eta, asama ->
                islem.pct = pct
                islem.mb = mb
                islem.toplam = top
                islem.hiz = hiz
                islem.eta = eta
                if (asama.isNotBlank()) islem.asama = asama
                val t = System.currentTimeMillis()
                // Liste her zaman guncellensin (once yalnizca bildirimde cagriliyordu
                // -> kart %0'da takili kaliyordu)
                Isler.haber()
                if (t - sonT > 800) {
                    sonT = t
                    bildirGuncelle(islem.asama, islem.ad, pct)
                }
            }
            val r = JSONObject(
                mod.callAttr(
                    "download",
                    ham,
                    klasor.absolutePath,
                    Yol.ffmpeg,
                    prog
                ).toString()
            )
            if (r.has("hata")) hata = r.optString("hata") else yerel = r.optString("dosya")
        } catch (t: Throwable) {
            hata = (t.javaClass.simpleName ?: "Hata") + ": " + (t.message ?: "")
        }

        if (hata.isBlank() && yerel.isNotBlank() && File(yerel).isFile) {
            val f = File(yerel)
            val yayin = Medya.yayinla(this, f)
            islem.dosya = if (yayin.isNotBlank()) yayin else f.absolutePath
            islem.pct = 100.0
            islem.asama = "Tamamlandi"
            islem.hata = ""
            islem.bitti = true
            Depo.ekle(this, islem)
            bildirGuncelle("Tamamlandi: " + islem.ad, Arayuz.meta(islem), 100.0, bitti = true)
        } else {
            islem.hata = if (hata.isBlank()) "Dosya olusmadi" else ipucu(hata)
            islem.asama = "Hata"
            islem.bitti = true
            Depo.ekle(this, islem)
            bildirGuncelle("Indirme basarisiz: " + islem.ad, islem.hata.take(120), 0.0, bitti = true)
        }
        Isler.haber()
    }

    private fun ipucu(h: String): String {
        val a = h.lowercase()
        val ek = when {
            a.contains("bot") || a.contains("sign in") || a.contains("cookies") ->
                "\n\nIpucu: Ayarlar > Cerez bolumune cookies.txt icerigini ekle."
            a.contains("postprocessing") || a.contains("stream #") ->
                "\n\nIpucu: Ses/video kodegi konteynere uymadi. Baska bir " +
                "kalite (ornegin 720p) secmeyi dene."
            a.contains("ffmpeg") ->
                "\n\nIpucu: Bu akista ses ayri geliyor; ffmpeg ikilisi gerekiyor."
            a.contains("403") || a.contains("forbidden") ->
                "\n\nIpucu: Akisin suresi dolmus olabilir. Sayfayi yenileyip tekrar dene."
            a.contains("drm") ->
                "\n\nIpucu: DRM korumali icerik indirilemez."
            a.contains("nsupported url") || a.contains("no video") ->
                "\n\nIpucu: Bu adres desteklenmiyor. Dogrudan video sayfasinin adresini dene."
            else -> ""
        }
        return h + ek
    }

    private fun bildirim(baslik: String, metin: String, pct: Double): Notification {
        val ni = PendingIntent.getActivity(
            this, 0,
            packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, KANAL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(baslik)
            .setContentText(metin)
            .setContentIntent(ni)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, pct.toInt().coerceIn(0, 100), false)
            .build()
    }

    private fun bildirGuncelle(
        baslik: String, metin: String, pct: Double, bitti: Boolean = false
    ) {
        try {
            if (bitti) {
                nm.notify(
                    BILDIRIM + 1,
                    NotificationCompat.Builder(this, KANAL)
                        .setSmallIcon(android.R.drawable.stat_sys_download_done)
                        .setContentTitle(baslik)
                        .setContentText(metin)
                        .setStyle(NotificationCompat.BigTextStyle().bigText(metin))
                        .setAutoCancel(true)
                        .build()
                )
            } else {
                nm.notify(BILDIRIM, bildirim(baslik, metin, pct))
            }
        } catch (t: Throwable) { }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
