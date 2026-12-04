package dev.viddown

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.chaquo.python.Python
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class DownloadService : Service() {

    companion object {
        private const val KANAL = "indirmeler"
        private const val BILDIRIM = 101

        @Volatile private var basladi = false
        private val kuyruk = ConcurrentLinkedQueue<JSONObject>()
        /** Oncelikli isler: once bunlar islenir. */
        private val acil = ConcurrentLinkedQueue<JSONObject>()
        private val iptaller = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
        private val calisan = AtomicInteger(0)
        private val sayac = AtomicInteger(0)

        @Volatile private var ornek: DownloadService? = null

        /** Kuyruga is ekle. */
        fun ekle(c: Context, job: JSONObject) {
            kuyruk.add(job)
            Bekleyen.kaydet(c.applicationContext, kuyruk.toList())
            val i = Intent(c, DownloadService::class.java)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i)
            else c.startService(i)
        }

        fun bekleyen(): Int = kuyruk.size + acil.size + calisan.get()

        /** Sıradaki isi one al. */
        fun oneAl(job: JSONObject) {
            acil.add(job)
        }

        private fun cek(): JSONObject? = acil.poll() ?: kuyruk.poll()

        fun iptalEt(id: String) {
            iptaller[id] = true
        }

        fun iptalMi(id: String) = iptaller[id] == true

        /** Uygulama acilirken kaydedilmis kuyrugu geri yukle. */
        fun geriYukle(c: Context) {
            if (kuyruk.isNotEmpty()) return
            val liste = Bekleyen.oku(c)
            if (liste.isEmpty()) return
            liste.forEach { kuyruk.add(it) }
            Kayit.ekle(c, "kuyruk", liste.size.toString() + " is geri yuklendi")
            val i = Intent(c, DownloadService::class.java)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i)
            else c.startService(i)
        }

        fun listeyiTemizle(c: Context) {
            kuyruk.clear()
            Bekleyen.temizle(c)
        }
    }

    private lateinit var nm: NotificationManager
    private val havuz = Executors.newFixedThreadPool(4)
    private val calisiyor = AtomicBoolean(false)

    override fun onCreate() {
        super.onCreate()
        ornek = this
        nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val c = NotificationChannel(KANAL, "Indirmeler", NotificationManager.IMPORTANCE_LOW)
            c.setShowBadge(false)
            nm.createNotificationChannel(c)
        }
    }

    override fun onDestroy() {
        ornek = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Yol.kur(this)
        Tercih.yukle(this)
        startForeground(BILDIRIM, bildirim("Hazirlaniyor", "", 0.0))
        if (calisiyor.compareAndSet(false, true)) {
            Thread { dongu() }.start()
        }
        return START_NOT_STICKY
    }

    private fun dongu() {
        try {
            while (true) {
                // sistem izinleri
                if (!izinVar()) {
                    Thread.sleep(5000)
                    if (kuyruk.isEmpty()) break
                    continue
                }
                val job = cek() ?: break
                if (job.optString("__iptal") == "1") continue

                // paralel siniri bekle
                var bekle = 0
                while (calisan.get() >= Tercih.paralel.coerceIn(1, 4) && bekle < 240) {
                    Thread.sleep(500)
                    bekle++
                }
                if (calisan.get() >= 4) {
                    kuyruk.add(job)
                    Thread.sleep(2000)
                    continue
                }
                calisan.incrementAndGet()
                havuz.execute { isYap(job) }
            }
        } catch (t: Throwable) {
            Kayit.ekle(this, "kuyruk", "dongu: " + (t.message ?: ""))
        } finally {
            calisiyor.set(false)
            if (kuyruk.isEmpty() && calisan.get() == 0) durdur()
            else if (!calisiyor.get()) {
                // yeni is geldiyse tekrar baslat
                Thread.sleep(300)
                if (kuyruk.isNotEmpty() || calisan.get() > 0) {
                    if (calisiyor.compareAndSet(false, true)) Thread { dongu() }.start()
                } else durdur()
            }
        }
    }

    private fun durdur() {
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } catch (t: Throwable) { }
    }

    // ------------------------------------------------ izinler

    private fun izinVar(): Boolean {
        // Wi-Fi zorunlu mu?
        if (Tercih.wifiOnly && !wifiMi()) {
            bildirGuncelle("Wi-Fi bekleniyor", "Mobil veride indirme kapali", 0.0)
            return false
        }
        // Pil dostu: %15 altinda ve sarj yok
        if (Tercih.pilDostu && !sarjdaMi() && pilYuzde() in 0..15) {
            bildirGuncelle("Pil bekleniyor", "Sarja takilinca devam eder", 0.0)
            return false
        }
        // Zamanlanmis indirme
        if (Zamanlanan.ayarli()) {
            bildirGuncelle(
                "Zamanlama bekleniyor", Zamanlanan.metin(), 0.0
            )
            return false
        }
        // Bos alan
        if (Arayuz.bosAlanMb(this) < 300) {
            bildirGuncelle("Yer yok", "En az 300 MB bos alan gerekli", 0.0)
            return false
        }
        return true
    }

    private fun wifiMi(): Boolean {
        return try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
            val n = cm.activeNetwork ?: return false
            val k = cm.getNetworkCapabilities(n) ?: return false
            k.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                k.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        } catch (t: Throwable) { true }
    }

    private fun sarjdaMi(): Boolean = try {
        val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
        bm.isCharging
    } catch (t: Throwable) { true }

    private fun pilYuzde(): Int = try {
        val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
        bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    } catch (t: Throwable) { -1 }

    // ------------------------------------------------ is

    private fun isYap(job: JSONObject) {
        val ham = job.toString()
        val ad = job.optString("ad", "video")
        val mod = job.optString("mod", "mp4")
        val site = job.optString("site", "")
        val islem = Is(
            id = "i" + System.nanoTime() + "-" + sayac.incrementAndGet(),
            ad = ad,
            url = job.optString("url"),
            tur = job.optString("kind"),
            kalite = job.optString("kalite"),
            resim = job.optString("kapak").takeIf { it.startsWith("http") } ?: ""
        )
        islem.mod = mod
        islem.site = site
        islem.isJson = ham
        islem.durum = Durum.CALISIYOR
        Isler.ekle(islem)
        Kayit.ekle(this, "indirme", "basladi: " + ad)

        // uyanik kal
        var kilit: PowerManager.WakeLock? = null
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            kilit = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "viddown:indirme")
            kilit.acquire(2 * 60 * 60 * 1000L)
        } catch (t: Throwable) { }

        val klasor = File(getExternalFilesDir("Download") ?: filesDir, "").apply { mkdirs() }
        var hata = ""
        var yerel = ""

        try {
            if (Tercih.hizSiniriKb > 0) {
                try { job.put("hiz", Tercih.hizSiniriKb) } catch (t: Throwable) { }
            }
            val mod2 = Python.getInstance().getModule("viddown_core")
            try {
                if (Yol.cerez.isNotBlank()) mod2.callAttr("ayar", Yol.cerez)
            } catch (t: Throwable) { }

            val prog = PyProgress { pct, mb, top, hiz, eta, asama ->
                islem.pct = pct
                islem.mb = mb
                islem.toplam = top
                islem.hiz = hiz
                islem.eta = eta
                if (asama.isNotBlank()) islem.asama = asama
                Isler.haber()
                val t = System.currentTimeMillis()
                if (t - sonT > 900) {
                    sonT = t
                    bildirGuncelle(islem.asama, islem.ad, pct)
                }
            }
            val r = JSONObject(
                mod2.callAttr(
                    "download", job.toString(), klasor.absolutePath, Yol.ffmpeg, prog
                ).toString()
            )
            if (r.has("hata")) hata = r.optString("hata") else yerel = r.optString("dosya")
        } catch (t: Throwable) {
            hata = (t.javaClass.simpleName ?: "Hata") + ": " + (t.message ?: "")
        } finally {
            try { kilit?.release() } catch (t: Throwable) { }
        }

        if (iptalMi(islem.id) || iptaller.remove(islem.id) != null) {
            islem.durum = Durum.IPTAL
            islem.asama = "Iptal edildi"
            islem.bitti = true
            Isler.haber()
            Kayit.ekle(this, "indirme", "iptal: " + islem.ad)
            calisan.decrementAndGet()
            return
        }

        if (hata.isBlank() && yerel.isNotBlank() && File(yerel).isFile) {
            val f = File(yerel)
            val yayin = Medya.yayinla(this, f)
            islem.dosya = if (yayin.isNotBlank()) yayin else f.absolutePath
            islem.pct = 100.0
            islem.asama = "Tamamlandi"
            islem.hata = ""
            islem.bitti = true
            islem.durum = Durum.TAMAM
            Depo.ekle(this, islem)
            bildirGuncelle("Tamamlandi: " + islem.ad, Arayuz.meta(islem), 100.0, bitti = true)
            Kayit.ekle(this, "indirme", "bitti: " + islem.ad + " (" +
                "%.1f".format(f.length() / 1048576.0) + " MB)")
        } else {
            // otomatik yeniden dene (2 kez)
            islem.deneme++
            if (islem.deneme <= 2 && hata.isNotBlank() && yenidenDenenir(hata)) {
                islem.asama = "Tekrar deneniyor (" + islem.deneme + "/2)"
                Isler.haber()
                Kayit.ekle(this, "indirme", "yeniden: " + islem.ad + " #" + islem.deneme)
                Thread.sleep(1500L * islem.deneme)
                calisan.decrementAndGet()
                isYap(job)
                return
            }
            islem.hata = if (hata.isBlank()) "Dosya olusmadi" else ipucu(hata)
            islem.asama = "Hata"
            islem.bitti = true
            islem.durum = Durum.HATA
            Depo.ekle(this, islem)
            bildirGuncelle(
                "Indirme basarisiz: " + islem.ad, islem.hata.take(120), 0.0, bitti = true
            )
            Kayit.ekle(this, "hata", islem.ad + " :: " + hata.take(300))
        }
        Isler.haber()
        Widget.yenile(this)
        calisan.decrementAndGet()
        Bekleyen.kaydet(this, kuyruk.toList())
    }

    private fun yenidenDenenir(h: String): Boolean {
        val a = h.lowercase()
        if (a.contains("drm")) return false
        if (a.contains("unsupported url")) return false
        return a.contains("timeout") || a.contains("timed out") ||
            a.contains("403") || a.contains("429") || a.contains("connection") ||
            a.contains("temporary") || a.contains("5") && a.contains("http error")
    }

    private fun ipucu(h: String): String {
        val a = h.lowercase()
        val ek = when {
            a.contains("postprocessing") || a.contains("stream #") ->
                "\n\nIpucu: Ses/video kodegi konteynere uymadi. Baska kalite dene."
            a.contains("bot") || a.contains("sign in") || a.contains("cookies") ->
                "\n\nIpucu: Ayarlar > Cerez bolumune cookies.txt icerigini ekle."
            a.contains("ffmpeg") ->
                "\n\nIpucu: Ses ayri geliyor; ffmpeg ikilisi gerekiyor."
            a.contains("403") || a.contains("forbidden") ->
                "\n\nIpucu: Akisin suresi dolmus olabilir. Sayfayi yenileyip tekrar dene."
            a.contains("drm") ->
                "\n\nIpucu: DRM korumali icerik indirilemez."
            a.contains("nsupported url") || a.contains("no video") ->
                "\n\nIpucu: Bu adres desteklenmiyor."
            a.contains("no space") || a.contains("enospc") ->
                "\n\nIpucu: Disk dolu. Yer acip tekrar dene."
            else -> ""
        }
        return h + ek
    }

    private var sonT = 0L

    // ------------------------------------------------ bildirim

    private fun bildirim(baslik: String, metin: String, pct: Double): Notification {
        val ac = PendingIntent.getActivity(
            this, 0, packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE
        )
        val durdur = PendingIntent.getService(
            this, 1, Intent(this, DownloadService::class.java).setAction("DURDUR"),
            PendingIntent.FLAG_IMMUTABLE
        )
        val b = NotificationCompat.Builder(this, KANAL)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(baslik)
            .setContentText(metin)
            .setContentIntent(ac)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setProgress(100, pct.toInt().coerceIn(0, 100), false)
        if (pct > 0) b.addAction(android.R.drawable.ic_delete, "Durdur", durdur)
        return b.build()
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
