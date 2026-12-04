package dev.viddown

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class GecmisFragment : Fragment(R.layout.fragment_gecmis) {

    private lateinit var adapter: IndirmeAdapter
    private lateinit var liste: RecyclerView
    private lateinit var bos: View
    private lateinit var istatistik: TextView
    private lateinit var ara: EditText
    private var hepsi: List<Is> = emptyList()
    private var sorgu = ""

    override fun onViewCreated(v: View, s: Bundle?) {
        liste = v.findViewById(R.id.liste)
        bos = v.findViewById(R.id.bos)
        istatistik = v.findViewById(R.id.istatistik)
        ara = v.findViewById(R.id.ara)

        adapter = IndirmeAdapter(
            { x ->
                if (x.hata.isBlank()) Arayuz.dosyaAc(requireContext(), x.dosya)
                else Arayuz.hata(requireContext(), "Hata", x.hata)
            },
            { x -> silSor(x) },
            { x -> silOnay(x) }
        )
        liste.layoutManager = duzen()
        liste.adapter = adapter

        ara.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                sorgu = s?.toString()?.trim() ?: ""
                ciz()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
        })
    }

    override fun onResume() {
        super.onResume()
        hepsi = Depo.oku(requireContext())
        istatistik.text = istatistikMetni(hepsi)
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

    private fun istatistikMetni(l: List<Is>): String {
        if (l.isEmpty()) return ""
        val boyut = l.sumOf { it.mb }
        val basarili = l.count { it.hata.isBlank() }
        val site = l.groupingBy { it.site.ifBlank { "?" } }.eachCount()
            .maxByOrNull { it.value }
        return "$basarili indirme · ${"%.1f".format(boyut)} MB" +
            (site?.let { " · en cok: " + it.key } ?: "")
    }

    private fun ciz() {
        val l = if (sorgu.isBlank()) hepsi else hepsi.filter {
            it.ad.contains(sorgu, true) || it.site.contains(sorgu, true)
        }
        adapter.guncelle(l)
        bos.visibility = if (l.isEmpty()) View.VISIBLE else View.GONE
    }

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
