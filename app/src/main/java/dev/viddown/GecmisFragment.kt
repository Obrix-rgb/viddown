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
    private lateinit var sekDiziler: TextView
    private lateinit var diziAdapter: DiziAdapter
    private lateinit var temizle: TextView
    private lateinit var veriKart: TextView

    private var hepsi: List<Is> = emptyList()
    private var sayfalar: List<TarayiciGecmisi.Kayit> = emptyList()
    private var sorgu = ""

    /** 0 = indirmeler, 1 = tarayici, 2 = diziler */
    private var mod = 0

    override fun onViewCreated(v: View, s: Bundle?) {
        liste = v.findViewById(R.id.liste)
        bos = v.findViewById(R.id.bos)
        istatistik = v.findViewById(R.id.istatistik)
        ara = v.findViewById(R.id.ara)
        sekIndirmeler = v.findViewById(R.id.sekIndirmeler)
        sekTarayici = v.findViewById(R.id.sekTarayici)
        sekDiziler = v.findViewById(R.id.sekDiziler)
        temizle = v.findViewById(R.id.temizle)
        veriKart = v.findViewById(R.id.veriKart)
        veriKart.setOnClickListener { veriOzet() }

        adapter = IndirmeAdapter(
            { x ->
                if (x.hata.isBlank()) Arayuz.dosyaAc(requireContext(), x.dosya, x.altyazi)
                else Arayuz.hata(requireContext(), "Hata", x.hata)
            },
            { x -> silSor(x) },
            { x -> silOnay(x) }
        )
        sayfaAdapter = SayfaAdapter({ k -> sayfaAc(k) }, { k -> sayfaSor(k) })
        diziAdapter = DiziAdapter(
            { x -> Arayuz.dosyaAc(requireContext(), x.dosya, x.altyazi) },
            { x -> silSor(x) },
            { ad ->
                AlertDialog.Builder(requireContext())
                    .setTitle(ad)
                    .setItems(arrayOf("Bu dizinin bolumlerini listeden kaldir")) { _, _ ->
                        Depo.oku(requireContext())
                            .filter { Temizlik.diziAdi(it.ad) == Temizlik.diziAdi(ad) }
                            .forEach { Depo.sil(requireContext(), it.id) }
                        onResume()
                    }
                    .setNegativeButton("Kapat", null)
                    .show()
            }
        )

        liste.layoutManager = duzen()
        liste.adapter = adapter

        sekIndirmeler.setOnClickListener { modSec(0) }
        sekTarayici.setOnClickListener { modSec(1) }
        sekDiziler.setOnClickListener { modSec(2) }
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

    private fun modSec(yeni: Int) {
        if (mod == yeni) return
        mod = yeni
        modCiz()
        ciz()
    }

    private fun modCiz() {
        val sec = 0xFF6FE3A2.toInt()
        val dim = 0xFF8FAC9B.toInt()
        sayilariYenile()
        veriYenile()
        sekIndirmeler.setTextColor(if (mod == 0) sec else dim)
        sekTarayici.setTextColor(if (mod == 1) sec else dim)
        sekDiziler.setTextColor(if (mod == 2) sec else dim)
        sekIndirmeler.setBackgroundResource(
            if (mod == 0) R.drawable.sek_secili else R.drawable.sek_bos
        )
        sekTarayici.setBackgroundResource(
            if (mod == 1) R.drawable.sek_secili else R.drawable.sek_bos
        )
        sekDiziler.setBackgroundResource(
            if (mod == 2) R.drawable.sek_secili else R.drawable.sek_bos
        )
        temizle.visibility = if (mod == 1) View.VISIBLE else View.GONE
        veriKart.visibility = if (mod == 1) View.GONE else View.VISIBLE
        liste.adapter = when (mod) {
            1 -> sayfaAdapter
            2 -> diziAdapter
            else -> adapter
        }
        ara.hint = when (mod) {
            1 -> "Tarayici gecmisinde ara"
            2 -> "Dizi adinda ara"
            else -> "Gecmiste ara"
        }
        bos.text = when (mod) {
            1 -> "Tarayici gecmisi bos.\nGezindigin sayfalar burada birikir."
            2 -> "Gruplanacak bolum yok.\nAyni dizinin birden fazla bolumu olunca burada toplanir."
            else -> "Geçmiş boş.\nTamamlanan indirmeler burada birikir."
        }
    }

    private fun sayilariYenile() {
        if (!this::sekIndirmeler.isInitialized) return
        sekIndirmeler.text = "Indirmeler (" + hepsi.size + ")"
        sekTarayici.text = "Tarayici (" + sayfalar.size + ")"
        sekDiziler.text = "Diziler"
    }

    /** 3400 MB -> "3,32 GB" gibi insanca boyut. */
    private fun boyutYaz(mb: Double): String {
        if (mb <= 0.0) return "0 MB"
        return when {
            mb >= 1024.0 * 1024.0 -> "%.2f TB".format(mb / 1048576.0)
            mb >= 1024.0 -> "%.2f GB".format(mb / 1024.0)
            mb >= 10.0 -> "%.0f MB".format(mb)
            else -> "%.1f MB".format(mb)
        }
    }

    /** Site basina toplam indirilen veri (MB), coktan aza. */
    private fun siteVerisi(l: List<Is>): List<Pair<String, Double>> =
        l.groupBy { it.site.ifBlank { "?" } }
            .map { (k, v) -> k to v.sumOf { it.mb } }
            .sortedByDescending { it.second }

    private fun istatistikMetni(l: List<Is>): String {
        if (l.isEmpty()) return ""
        val boyut = l.sumOf { it.mb }
        val basarili = l.count { it.hata.isBlank() }
        val site = siteVerisi(l).firstOrNull()
        return "$basarili indirme · " + boyutYaz(boyut) +
            (site?.let { " · en cok: " + it.first } ?: "")
    }

    /**
     * 6.15: "Ne kadar veri indirildi?" karti.
     *
     * Iki sayi ayri: (1) bu cihazda TUM ZAMANLARDA indirilen veri (sayaç —
     * gecmis 300 kayitta kesilse de birikir), (2) gecmiste duran kayitlarin
     * toplami.
     */
    private fun veriMetni(): String {
        val toplamMb = Tercih.toplamBayt / 1048576.0
        val gecmisMb = hepsi.sumOf { it.mb }
        val gecmisAdet = hepsi.count { it.hata.isBlank() }
        val toplamAdet = maxOf(Tercih.toplamAdet, gecmisAdet)
        val gosterilen = if (toplamMb > 0.0) toplamMb else gecmisMb
        val site = siteVerisi(hepsi).take(2)
            .joinToString(" · ") { it.first + " " + boyutYaz(it.second) }
        return buildString {
            append("İndirilen veri: ")
            append(boyutYaz(gosterilen))
            append(" · ")
            append(toplamAdet)
            append(" video")
            if (site.isNotBlank()) append("\n").append(site)
            append("\nGeçmişteki kayıt: ")
            append(boyutYaz(gecmisMb))
            append(" (")
            append(hepsi.size)
            append(") · Boş alan: ")
            append(boyutYaz(Arayuz.bosAlanMb(requireContext()).toDouble()))
        }
    }

    private fun veriYenile() {
        if (!this::veriKart.isInitialized) return
        veriKart.text = veriMetni()
    }

    /** Karta dokununca tam dokum. */
    private fun veriOzet() {
        val c = requireContext()
        val toplamMb = Tercih.toplamBayt / 1048576.0
        val gecmisMb = hepsi.sumOf { it.mb }
        val enBuyuk = hepsi.filter { it.mb > 0 }.maxByOrNull { it.mb }
        AlertDialog.Builder(c)
            .setTitle("İndirilen veri")
            .setMessage(buildString {
                appendLine("Bu cihazda toplam: " + boyutYaz(
                    if (toplamMb > 0.0) toplamMb else gecmisMb
                ) + " · " + maxOf(Tercih.toplamAdet, hepsi.count { it.hata.isBlank() }) +
                    " video")
                appendLine("Geçmişteki kayıtlar: " + boyutYaz(gecmisMb) +
                    " · " + hepsi.size + " kayıt")
                appendLine("Boş alan: " + boyutYaz(Arayuz.bosAlanMb(c).toDouble()))
                val sv = siteVerisi(hepsi)
                if (sv.isNotEmpty()) {
                    appendLine()
                    appendLine("Siteye göre:")
                    sv.take(12).forEach { (ad, mb) ->
                        val n = hepsi.count { it.site.ifBlank { "?" } == ad }
                        appendLine("  " + ad + " — " + boyutYaz(mb) + " (" + n + ")")
                    }
                }
                if (enBuyuk != null) {
                    appendLine()
                    append("En büyük: " + enBuyuk.ad.take(50) + " — " +
                        boyutYaz(enBuyuk.mb))
                }
            })
            .setPositiveButton("Kapat", null)
            .show()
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
        if (mod == 2) {
            val t = if (sorgu.isBlank()) hepsi else hepsi.filter {
                it.ad.contains(sorgu, true) || it.site.contains(sorgu, true)
            }
            val onceki = if (::diziAdapter.isInitialized) diziAdapter.durum() else emptyMap()
            diziAdapter.guncelle(t, onceki)
            if (::sekDiziler.isInitialized) {
                sekDiziler.text = "Diziler (" + diziAdapter.grupSayisi() + ")"
            }
            istatistik.text = istatistikMetni(hepsi)
            veriYenile()
            bos.visibility = if (diziAdapter.grupSayisi() == 0) View.VISIBLE else View.GONE
            return
        }
        if (mod == 1) {
            val t = if (sorgu.isBlank()) sayfalar else sayfalar.filter {
                it.url.contains(sorgu, true) || it.baslik.contains(sorgu, true)
            }
            sayfaAdapter.guncelle(t)
            istatistik.text = tarayiciIstatistik(sayfalar)
            veriYenile()
            bos.visibility = if (t.isEmpty()) View.VISIBLE else View.GONE
        } else {
            val l = if (sorgu.isBlank()) hepsi else hepsi.filter {
                it.ad.contains(sorgu, true) || it.site.contains(sorgu, true)
            }
            adapter.guncelle(l)
            istatistik.text = istatistikMetni(hepsi)
            veriYenile()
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
                        if (x.hata.isBlank()) Arayuz.dosyaAc(c, x.dosya, x.altyazi)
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
