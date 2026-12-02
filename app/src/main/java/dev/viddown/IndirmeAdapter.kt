package dev.viddown

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.google.android.material.progressindicator.LinearProgressIndicator

class IndirmeAdapter(
    private val tikla: (Is) -> Unit,
    private val uzun: (Is) -> Unit
) : RecyclerView.Adapter<IndirmeAdapter.H>() {

    private var veri: List<Is> = emptyList()

    fun guncelle(y: List<Is>) {
        veri = y
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = veri.size

    override fun onCreateViewHolder(p: ViewGroup, t: Int): H =
        H(LayoutInflater.from(p.context).inflate(R.layout.item_indirme, p, false))

    override fun onBindViewHolder(h: H, pos: Int) {
        val x = veri[pos]
        h.baslik.text = x.ad
        h.alt.text = Arayuz.meta(x)
        h.ilerleme.progress = x.pct.toInt().coerceIn(0, 100)
        h.ilerleme.visibility = if (x.bitti) View.GONE else View.VISIBLE

        if (x.resim.isNotBlank()) h.resim.load(x.resim)
        else h.resim.setImageResource(android.R.drawable.ic_media_play)

        h.kok.setOnClickListener { tikla(x) }
        h.kok.setOnLongClickListener { uzun(x); true }
    }

    class H(v: View) : RecyclerView.ViewHolder(v) {
        val kok: View = v
        val baslik: TextView = v.findViewById(R.id.baslik)
        val alt: TextView = v.findViewById(R.id.alt)
        val ilerleme: LinearProgressIndicator = v.findViewById(R.id.ilerleme)
        val resim: ImageView = v.findViewById(R.id.resim)
    }
}
