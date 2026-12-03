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

/** Kullanici tercihleri (SharedPreferences). */
object Tercih {
    private const val DOSYA = "tercih"
    private fun p(c: Context) = c.getSharedPreferences(DOSYA, Context.MODE_PRIVATE)

    /** Arama motoru anahtari: "google" | "ddg" | "bing" | "yandex" */
    var aramaMotoru: String
        get() = ANLIK.aramaMotoru
        set(v) { ANLIK.aramaMotoru = v }

    /** Bellek ici kopya (her cagride SharedPreferences acmamak icin). */
    private val ANLIK = object {
        var aramaMotoru: String = "google"
    }

    fun yukle(c: Context) {
        ANLIK.aramaMotoru = p(c).getString("arama", "google") ?: "google"
        guncellemeSon = p(c).getLong("guncelleme_son", 0L)
        Engel.acik = p(c).getBoolean("reklam", true)
        yokSayilanSurum = p(c).getString("yok_say", "") ?: ""
    }

    fun aramaKaydet(c: Context, anahtar: String) {
        ANLIK.aramaMotoru = anahtar
        p(c).edit().putString("arama", anahtar).apply()
    }

    @Volatile var guncellemeSon: Long = 0L
    @Volatile var yokSayilanSurum: String = ""

    fun reklamKaydet(c: Context, acik: Boolean) {
        Engel.acik = acik
        p(c).edit().putBoolean("reklam", acik).apply()
    }

    fun guncellemeZamani(c: Context, t: Long) {
        guncellemeSon = t
        p(c).edit().putLong("guncelleme_son", t).apply()
    }

    fun yokSay(c: Context, surum: String) {
        yokSayilanSurum = surum
        p(c).edit().putString("yok_say", surum).apply()
    }

    /** Arama motoru: ad, arama adresi, ana sayfa. */
    fun motorlar(): List<Triple<String, String, String>> = listOf(
        Triple("Google", "https://www.google.com/search?q=", "https://www.google.com"),
        Triple("DuckDuckGo", "https://duckduckgo.com/?q=", "https://duckduckgo.com"),
        Triple("Bing", "https://www.bing.com/search?q=", "https://www.bing.com"),
        Triple("Yandex", "https://yandex.com/search/?text=", "https://yandex.com")
    )

    fun anaSayfa(): String = when (ANLIK.aramaMotoru) {
        "ddg" -> "https://duckduckgo.com"
        "bing" -> "https://www.bing.com"
        "yandex" -> "https://yandex.com"
        else -> "https://www.google.com"
    }

    fun aramaAdresi(sorgu: String): String {
        val taban = motorlar().firstOrNull {
            when (ANLIK.aramaMotoru) {
                "ddg" -> it.first == "DuckDuckGo"
                "bing" -> it.first == "Bing"
                "yandex" -> it.first == "Yandex"
                else -> it.first == "Google"
            }
        }?.second ?: "https://www.google.com/search?q="
        return taban + Uri.encode(sorgu)
    }
}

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

    /** Gunde en fazla bir kez, arka planda. */
    fun belkiDenetle(c: Context, sessiz: Boolean = true) {
        val simdi = System.currentTimeMillis()
        if (simdi - Tercih.guncellemeSon < 6L * 3600 * 1000) return
        Tercih.guncellemeZamani(c, simdi)
        val uyg = c.applicationContext
        Thread {
            val s = denetle(uyg) ?: return@Thread
            if (s.surum == Tercih.yokSayilanSurum) return@Thread
            bildirimGonder(uyg, s)
        }.start()
    }
}
