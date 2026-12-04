package dev.viddown

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class GecmisFragment : Fragment(R.layout.fragment_gecmis) {

    private lateinit var adapter: IndirmeAdapter
    private lateinit var sayfaAdapter: SayfaAdapter
    private lateinit var liste: RecyclerView
    private lateinit var bos: TextView
    private lateinit var istatistik: TextView
    private lateinit var ara: EditText
    private lateinit var sekIndirmeler: TextView
    private lateinit var sekTarayici: TextView
    private lateinit var temizle: TextView

    private var hepsi: List<Is> = emptyList()
    private var sayfalar: List<TarayiciGecmisi.Kayit> = emptyList()
    private var sorgu = ""

    /** false = indirme gecmisi, true = tarayici gecmisi */
    private var tarayiciMod = false

    override fun onViewCreated(v: View, s: Bundle?) {
        liste = v.findViewById(R.id.liste)
        bos = v.findViewById(R.id.bos)
        istatistik = v.findViewById(R.id.istatistik)
        ara = v.findViewById(R.id.ara)
        sekIndirmeler = v.findViewById(R.id.sekIndirmeler)
        sekTarayici = v.findViewById(R.id.sekTarayici)
        temizle = v.findViewById(R.id.temizle)

        adapter = IndirmeAdapter(
            { x ->
                if (x.hata.isBlank()) Arayuz.dosyaAc(requireContext(), x.dosya)
                else Arayuz.hata(requireContext(), "Hata", x.hata)
            },
            { x -> silSor(x) },
            { x -> silOnay(x) }
        )
        sayfaAdapter = SayfaAdapter({ k -> sayfaAc(k) }, { k -> sayfaSor(k) })

        liste.layoutManager = duzen()
        liste.adapter = adapter

        sekIndirmeler.setOnClickListener { modSec(false) }
        sekTarayici.setOnClickListener { modSec(true) }
        temizle.setOnClickListener { tarayiciTemizleSor() }

        ara.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                sorgu = s?.toString()?.trim() ?: ""
                ciz()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
        })

        modCiz()
    }

    override fun onResume() {
        super.onResume()
        val c = requireContext()
        TarayiciGecmisi.yukle(c)
        hepsi = Depo.oku(c)
        sayfalar = TarayiciGecmisi.liste()
        ciz()
    }

    /** #29: yatay modda iki sutun. */
    private fun duzen(): RecyclerView.LayoutManager {
        val yatay = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val genis = resources.configuration.screenWidthDp >= 600
        return if (yatay || genis) {
            androidx.recyclerview.widget.GridLayoutManager(requireContext(), 2)
        } else {
            LinearLayoutManager(requireContext())
        }
    }

    override fun onConfigurationChanged(yeni: android.content.res.Configuration) {
        super.onConfigurationChanged(yeni)
        if (::liste.isInitialized) liste.layoutManager = duzen()
    }

    // ------------------------------------------------ bolum secimi

    private fun modSec(tarayici: Boolean) {
        if (tarayiciMod == tarayici) return
        tarayiciMod = tarayici
        modCiz()
        ciz()
    }

    private fun modCiz() {
        val sec = 0xFF6FD58C.toInt()
        val dim = 0xFF8FB39C.toInt()
        sayilariYenile()
        sekIndirmeler.setTextColor(if (tarayiciMod) dim else sec)
        sekTarayici.setTextColor(if (tarayiciMod) sec else dim)
        sekIndirmeler.setBackgroundResource(
            if (tarayiciMod) R.drawable.sek_bos else R.drawable.sek_secili
        )
        sekTarayici.setBackgroundResource(
            if (tarayiciMod) R.drawable.sek_secili else R.drawable.sek_bos
        )
        temizle.visibility = if (tarayiciMod) View.VISIBLE else View.GONE
        liste.adapter = if (tarayiciMod) sayfaAdapter else adapter
        ara.hint = if (tarayiciMod) "Tarayici gecmisinde ara" else "Gecmiste ara"
        bos.text = if (tarayiciMod) {
            "Tarayici gecmisi bos.\nGezindigin sayfalar burada birikir."
        } else {
            "Geçmiş boş.\nTamamlanan indirmeler burada birikir."
        }
    }

    private fun sayilariYenile() {
        if (!this::sekIndirmeler.isInitialized) return
        sekIndirmeler.text = "Indirmeler (" + hepsi.size + ")"
        sekTarayici.text = "Tarayici (" + sayfalar.size + ")"
    }

    private fun istatistikMetni(l: List<Is>): String {
        if (l.isEmpty()) return ""
        val boyut = l.sumOf { it.mb }
        val basarili = l.count { it.hata.isBlank() }
        val site = l.groupingBy { it.site.ifBlank { "?" } }.eachCount()
            .maxByOrNull { it.value }
        return "$basarili indirme · ${"%.1f".format(boyut)} MB" +
            (site?.let { " · en cok: " + it.key } ?: "")
    }

    private fun tarayiciIstatistik(l: List<TarayiciGecmisi.Kayit>): String {
        if (l.isEmpty()) return ""
        val site = l.groupingBy { it.host.ifBlank { "?" } }.eachCount()
            .maxByOrNull { it.value }
        return l.size.toString() + " sayfa" +
            (site?.let { " · en cok: " + it.key } ?: "")
    }

    private fun ciz() {
        if (!isAdded || !this::adapter.isInitialized) return
        sayilariYenile()
        if (tarayiciMod) {
            val t = if (sorgu.isBlank()) sayfalar else sayfalar.filter {
                it.url.contains(sorgu, true) || it.baslik.contains(sorgu, true)
            }
            sayfaAdapter.guncelle(t)
            istatistik.text = tarayiciIstatistik(sayfalar)
            bos.visibility = if (t.isEmpty()) View.VISIBLE else View.GONE
        } else {
            val l = if (sorgu.isBlank()) hepsi else hepsi.filter {
                it.ad.contains(sorgu, true) || it.site.contains(sorgu, true)
            }
            adapter.guncelle(l)
            istatistik.text = istatistikMetni(hepsi)
            bos.visibility = if (l.isEmpty()) View.VISIBLE else View.GONE
        }
    }

    // ------------------------------------------------ tarayici gecmisi

    private fun sayfaAc(k: TarayiciGecmisi.Kayit) {
        try {
            Istek.sayfa = k.url
            (activity as? MainActivity)?.tarayiciAc()
        } catch (t: Throwable) {
            Arayuz.tost(requireContext(), "Acilamadi: " + (t.message ?: ""))
        }
    }

    private fun sayfaSor(k: TarayiciGecmisi.Kayit) {
        val c = requireContext()
        val secenekler = arrayOf(
            "Tarayicida ac",
            "Baglantiyi kopyala",
            "Indir",
            "Gecmisten sil"
        )
        AlertDialog.Builder(c)
            .setTitle(k.gorunen)
            .setMessage(k.url)
            .setItems(secenekler) { _, i ->
                when (i) {
                    0 -> sayfaAc(k)
                    1 -> {
                        try {
                            val cm = c.getSystemService(ClipboardManager::class.java)
                            cm.setPrimaryClip(ClipData.newPlainText("viddown", k.url))
                            Arayuz.tost(c, "Kopyalandi")
                        } catch (t: Throwable) { }
                    }
                    2 -> {
                        Istek.baglanti = k.url
                        (activity as? MainActivity)?.indirmelereGit()
                    }
                    else -> {
                        TarayiciGecmisi.sil(k.url)
                        onResume()
                    }
                }
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun tarayiciTemizleSor() {
        val c = requireContext()
        AlertDialog.Builder(c)
            .setTitle("Tarayici gecmisi silinsin mi?")
            .setMessage(
                TarayiciGecmisi.sayi().toString() + " sayfa kaydi silinecek. " +
                    "Indirme gecmisi ve dosyalarin etkilenmez."
            )
            .setPositiveButton("Sil") { _, _ ->
                TarayiciGecmisi.temizle()
                Arayuz.tost(c, "Tarayici gecmisi temizlendi")
                onResume()
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    // ------------------------------------------------ indirme gecmisi

    private fun silOnay(x: Is) {
        val c = requireContext()
        AlertDialog.Builder(c)
            .setTitle("Silinsin mi?")
            .setMessage(x.ad + "\n\nVideo cihazdan silinecek.")
            .setPositiveButton("Sil") { _, _ ->
                val silindi = Medya.sil(c, x.dosya, x.ad)
                Depo.sil(c, x.id)
                Arayuz.tost(c, if (silindi) "Cihazdan silindi" else "Kayit silindi")
                onResume()
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    private fun silSor(x: Is) {
        val c = requireContext()
        val secenekler = arrayOf(
            if (x.yildiz) "Yildizi kaldir" else "Yildizla",
            if (x.hata.isBlank()) "Ac / oynat" else "Hata detayi",
            "Kaydi sil"
        )
        AlertDialog.Builder(c)
            .setTitle(x.ad)
            .setItems(secenekler) { _, i ->
                when (i) {
                    0 -> {
                        Depo.yildizla(c, x.id, !x.yildiz)
                        Arayuz.titret(requireView())
                        onResume()
                    }
                    1 -> {
                        if (x.hata.isBlank()) Arayuz.dosyaAc(c, x.dosya)
                        else Arayuz.hata(c, "Hata", x.hata)
                    }
                    else -> {
                        Depo.sil(c, x.id)
                        onResume()
                    }
                }
            }
            .setNegativeButton("Kapat", null)
            .show()
    }
}
