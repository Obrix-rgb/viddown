package dev.viddown

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import org.json.JSONObject

class TarayiciFragment : Fragment(R.layout.fragment_tarayici) {

    private lateinit var web: WebView
    private lateinit var adres: EditText
    private lateinit var akis: MaterialButton
    private var masaustu = false
    private val varsayilan = "https://duckduckgo.com"

    @SuppressLint("SetJavaScriptEnabled")
    override fun onViewCreated(v: View, s: Bundle?) {
        adres = v.findViewById(R.id.adres)
        akis = v.findViewById(R.id.akis)
        web = v.findViewById(R.id.web)

        v.findViewById<View>(R.id.git).setOnClickListener { yukle(adres.text.toString()) }
        akis.setOnClickListener { akisPencere() }

        with(web.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            useWideViewPort = true
            loadWithOverviewMode = true
            userAgentString = if (masaustu) Arayuz.UA_MASAUSTU else Arayuz.UA_MOBIL
        }
        web.addJavascriptInterface(Kopru(), "VD")
        web.setBackgroundColor(0xFF0B120F.toInt())

        web.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(
                v: WebView, r: WebResourceRequest
            ): WebResourceResponse? {
                try {
                    Sniffer.add(r.url.toString(), r.requestHeaders ?: emptyMap(), v.url ?: "")
                } catch (t: Throwable) { }
                return null
            }

            override fun onPageFinished(v: WebView, u: String?) {
                if (u != null && u.isNotBlank() && !u.startsWith("about:")) adres.setText(u)
                v.evaluateJavascript(JS_KANCA, null)
                sayac()
            }

            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url.toString()
                if (u.startsWith("http") || u.startsWith("about:")) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, r.url)) } catch (t: Throwable) { }
                return true
            }
        }

        if (s == null) web.loadUrl(varsayilan) else web.restoreState(s)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        if (this::web.isInitialized) web.saveState(out)
    }

    private fun yukle(g: String) {
        var s = g.trim()
        if (s.isEmpty()) return
        if (!s.contains(".") || s.contains(" ")) {
            s = "https://duckduckgo.com/?q=" + java.net.URLEncoder.encode(s, "UTF-8")
        } else if (!s.startsWith("http")) {
            s = "https://" + s
        }
        web.loadUrl(s)
    }

    fun geri(): Boolean {
        if (this::web.isInitialized && web.canGoBack()) {
            web.goBack()
            return true
        }
        return false
    }

    private fun sayac() {
        if (this::akis.isInitialized) akis.text = "Akislar (" + Sniffer.sayi() + ")"
    }

    private inner class Kopru {
        @JavascriptInterface
        fun url(u: String, sayfa: String) {
            if (!Sniffer.medyaMi(u)) return
            activity?.runOnUiThread {
                Sniffer.add(u, emptyMap(), sayfa)
                sayac()
            }
        }
    }

    private fun akisPencere() {
        val cs = Sniffer.list()
        if (cs.isEmpty()) {
            Arayuz.tost(requireContext(), "Akis yok. Videoyu oynat, 10 sn bekle.")
            return
        }
        val adlar = cs.map {
            (if (it.masterMi) "[M] " else "") + it.host + "  ·  " + it.ad.take(40)
        }.toTypedArray()
        AlertDialog.Builder(requireContext())
            .setTitle("Yakalanan akislar (" + cs.size + ")")
            .setItems(adlar) { _, i -> kart(cs[i]) }
            .setNeutralButton("Temizle") { _, _ -> Sniffer.clear(); sayac() }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun kart(c: Cap) {
        AlertDialog.Builder(requireContext())
            .setTitle(c.host)
            .setMessage(
                c.url.take(300) + "\n\n" + if (c.sayfa.isNotBlank()) "sayfa: " + c.sayfa.take(120) else ""
            )
            .setPositiveButton("Coz") { _, _ -> coz(c) }
            .setNeutralButton("Kopyala") { _, _ ->
                val cm = requireContext().getSystemService(android.content.ClipboardManager::class.java)
                cm.setPrimaryClip(android.content.ClipData.newPlainText("url", c.url))
                Arayuz.tost(requireContext(), "Kopyalandi")
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    private fun coz(c: Cap) {
        val act = activity ?: return
        val ctx = requireContext().applicationContext
        val pd = Arayuz.yukleniyor(requireContext(), "Cozuluyor...")

        Thread {
            val bas = JSONObject()
            c.headers.forEach { (k, x) -> bas.put(k, x) }
            if (!bas.has("Referer") && c.sayfa.isNotBlank()) bas.put("Referer", c.sayfa)

            // Denenecek adresler: once yakalanan, sonra (segment ise) ust dizin manifestleri
            val adaylar = ArrayList<String>()
            adaylar.add(c.url)
            if (Sniffer.segmentMi(c.url)) adaylar.addAll(Sniffer.manifestAdaylari(c.url))

            var r: JSONObject = JSONObject().put("hata", "denenmedi")
            for (u in adaylar) {
                r = try {
                    Arayuz.py(requireContext(), "hls_info", u, bas.toString(), ctx.filesDir.absolutePath)
                } catch (t: Throwable) {
                    JSONObject().put("hata", t.message ?: "hls hatasi")
                }
                if (!r.has("hata")) break
            }
            if (r.has("hata")) {
                r = try {
                    Arayuz.py(requireContext(), "ytdlp_info", c.url, bas.toString(), ctx.filesDir.absolutePath,
                        Yol.ffmpeg)
                } catch (t: Throwable) {
                    JSONObject().put("hata", t.message ?: "hata")
                }
            }
            val son = r

            act.runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (!isAdded) return@runOnUiThread
                if (son.has("hata")) {
                    Arayuz.hata(
                        requireContext(),
                        "Cozulemedi",
                        Arayuz.anlasilir(son.optString("hata")) +
                            "\n\nYakalanan akis sayisi: " + Sniffer.sayi()
                    )
                } else {
                    Arayuz.kaliteSec(this, son) { sec, ses ->
                        Arayuz.iseVer(this, c, son, sec, ses)
                    }
                }
            }
        }.start()
    }

    companion object {
        const val JS_KANCA = """
        (function(){
          if(window.__vd) return; window.__vd = 1;
          function r(u){ if(!u) return; try{ VD.url(String(u), location.href); }catch(e){} }
          try{ var o = XMLHttpRequest.prototype.open;
               XMLHttpRequest.prototype.open = function(m,u){ r(u); return o.apply(this, arguments); }; }catch(e){}
          try{ var f = window.fetch;
               window.fetch = function(i){ try{ r(typeof i==='string'?i:(i&&i.url)?i.url:''); }catch(e){} return f.apply(this, arguments); }; }catch(e){}
          try{ new PerformanceObserver(function(l){ l.getEntries().forEach(function(e){ r(e.name); }); }).observe({entryTypes:['resource']}); }catch(e){}
          try{
            var d = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype,'src');
            if(d && d.set){ Object.defineProperty(HTMLMediaElement.prototype,'src',{ set:function(v){ r(v); return d.set.call(this,v); } }); }
          }catch(e){}
          try{
            new MutationObserver(function(m){ m.forEach(function(x){
              x.addedNodes && x.addedNodes.forEach && x.addedNodes.forEach(function(n){
                if(n.tagName==='VIDEO'||n.tagName==='SOURCE'){ r(n.src||n.currentSrc||''); if(n.querySelectorAll) n.querySelectorAll('source').forEach(function(s){ r(s.src); }); }
              });
            }); }).observe(document.documentElement,{childList:true,subtree:true});
          }catch(e){}
          setInterval(function(){
            try{ performance.getEntriesByType('resource').forEach(function(e){ r(e.name); }); }catch(e){}
            try{ document.querySelectorAll('video,source').forEach(function(v){ r(v.currentSrc||v.src||''); }); }catch(e){}
          }, 2000);
        })();
        """
    }
}
