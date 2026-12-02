package dev.viddown

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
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
import android.widget.Toast
import androidx.fragment.app.Fragment
import com.google.android.material.button.MaterialButton
import org.json.JSONObject

class TarayiciFragment : Fragment(R.layout.fragment_tarayici) {

    private lateinit var web: WebView
    private lateinit var adres: EditText
    private lateinit var akis: MaterialButton
    private var masaustu = false
    private var sayfaUrl = ""

    @SuppressLint("SetJavaScriptEnabled")
    override fun onViewCreated(v: View, s: Bundle?) {
        adres = v.findViewById(R.id.adres)
        akis = v.findViewById(R.id.akis)
        web = v.findViewById(R.id.web)

        v.findViewById<View>(R.id.git).setOnClickListener { yukle(adres.text.toString()) }
        akis.setOnClickListener { akisPencere() }
        akis.setOnLongClickListener { hamPencere(); true }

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
                    Sniffer.add(
                        r.url.toString(),
                        r.requestHeaders ?: emptyMap(),
                        v.url ?: sayfaUrl
                    )
                } catch (t: Throwable) { }
                return null
            }

            @Deprecated("Deprecated in Java")
            override fun shouldInterceptRequest(v: WebView, url: String): WebResourceResponse? {
                try { Sniffer.add(url, emptyMap(), v.url ?: sayfaUrl) } catch (t: Throwable) { }
                return null
            }

            override fun onPageStarted(v: WebView?, u: String?, f: android.graphics.Bitmap?) {
                if (u != null && !u.startsWith("about:")) sayfaUrl = u
                v?.evaluateJavascript(JS_KANCA, null)
            }

            override fun onPageFinished(v: WebView?, u: String?) {
                if (u != null && u.isNotBlank() && !u.startsWith("about:")) {
                    adres.setText(u)
                    sayfaUrl = u
                }
                v?.evaluateJavascript(JS_KANCA, null)
                sayac()
            }

            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                val u = r.url.toString()
                if (u.startsWith("http") || u.startsWith("about:")) return false
                try { startActivity(Intent(Intent.ACTION_VIEW, r.url)) } catch (t: Throwable) { }
                return true
            }
        }

        if (s == null) web.loadUrl("https://duckduckgo.com") else web.restoreState(s)
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        if (this::web.isInitialized) web.saveState(out)
    }

    private fun yukle(g: String) {
        var s = g.trim()
        if (s.isEmpty()) return
        if (s.startsWith("m3u8:") || s.startsWith("manifest:")) return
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
        if (this::akis.isInitialized) {
            val a = Sniffer.sayi()
            val h = Sniffer.hamSayi()
            akis.text = if (a > 0) "Akislar ($a)" else "Istekler ($h)"
        }
    }

    private inner class Kopru {
        @JavascriptInterface
        fun url(u: String, sayfa: String) {
            val ilgili = Sniffer.medyaMi(u) || Sniffer.ilgiliMi(u)
            if (!ilgili) return
            activity?.runOnUiThread {
                try { Sniffer.add(u, emptyMap(), sayfa) } catch (t: Throwable) { }
                sayac()
            }
        }

        /** Sayfadaki tum iframe/video adresleri. */
        @JavascriptInterface
        fun topla(liste: String) {
            activity?.runOnUiThread {
                liste.split("\n").forEach {
                    if (it.isNotBlank()) {
                        try { Sniffer.add(it.trim(), emptyMap(), sayfaUrl) } catch (t: Throwable) { }
                    }
                }
                sayac()
            }
        }
    }

    // ------------------------------------------------ listeler

    private fun akisPencere() {
        val cs = Sniffer.list()
        val hamSayi = Sniffer.hamSayi()

        if (cs.isEmpty()) {
            // Manifest bulunamadi: teshis listesini ac
            hamPencere()
            return
        }

        val etiketler = cs.map {
            (if (it.masterMi) "[M] " else "") + it.host + "  ·  " + it.ad.take(40)
        }.toTypedArray()

        AlertDialog.Builder(requireContext())
            .setTitle("Indirilebilir akis (" + cs.size + ")")
            .setItems(etiketler) { _, i -> kart(cs[i]) }
            .setNeutralButton("Tum istekler ($hamSayi)") { _, _ -> hamPencere() }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun kart(c: Cap) {
        AlertDialog.Builder(requireContext())
            .setTitle(c.host)
            .setMessage(
                c.url.take(500) +
                    (if (c.sayfa.isNotBlank()) "\n\nsayfa: " + c.sayfa.take(120) else "")
            )
            .setPositiveButton("Coz") { _, _ -> coz(c) }
            .setNeutralButton("Kopyala") { _, _ -> kopyala(c.url) }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    /** Teshis: yakalanan tum ilgili istekler + manuel adres girisi. */
    private fun hamPencere() {
        val hs = Sniffer.hamListe()
        val ctx = requireContext()

        if (hs.isEmpty()) {
            AlertDialog.Builder(ctx)
                .setTitle("Hicbir istek yakalanmadi")
                .setMessage(
                    "Tarayici bu sayfadan hicbir medya istegi gormedi.\n\n" +
                        "Sayfayi tarayip gizli akis adresi arayayim mi?"
                )
                .setPositiveButton("Sayfayi tara") { _, _ -> sayfaTara() }
                .setNeutralButton("Adres gir") { _, _ -> manuelSor() }
                .setNegativeButton("Kapat", null)
                .show()
            return
        }

        val etiketler = hs.map {
            (if (it.tip == "aday") "★ " else "· ") + it.host + "\n   " + it.yol.take(70)
        }.toTypedArray()

        AlertDialog.Builder(ctx)
            .setTitle("Yakalanan istekler (" + hs.size + ")")
            .setItems(etiketler) { _, i -> manuelDene(hs[i].url) }
            .setNeutralButton("Hepsini kopyala") { _, _ ->
                kopyala(hs.joinToString("\n") { it.url })
            }
            .setPositiveButton("Sayfayi tara") { _, _ -> sayfaTara() }
            .setNegativeButton("Kapat", null)
            .show()
    }

    /** Sayfadaki HTML ve iframe'leri tarayip m3u8/mpd arar. */
    private fun sayfaTara() {
        if (!this::web.isInitialized) return
        Arayuz.tost(requireContext(), "Sayfa taraniyor...")
        try { web.evaluateJavascript(JS_TARA, null) } catch (t: Throwable) { }
        web.postDelayed({
            if (isAdded) {
                sayac()
                if (Sniffer.sayi() > 0) akisPencere()
                else Arayuz.tost(requireContext(), "Sayfada akis adresi bulunamadi")
            }
        }, 2500)
    }

    private fun manuelSor() {
        val c = requireContext()
        val g = EditText(c).apply {
            hint = "https://... m3u8 veya mpd"
            textSize = 12f
            setSingleLine()
        }
        AlertDialog.Builder(c)
            .setTitle("Akis adresi")
            .setView(g)
            .setPositiveButton("Dene") { _, _ ->
                val u = g.text.toString().trim()
                if (u.startsWith("http")) manuelDene(u)
                else Arayuz.tost(c, "Adres http ile baslamali")
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    private fun manuelDene(url: String) {
        try {
            Sniffer.add(url, emptyMap(), sayfaUrl)
        } catch (t: Throwable) { }
        val c = Sniffer.list().firstOrNull { it.url == url }
            ?: Cap(url, emptyMap(), "", "", sayfaUrl)
        coz(c)
    }

    private fun kopyala(s: String) {
        val cm = requireContext().getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText("viddown", s))
        Arayuz.tost(requireContext(), "Kopyalandi")
    }

    // ------------------------------------------------ cozumleme

    private fun coz(c: Cap) {
        val act = activity ?: return
        val ctx = requireContext().applicationContext
        val pd = Arayuz.yukleniyor(requireContext(), "Cozuluyor...")

        Thread {
            val bas = JSONObject()
            c.headers.forEach { (k, x) -> bas.put(k, x) }
            if (!bas.has("Referer")) {
                val ref = if (c.sayfa.isNotBlank()) c.sayfa else sayfaUrl
                if (ref.isNotBlank()) bas.put("Referer", ref)
            }

            val adaylar = ArrayList<String>()
            adaylar.add(c.url)
            if (Sniffer.segmentMi(c.url) || !c.url.contains(".m3u8")) {
                adaylar.addAll(Sniffer.manifestAdaylari(c.url))
            }

            var r: JSONObject = JSONObject().put("hata", "denenmedi")
            for (u in adaylar) {
                r = try {
                    Arayuz.py(
                        requireContext(), "hls_info", u,
                        bas.toString(), ctx.filesDir.absolutePath
                    )
                } catch (t: Throwable) {
                    JSONObject().put("hata", t.message ?: "hls hatasi")
                }
                if (!r.has("hata")) break
            }
            if (r.has("hata")) {
                r = try {
                    Arayuz.py(
                        requireContext(), "ytdlp_info", c.url, bas.toString(),
                        ctx.filesDir.absolutePath, Yol.ffmpeg
                    )
                } catch (t: Throwable) {
                    JSONObject().put("hata", t.message ?: "hata")
                }
            }
            val son = r

            act.runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (!isAdded) return@runOnUiThread
                if (son.has("hata")) {
                    AlertDialog.Builder(requireContext())
                        .setTitle("Cozulemedi")
                        .setMessage(Arayuz.anlasilir(son.optString("hata")))
                        .setPositiveButton("Tum istekler") { _, _ -> hamPencere() }
                        .setNegativeButton("Kapat", null)
                        .show()
                } else {
                    Arayuz.kaliteSec(this, son) { sec, ses ->
                        Arayuz.iseVer(this, c, son, sec, ses)
                    }
                }
            }
        }.start()
    }

    companion object {
        const val JS_TARA = """
        (function(){
          var bul = [];
          function ekle(x){ if(x) bul.push(String(x)); }
          try{
            var h = document.documentElement.outerHTML || '';
            var re = /(?:https?:)?\/\/[^\s\"'<>\\]{0,200}\.(?:m3u8|mpd|mp4)(?:\?[^\s\"'<>\\]{0,120})?/gi;
            var m;
            while((m = re.exec(h)) !== null){ ekle(m[0]); }
          }catch(e){}
          try{
            document.querySelectorAll('iframe,video,source').forEach(function(f){
              if(f.src) ekle(f.src);
              if(f.currentSrc) ekle(f.currentSrc);
              try{
                var d = f.contentDocument;
                if(d){
                  var h2 = d.documentElement.outerHTML || '';
                  var re3 = /(?:https?:)?\/\/[^\s\"'<>\\]{0,200}\.(?:m3u8|mpd|mp4)/gi;
                  var m3;
                  while((m3 = re3.exec(h2)) !== null){ ekle(m3[0]); }
                }
              }catch(e){}
            });
          }catch(e){}
          try{ VD.topla(bul.join('\n')); }catch(e){}
        })();
        """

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
            if(d && d.set){ Object.defineProperty(HTMLMediaElement.prototype,'src',{ set:function(v){ r(v); try{ return d.set.call(this,v); }catch(e){} } }); }
          }catch(e){}
          try{
            var ap = HTMLMediaElement.prototype.addEventListener;
            HTMLMediaElement.prototype.addEventListener = function(t,fn,o){
              if(t==='loadedmetadata'||t==='canplay'){ try{ r(this.currentSrc||this.src||''); }catch(e){} }
              return ap.call(this,t,fn,o);
            };
          }catch(e){}
          try{
            new MutationObserver(function(m){ m.forEach(function(x){
              x.addedNodes && x.addedNodes.forEach && x.addedNodes.forEach(function(n){
                try{
                  if(n.tagName==='VIDEO'||n.tagName==='AUDIO'){ r(n.src||n.currentSrc||''); }
                  if(n.tagName==='SOURCE'){ r(n.src||''); }
                  if(n.querySelectorAll){
                    n.querySelectorAll('video,audio,source,iframe').forEach(function(s){ r(s.src||s.currentSrc||''); });
                  }
                }catch(e){}
              });
            }); }).observe(document.documentElement,{childList:true,subtree:true});
          }catch(e){}
          setInterval(function(){
            try{ performance.getEntriesByType('resource').forEach(function(e){ r(e.name); }); }catch(e){}
            try{
              var l = [];
              document.querySelectorAll('video,audio,source').forEach(function(v){ var s=v.currentSrc||v.src; if(s) l.push(s); });
              document.querySelectorAll('iframe').forEach(function(v){ if(v.src) l.push(v.src); });
              if(l.length) VD.topla(l.join('\n'));
            }catch(e){}
          }, 2500);
        })();
        """
    }
}
