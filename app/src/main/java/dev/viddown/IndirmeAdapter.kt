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
    private val uzun: (Is) -> Unit,
    private val sil: (Is) -> Unit,
    /** 6.16: kart uzerindeki Durdur / Devam dugmesi. */
    private val durdur: (Is) -> Unit = {}
) : RecyclerView.Adapter<IndirmeAdapter.H>() {

    /** ANLIK GORUNTU: Is nesneleri degisebilir oldugu icin ayni referansla
     *  DiffUtil "degismedi" sanip hic yenilemiyordu (sayac takilmasinin sebebi). */
    private var veri: List<Is> = emptyList()

    fun guncelle(yeni: List<Is>) {
        val eski = veri
        veri = yeni.map { it.kopya() }
        try {
            DiffUtil.calculateDiff(object : DiffUtil.Callback() {
                override fun getOldListSize() = eski.size
                override fun getNewListSize() = veri.size
                override fun areItemsTheSame(a: Int, b: Int) = eski[a].id == veri[b].id
                override fun areContentsTheSame(a: Int, b: Int): Boolean {
                    val x = eski[a]
                    val y = veri[b]
                    return x.pct == y.pct && x.asama == y.asama &&
                        x.hiz == y.hiz && x.eta == y.eta &&
                        x.mb == y.mb && x.toplam == y.toplam &&
                        x.bitti == y.bitti && x.hata == y.hata && x.ad == y.ad &&
                        x.yildiz == y.yildiz && x.durum == y.durum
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
        h.baslik.text = (if (x.yildiz) "\u2605 " else "") + x.ad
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

        // 6.16: tek indirmeyi DURDUR / DEVAM ETTIR dugmesi.
        //   calisiyor  -> "Durdur" (sari)
        //   duraklatildi -> "Devam" (yesil)
        //   digerlerinde (bitti/hata) dugme gizli.
        val duraklatildi = x.durum == Durum.DURAKLATILDI
        val calisiyor = !x.bitti && x.hata.isBlank() && !duraklatildi

        // #27: TalkBack tek tek alanlari okumak yerine tek ozet okur.
        h.itemView.contentDescription = buildString {
            if (x.yildiz) append("Yildizli. ")
            append(x.ad).append(". ")
            when {
                x.hata.isNotBlank() -> append("Hata: ").append(x.hata.take(80))
                duraklatildi -> append("Duraklatildi, yuzde ").append(pct)
                x.bitti -> append("Tamamlandi")
                else -> append(x.asama).append(", yuzde ").append(pct)
            }
        }
        h.sil.contentDescription = "Sil: " + x.ad

        when {
            duraklatildi -> {
                h.durdur.visibility = View.VISIBLE
                h.durdur.text = "Devam"
                h.durdur.setTextColor(0xFF6FE3A2.toInt())
                h.durdur.contentDescription = "Devam ettir: " + x.ad
            }
            calisiyor -> {
                h.durdur.visibility = View.VISIBLE
                h.durdur.text = "Durdur"
                h.durdur.setTextColor(0xFFEDCB77.toInt())
                h.durdur.contentDescription = "Durdur: " + x.ad
            }
            else -> h.durdur.visibility = View.GONE
        }
        h.durdur.setOnClickListener { durdur(gercek(x)) }

        when {
            x.hata.isNotBlank() -> {
                h.durum.text = "Hata"
                h.durum.setTextColor(0xFFF08C8C.toInt())
                h.yuzde.visibility = View.GONE
                h.ilerleme.visibility = View.GONE
            }
            duraklatildi -> {
                // Duraklatilan is "tamamlandi" gibi gorunmesin.
                h.durum.text = "Duraklatildi"
                h.durum.setTextColor(0xFFEDCB77.toInt())
                h.yuzde.visibility = View.VISIBLE
                h.ilerleme.visibility = View.VISIBLE
            }
            x.bitti -> {
                h.durum.text = "Tamamlandi"
                h.durum.setTextColor(0xFF6FE3A2.toInt())
                h.yuzde.text = "100%"
                h.ilerleme.visibility = View.GONE
            }
            else -> {
                h.durum.text = if (x.asama.isBlank()) "Indiriliyor" else x.asama
                h.durum.setTextColor(0xFFEDCB77.toInt())
                h.yuzde.visibility = View.VISIBLE
                h.ilerleme.visibility = View.VISIBLE
            }
        }

        h.kok.setOnClickListener { tikla(gercek(x)) }
        h.kok.setOnLongClickListener { uzun(gercek(x)); true }
        h.sil.setOnClickListener { sil(gercek(x)) }
    }

    /** Kopya yerine canli nesneyi ver (işlemler guncel durumu gorsun). */
    private fun gercek(k: Is): Is = Isler.al(k.id) ?: k

    class H(v: View) : RecyclerView.ViewHolder(v) {
        val kok: View = v
        val baslik: TextView = v.findViewById(R.id.baslik)
        val alt: TextView = v.findViewById(R.id.alt)
        val durum: TextView = v.findViewById(R.id.durum)
        val yuzde: TextView = v.findViewById(R.id.yuzde)
        val ilerleme: LinearProgressIndicator = v.findViewById(R.id.ilerleme)
        val resim: ImageView = v.findViewById(R.id.resim)
        val sil: TextView = v.findViewById(R.id.sil)
        val durdur: TextView = v.findViewById(R.id.durdur)
    }
}
