package dev.viddown

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Tarayici gecmisi satirlari. */
class SayfaAdapter(
    private val tikla: (TarayiciGecmisi.Kayit) -> Unit,
    private val uzun: (TarayiciGecmisi.Kayit) -> Unit
) : RecyclerView.Adapter<SayfaAdapter.H>() {

    private var veri: List<TarayiciGecmisi.Kayit> = emptyList()

    fun guncelle(yeni: List<TarayiciGecmisi.Kayit>) {
        veri = yeni
        try {
            notifyDataSetChanged()
        } catch (t: Throwable) { }
    }

    override fun getItemCount(): Int = veri.size

    override fun onCreateViewHolder(p: ViewGroup, t: Int): H =
        H(LayoutInflater.from(p.context).inflate(R.layout.item_gecmis_sayfa, p, false))

    override fun onBindViewHolder(h: H, pos: Int) {
        val k = veri[pos]
        h.baslik.text = k.gorunen
        h.url.text = k.url
        val zaman = try {
            java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale.US)
                .format(java.util.Date(k.zaman))
        } catch (t: Throwable) { "" }
        h.alt.text = listOf(k.host, zaman)
            .filter { it.isNotBlank() }
            .joinToString("  ·  ") + (if (k.sayi > 1) "  ·  " + k.sayi + " kez" else "")

        // TalkBack: tek cumle okusun
        h.itemView.contentDescription = k.gorunen + ". " + k.host

        h.itemView.setOnClickListener { tikla(k) }
        h.itemView.setOnLongClickListener { uzun(k); true }
    }

    class H(v: View) : RecyclerView.ViewHolder(v) {
        val baslik: TextView = v.findViewById(R.id.sayfaBaslik)
        val url: TextView = v.findViewById(R.id.sayfaUrl)
        val alt: TextView = v.findViewById(R.id.sayfaAlt)
    }
}
