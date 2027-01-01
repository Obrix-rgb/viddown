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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class DownloadService : Service() {

    companion object {
        private const val KANAL = "indirmeler"
        private const val BILDIRIM = 101

        const val EYLEM_DURDUR = "DURDUR"
        const val EYLEM_DURAKLAT = "DURAKLAT"
        const val EYLEM_DEVAM = "DEVAM"

        private val kuyruk = ConcurrentLinkedQueue<JSONObject>()
        /** Oncelikli isler: once bunlar islenir. */
        private val acil = ConcurrentLinkedQueue<JSONObject>()
        /** Duraklatilmis isler: Devam'a basinca kuyruga doner. */
        private val duran = ConcurrentLinkedQueue<JSONObject>()
        /** id -> "iptal" | "duraklat" */
        private val iptaller = ConcurrentHashMap<String, String>()
        private val calisanIdler = ConcurrentHashMap<String, Is>()
        private val calisan = AtomicInteger(0)
        /** #H: ayni siteden eszamanli indirme sayaci. */
        private val hostSayac = java.util.concurrent.ConcurrentHashMap<String, AtomicInteger>()
        private val sayac = AtomicInteger(0)

        @Volatile private var duraklat = false

        /**
         * Ayni adres zaten sirada/calisiyorken eklenir mi?
         *
         * 6.21: Eskiden YALNIZ adrese bakiliyordu; ayni filmi iki parca
         * halinde (farkli baslangic/bitis) indirmek imkansizdi ("Bu adres
         * zaten kuyrukta"). Artik anahtar adres + baslangic + bitis +
         * bicimdir: ayni video farkli aralikla tekrar eklenebilir.
         */
        fun anahtar(j: JSONObject): String = try {
            val b = j.optDouble("bas", 0.0).let { if (it > 0) it else 0.0 }
            val s = j.optDouble("son", 0.0).let { if (it > 0) it else 0.0 }
            // 6.22: URL kimligi (token/t parametreleri atilir, ?v= korunur)
            Depo.urlKimlik(j.optString("url")) + "|" + "%.0f".format(b) + "|" +
                "%.0f".format(s) + "|" + j.optString("mod")
        } catch (t: Throwable) { "" }

        /** Calisan isin kayitli is JSON'u bu anahtarla ayni mi? */
        private fun calisanAyni(it: Is, a: String): Boolean = try {
            it.isJson.isNotBlank() && anahtar(JSONObject(it.isJson)) == a
        } catch (t: Throwable) { false }

        /** Kuyruga is ekle. Ayni adres+aralik zaten sirada/calisiyorsa eklenmez. */
        fun ekle(c: Context, job: JSONObject): Boolean {
            val url = try { job.optString("url") } catch (t: Throwable) { "" }
            if (url.isNotBlank()) {
                val a = anahtar(job)
                val ayni = kuyruk.any { anahtar(it) == a } ||
                    acil.any { anahtar(it) == a } ||
                    duran.any { anahtar(it) == a } ||
                    calisanIdler.values.any { calisanAyni(it, a) }
                if (ayni) {
                    Kayit.ekle(c, "kuyruk", "yinelenen is atlandi: " + url.take(80))
                    return false
                }
            }
            kuyruk.add(job)
            Bekleyen.kaydet(c.applicationContext, hepsi())
            val i = Intent(c, DownloadService::class.java)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i)
            else c.startService(i)
            return true
        }

        fun bekleyen(): Int = kuyruk.size + acil.size + calisan.get()

        /** Siradaki isi one al. */
        fun oneAl(job: JSONObject) {
            acil.add(job)
        }

        fun iptalEt(id: String) {
            iptaller[id] = "iptal"
        }

        /**
         * 6.16: TEK indirmeyi durdurur (kart uzerindeki "Durdur" dugmesi).
         *
         * Kuyruktaki diger isler ve ayni anda inen diger videolar DEVAM eder;
         * sadece bu is durur. Yarim segmentler diskte kalir: "Devam" deyince
         * kaldigi yerden surer.
         */
        fun duraklatJob(c: Context, id: String) {
            if (id.isBlank()) return
            iptaller[id] = "duraklat"
            Kayit.ekle(c, "indirme", "durduruluyor: " + id.take(12))
        }

        /** Bu is duraklatma istegiyle mi durduruluyor? */
        fun duraklatMi(id: String): Boolean = iptaller[id] == "duraklat"

        /**
         * 6.16: duraklatilmis TEK isi kaldigi yerden devam ettirir.
         * Is `duran` listesinden alinip kuyruga geri konur; URL eslesir.
         */
        fun devamJob(c: Context, url: String): Boolean {
            if (url.isBlank()) return false
            val it2 = duran.iterator()
            var bulunan: JSONObject? = null
            while (it2.hasNext()) {
                val j = it2.next()
                if (j.optString("url") == url) {
                    bulunan = j
                    try { it2.remove() } catch (t: Throwable) { }
                    break
                }
            }
            val j = bulunan ?: return false
            try { j.remove("__duraklat") } catch (t: Throwable) { }
            kuyruk.add(j)
            Bekleyen.kaydet(c.applicationContext, hepsi())
            val i = Intent(c, DownloadService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i)
                else c.startService(i)
            } catch (t: Throwable) { }
            Kayit.ekle(c, "kuyruk", "devam ettirildi: " + j.optString("ad").take(60))
            return true
        }

        /** 6.16: listeden silinen duraklatilmis isi kuyruktan da cikarir. */
        fun duraklatSil(c: Context, url: String) {
            if (url.isBlank()) return
            val it2 = duran.iterator()
            while (it2.hasNext()) {
                val j = it2.next()
                if (j.optString("url") == url) {
                    try { it2.remove() } catch (t: Throwable) { }
                    break
                }
            }
            Bekleyen.kaydet(c.applicationContext, hepsi())
        }

        fun iptalMi(id: String): Boolean = iptaller.containsKey(id)

        fun duraklatildiMi(): Boolean = duraklat

        /** Bildirimdeki dugmelerin aynisini arayuzden tetikler. */
        fun eylem(c: Context, e: String) {
            val i = Intent(c, DownloadService::class.java).setAction(e)
            try {
                if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i)
                else c.startService(i)
            } catch (t: Throwable) { }
        }

        private fun hepsi(): List<JSONObject> =
            kuyruk.toList() + acil.toList() + duran.toList()

        /** Uygulama acilirken kaydedilmis kuyrugu geri yukle. */
        fun geriYukle(c: Context) {
            if (kuyruk.isNotEmpty() || duran.isNotEmpty()) return
            val liste = Bekleyen.oku(c)
            if (liste.isEmpty()) return
            var duraklatSay = 0
            liste.forEach {
                if (it.optInt("__duraklat", 0) == 1) {
                    duraklatSay++
                    duran.add(it)
                    // 6.16: duraklatilmis is uygulama kapanip acilinca da
                    // listede gorunsun (kart uzerindeki "Devam" calissin).
                    try {
                        val x = Is(
                            id = "q" + System.nanoTime() + "-" + sayac.incrementAndGet(),
                            ad = it.optString("ad", "video"),
                            url = it.optString("url"),
                            tur = it.optString("kind"),
                            kalite = it.optString("kalite")
                        )
                        x.isJson = it.toString()
                        x.durum = Durum.DURAKLATILDI
                        x.asama = "Duraklatildi"
                        x.bitti = true
                        Isler.ekle(x)
                    } catch (t: Throwable) { }
                } else {
                    kuyruk.add(it)
                }
            }
            // Yalnizca TUM isler duraklatilmissa global duraklatma uygulanir
            // (tek is duraklatildiysa kuyruktaki digerleri calismaya devam eder).
            if (duraklatSay > 0 && duraklatSay == liste.size) duraklat = true
            Kayit.ekle(c, "kuyruk", liste.size.toString() + " is geri yuklendi")
            val i = Intent(c, DownloadService::class.java)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i)
            else c.startService(i)
        }

        fun listeyiTemizle(c: Context) {
            kuyruk.clear()
            acil.clear()
            duran.clear()
            Bekleyen.temizle(c)
        }
    }

    private lateinit var nm: NotificationManager
    /** 6.16: havuz boyutu = izin verilen en yuksek eszamanli indirme (10). */
    private val havuz = Executors.newFixedThreadPool(10)
    private val calisiyor = AtomicBoolean(false)
    /** Sadece duraklatilmis isler kaldiysa bildirimi bir kez guncellemek icin. */
    private var durakBildirildi = false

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
        Tercih.yukle(this)
        Profil.yukle(this)
        Engel.yukle(this)
        startForeground(BILDIRIM, bildirim("Hazirlaniyor", "", 0.0))

        when (intent?.action) {
            EYLEM_DURDUR -> { iptalHepsi(); return START_NOT_STICKY }
            EYLEM_DURAKLAT -> { duraklatAc(); return START_NOT_STICKY }
            EYLEM_DEVAM -> duraklatKapat()
        }

        // 6.19: ARKA PLANDAYKEN de indirme + birlestirme kesilmesin diye
        // servis suresince CPU uyanik tutulur (is basina ayri kilit zaten var
        // ama 2 saatlik zaman asimi dolabiliyordu).
        servisKilitAl()

        if (calisiyor.compareAndSet(false, true)) {
            Thread { dongu() }.start()
        }
        return START_NOT_STICKY
    }

    // ------------------------------------------------ 6.19 arka plan

    private var servisKilit: PowerManager.WakeLock? = null

    private fun servisKilitAl() {
        try {
            if (servisKilit?.isHeld == true) return
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            servisKilit = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "viddown:servis")
                .apply {
                    setReferenceCounted(false)
                    acquire()
                }
            Kayit.ekle(this, "servis", "ekran/CPU kilidi alindi (arka plan)")
        } catch (t: Throwable) { }
    }

    private fun servisKilitBirak() {
        try {
            servisKilit?.release()
        } catch (t: Throwable) { }
        servisKilit = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Kullanici uygulamayi "son uygulamalar"dan kaydirip atti. Indirmeler
        // servis olarak devam eder; parca klasoru + `devam` kaydi diskte.
        Kayit.ekle(this, "servis", "uygulama listeden kapatildi; indirmeler suruyor")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        servisKilitBirak()
        super.onDestroy()
    }

    // ------------------------------------------------ duraklat / iptal

    /** Tum kuyrugu ve calisan isleri duraklatir. Isler kaybolmaz. */
    private fun duraklatAc() {
        duraklat = true
        calisanIdler.keys.forEach { iptaller[it] = "duraklat" }
        bildirGuncelle("Duraklatildi", "Devam etmek icin Devam'a bas", 0.0)
        Kayit.ekle(this, "kuyruk", "duraklatildi (" + (kuyruk.size + duran.size) + " is)")
    }

    @Synchronized
    private fun duraklatKapat() {
        if (!duraklat) return
        duraklat = false
        while (true) {
            val j = duran.poll() ?: break
            try { j.remove("__duraklat") } catch (t: Throwable) { }
            kuyruk.add(j)
        }
        // Duraklatilmis kartlar bayat: is yeniden baslayinca yeni kart gelir.
        try {
            Isler.list().filter { it.durum == Durum.DURAKLATILDI }
                .forEach { Isler.sil(it.id) }
        } catch (t: Throwable) { }
        Bekleyen.kaydet(this, hepsi())
        bildirGuncelle("Devam ediyor", "", 0.0)
        Kayit.ekle(this, "kuyruk", "devam edildi")
        if (calisiyor.compareAndSet(false, true)) Thread { dongu() }.start()
    }

    /** Bildirimdeki Iptal: kuyrugu bosaltir, calisanlari durdurur. */
    private fun iptalHepsi() {
        kuyruk.clear()
        acil.clear()
        duran.clear()
        duraklat = false
        calisanIdler.keys.forEach { iptaller[it] = "iptal" }
        Bekleyen.temizle(this)
        Isler.list().filter { !it.bitti || it.durum == Durum.DURAKLATILDI }.forEach {
            it.durum = Durum.IPTAL
            it.asama = "Iptal edildi"
            it.bitti = true
        }
        Isler.haber()
        Kayit.ekle(this, "kuyruk", "tumu iptal edildi")
        durdur()
    }

    private fun durdur() {
        try {
            servisKilitBirak()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        } catch (t: Throwable) { }
    }

    // ------------------------------------------------ ana dongu

    private fun dongu() {
        try {
            while (true) {
                if (duraklat) {
                    bildirGuncelle("Duraklatildi", "Devam etmek icin Devam'a bas", 0.0)
                    Thread.sleep(1500)
                    if (kuyruk.isEmpty() && acil.isEmpty() && duran.isEmpty() &&
                        calisan.get() == 0
                    ) {
                        durdur()
                        break
                    }
                    continue
                }
                if (!izinVar()) {
                    Thread.sleep(4000)
                    if (kuyruk.isEmpty() && acil.isEmpty() && calisan.get() == 0) break
                    continue
                }

                // Baslatilabilecek isi sec. Host siniri dolu olan isler ATLANIR,
                // boylece baska siteden gelen is beklemeden baslar. (Eskiden
                // burada Thread.sleep ile bekleniyordu: tek dagitici kilitlenip
                // butun indirmeler siraya giriyordu.)
                val secim = uygunIs()
                if (secim == null) {
                    val calisanN = calisan.get()
                    if (kuyruk.isEmpty() && acil.isEmpty() && calisanN == 0) {
                        if (duran.isEmpty()) break
                        // 6.16: calisan is yok, yalnizca duraklatilmis isler
                        // var. Donguyu dondurmeden bekle; kullanici "Devam"
                        // deyince is kuyruga doner ve burada uyanir.
                        if (!durakBildirildi) {
                            durakBildirildi = true
                            bildirGuncelle(
                                "Duraklatildi",
                                duran.size.toString() +
                                    " is duraklatildi · devam icin karta dokun",
                                0.0
                            )
                        }
                        Thread.sleep(1200)
                        continue
                    }
                    if (kuyruk.isEmpty() && acil.isEmpty() && duran.isEmpty() &&
                        calisanN >= Tercih.paralel.coerceIn(1, 10)
                    ) {
                        // Tum yuvalar dolu: biten is olmali, bekle
                        Thread.sleep(400)
                        continue
                    }
                    Thread.sleep(300)
                    continue
                }
                durakBildirildi = false
                calisan.incrementAndGet()
                havuz.execute {
                    try { isYap(secim.job) } finally { hostBirak(secim.host) }
                }
            }
        } catch (t: Throwable) {
            Kayit.ekle(this, "kuyruk", "dongu: " + (t.message ?: ""))
        } finally {
            calisiyor.set(false)
            if (duraklat) {
                bildirGuncelle("Duraklatildi", "Devam etmek icin Devam'a bas", 0.0)
            } else if (kuyruk.isEmpty() && acil.isEmpty() && duran.isEmpty() &&
                calisan.get() == 0
            ) {
                durdur()
            } else {
                Thread.sleep(300)
                if (calisiyor.compareAndSet(false, true)) Thread { dongu() }.start()
            }
        }
    }

    private class Secim(val job: JSONObject, val host: String)

    /** Genel ve host sinirlarina uyan ilk isi kuyruktan cikarir. */
    private fun uygunIs(): Secim? {
        val genel = Tercih.paralel.coerceIn(1, 10)
        if (calisan.get() >= genel) return null
        val siteTavan = Tercih.hostParalel        // 0 = sinirsiz

        for (q in arrayOf(acil, kuyruk)) {
            val it = q.iterator()
            while (it.hasNext()) {
                val job = it.next()

                // kalici duraklatma isareti
                if (job.optInt("__duraklat", 0) == 1) {
                    if (duraklat) {
                        try { it.remove() } catch (t: Throwable) { }
                        duran.add(job)
                        continue
                    }
                    // duraklatma kapandi: isareti sil, isi normal degerlendir
                    try { job.remove("__duraklat") } catch (t: Throwable) { }
                }

                val h = hostAl(job)
                if (siteTavan > 0 && !hostYerVar(h, siteTavan)) continue

                try { it.remove() } catch (t: Throwable) { continue }
                if (siteTavan > 0) hostAlSlot(h, siteTavan)
                return Secim(job, h)
            }
        }
        return null
    }

    // ------------------------------------------------ #H host siniri

    private fun hostAl(job: JSONObject): String {
        val site = job.optString("site")
        if (site.isNotBlank()) return site.lowercase()
        return try {
            val u = job.optString("url")
            (android.net.Uri.parse(u).host ?: "").lowercase()
        } catch (t: Throwable) { "" }
    }

    /** Bu hostta bos yer var mi? (sayaç degismez) */
    private fun hostYerVar(h: String, tavan: Int): Boolean {
        if (h.isBlank()) return true
        val c = hostSayac[h] ?: return true
        return c.get() < tavan
    }

    /** Host yuvasini ayirir. */
    private fun hostAlSlot(h: String, tavan: Int) {
        if (h.isBlank()) return
        val c = hostSayac.getOrPut(h) { AtomicInteger(0) }
        while (true) {
            val n = c.get()
            if (n >= tavan) return
            if (c.compareAndSet(n, n + 1)) return
        }
    }

    private fun hostBirak(h: String) {
        if (h.isBlank()) return
        val c = hostSayac[h] ?: return
        if (c.decrementAndGet() <= 0) hostSayac.remove(h, c)
    }

    // ------------------------------------------------ izinler

    private fun izinVar(): Boolean {
        if (Tercih.wifiOnly && !wifiMi()) {
            bildirGuncelle("Wi-Fi bekleniyor", "Mobil veride indirme kapali", 0.0)
            return false
        }
        if (Tercih.pilDostu && !sarjdaMi() && pilYuzde() in 0..15) {
            bildirGuncelle("Pil bekleniyor", "Sarja takilinca devam eder", 0.0)
            return false
        }
        if (Zamanlanan.ayarli()) {
            bildirGuncelle("Zamanlama bekleniyor", Zamanlanan.metin(), 0.0)
            return false
        }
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

    // ------------------------------------------------ tek is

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
        calisanIdler[islem.id] = islem
        Kayit.ekle(this, "indirme", "basladi: " + ad)

        // uyanik kal
        var kilit: PowerManager.WakeLock? = null
        try {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            kilit = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "viddown:indirme")
            kilit.acquire(6 * 60 * 60 * 1000L)
        } catch (t: Throwable) { }

        val klasor = File(getExternalFilesDir("Download") ?: filesDir, "").apply { mkdirs() }
        var hata = ""
        var yerel = ""

        try {
            // 6.41: hiz siniri her ise baslarken AYARLARDAN tazelenir.
            // Eskiden yalniz >0 iken yaziliyordu; is kaydinda eski bir "hiz"
            // degeri kalirsa ayar "sinirsiz"a cekilse bile o is yavas kaliyordu.
            if (Tercih.hizSiniriKb > 0) {
                try { job.put("hiz", Tercih.hizSiniriKb) } catch (t: Throwable) { }
                try {
                    Kayit.ekle(this, "indirme",
                        "hiz siniri: " + Tercih.hizSiniriKb + " KB/s (Ayarlar)")
                } catch (t: Throwable) { }
            } else {
                try { job.remove("hiz") } catch (t: Throwable) { }
            }
            // 6.42: akistan es zamanli parca sayisi (Ayarlar, varsayilan 8)
            try { job.put("parca", Tercih.parcaIsci) } catch (t: Throwable) { }
            // Site profilinden ogrenilmis basliklari tamamla (#2)
            try {
                val b = JSONObject(job.optString("headers", "{}"))
                Profil.tamamla(b, job.optString("url"), site)
                job.put("headers", b.toString())
            } catch (t: Throwable) { }

            val mod2 = Python.getInstance().getModule("viddown_core")
            try {
                if (Yol.cerez.isNotBlank()) mod2.callAttr("ayar", Yol.cerez)
            } catch (t: Throwable) { }

            val prog = PyProgress { pct, mb, top, hiz, eta, asama ->
                // Duraklat/iptal: Python dongusu bayragi gorunce durur ve
                // yarim segmentler diskte kalir (devam icin).
                // 6.16: kart uzerindeki "Durdur" YALNIZCA bu URL'yi hedefler;
                // ayni anda inen diger videolar etkilenmez.
                try {
                    if (duraklat) {
                        mod2.callAttr("iptal", "duraklat")
                    } else if (iptalMi(islem.id)) {
                        val neden = if (duraklatMi(islem.id)) "duraklat" else "iptal"
                        mod2.callAttr("iptal", neden, islem.url)
                    }
                } catch (t: Throwable) { }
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
                    val n = calisan.get()
                    val ek = if (n > 1) "  ·  " + n + " paralel" else ""
                    bildirGuncelle(islem.asama, islem.ad + ek, pct)
                    // 6.18: Python'un kullandigi gecici klasoru ise yaz.
                    // Uygulama indirme/birlestirme sirasinda kapatilirsa bile
                    // acilista is bu klasorden devam eder; TUM video yeniden
                    // inmez. (Eskiden kayit yoktu -> sifirdan iniyordu.)
                    if (job.optString("devam").isBlank()) {
                        try {
                            val k = mod2.callAttr(
                                "son_klasor", islem.url,
                                job.optDouble("bas", 0.0),
                                job.optDouble("son", 0.0)
                            )
                                .toString()
                            if (k.isNotBlank() && k != "None") {
                                job.put("devam", k)
                                Bekleyen.kaydet(this@DownloadService,
                                    hepsi() + job)
                            }
                        } catch (t2: Throwable) { }
                    }
                }
            }

            var deneme = 0
            while (true) {
                hata = ""
                yerel = ""
                try {
                    val r = JSONObject(
                        mod2.callAttr(
                            "download", job.toString(), klasor.absolutePath, Yol.ffmpeg, prog
                        ).toString()
                    )
                    if (r.has("hata")) {
                        hata = r.optString("hata")
                        // Hata olsa bile yarim segmentler varsa KAYBETME:
                        // sonraki deneme kaldigi yerden devam eder.
                        try {
                            val d = r.optString("devam")
                            if (d.isNotBlank()) job.put("devam", d)
                        } catch (t: Throwable) { }
                        val km = r.optDouble("kismi_mb", 0.0)
                        if (km > 0) islem.mb = km
                    } else {
                        yerel = r.optString("dosya")
                        // 6.18: Python'un MP4 cevirme hatasi kaybolmasin
                        val mp4Hata = r.optString("mp4_hata") +
                            (if (r.optString("ts_hata").isNotBlank())
                                " | ts: " + r.optString("ts_hata") else "") +
                            (if (r.optString("m4_hata").isNotBlank())
                                " | mp4: " + r.optString("m4_hata") else "")
                        if (mp4Hata.isNotBlank()) {
                            try {
                                Kayit.ekle(this, "indirme",
                                    "mp4 cevrilemedi: " + mp4Hata.take(200))
                            } catch (t: Throwable) { }
                        }
                        // .ts cikti: MediaMuxer ile MP4'e cevirmeyi dene
                        // (basari olmazsa .ts kalir; ses zaten icindedir)
                        if (r.optInt("mp4_dene", 0) == 1 && yerel.endsWith(".ts")) {
                            try {
                                islem.asama = "MP4'e ceviriyor"
                                Isler.haber()
                                val m = Birlestir.remux(
                                    yerel, yerel.removeSuffix(".ts") + ".mp4"
                                )
                                if (m.oldu) {
                                    try { File(yerel).delete() } catch (t: Throwable) { }
                                    yerel = m.yol
                                } else {
                                    Kayit.ekle(this, "indirme",
                                        "mp4 cevrilemedi (.ts kaldi): " +
                                            m.hata.take(80))
                                }
                            } catch (t: Throwable) { }
                        }
                        try {
                            val a = r.optString("altyazi")
                            if (a.isNotBlank()) islem.altyazi = a
                        } catch (t: Throwable) { }
                        // ffmpeg calismiyorsa Python iki parca indirdi:
                        // birlestirmeyi Android'in MediaMuxer'i yapar; olmazsa
                        // TS bayt birlestirmesine duser (her zaman oynatilir).
                        if (r.optInt("birlestir", 0) == 1) {
                            val par = r.optJSONArray("parcalar")
                            val vp = par?.optString(0) ?: ""
                            val ap = par?.optString(1) ?: ""
                            islem.asama = "Birlestiriliyor"
                            Isler.haber()
                            Kayit.ekle(this, "indirme",
                                "birlestirme (MediaMuxer): " + islem.ad.take(40))
                            val guvenli = islem.ad
                                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                                .take(100).ifBlank { "video" }
                            val hedefDosya = File(klasor, guvenli + ".mp4")
                            val s2 = Birlestir.birlestir(vp, ap, hedefDosya.absolutePath)
                            if (s2.oldu) {
                                yerel = s2.yol
                                try { File(vp).delete() } catch (t: Throwable) { }
                                try { File(ap).delete() } catch (t: Throwable) { }
                                // bos gecici klasoru de sil
                                try {
                                    val g = File(vp).parentFile
                                    if (g != null && g.absolutePath != klasor.absolutePath &&
                                        (g.name.startsWith(".yt_") || g.name.startsWith(".tmp_"))
                                    ) g.delete()
                                } catch (t: Throwable) { }
                                Kayit.ekle(this, "indirme",
                                    (if (s2.yedek) "birlestirildi (TS yedek): "
                                    else "birlestirildi (MediaMuxer): ") +
                                        islem.ad.take(40))
                            } else {
                                // MediaMuxer olmadi: Python'da TS birlestir
                                // (tek dosya, sesli).
                                var tsOldu = false
                                try {
                                    islem.asama = "Birlestiriliyor (TS)"
                                    Isler.haber()
                                    val tsHedef = File(klasor, guvenli + ".ts")
                                    val rr = Arayuz.py(
                                        this, "ts_iki", vp, ap, tsHedef.absolutePath
                                    )
                                    val ty = rr.optString("dosya")
                                    if (ty.isNotBlank() && File(ty).isFile) {
                                        yerel = ty
                                        tsOldu = true
                                        try { File(vp).delete() } catch (t: Throwable) { }
                                        try { File(ap).delete() } catch (t: Throwable) { }
                                        Kayit.ekle(this, "indirme",
                                            "birlestirildi (TS, sesli): " +
                                                islem.ad.take(40))
                                    } else {
                                        Kayit.ekle(this, "indirme",
                                            "ts birlestirme hatasi: " +
                                                rr.optString("hata").take(120))
                                    }
                                } catch (t: Throwable) { }
                                if (!tsOldu) {
                                    hata = "Birlestirme basarisiz: " + s2.hata +
                                        "\nvideo: " + vp + "\nses: " + ap +
                                        (if (mp4Hata.isNotBlank())
                                            "\npython mp4: " + mp4Hata else "")
                                }
                            }
                        }
                        // Yalnizca ses: TS'ten m4a'ya paketle
                        if (r.optInt("ses_birlestir", 0) == 1) {
                            val par = r.optJSONArray("parcalar")
                            val ap = par?.optString(1) ?: ""
                            islem.asama = "Ses paketleniyor"
                            Isler.haber()
                            val guvenli = islem.ad
                                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                                .take(100).ifBlank { "ses" }
                            val hedefDosya = File(klasor, guvenli + ".m4a")
                            val s3 = Birlestir.birlestir("", ap, hedefDosya.absolutePath)
                            if (s3.oldu) {
                                yerel = s3.yol
                                try { File(ap).delete() } catch (t: Throwable) { }
                                Kayit.ekle(this, "indirme", "ses paketlendi: " +
                                    islem.ad.take(40))
                            } else {
                                hata = "Ses paketlenemedi: " + s3.hata
                            }
                        }
                    }
                    // Devam icin yarim kalan klasor
                    try {
                        val d = r.optString("devam")
                        if (d.isNotBlank()) job.put("devam", d)
                    } catch (t: Throwable) { }
                } catch (t: Throwable) {
                    hata = (t.javaClass.simpleName ?: "Hata") + ": " + (t.message ?: "")
                }
                if (hata.isBlank() && yerel.isNotBlank()) break
                if (iptalMi(islem.id) || duraklat) break
                deneme++
                islem.deneme = deneme
                if (deneme > 2 || !yenidenDenenir(hata)) break
                val devamVar = try {
                    job.optString("devam").isNotBlank()
                } catch (t: Throwable) { false }
                islem.asama = if (devamVar)
                    "Kaldigi yerden deneniyor (" + deneme + "/2)"
                else "Tekrar deneniyor (" + deneme + "/2)"
                Isler.haber()
                Kayit.ekle(this, "indirme", "yeniden: " + islem.ad + " #" + deneme)
                var b = 0
                while (b < deneme * 25 && !iptalMi(islem.id) && !duraklat) {
                    Thread.sleep(100)
                    b++
                }
                if (iptalMi(islem.id) || duraklat) break
            }
        } catch (t: Throwable) {
            hata = (t.javaClass.simpleName ?: "Hata") + ": " + (t.message ?: "")
        } finally {
            try { kilit?.release() } catch (t: Throwable) { }
        }

        val sebep = iptaller.remove(islem.id)
        calisanIdler.remove(islem.id)

        // 6.17: dosya HAZIR olduysa (birleştirme bitti) geç gelen Duraklat /
        // Iptal isteği onu çöpe atmaz. Eskiden bu durumda iş "duraklatildi"
        // sayılıyor, geçici klasördeki parçalar zaten silindiği için "Devam"
        // deyince her şey SIFIRDAN iniyordu.
        val hazirDosya = hata.isBlank() && yerel.isNotBlank() && File(yerel).isFile
        if (sebep != null && hazirDosya) {
            Kayit.ekle(this, "indirme",
                "gec duraklat yok sayildi, dosya hazir: " + islem.ad.take(40))
        }

        if (sebep != null && !hazirDosya) {
            if (sebep == "duraklat" || (duraklat && sebep != "iptal")) {
                islem.durum = Durum.DURAKLATILDI
                islem.asama = "Duraklatildi"
                islem.bitti = true
                try { job.put("__duraklat", 1) } catch (t: Throwable) { }
                duran.add(job)
                Isler.haber()
                Bekleyen.kaydet(this, hepsi())
                Kayit.ekle(this, "indirme", "duraklatildi: " + islem.ad)
                calisan.decrementAndGet()
                return
            }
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
            val boyut = f.length()
            val yayin = Medya.yayinla(this, f)
            islem.dosya = if (yayin.isNotBlank()) yayin else f.absolutePath
            islem.pct = 100.0
            islem.asama = "Tamamlandi"
            islem.hata = ""
            islem.bitti = true
            islem.durum = Durum.TAMAM

            // ONEMLI: dosya Downloads/Viddown'a (veya secilen klasore) kopyalandi.
            // Uygulama ici kopya artik gereksiz — ayni video iki kez yer kaplamasin.
            if (yayin.isNotBlank() && yayin != f.absolutePath) {
                val uzak = Medya.boyut(this, yayin)
                // boyut okunamadiysa (bazi saglayicilar) yine sil: indirme basarili
                if (uzak < 0 || uzak >= (boyut * 99L / 100L)) {
                    try {
                        if (f.delete()) {
                            Kayit.ekle(
                                this, "depolama",
                                "uygulama ici kopya silindi: " + islem.ad.take(50)
                            )
                        }
                    } catch (t: Throwable) { }
                } else {
                    Kayit.ekle(
                        this, "depolama",
                        "kopya eksik, yerel korundu (" + uzak + "/" + boyut + ")"
                    )
                }
            }

            Profil.basarili(job.optString("url"))
            // Bu cihazda indirilen toplam veri sayaci (gecmis 300 kayitta kesilse de birikir)
            try { Tercih.indirmeEklendi(boyut) } catch (t: Throwable) { }
            Depo.ekle(this, islem)
            // Alt yaziyi da Downloads/Viddown'a kopyala (arsiv). Yerel kopya
            // oynatici icin kalir: Medya.temizle onu korur.
            if (islem.altyazi.isNotBlank()) {
                try {
                    val af = File(islem.altyazi)
                    if (af.isFile) {
                        val au = Medya.yayinla(this, af)
                        if (au.isNotBlank()) {
                            Kayit.ekle(this, "indirme", "altyazi: " + af.name)
                        }
                    }
                } catch (t: Throwable) { }
            }
            titret()
            // #I: depolama kurallari (son N bolum / bos alan esigi)
            try {
                val s2 = Temizlik.kur(this)
                if (s2 > 0) Kayit.ekle(this, "temizlik", s2.toString() + " eski kayit silindi")
            } catch (t: Throwable) { }
            bildirGuncelle("Tamamlandi: " + islem.ad, Arayuz.meta(islem), 100.0, bitti = true)
            Kayit.ekle(this, "indirme", "bitti: " + islem.ad + " (" +
                "%.1f".format(boyut / 1048576.0) + " MB)")
        } else {
            islem.hata = if (hata.isBlank()) "Dosya olusmadi" else ipucu(hata)
            islem.asama = "Hata"
            islem.bitti = true
            islem.durum = Durum.HATA
            // "Yeniden dene" basta indirmesin: yarim segmentlerin yolu kayda gecsin
            try { islem.isJson = job.toString() } catch (t: Throwable) { }
            Depo.ekle(this, islem)
            bildirGuncelle(
                "Indirme basarisiz: " + islem.ad, islem.hata.take(120), 0.0, bitti = true
            )
            Kayit.ekle(this, "hata", islem.ad + " :: " + hata.take(300))
        }
        Isler.haber()
        Widget.yenile(this)
        calisan.decrementAndGet()
        Bekleyen.kaydet(this, hepsi())
    }

    /** #30: indirme bitince kisa titresim (ayarda kapali olabilir). */
    private fun titret() {
        if (!Tercih.titresim) return
        try {
            val v = getSystemService(VIBRATOR_SERVICE) as android.os.Vibrator
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(android.os.VibrationEffect.createOneShot(60, 90))
            }
        } catch (t: Throwable) { }
    }

    /**
     * Yalnizca GECICI hatalarda tekrar dene. Kalici hatalarda tekrar denemek
     * dosyayi bastan indirmekten baska ise yaramaz (film sitelerinde "tekrar
     * tekrar iniyor" sikayetinin sebeplerinden biri buydu).
     */
    private fun yenidenDenenir(h: String): Boolean {
        val a = h.lowercase()
        val kalici = arrayOf(
            "drm", "unsupported url", "permission denied", "eperm",
            "aes", "sifreli", "ffmpeg ikilisi", "no space", "enospc",
            "disk dolu", "http error 40", " 401", " 403", " 404", " 410",
            "is not a valid url", "birlestir", "mergemuxer",
            "not supported", "desteklemiyor"
        )
        for (k in kalici) if (a.contains(k)) return false
        // 6.30: DNS hatalari da gecicidir (Wi-Fi bir an kopar, alan adi
        // cozulemez: "[Errno 7] No address associated with hostname").
        // Eskiden bu hata tek denemede isi "Hata" yapiyordu.
        if (a.contains("no address associated") || a.contains("getaddrinfo") ||
            a.contains("name or service not known") || a.contains("nodename nor servname") ||
            a.contains("errno 7") || a.contains("errno -2") || a.contains("errno -3") ||
            a.contains("network is unreachable") || a.contains("errno 101") ||
            a.contains("temporary failure in name resolution")
        ) return true
        return a.contains("timeout") || a.contains("timed out") ||
            a.contains("connection") || a.contains("reset by peer") ||
            a.contains("temporary") || a.contains("too many requests") ||
            a.contains("429") || a.contains("http error 5")
    }

    private fun ipucu(h: String): String {
        val a = h.lowercase()
        val ek = when {
            // 6.30: DNS / ag kopmasi — en sik gorulen hata
            a.contains("no address associated") || a.contains("getaddrinfo") ||
                a.contains("name or service not known") || a.contains("errno 7") ||
                a.contains("network is unreachable") ||
                a.contains("temporary failure in name resolution") ->
                "\n\nIpucu: Internet baglantisi koptu ya da alan adi cozulemedi " +
                    "(Wi-Fi/veri bir an kesilmis olabilir). Yeniden dene'ye bas — " +
                    "indirilmis parcalar saklanir, kaldigi yerden devam eder."
            a.contains("postprocessing") || a.contains("stream #") ->
                "\n\nIpucu: Ses/video kodegi konteynere uymadi. Baska kalite dene."
            a.contains("bot") || a.contains("sign in") || a.contains("cookies") ->
                "\n\nIpucu: Ayarlar > Cerez bolumune cookies.txt icerigini ekle."
            a.contains("ffmpeg") || a.contains("merging of multiple") ->
                "\n\nIpucu: Video ve ses ayri akislarda geliyor ve birlestirme " +
                "basarisiz oldu. Bu surumde birlestirme Android'in kendi " +
                "MediaMuxer'i ile yapilir; yine olmazsa Ayarlar'da ffmpeg " +
                "satirina uzun basip test sonucunu bana gonder."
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

    @Volatile private var sonT = 0L

    // ------------------------------------------------ bildirim

    private fun pIntent(istek: Int, eylem: String): PendingIntent =
        PendingIntent.getService(
            this, istek,
            Intent(this, DownloadService::class.java).setAction(eylem),
            PendingIntent.FLAG_IMMUTABLE
        )

    private fun bildirim(baslik: String, metin: String, pct: Double): Notification {
        val ac = PendingIntent.getActivity(
            this, 0, packageManager.getLaunchIntentForPackage(packageName),
            PendingIntent.FLAG_IMMUTABLE
        )
        val b = NotificationCompat.Builder(this, KANAL)
            .setSmallIcon(
                if (duraklat) android.R.drawable.ic_media_pause
                else android.R.drawable.stat_sys_download
            )
            .setContentTitle(baslik)
            .setContentText(metin)
            .setContentIntent(ac)
            .setOnlyAlertOnce(true)
            .setOngoing(true)

        if (!duraklat && pct > 0.5) {
            b.setProgress(100, pct.toInt().coerceIn(0, 100), false)
        }
        if (duraklat) {
            b.addAction(android.R.drawable.ic_media_play, "Devam", pIntent(2, EYLEM_DEVAM))
        } else {
            b.addAction(android.R.drawable.ic_media_pause, "Duraklat", pIntent(3, EYLEM_DURAKLAT))
        }
        b.addAction(android.R.drawable.ic_menu_close_clear_cancel, "Iptal", pIntent(1, EYLEM_DURDUR))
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
