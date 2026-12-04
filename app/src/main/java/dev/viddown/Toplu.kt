package dev.viddown

import android.content.Context
import android.net.Uri
import org.json.JSONObject

/**
 * Toplu (sezon) kuyruk: bolum baglantilarini sirayla cozer ve en iyi
 * kaliteyi kuyruga ekler. Her adim arasinda 1.2 sn bekler (site yormasin).
 */
object Toplu {

    interface Dinleyici { fun durum(mesaj: String, oran: Int) }

    @Volatile private var calisiyor = false

    fun calisiyorMu(): Boolean = calisiyor

    /**
     * @param baglantilar bolum URL listesi
     * @param mod dosya bicimi (mp4/mkv/m4a)
     * @param kalite hedef yukseklik (0 = en iyi)
     */
    fun baslat(
        c: Context,
        baglantilar: List<String>,
        mod: String,
        kalite: Int,
        dinle: Dinleyici?
    ) {
        if (calisiyor) { dinle?.durum("Zaten calisiyor", 0); return }
        calisiyor = true
        val uyg = c.applicationContext
        Thread {
            var eklenen = 0
            var hatali = 0
            val toplam = baglantilar.size
            baglantilar.forEachIndexed { i, link ->
                dinle?.durum("Cozuluyor " + (i + 1) + "/" + toplam, (i * 100) / toplam)
                try {
                    val r = Arayuz.py(uyg, "ytdlp_info", link, "{}",
                        uyg.filesDir.absolutePath, Yol.ffmpeg)
                    if (r.has("hata")) {
                        hatali++
                    } else {
                        val sec = r.optJSONArray("secenekler")
                        var enIyi: JSONObject? = null
                        if (sec != null) {
                            for (k in 0 until sec.length()) {
                                val o = sec.getJSONObject(k)
                                val h = o.optInt("kalite", 0)
                                if (enIyi == null) enIyi = o
                                else if (kalite > 0 && h <= kalite &&
                                    h > enIyi!!.optInt("kalite", 0)
                                ) enIyi = o
                            }
                        }
                        if (enIyi == null) {
                            hatali++
                        } else {
                            val baslik = r.optString("baslik", "video")
                            val job = JSONObject().apply {
                                put(
                                    "kind",
                                    when (r.optString("tur")) {
                                        "hls" -> "hls"
                                        "dosya" -> "dosya"
                                        else -> "yt"
                                    }
                                )
                                put("url", enIyi.optString("url"))
                                put("audio", "")
                                put("headers", "{}")
                                put("ad", Tercih.dosyaAdi(baslik, "", enIyi.optString("etiket")))
                                put("kalite", enIyi.optString("etiket"))
                                put("yukseklik", enIyi.optInt("kalite", 0))
                                put("sure", r.optDouble("sure", 0.0))
                                put("mod", mod)
                                put("kapak", r.optString("kapak"))
                                put("site", "")
                            }
                            DownloadService.ekle(uyg, job)
                            eklenen++
                        }
                    }
                } catch (t: Throwable) {
                    hatali++
                }
                Thread.sleep(1200)
            }
            calisiyor = false
            Kayit.ekle(uyg, "toplu", "eklenen=" + eklenen + " hatali=" + hatali)
            dinle?.durum(
                "Bitti: " + eklenen + " kuyruga eklendi" +
                    (if (hatali > 0) ", " + hatali + " basarisiz" else ""),
                100
            )
        }.start()
    }
}

/** Zamanlanmis indirme: belirli saate kadar kuyruk bekler. */
object Zamanlanan {
    @Volatile var baslangic: Long = 0L

    fun ayarli(): Boolean = baslangic > System.currentTimeMillis()

    fun kalanDk(): Long = ((baslangic - System.currentTimeMillis()) / 60000).coerceAtLeast(0)

    fun kapat() { baslangic = 0L }

    fun metin(): String {
        if (!ayarli()) return "Kapali"
        val f = java.text.SimpleDateFormat("HH:mm", java.util.Locale.US)
        return "Bugun " + f.format(java.util.Date(baslangic)) +
            " (" + kalanDk() + " dk sonra)"
    }
}
