package dev.viddown

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.progressindicator.LinearProgressIndicator

class IndirmeAdapter(
    private val tikla: (Is) -> Unit,
    private val uzun: (Is) -> Unit
) : RecyclerView.Adapter<IndirmeAdapter.H>() {

    private var veri: List<Is> = emptyList()

    fun guncelle(yeni: List<Is>) {
        val eski = veri
        veri = yeni
        try {
            DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize() = eski.size
                override fun getNewListSize() = yeni.size
                override fun areItemsTheSame(a: Int, b: Int) = eski[a].id == yeni[b].id
                override fun areContentsTheSame(a: Int, b: Int): Boolean {
                    val x = eski[a]
                    val y = yeni[b]
                    return x.pct == y.pct && x.asama == y.asama &&
                        x.hiz == y.hiz && x.eta == y.eta &&
                        x.bitti == y.bitti && x.hata == y.hata && x.ad == y.ad
                }
            }).dispatchUpdatesTo(this)
        } catch (t: Throwable) {
            notifyDataSetChanged()
        }
    }

    override fun getItemCount(): Int = veri.size

    override fun onCreateViewHolder(p: ViewGroup, t: Int): H =
        H(LayoutInflater.from(p.context).inflate(R.layout.item_indirme, p, false))

    override fun onBindViewHolder(h: H, pos: Int) {
        val x = veri[pos]
        h.baslik.text = x.ad
        h.alt.text = Arayuz.meta(x)

        if (x.resim.isNotBlank()) {
            h.resim.load(x.resim) {
                placeholder(android.R.drawable.ic_media_play)
                error(android.R.drawable.ic_media_play)
                crossfade(true)
            }
        } else {
            h.resim.setImageResource(android.R.drawable.ic_media_play)
        }

        val pct = x.pct.toInt().coerceIn(0, 100)
        h.ilerleme.progress = pct
        h.yuzde.text = "$pct%"

        when {
            x.hata.isNotBlank() -> {
                h.durum.text = "Hata"
                h.durum.setTextColor(0xFFE88A8A.toInt())
                h.yuzde.visibility = View.GONE
                h.ilerleme.visibility = View.GONE
            }
            x.bitti -> {
                h.durum.text = "Tamamlandi"
                h.durum.setTextColor(0xFF6FD58C.toInt())
                h.yuzde.text = "100%"
                h.ilerleme.visibility = View.GONE
            }
            else -> {
                h.durum.text = if (x.asama.isBlank()) "Indiriliyor" else x.asama
                h.durum.setTextColor(0xFFE3C06A.toInt())
                h.yuzde.visibility = View.VISIBLE
                h.ilerleme.visibility = View.VISIBLE
            }
        }

        h.kok.setOnClickListener { tikla(x) }
        h.kok.setOnLongClickListener { uzun(x); true }
    }

    class H(v: View) : RecyclerView.ViewHolder(v) {
        val kok: View = v
        val baslik: TextView = v.findViewById(R.id.baslik)
        val alt: TextView = v.findViewById(R.id.alt)
        val durum: TextView = v.findViewById(R.id.durum)
        val yuzde: TextView = v.findViewById(R.id.yuzde)
        val ilerleme: LinearProgressIndicator = v.findViewById(R.id.ilerleme)
        val resim: ImageView = v.findViewById(R.id.resim)
    }
}
