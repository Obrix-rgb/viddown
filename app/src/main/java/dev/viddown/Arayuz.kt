package dev.viddown

import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.EditText
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object Arayuz {

    const val UA_MOBIL = "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
    const val UA_MASAUSTU = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"

    fun tost(c: Context, s: String) = Toast.makeText(c, s, Toast.LENGTH_LONG).show()

    fun py(c: Context, ad: String, vararg a: Any?): JSONObject {
        if (!Python.isStarted()) Python.start(AndroidPlatform(c.applicationContext))
        val m = Python.getInstance().getModule("viddown_core")
        try {
            if (Yol.cerez.isNotBlank()) m.callAttr("ayar", Yol.cerez)
        } catch (t: Throwable) { }
        return JSONObject(m.callAttr(ad, *a).toString())
    }

    /** Teknik Python/Chaquopy hatalarini kullaniciya anlasilir hale getirir. */
    fun anlasilir(hata: String): String {
        val a = hata.lowercase()
        return when {
            a.contains("genericplatform") || a.contains("python.start") ->
                "Python motoru baslatilamadi. Uygulamayi tamamen kapatip yeniden ac."
            a.contains("unsupported url") || a.contains("is not a valid url") ->
                "Bu adres desteklenmiyor.\n\nVideo sayfasinin kendi adresini kullan " +
                "(ornek: .../watch/123), arama sonucu ya da ana sayfa degil."
            a.contains("bot") || a.contains("sign in") || a.contains("cookies") ->
                "Site bot kontrolu uyguluyor.\n\nAyarlar > Cerez bolumune " +
                "tarayicidan aldigin cookies.txt icerigini yapistir."
            a.contains("drm") ->
                "Icerik DRM korumali, indirilemez."
            a.contains("403") || a.contains("forbidden") ->
                "Sunucu erisimi reddetti. Akisin suresi dolmus olabilir; " +
                "sayfayi yenileyip videoyu tekrar oynat."
            a.contains("manifest degil") || a.contains("parca bulunamadi") ->
                "Yakalanan adres tek bir video parcasi, manifest degil.\n\n" +
                "Tarayici sekmesinde videoyu bastan sona 10-15 saniye oynat, " +
                "sonra Akislar listesinde [M] isaretli olani sec."
            a.contains("timeout") || a.contains("timed out") ->
                "Baglanti zaman asimina ugradi. Agi kontrol edip tekrar dene."
            a.contains("ffmpeg") ->
                "Bu akista ses ayri geliyor ve birlestirme basarisiz oldu."
            else -> hata.take(700)
        }
    }

    fun yukleniyor(c: Context, m: String): ProgressDialog =
        ProgressDialog(c).apply { setMessage(m); setCancelable(false); show() }

    fun hata(c: Context, baslik: String, mesaj: String) {
        AlertDialog.Builder(c)
            .setTitle(baslik)
            .setMessage(mesaj.take(1200))
            .setPositiveButton("Tamam", null)
            .show()
    }

    fun meta(x: Is): String {
        if (x.hata.isNotBlank()) return "Hata: " + x.hata.take(140)
        val s = StringBuilder()
        if (x.toplam > 0) s.append(String.format("%.1f/%.0f MB", x.mb, x.toplam))
        else if (x.mb > 0) s.append(String.format("%.1f MB", x.mb))
        if (x.hiz > 0) {
            if (s.isNotEmpty()) s.append(" · ")
            s.append(String.format("%.2f MB/s", x.hiz))
        }
        if (x.eta > 0) {
            if (s.isNotEmpty()) s.append(" · ")
            s.append(x.eta).append(" sn")
        }
        if (s.isEmpty()) s.append(x.asama)
        if (x.bitti && x.hata.isBlank()) s.append(" · Tamamlandi")
        return s.toString()
    }

    fun dosyaAc(c: Context, yol: String) {
        if (yol.isBlank()) { tost(c, "Dosya yok"); return }
        try {
            val uri = if (yol.startsWith("content://")) Uri.parse(yol)
            else FileProvider.getUriForFile(c, c.packageName + ".fd", File(yol))
            c.startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, Medya.mime(yol))
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            })
        } catch (t: Throwable) {
            tost(c, "Acilamadi: " + (t.message ?: ""))
        }
    }

    fun kaliteSec(f: Fragment, info: JSONObject, sec: (JSONObject, String?) -> Unit) {
        val c = f.requireContext()
        val dizi = info.optJSONArray("secenekler") ?: JSONArray()
        if (dizi.length() == 0) { hata(c, "Kalite", "Secenek bulunamadi."); return }

        val adlar = ArrayList<String>()
        for (i in 0 until dizi.length()) {
            val o = dizi.getJSONObject(i)
            val s = StringBuilder(o.optString("etiket", "?"))
            if (o.optString("hiz").isNotBlank()) s.append(" · ").append(o.optString("hiz"))
            if (!o.isNull("mb")) s.append(" · ~").append(o.optDouble("mb").toInt()).append(" MB")
            val ses = o.optString("ses")
            if (ses == "ayri") s.append(" · ses ayri")
            else if (ses == "yok") s.append(" · SES YOK")
            adlar.add(s.toString())
        }

        AlertDialog.Builder(c)
            .setTitle(info.optString("baslik", "Kalite"))
            .setItems(adlar.toTypedArray()) { _, i ->
                sesSor(f, info, dizi.getJSONObject(i), sec)
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    private fun sesSor(
        f: Fragment, info: JSONObject, o: JSONObject, sec: (JSONObject, String?) -> Unit
    ) {
        if (o.optString("ses") != "ayri") { sec(o, null); return }
        val grup = o.optString("ses_grup")
        val gs = info.optJSONArray("ses_gruplari") ?: JSONArray()
        var bulunan: JSONArray? = null
        for (i in 0 until gs.length()) {
            val g = gs.getJSONObject(i)
            if (g.optString("grup") == grup) bulunan = g.optJSONArray("diller")
        }
        val dl = bulunan
        if (dl == null || dl.length() == 0) { sec(o, null); return }

        val adlar = ArrayList<String>()
        val urls = ArrayList<String>()
        for (i in 0 until dl.length()) {
            val d = dl.getJSONObject(i)
            adlar.add(d.optString("ad", d.optString("dil")))
            urls.add(d.optString("url"))
        }
        AlertDialog.Builder(f.requireContext())
            .setTitle("Ses dili")
            .setItems(adlar.toTypedArray()) { _, i -> sec(o, urls[i]) }
            .setNegativeButton("Sessiz indir") { _, _ -> sec(o, null) }
            .show()
    }

    fun iseVer(f: Fragment, c: Cap?, info: JSONObject, o: JSONObject, ses: String?) {
        val c2 = f.requireContext()
        val etiket = o.optString("etiket")
        val baslik = info.optString("baslik", "video")
        val onerilen = (baslik.substringBeforeLast(".").ifBlank { "video" }) +
            (if (etiket.isNotBlank()) " " + etiket else "")

        val g = EditText(c2).apply {
            setText(onerilen)
            setSelectAllOnFocus(true)
            textSize = 14f
            setSingleLine()
        }

        AlertDialog.Builder(c2)
            .setTitle("Dosya adi")
            .setView(g)
            .setPositiveButton("Indir") { _, _ ->
                val bas = JSONObject()
                c?.headers?.forEach { (k, v) -> bas.put(k, v) }
                if (!bas.has("Referer") && c != null && c.sayfa.isNotBlank()) {
                    bas.put("Referer", c.sayfa)
                }

                val job = JSONObject().apply {
                    put("kind", if (info.optString("tur") == "hls") "hls" else "yt")
                    put("url", o.optString("url"))
                    put("audio", ses ?: "")
                    put("headers", bas.toString())
                    put("ad", g.text.toString().ifBlank { "video" })
                    put("kalite", etiket)
                    put("yukseklik", o.optInt("kalite", 0))
                    put("sure", info.optDouble("sure", 0.0))
                    put("kapak", info.optString("kapak"))
                }
                DownloadService.ekle(c2, job)
                tost(c2, "Kuyruga eklendi")
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }
}
