package dev.viddown

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/**
 * Dizilere gore gruplanmis gecmis.
 *
 * Ayni dizinin bolumleri tek basligin altinda toplanir; basliga dokununca
 * acilir. Boylece 40 bolum tek uzun liste yerine "Dizi → 12 bolum" olarak
 * gorunur.
 */
class DiziAdapter(
    private val tikla: (Is) -> Unit,
    private val uzun: (Is) -> Unit,
    private val baslikUzun: (String) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    class Grup(
        val ad: String,
        val site: String,
        val bolumler: MutableList<Is>
    ) {
        var acik: Boolean = false
        val boyutMb: Double get() = bolumler.sumOf { it.mb }
    }

    private val satirlar = ArrayList<Any>()      // Grup veya Is
    private var gruplar: List<Grup> = emptyList()

    fun guncelle(l: List<Is>, eskiDurum: Map<String, Boolean> = emptyMap()) {
        val m = LinkedHashMap<String, Grup>()
        l.forEach { x ->
            if (x.dosya.isBlank() || x.hata.isNotBlank()) return@forEach
            val ad = Temizlik.diziAdi(x.ad).ifBlank { "diger" }
            val anahtar = (x.site.ifBlank { "?" }) + "|" + ad
            m.getOrPut(anahtar) {
                Grup(baslik(x.ad, ad), x.site, ArrayList())
            }.bolumler.add(x)
        }
        gruplar = m.values.sortedByDescending { it.bolumler.size }
        gruplar.forEach { g ->
            g.acik = eskiDurum[g.ad] ?: false
        }
        flatten()
    }

    /** "Dizi 3. Bolum" -> "Dizi" (ilk harf buyuk). */
    private fun baslik(ornek: String, anahtar: String): String {
        val t = ornek.trim()
        if (t.length <= anahtar.length + 2) return t.ifBlank { anahtar }
        return t.take(anahtar.length + 1).trim().ifBlank { anahtar }
    }

    fun durum(): Map<String, Boolean> = gruplar.associate { it.ad to it.acik }

    private fun flatten() {
        satirlar.clear()
        gruplar.forEach { g ->
            satirlar.add(g)
            if (g.acik) satirlar.addAll(g.bolumler)
        }
        try { notifyDataSetChanged() } catch (t: Throwable) { }
    }

    fun grupSayisi(): Int = gruplar.size

    override fun getItemCount(): Int = satirlar.size

    override fun getItemViewType(position: Int): Int =
        if (satirlar[position] is Grup) 0 else 1

    override fun onCreateViewHolder(p: ViewGroup, t: Int): RecyclerView.ViewHolder {
        val inf = LayoutInflater.from(p.context)
        return if (t == 0) Bas(inf.inflate(R.layout.item_dizi, p, false))
        else Sat(inf.inflate(R.layout.item_indirme, p, false))
    }

    override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
        val o = satirlar[position]
        if (o is Grup && h is Bas) {
            h.ok.text = if (o.acik) "▾" else "▸"
            h.ad.text = o.ad
            h.alt.text = o.bolumler.size.toString() + " bolum · " +
                "%.1f".format(o.boyutMb) + " MB" +
                (if (o.site.isNotBlank()) " · " + o.site else "")
            h.itemView.contentDescription =
                o.ad + ", " + o.bolumler.size + " bolum" +
                    (if (o.acik) ", acik" else ", kapali")
            h.itemView.setOnClickListener {
                o.acik = !o.acik
                flatten()
            }
            h.itemView.setOnLongClickListener {
                baslikUzun(o.ad)
                true
            }
        } else if (o is Is && h is Sat) {
            h.baslik.text = (if (o.yildiz) "\u2605 " else "") + o.ad
            h.alt.text = Arayuz.meta(o)
            h.durum.text = if (o.altyazi.isNotBlank()) "Altyazili" else "Tamamlandi"
            h.yuzde.text = "%.0f%%".format(100.0)
            h.ilerleme.progress = 100
            h.itemView.contentDescription = o.ad
            h.itemView.setOnClickListener { tikla(o) }
            h.itemView.setOnLongClickListener { uzun(o); true }
            h.sil.visibility = View.GONE
        }
    }

    class Bas(v: View) : RecyclerView.ViewHolder(v) {
        val ok: TextView = v.findViewById(R.id.diziOk)
        val ad: TextView = v.findViewById(R.id.diziAd)
        val alt: TextView = v.findViewById(R.id.diziAlt)
    }

    class Sat(v: View) : RecyclerView.ViewHolder(v) {
        val baslik: TextView = v.findViewById(R.id.baslik)
        val alt: TextView = v.findViewById(R.id.alt)
        val durum: TextView = v.findViewById(R.id.durum)
        val yuzde: TextView = v.findViewById(R.id.yuzde)
        val ilerleme: com.google.android.material.progressindicator.LinearProgressIndicator =
            v.findViewById(R.id.ilerleme)
        val sil: TextView = v.findViewById(R.id.sil)
    }
}
