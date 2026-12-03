package dev.viddown

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

class GecmisFragment : Fragment(R.layout.fragment_gecmis) {

    private lateinit var adapter: IndirmeAdapter
    private lateinit var liste: RecyclerView
    private lateinit var bos: TextView

    override fun onViewCreated(v: View, s: Bundle?) {
        liste = v.findViewById(R.id.liste)
        bos = v.findViewById(R.id.bos)
        adapter = IndirmeAdapter(
            { x ->
                if (x.hata.isBlank()) Arayuz.dosyaAc(requireContext(), x.dosya)
                else Arayuz.hata(requireContext(), "Hata", x.hata)
            },
            { x -> silSor(x) },
            { x -> silOnay(x) }
        )
        liste.layoutManager = LinearLayoutManager(requireContext())
        liste.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        val l = Depo.oku(requireContext())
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
                Arayuz.tost(
                    c, if (silindi) "Cihazdan silindi" else "Kayit silindi"
                )
                onResume()
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    private fun silSor(x: Is) {
        AlertDialog.Builder(requireContext())
            .setTitle(x.ad)
            .setItems(arrayOf("Ac / oynat", "Kaydi sil")) { _, i ->
                if (i == 0) {
                    if (x.hata.isBlank()) Arayuz.dosyaAc(requireContext(), x.dosya)
                    else Arayuz.hata(requireContext(), "Hata", x.hata)
                } else {
                    Depo.sil(requireContext(), x.id)
                    onResume()
                }
            }
            .setNegativeButton("Kapat", null)
            .show()
    }
}
