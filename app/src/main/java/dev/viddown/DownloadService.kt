package dev.viddown

import android.app.*
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.FileProvider
import com.chaquo.python.Python
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

class DownloadService : Service() {

    private val kanal = "viddown"
    private val ui = Handler(Looper.getMainLooper())
    private var sonT = 0L

    override fun onCreate() {
        super.onCreate()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val c = NotificationChannel(
                kanal, "Indirmeler", NotificationManager.IMPORTANCE_LOW
            )
            c.setShowBadge(false)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(c)
        }
    }

    private fun metin(
        pct: Double, hiz: Double, eta: Int, mb: Double, top: Double
    ): String {
        val s = StringBuilder()
        s.append("%.1f%%".format(pct))
        if (hiz > 0) s.append(" · %.2f MB/s".format(hiz))
        if (eta > 0) s.append(" · %d sn".format(eta))
        if (top > 0) s.append(" · %.0f/%.0f MB".format(mb, top))
        return s.toString()
    }

    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int {
        val job = i?.getStringExtra("job") ?: return START_NOT_STICKY
        val ad = try {
            JSONObject(job).optString("ad", "video")
        } catch (e: Throwable) {
            "video"
        }
        val is = Is("is" + System.currentTimeMillis(), ad)
        Isler.ekle(is)
        startForeground(1, bld("Hazirlaniyor", 0.0, ""))

        val dl = File(getExternalFilesDir("Download") ?: filesDir, "")
            .apply { mkdirs() }
        val ff = File(applicationInfo.nativeLibraryDir, "libffmpeg.so")

        thread {
            var hata = ""
            try {
                val mod = Python.getInstance().getModule("viddown_core")
                val prog = PyProgress { pct, mb, tot, hiz, eta, asama ->
                    val t = System.currentTimeMillis()
                    is.pct = pct
                    is.mb = mb
                    is.toplam = tot
                    is.hiz = hiz
                    is.eta = eta
                    is.asama = if (asama.isBlank()) "Indiriliyor" else asama
                    if (t - sonT > 500) {
                        sonT = t
                        val m = metin(pct, hiz, eta, mb, tot)
                        ui.post { bildir(is.asama, pct, m) }
                    }
                }
                val r = JSONObject(
                    mod.callAttr(
                        "download", job, dl.absolutePath,
                        if (ff.isFile) ff.absolutePath else "", prog
                    ).toString()
                )
                if (r.has("hata")) hata = r.getString("hata")
                else is.dosya = r.optString("dosya")
            } catch (e: Throwable) {
                hata = e.javaClass.simpleName + ": " + e.message
            }

            is.hata = hata
            is.bitti = true
            if (hata.isBlank()) {
                is.pct = 100.0
                is.asama = "Tamam"
            } else {
                is.asama = "Hata"
            }

            ui.post {
                val nm = getSystemService(NOTIFICATION_SERVICE)
                    as NotificationManager
                stopForeground(STOP_FOREGROUND_REMOVE)
                nm.notify(
                    2,
                    if (hata.isBlank()) tamam(File(is.dosya))
                    else NotificationCompat.Builder(this, kanal)
                        .setSmallIcon(android.R.drawable.stat_sys_warning)
                        .setContentTitle("Indirme basarisiz")
                        .setContentText(hata.take(180))
                        .setStyle(
                            NotificationCompat.BigTextStyle()
                                .bigText(hata.take(900))
                        )
                        .setAutoCancel(true)
                        .build()
                )
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun tamam(f: File): Notification {
        val uri = FileProvider.getUriForFile(this, packageName + ".fd", f)
        val ac = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val pi = PendingIntent.getActivity(
            this, 0, Intent.createChooser(ac, "Ac"),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, kanal)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Indirme tamam")
            .setContentText(f.name)
            .setStyle(NotificationCompat.BigTextStyle().bigText(f.name))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
    }

    private fun bld(b: String, pct: Double, m: String): Notification =
        NotificationCompat.Builder(this, kanal)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(b)
            .setContentText(m)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, pct.toInt().coerceIn(0, 100), false)
            .build()

    private fun bildir(b: String, pct: Double, m: String) {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .notify(1, bld(b, pct, m))
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
