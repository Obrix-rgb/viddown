package dev.viddown

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.webkit.*
import android.widget.*
import com.chaquo.python.Python
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var urlBar: EditText
    private lateinit var sayac: Button

    private val d get() = resources.displayMetrics.density
    private fun Int.dp() = (this * d).toInt()
    private val fg = Color.parseColor("#dfeee4")
    private val dimk = Color.parseColor("#8baf9b")
    private val card = Color.parseColor("#131e17")
    private val acc = Color.parseColor("#2f6b42")

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)

        val kok = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0b120f"))
        }
        val ust = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(8.dp(), 8.dp(), 8.dp(), 6.dp())
        }
        urlBar = EditText(this).apply {
            hint = "sayfa adresi"
            setSingleLine()
            setTextColor(fg)
            setHintTextColor(dimk)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            setBackgroundColor(card)
            setPadding(12.dp(), 6.dp(), 12.dp(), 6.dp())
        }
        val git = Button(this).apply {
            text = "Git"
            setTextColor(Color.WHITE)
            setBackgroundColor(acc)
            setOnClickListener { yukle(urlBar.text.toString()) }
        }
        ust.addView(urlBar, LinearLayout.LayoutParams(0, -2, 1f))
        ust.addView(git, LinearLayout.LayoutParams(-2, -2)
            .apply { marginStart = 6.dp() })

        val alt = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(8.dp(), 6.dp(), 8.dp(), 10.dp())
        }
        sayac = Button(this).apply {
            text = "Yakalanan (0)"
            setTextColor(Color.WHITE)
            setBackgroundColor(card)
            setOnClickListener { liste() }
        }
        val cerez = Button(this).apply {
            text = "Cerez"
            setTextColor(Color.WHITE)
            setBackgroundColor(card)
            setOnClickListener { cerezSor() }
        }
        alt.addView(sayac, LinearLayout.LayoutParams(0, -2, 1f)
            .apply { marginEnd = 6.dp() })
        alt.addView(cerez, LinearLayout.LayoutParams(-2, -2))

        web = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0b120f"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = true
            settings.userAgentString =
                "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    v: WebView, req: WebResourceRequest
                ): WebResourceResponse? {
                    Sniffer.add(req.url.toString(),
                        req.requestHeaders ?: emptyMap())
                    return null
                }
                override fun shouldOverrideUrlLoading(
                    v: WebView, req: WebResourceRequest
                ): Boolean = !req.url.toString().startsWith("http")
                override fun onPageFinished(v: WebView, u: String?) {
                    if (u != null) urlBar.setText(u)
                    sayac.text = "Yakalanan (" + Sniffer.sayi() + ")"
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(r: PermissionRequest) =
                    r.grant(r.resources)
            }
        }

        kok.addView(ust)
        kok.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        kok.addView(alt)
        setContentView(kok)
    }

    private fun yukle(u: String) {
        var s = u.trim()
        if (s.isEmpty()) return
        if (!s.startsWith("http")) s = "https://" + s
        web.loadUrl(s)
    }

    private fun liste() {
        val cs = Sniffer.list()
        if (cs.isEmpty()) { toast("Henuz akis yok. Videoyu burada oynat."); return }
        val et = cs.map { it.host + "\n" + it.path.take(70) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Yakalanan (" + cs.size + ")")
            .setItems(et) { _, i -> sec(cs[i]) }
            .setNeutralButton("Temizle") { _, _ ->
                Sniffer.clear(); sayac.text = "Yakalanan (0)"
            }
            .setNegativeButton("Kapat", null).show()
    }

    private fun sec(c: Cap) {
        val pd = pd()
        thread {
            val r = try { py("hls_info", c.url, js(c.headers), filesDir.absolutePath) }
            catch (e: Throwable) {
                JSONObject().put("hata", e.javaClass.simpleName + ": " + e.message)
            }
            runOnUiThread {
                pd.dismiss()
                if (r.has("hata")) ytSor(c) else kalite(c, r)
            }
        }
    }

    private fun ytSor(c: Cap) {
        val pd = pd()
        thread {
            val r = try {
                py("ytdlp_info", c.url, js(c.headers), filesDir.absolutePath)
            } catch (e: Throwable) {
                JSONObject().put("hata", e.javaClass.simpleName + ": " + e.message)
            }
            runOnUiThread {
                pd.dismiss()
                if (r.has("hata")) AlertDialog.Builder(this)
                    .setTitle("Indirilemedi")
                    .setMessage(r.optString("hata").take(800))
                    .setPositiveButton("Tamam", null).show()
                else kalite(c, r)
            }
        }
    }

    private fun kalite(c: Cap, info: JSONObject) {
        val sc = info.optJSONArray("secenekler") ?: JSONArray()
        if (sc.length() == 0) { toast("Kalite listesi bos"); return }
        val et = ArrayList<String>()
        for (i in 0 until sc.length()) {
            val o = sc.getJSONObject(i)
            val mb = if (o.isNull("mb")) "?" else "~" + o.optDouble("mb") + " MB"
            et.add(o.optString("etiket") + " · " +
                o.optString("hiz").ifBlank { "?" } + " · " + mb)
        }
        AlertDialog.Builder(this)
            .setTitle(info.optString("baslik", "Kalite"))
            .setItems(et.toTypedArray()) { _, i ->
                val o = sc.getJSONObject(i)
                if (o.optString("ses") == "ayri") sesSor(c, info, o)
                else adSor(c, o, null)
            }
            .setNegativeButton("Vazgec", null).show()
    }

    private fun sesSor(c: Cap, info: JSONObject, v: JSONObject) {
        val grup = v.optString("ses_grup")
        val gs = info.optJSONArray("ses_gruplari") ?: JSONArray()
        var dl: JSONArray? = null
        for (i in 0 until gs.length()) {
            val g = gs.getJSONObject(i)
            if (g.optString("grup") == grup) dl = g.optJSONArray("diller")
        }
        if (dl == null || dl!!.length() == 0) { adSor(c, v, null); return }
        val ad = ArrayList<String>()
        val ur = ArrayList<String>()
        for (i in 0 until dl!!.length()) {
            val x = dl!!.getJSONObject(i)
            ad.add(x.optString("ad", x.optString("dil")))
            ur.add(x.optString("url"))
        }
        AlertDialog.Builder(this)
            .setTitle("Ses dili")
            .setItems(ad.toTypedArray()) { _, i -> adSor(c, v, ur[i]) }
            .setNegativeButton("Sessiz") { _, _ -> adSor(c, v, null) }
            .show()
    }

    private fun adSor(c: Cap, v: JSONObject, au: String?) {
        val g = EditText(this).apply {
            setText(c.path.substringAfterLast("/").substringBefore("?")
                .ifBlank { "video" })
            setSelectAllOnFocus(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Dosya adi")
            .setView(g)
            .setPositiveButton("Indir") { _, _ ->
                val job = JSONObject().apply {
                    put("kind", "hls")
                    put("url", v.optString("url"))
                    put("audio", au ?: "")
                    put("headers", js(c.headers))
                    put("ad", g.text.toString().ifBlank { "video" })
                }
                basla(job)
            }
            .setNegativeButton("Vazgec", null).show()
    }

    private fun cerezSor() {
        val t = EditText(this).apply {
            hint = "# Netscape HTTP Cookie File ..."
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 6
        }
        AlertDialog.Builder(this)
            .setTitle("Cerez (Netscape)")
            .setView(t)
            .setPositiveButton("Kaydet") { _, _ ->
                val f = File(filesDir, "cookies.txt")
                f.writeText(t.text.toString())
                toast("Cerez: " + f.length() + " bayt")
            }
            .setNegativeButton("Vazgec", null).show()
    }

    private fun basla(job: JSONObject) {
        val i = Intent(this, DownloadService::class.java)
            .putExtra("job", job.toString())
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i)
        else startService(i)
        toast("Indirme basladi")
    }

    private fun js(m: Map<String, String>): String {
        val o = JSONObject()
        m.forEach { (k, v) -> o.put(k, v) }
        return o.toString()
    }

    private fun py(ad: String, vararg a: Any?): JSONObject {
        val mod = Python.getInstance().getModule("viddown_core")
        return JSONObject(mod.callAttr(ad, *a).toString())
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    private fun pd(): ProgressDialog = ProgressDialog(this).apply {
        setMessage("Cozuluyor..."); setCancelable(false); show()
    }

    @Deprecated("deprecated in API 33")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }
}
