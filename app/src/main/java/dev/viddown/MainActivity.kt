package dev.viddown

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.app.ProgressDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.*
import android.widget.*
import androidx.core.content.FileProvider
import com.chaquo.python.Python
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

class MainActivity : Activity() {

    private lateinit var web: WebView
    private lateinit var urlBar: EditText
    private lateinit var akisBtn: TextView
    private lateinit var indirBtn: TextView
    private var masaustu = false
    private val h = Handler(Looper.getMainLooper())

    private val d get() = resources.displayMetrics.density
    private val C_BG = Color.parseColor("#0B120F")
    private val C_CARD = Color.parseColor("#14211A")
    private val C_CARD2 = Color.parseColor("#101A14")
    private val C_LINE = Color.parseColor("#27392E")
    private val C_FG = Color.parseColor("#E4F2E9")
    private val C_DIM = Color.parseColor("#8FB39C")
    private val C_ACC = Color.parseColor("#4EA86A")
    private val C_OK = Color.parseColor("#6FD58C")
    private val C_ERR = Color.parseColor("#E88A8A")
    private val C_WARN = Color.parseColor("#E3C06A")

    private fun Int.dp() = (this * d).toInt()

    private fun arka(renk: Int, yari: Int = 12, kenar: Int = 0): GradientDrawable =
        GradientDrawable().apply {
            setColor(renk)
            cornerRadius = yari * d
            if (kenar != 0) setStroke(1.dp().coerceAtLeast(1), kenar)
        }

    private fun tv(m: String, b: Float = 14f, r: Int = C_FG, kalin: Boolean = false) =
        TextView(this).apply {
            text = m
            textSize = b
            setTextColor(r)
            if (kalin) setTypeface(typeface, Typeface.BOLD)
        }

    private fun btn(m: String, on: Boolean = false): TextView =
        tv(m, 13f, if (on) Color.WHITE else C_FG, true).apply {
            gravity = Gravity.CENTER
            background = if (on) arka(C_ACC) else arka(C_CARD, 12, C_LINE)
            isClickable = true
        }

