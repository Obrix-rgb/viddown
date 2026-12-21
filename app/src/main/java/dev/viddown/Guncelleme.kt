package dev.viddown

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** GitHub Releases uzerinden guncelleme denetimi. */
object Guncelleme {

    private const val REPO = "Obrix-rgb/viddown"
    private const val KANAL = "guncelleme"

    data class Sonuc(
        val surum: String,
        val adres: String,
        val notlar: String,
        val boyutMb: Double
    )

    private fun surumParcala(s: String): List<Int> =
        s.trim().removePrefix("v").split(".", "-")
            .mapNotNull { it.takeWhile { ch -> ch.isDigit() }.toIntOrNull() }

    fun dahaYeni(varolan: String, gelen: String): Boolean {
        val a = surumParcala(varolan)
        val b = surumParcala(gelen)
        for (i in 0 until maxOf(a.size, b.size, 1)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (y > x) return true
            if (y < x) return false
        }
        return false
    }

    /** Ag islemi: arka planda cagrilmali. null = hata ya da guncel. */
    fun denetle(c: Context): Sonuc? {
        var bag: HttpURLConnection? = null
        return try {
            bag = URL("https://api.github.com/repos/$REPO/releases/latest")
                .openConnection() as HttpURLConnection
            bag.connectTimeout = 8000
            bag.readTimeout = 10000
            bag.setRequestProperty("Accept", "application/vnd.github+json")
            bag.setRequestProperty("User-Agent", "viddown/" + BuildConfig.VERSION_NAME)
            if (bag.responseCode !in 200..299) return null
            val metin = bag.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
            val j = JSONObject(metin)
            val etiket = j.optString("tag_name")
            if (etiket.isBlank()) return null
            if (!dahaYeni(BuildConfig.VERSION_NAME, etiket)) return null

            var adres = j.optString("html_url")
            var boyut = 0.0
            val varliklar = j.optJSONArray("assets")
            if (varliklar != null) {
                for (i in 0 until varliklar.length()) {
                    val a = varliklar.getJSONObject(i)
                    val ad = a.optString("name")
                    if (ad.endsWith(".apk")) {
                        adres = a.optString("browser_download_url", adres)
                        boyut = a.optDouble("size", 0.0) / 1048576.0
                        break
                    }
                }
            }
            Sonuc(
                etiket,
                adres,
                j.optString("body", "").take(600),
                kotlin.math.round(boyut * 10) / 10.0
            )
        } catch (t: Throwable) {
            null
        } finally {
            try { bag?.disconnect() } catch (t: Throwable) { }
        }
    }

    fun bildirimGonder(c: Context, s: Sonuc) {
        try {
            val nm = c.getSystemService(NotificationManager::class.java) ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val kanal = NotificationChannel(
                    KANAL, "Guncellemeler", NotificationManager.IMPORTANCE_DEFAULT
                )
                kanal.description = "Yeni surum bildirimi"
                nm.createNotificationChannel(kanal)
            }
            val i = Intent(Intent.ACTION_VIEW, Uri.parse(s.adres))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = PendingIntent.getActivity(
                c, 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = NotificationCompat.Builder(c, KANAL)
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("viddown " + s.surum + " hazir")
                .setContentText(
                    "Yeni surum var" + (if (s.boyutMb > 0) " (%.1f MB)".format(s.boyutMb) else "") +
                        " — indirmek icin dokun"
                )
                .setStyle(NotificationCompat.BigTextStyle().bigText(
                    "Yeni surum: " + s.surum + "\n\n" + s.notlar.take(300)
                ))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .build()
            nm.notify(9001, n)
        } catch (t: Throwable) { }
    }

    /**
     * 6.15: ZORUNLU guncelleme kapisi.
     *
     * Yeni surum yayinlandiysa uygulama kullanilamaz hale gelir (kapali
     * diyalog). Karar iki kaynaktan:
     *   1. Daha once bir kez "zorunlu" diye isaretlendiyse: **internet
     *      olmasa da** gecerli — kullanici guncellemeyi kurana kadar kapali
     *      kalir (cevrimdisiyken atlatilamaz).
     *   2. Aksi halde en fazla 10 dakikada bir GitHub'a sorulur.
     * Sunucuya hic ulasilamiyorsa ve onbellek de yoksa uygulama acilir
     * (cevrimdisi kullanicilar hasar gormesin).
     */
    fun zorunluKontrol(c: Context): Sonuc? {
        val gs = Tercih.zorunluSurum
        if (gs.isNotBlank() && dahaYeni(BuildConfig.VERSION_NAME, gs)) {
            return Sonuc(gs, Tercih.zorunluAdres, Tercih.zorunluNot, 0.0)
        }
        val simdi = System.currentTimeMillis()
        if (simdi - Tercih.guncellemeSon < 10L * 60 * 1000) return null
        Tercih.guncellemeZamani(simdi)
        val s = denetle(c) ?: return null
        Tercih.zorunluKaydet(s.surum, s.adres, s.notlar)
        return s
    }

    /** Bu adres bir APK indirme adresi mi? (uygulamanin yonlendirmesi icin) */
    fun githubYeniSurumSayfasi(): String = "https://github.com/$REPO/releases/latest"

    /** Gunde en fazla bir kez, arka planda. */
    fun belkiDenetle(c: Context, sessiz: Boolean = true) {
        val simdi = System.currentTimeMillis()
        if (simdi - Tercih.guncellemeSon < 6L * 3600 * 1000) return
        Tercih.guncellemeZamani(simdi)
        val uyg = c.applicationContext
        Thread {
            val s = denetle(uyg) ?: return@Thread
            if (s.surum == Tercih.yokSayilanSurum) return@Thread
            bildirimGonder(uyg, s)
        }.start()
    }
}
