package dev.viddown

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Oturum: uygulama tamamen kapatilip acildiginda kaldigi yerden devam etsin.
 *
 * - Son acik sekme (alt gezinme cubugu secimi)
 * - Tarayicidaki sekmelerin adresleri + hangisinin aktif oldugu
 *
 * WebView'in kendi saveState()'i yalnizca surec yasarken calisir; uygulama
 * gorev listesinden atilinca kayboluyordu. Burada adresler diske yazilir,
 * acilista sekme listesi geri kurulur.
 */
object Oturum {

    private const val DOSYA = "oturum.json"
    private val havuz = Executors.newSingleThreadExecutor { r ->
        Thread(r, "vd-oturum").apply { isDaemon = true }
    }

    @Volatile private var ctx: Context? = null
    @Volatile private var yuklendi = false

    private var sekme: String = "ind"
    private var sekmeler: List<String> = emptyList()
    private var aktif: Int = 0

    fun yukle(c: Context) {
        ctx = c.applicationContext
        if (yuklendi) return
        yuklendi = true
        try {
            val f = File(c.filesDir, DOSYA)
            if (!f.isFile) return
            val o = JSONObject(f.readText())
            val s = o.optString("sekme")
            if (s in listOf("ind", "tar", "sos", "gec", "aya")) sekme = s
            val a = o.optJSONArray("sekmeler")
            if (a != null) {
                val l = ArrayList<String>()
                for (i in 0 until a.length()) {
                    val u = a.optString(i)
                    if (u.startsWith("http")) l.add(u)
                }
                sekmeler = l.take(5)
            }
            aktif = o.optInt("aktif", 0).coerceIn(0, (sekmeler.size - 1).coerceAtLeast(0))
        } catch (t: Throwable) { }
    }

    fun sonSekme(): String = sekme

    fun sekmeler(): List<String> = sekmeler

    fun aktifSekme(): Int = aktif

    fun sekmeKaydet(s: String) {
        if (s !in listOf("ind", "tar", "gec", "aya")) return
        if (sekme == s) return
        sekme = s
        yaz()
    }

    fun tarayiciKaydet(liste: List<String>, aktifIndeks: Int) {
        val temiz = liste.filter { it.startsWith("http") }.take(5)
        if (temiz == sekmeler && aktifIndeks == aktif) return
        sekmeler = temiz
        aktif = aktifIndeks.coerceIn(0, (temiz.size - 1).coerceAtLeast(0))
        yaz()
    }

    private fun yaz() {
        val c = ctx ?: return
        val s = sekme
        val l = sekmeler
        val a = aktif
        try {
            havuz.execute {
                try {
                    val o = JSONObject().apply {
                        put("sekme", s)
                        put("sekmeler", JSONArray(l))
                        put("aktif", a)
                    }
                    File(c.filesDir, DOSYA).writeText(o.toString())
                } catch (t: Throwable) { }
            }
        } catch (t: Throwable) { }
    }
}