    private fun cip(m: String, r: Int): TextView =
        tv(m, 10.5f, r).apply {
            setPadding(8.dp(), 3.dp(), 8.dp(), 3.dp())
            background = arka(C_CARD2, 8, C_LINE)
            layoutParams = LinearLayout.LayoutParams(-2, -2)
                .apply { marginEnd = 5.dp() }
        }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)

        val kok = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C_BG)
        }

        val ust = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(10.dp(), 10.dp(), 10.dp(), 6.dp())
        }
        val geri = tv("‹", 26f, C_FG).apply {
            gravity = Gravity.CENTER
            isClickable = true
            setOnClickListener { if (web.canGoBack()) web.goBack() }
            layoutParams = LinearLayout.LayoutParams(34.dp(), 42.dp())
        }
        urlBar = EditText(this).apply {
            hint = "adres veya arama"
            setSingleLine()
            textSize = 14f
            setTextColor(C_FG)
            setHintTextColor(C_DIM)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
            background = arka(C_CARD, 12, C_LINE)
            setPadding(14.dp(), 8.dp(), 14.dp(), 8.dp())
        }
        val git = btn("Git", true).apply {
            setOnClickListener { yukle(urlBar.text.toString()) }
            layoutParams = LinearLayout.LayoutParams(60.dp(), 42.dp())
                .apply { marginStart = 6.dp() }
        }
        ust.addView(geri)
        ust.addView(urlBar, LinearLayout.LayoutParams(0, 42.dp(), 1f))
        ust.addView(git)

        web = WebView(this).apply {
            setBackgroundColor(C_BG)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            settings.userAgentString = UA_MASAUSTU.degisebilir(masaustu)
            addJavascriptInterface(Kopru(), "VD")
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    v: WebView, r: WebResourceRequest
                ): WebResourceResponse? {
                    Sniffer.add(
                        r.url.toString(),
                        r.requestHeaders ?: emptyMap(),
                        v.url ?: ""
                    )
                    return null
                }

                override fun shouldOverrideUrlLoading(
                    v: WebView, r: WebResourceRequest
                ): Boolean {
                    val u = r.url.toString()
                    if (u.startsWith("http")) return false
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, r.url))
                    } catch (_: Throwable) {
                    }
                    return true
                }

                override fun onPageStarted(v: WebView?, u: String?, f: Any?) {
                    v?.evaluateJavascript(JS_KANCA, null)
                }

                override fun onPageFinished(v: WebView?, u: String?) {
                    if (u != null) urlBar.setText(u)
                    v?.evaluateJavascript(JS_KANCA, null)
                    sayac()
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(r: PermissionRequest) =
                    r.grant(r.resources)
            }
        }

        val alt = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(10.dp(), 6.dp(), 10.dp(), 12.dp())
        }
        akisBtn = btn("Akislar (0)").apply {
            setOnClickListener { akisPencere() }
            layoutParams = LinearLayout.LayoutParams(0, 44.dp(), 1f)
                .apply { marginEnd = 6.dp() }
        }
        indirBtn = btn("Indirmeler").apply {
            setOnClickListener { indirPencere() }
            layoutParams = LinearLayout.LayoutParams(0, 44.dp(), 1f)
                .apply { marginEnd = 6.dp() }
        }
        val menu = btn("⋯").apply {
            setOnClickListener { menuAc() }
            layoutParams = LinearLayout.LayoutParams(52.dp(), 44.dp())
        }
        alt.addView(akisBtn)
        alt.addView(indirBtn)
        alt.addView(menu)

        kok.addView(ust)
        kok.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        kok.addView(alt)
        setContentView(kok)

        web.loadUrl("https://www.google.com")
        h.postDelayed(object : Runnable {
            override fun run() {
                sayac()
                h.postDelayed(this, 1500)
            }
        }, 1500)
    }

    private fun sayac() {
        akisBtn.text = "Akislar (" + Sniffer.sayi() + ")"
    }

    private fun yukle(g: String) {
        var s = g.trim()
        if (s.isEmpty()) return
        if (!s.contains(".") || s.contains(" ")) {
            s = "https://duckduckgo.com/?q=" +
                java.net.URLEncoder.encode(s, "UTF-8")
        } else if (!s.startsWith("http")) {
            s = "https://" + s
        }
        web.loadUrl(s)
    }

    private inner class Kopru {
        @JavascriptInterface
        fun url(u: String, sayfa: String) {
            if (!Sniffer.medyaMi(u)) return
            h.post {
                Sniffer.add(u, emptyMap(), sayfa)
                sayac()
            }
        }
    }

    // ------------------------------------------------ akis listesi
    private fun kart(c: Cap): LinearLayout {
        val k = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = arka(C_CARD, 14, C_LINE)
            setPadding(12.dp(), 11.dp(), 12.dp(), 11.dp())
            layoutParams = LinearLayout.LayoutParams(-1, -2)
                .apply { bottomMargin = 8.dp() }
        }
        k.addView(tv(c.host, 13.5f, C_FG, true).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        k.addView(tv(c.path.take(90), 11f, C_DIM).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, 3.dp(), 0, 6.dp())
        })
        val cipSatir = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        if (c.url.contains(".mpd")) cipSatir.addView(cip("DASH", C_DIM))
        else cipSatir.addView(cip("HLS", C_DIM))
        if (c.masterMi) cipSatir.addView(cip("master", C_OK))
        if (c.sesMi) cipSatir.addView(cip("ses olabilir", C_WARN))
        k.addView(cipSatir)

        val satir = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 8.dp(), 0, 0)
        }
        val in1 = btn("Indir", true).apply {
            layoutParams = LinearLayout.LayoutParams(0, 36.dp(), 1f)
                .apply { marginEnd = 6.dp() }
            setOnClickListener { bilgiSor(c) }
        }
        val kopya = btn("Kopyala").apply {
            layoutParams = LinearLayout.LayoutParams(0, 36.dp(), 1f)
                .apply { marginEnd = 6.dp() }
            setOnClickListener {
                val cm = getSystemService(CLIPBOARD_SERVICE)
                    as android.content.ClipboardManager
                cm.setPrimaryClip(
                    android.content.ClipData.newPlainText("url", c.url)
                )
                toast("Adres kopyalandi")
            }
        }
        val sil = btn("Sil").apply {
            layoutParams = LinearLayout.LayoutParams(0, 36.dp(), 1f)
            setOnClickListener {
                Sniffer.list().filter { it.url == c.url }
                    .forEach { _ -> }
                Sniffer.clear()
                akisPencere()
            }
        }
        satir.addView(in1)
        satir.addView(kopya)
        satir.addView(sil)
        k.addView(satir)
        return k
    }

    private fun akisPencere() {
        val cs = Sniffer.list()
        val govde = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14.dp(), 6.dp(), 14.dp(), 14.dp())
        }
        if (cs.isEmpty()) {
            govde.addView(tv(
                "Henuz akis yok.\n\nAsagidaki adresi ac, videoyu bu " +
                "tarayicida oynat, 10 saniye bekle.",
                13f, C_DIM
            ))
        } else {
            govde.addView(tv(
                cs.size.toString() + " akis yakalandi", 12f, C_DIM
            ).apply { setPadding(0, 0, 0, 8.dp()) })
            cs.forEach { govde.addView(kart(it)) }
            govde.addView(btn("Hepsini temizle").apply {
                layoutParams = LinearLayout.LayoutParams(-1, 40.dp())
                    .apply { topMargin = 4.dp() }
                setOnClickListener {
                    Sniffer.clear()
                    sayac()
                    toast("Temizlendi")
                }
            })
        }
        pencere("Yakalanan akislar", govde)
    }

    // ------------------------------------------------ indirmeler
    private fun indirPencere() {
        val govde = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14.dp(), 6.dp(), 14.dp(), 14.dp())
        }
        val dlg = pencere("Indirmeler", govde, tut = true)
        val yenile = object : Runnable {
            override fun run() {
                govde.removeAllViews()
                val isler = Isler.list()
                if (isler.isEmpty()) {
                    govde.addView(tv("Aktif indirme yok.", 13f, C_DIM))
                }
                isler.forEach { is ->
                    val k = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = arka(C_CARD, 14, C_LINE)
                        setPadding(12.dp(), 10.dp(), 12.dp(), 10.dp())
                        layoutParams = LinearLayout.LayoutParams(-1, -2)
                            .apply { bottomMargin = 8.dp() }
                    }
                    k.addView(tv(is.ad, 13.5f, C_FG, true))
                    val p = ProgressBar(
                        this@MainActivity, null,
                        android.R.attr.progressBarStyleHorizontal
                    ).apply {
                        max = 100
                        progress = is.pct.toInt()
                        layoutParams = LinearLayout.LayoutParams(-1, 8.dp())
                            .apply {
                                topMargin = 7.dp()
                                bottomMargin = 5.dp()
                            }
                    }
                    k.addView(p)
                    val m = StringBuilder()
                    m.append("%.1f%%".format(is.pct))
                    if (is.hiz > 0) m.append(" · %.2f MB/s".format(is.hiz))
                    if (is.eta > 0) m.append(" · %d sn".format(is.eta))
                    if (is.toplam > 0)
                        m.append(" · %.0f/%.0f MB".format(is.mb, is.toplam))
                    k.addView(tv(m.toString(), 11f, C_DIM))
                    if (is.hata.isNotBlank())
                        k.addView(tv(is.hata.take(300), 11f, C_ERR))
                    if (is.bitti && is.hata.isBlank() && is.dosya.isNotBlank()) {
                        k.addView(btn("Ac").apply {
                            layoutParams =
                                LinearLayout.LayoutParams(-1, 36.dp())
                                    .apply { topMargin = 8.dp() }
                            setOnClickListener { ac(File(is.dosya)) }
                        })
                    }
                    govde.addView(k)
                }
                if (Isler.list().any { it.bitti }) {
                    govde.addView(btn("Bitenleri temizle").apply {
                        layoutParams =
                            LinearLayout.LayoutParams(-1, 40.dp())
                                .apply { topMargin = 2.dp() }
                        setOnClickListener {
                            Isler.temizle()
                            toast("Temizlendi")
                        }
                    })
                }
                if (dlg.isShowing) h.postDelayed(this, 800)
            }
        }
        h.post(yenile)
    }

    private fun ac(f: File) {
        try {
            val u = FileProvider.getUriForFile(this, packageName + ".fd", f)
            val i = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(u, "video/*")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(i)
        } catch (e: Throwable) {
            toast("Acilamadi: " + e.message)
        }
    }

    // ------------------------------------------------ kalite
    private fun bilgiSor(c: Cap) {
        val pd = ProgressDialog(this).apply {
            setMessage("Cozuluyor...")
            setCancelable(false)
            show()
        }
        thread {
            val bas = JSONObject()
            c.headers.forEach { (k, v) -> bas.put(k, v) }
            if (!bas.has("Referer") && c.sayfa.isNotBlank())
                bas.put("Referer", c.sayfa)
            var r = try {
                py("hls_info", c.url, bas.toString(), filesDir.absolutePath)
            } catch (e: Throwable) {
                JSONObject().put("hata", e.javaClass.simpleName + ": " + e.message)
            }
            if (r.has("hata")) {
                r = try {
                    py(
                        "ytdlp_info", c.url, bas.toString(),
                        filesDir.absolutePath
                    )
                } catch (e: Throwable) {
                    JSONObject().put("hata", e.message)
                }
            }
            val son = r
            runOnUiThread {
                pd.dismiss()
                if (son.has("hata")) {
                    AlertDialog.Builder(this)
                        .setTitle("Cozulemedi")
                        .setMessage(
                            son.optString("hata").take(700) +
                                "\n\nIpucu: farkli bir akis deneyin " +
                                "(master/ses), ya da Kokla kartindaki gibi " +
                                "sayfayi yeniden oynatin."
                        )
                        .setPositiveButton("Tamam", null)
                        .show()
                } else {
                    kalitePencere(c, son)
                }
            }
        }
    }

    private fun kalitePencere(c: Cap, info: JSONObject) {
        val sc = info.optJSONArray("secenekler") ?: JSONArray()
        val govde = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14.dp(), 6.dp(), 14.dp(), 14.dp())
        }
        govde.addView(tv(info.optString("baslik", "video"), 14f, C_FG, true))
        val sure = info.optDouble("sure", 0.0)
        if (sure > 0) govde.addView(tv(
            sureHazir(sure), 11.5f, C_DIM
        ).apply { setPadding(0, 3.dp(), 0, 8.dp()) })
        if (info.optBoolean("drm")) govde.addView(tv(
            "DRM korumali - indirilemez", 12f, C_ERR
        ).apply { setPadding(0, 0, 0, 8.dp()) })
        for (i in 0 until sc.length()) {
            val o = sc.getJSONObject(i)
            val satir = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = arka(C_CARD, 12, C_LINE)
                setPadding(12.dp(), 11.dp(), 12.dp(), 11.dp())
                layoutParams = LinearLayout.LayoutParams(-1, -2)
                    .apply { bottomMargin = 6.dp() }
                isClickable = true
                setOnClickListener { sesVeyaAd(c, info, o) }
            }
            val sol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            sol.addView(tv(o.optString("etiket", "?"), 13.5f, C_FG, true))
            val alt2 = StringBuilder()
            alt2.append(o.optString("hiz"))
            if (o.optInt("kbps") > 0 && o.optString("hiz").isEmpty())
                alt2.append(o.optInt("kbps")).append(" kbps")
            val ses = o.optString("ses")
            if (ses == "ayri") alt2.append(" · ses ayri: ")
                .append(o.optString("ses_dil"))
            else if (ses == "gomulu") alt2.append(" · ses gomulu")
            else if (ses == "yok") alt2.append(" · ses yok")
            sol.addView(tv(alt2.toString(), 11f, C_DIM))
            satir.addView(sol)
            val mb = if (o.isNull("mb")) "?" else
                "~" + o.optDouble("mb").toInt() + " MB"
            satir.addView(tv(mb, 11.5f, C_OK))
            govde.addView(satir)
        }
        pencere("Kalite", govde)
    }

    private fun sureHazir(s: Double): String {
        val x = s.toInt()
        return "%d:%02d:%02d".format(x / 3600, x % 3600 / 60, x % 60)
    }

    private fun sesVeyaAd(c: Cap, info: JSONObject, v: JSONObject) {
        if (v.optString("ses") != "ayri") {
            adSor(c, v, null)
            return
        }
        val grup = v.optString("ses_grup")
        val gs = info.optJSONArray("ses_gruplari") ?: JSONArray()
        var diller: JSONArray? = null
        for (i in 0 until gs.length()) {
            val g = gs.getJSONObject(i)
            if (g.optString("grup") == grup) diller = g.optJSONArray("diller")
        }
        if (diller == null || diller.length() == 0) {
            adSor(c, v, null)
            return
        }
        val adlar = ArrayList<String>()
        val urls = ArrayList<String>()
        for (i in 0 until diller.length()) {
            val x = diller.getJSONObject(i)
            adlar.add(x.optString("ad", x.optString("dil")))
            urls.add(x.optString("url"))
        }
        AlertDialog.Builder(this)
            .setTitle("Ses dili")
            .setItems(adlar.toTypedArray()) { _, i -> adSor(c, v, urls[i]) }
            .setNegativeButton("Sessiz indir") { _, _ -> adSor(c, v, null) }
            .show()
    }

    private fun adSor(c: Cap, v: JSONObject, au: String?) {
        val g = EditText(this).apply {
            setText(c.ad.substringBefore(".").ifBlank { "video" })
            setSelectAllOnFocus(true)
            textSize = 14f
        }
        AlertDialog.Builder(this)
            .setTitle("Dosya adi")
            .setView(g)
            .setPositiveButton("Indir") { _, _ ->
                val bas = JSONObject()
                c.headers.forEach { (k, x) -> bas.put(k, x) }
                if (!bas.has("Referer") && c.sayfa.isNotBlank())
                    bas.put("Referer", c.sayfa)
                val job = JSONObject().apply {
                    put("kind", "hls")
                    put("url", v.optString("url"))
                    put("audio", au ?: "")
                    put("headers", bas.toString())
                    put("ad", g.text.toString().ifBlank { "video" })
                }
                val i = Intent(this, DownloadService::class.java)
                    .putExtra("job", job.toString())
                if (Build.VERSION.SDK_INT >= 26) startForegroundService(i)
                else startService(i)
                toast("Indirme basladi")
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    // ------------------------------------------------ menu
    private fun menuAc() {
        val secenekler = arrayOf(
            if (masaustu) "Mobil site" else "Masaustu site",
            "Cerez (YouTube)",
            "Sayfayi yenile",
            "Download klasoru"
        )
        AlertDialog.Builder(this)
            .setItems(secenekler) { _, i ->
                when (i) {
                    0 -> {
                        masaustu = !masaustu
                        web.settings.userAgentString =
                            UA_MASAUSTU.degisebilir(masaustu)
                        web.reload()
                    }
                    1 -> cerezSor()
                    2 -> web.reload()
                    3 -> klasorAc()
                }
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun klasorAc() {
        val f = File(getExternalFilesDir("Download") ?: filesDir, "")
        val u = FileProvider.getUriForFile(
            this, packageName + ".fd", f
        )
        try {
            startActivity(Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(u, "resource/folder")
            })
        } catch (e: Throwable) {
            toast("Klasor: " + f.absolutePath)
        }
    }

    private fun cerezSor() {
        val t = EditText(this).apply {
            hint = "# Netscape HTTP Cookie File ..."
            inputType = InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 6
            textSize = 12f
        }
        AlertDialog.Builder(this)
            .setTitle("Cerez (Netscape)")
            .setView(t)
            .setPositiveButton("Kaydet") { _, _ ->
                val f = File(filesDir, "cookies.txt")
                f.writeText(t.text.toString())
                toast("Cerez: " + f.length() + " bayt")
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    // ------------------------------------------------ yardimci
    private fun pencere(
        baslik: String,
        govde: LinearLayout,
        tut: Boolean = false
    ): Dialog {
        val sc = ScrollView(this).apply { addView(govde) }
        val kap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(C_BG)
            setPadding(0, 16.dp(), 0, 0)
        }
        kap.addView(tv(baslik, 17f, C_FG, true).apply {
            setPadding(14.dp(), 0, 14.dp(), 10.dp())
        })
        kap.addView(sc, LinearLayout.LayoutParams(-1, 0, 1f))
        val dlg = Dialog(this)
        dlg.setContentView(kap)
        dlg.window?.setLayout(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        )
        dlg.window?.setBackgroundDrawable(arka(C_BG))
        if (!tut) dlg.setOnDismissListener { }
        dlg.show()
        return dlg
    }

    private fun py(ad: String, vararg a: Any?): JSONObject {
        val m = Python.getInstance().getModule("viddown_core")
        return JSONObject(m.callAttr(ad, *a).toString())
    }

    private fun toast(s: String) =
        Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    @Deprecated("deprecated in API 33")
    override fun onBackPressed() {
        if (web.canGoBack()) web.goBack() else super.onBackPressed()
    }

    companion object {
        const val UA_MOBIL =
            "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        const val UA_DESKTOP =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
        const val JS_KANCA = """
(function(){
  if(window.__vd) return; window.__vd = 1;
  function r(u){
    if(!u) return;
    try{ VD.url(String(u), location.href); }catch(e){}
  }
  try{
    var o = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function(m,u){
      r(u); return o.apply(this, arguments);
    };
  }catch(e){}
  try{
    var f = window.fetch;
    window.fetch = function(i){
      try{ r(typeof i === 'string' ? i : (i && i.url) ? i.url : ''); }
      catch(e){}
      return f.apply(this, arguments);
    };
  }catch(e){}
  try{
    new PerformanceObserver(function(l){
      l.getEntries().forEach(function(e){ r(e.name); });
    }).observe({entryTypes:['resource']});
  }catch(e){}
  setInterval(function(){
    try{
      performance.getEntriesByType('resource').forEach(function(e){
        r(e.name);
      });
    }catch(e){}
  }, 2000);
})();
"""
    }
}

fun String.degisebilir(masaustu: Boolean): String =
    if (masaustu) MainActivity.UA_DESKTOP else this
