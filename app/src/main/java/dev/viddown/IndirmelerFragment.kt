package dev.viddown

import android.app.AlertDialog
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import org.json.JSONObject

class IndirmelerFragment : Fragment(R.layout.fragment_indirmeler) {

    private lateinit var adapter: IndirmeAdapter
    private lateinit var liste: RecyclerView
    private lateinit var bos: View
    private lateinit var ozet: TextView
    private lateinit var ara: EditText
    private var sorgu = ""

    private val dinleyici = object : Isler.Dinleyici {
        override fun degisti() = yenile()
    }

    override fun onViewCreated(v: View, s: Bundle?) {
        liste = v.findViewById(R.id.liste)
        bos = v.findViewById(R.id.bos)
        ozet = v.findViewById(R.id.ozet)
        ara = v.findViewById(R.id.ara)
        ara.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(s: android.text.Editable?) {
                sorgu = s?.toString()?.trim() ?: ""
                yenile()
            }
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) { }
        })
        v.findViewById<TextView>(R.id.surum).text = "v" + BuildConfig.VERSION_NAME
        v.findViewById<View>(R.id.menu).setOnClickListener { menuAc() }
        adapter = IndirmeAdapter(
            { x ->
                if (x.bitti && x.hata.isBlank()) Arayuz.dosyaAc(requireContext(), x.dosya)
                else Arayuz.tost(requireContext(), x.asama)
            },
            { x -> islemSor(x) },
            { x -> silOnay(x) }
        )
        liste.layoutManager = LinearLayoutManager(requireContext())
        liste.adapter = adapter
        v.findViewById<ExtendedFloatingActionButton>(R.id.ekle)
            .setOnClickListener { baglantiSor() }

        Isler.dinle(dinleyici)
        yenile()
    }

    override fun onResume() {
        super.onResume()
        Isler.dinle(dinleyici)
        yenile()
        baglantiAl()
    }

    override fun onDestroyView() {
        Isler.birak(dinleyici)
        super.onDestroyView()
    }

    private fun yenile() {
        if (!isAdded || !this::adapter.isInitialized) return
        val tum = Isler.list()
        val l = if (sorgu.isBlank()) tum else tum.filter {
            it.ad.contains(sorgu, true) || it.site.contains(sorgu, true)
        }
        adapter.guncelle(l)
        bos.visibility = if (tum.isEmpty()) View.VISIBLE else View.GONE
        val calisan = l.count { !it.bitti }
        val bitti = l.count { it.bitti && it.hata.isBlank() }
        val hatali = l.count { it.hata.isNotBlank() }
        ozet.text = buildString {
            if (calisan > 0) append(calisan).append(" indiriliyor")
            if (bitti > 0) { if (isNotEmpty()) append("  ·  "); append(bitti).append(" tamamlandi") }
            if (hatali > 0) { if (isNotEmpty()) append("  ·  "); append(hatali).append(" hatali") }
            if (isEmpty()) append("Hazir")
        }
    }

    fun baglantiAl() {
        val u = Istek.baglanti ?: return
        Istek.baglanti = null
        if (!isAdded) return
        analiz(u)
    }

    private fun baglantiSor() {
        val c = requireContext()
        val g = EditText(c).apply {
            hint = "https://..."
            textSize = 14f
            setSingleLine()
        }
        AlertDialog.Builder(c)
            .setTitle("Baglantidan indir")
            .setView(g)
            .setPositiveButton("Analiz et") { _, _ ->
                val ham = g.text.toString()
                if (!Link.adresMi(ham)) {
                    Arayuz.tost(c, "Gecerli bir adres gir (ornek: site.com/video/123)")
                    return@setPositiveButton
                }
                Link.duzelt(ham)?.let { analiz(it) }
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    private fun analiz(link: String) {
        val act = activity ?: return
        val ctx = requireContext().applicationContext
        val pd = Arayuz.yukleniyor(requireContext(), "Analiz ediliyor...")

        Thread {
            val r = try {
                Arayuz.py(requireContext(), "ytdlp_info", link, "{}", ctx.filesDir.absolutePath, Yol.ffmpeg)
            } catch (t: Throwable) {
                JSONObject().put("hata", (t.message ?: t.javaClass.simpleName ?: "hata"))
            }
            act.runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (!isAdded) return@runOnUiThread
                if (r.has("hata")) {
                    val hata = r.optString("hata")
                    AlertDialog.Builder(requireContext())
                        .setTitle("Bu sitede cozulemedi")
                        .setMessage(
                            Arayuz.anlasilir(hata) +
                                "\n\nBu site yt-dlp tarafindan taninmiyor olabilir. " +
                                "Tarayici sekmesinde acip videoyu oynatirsan akisi " +
                                "yakalamayi deneyebiliriz."
                        )
                        .setPositiveButton("Tarayicida ac") { _, _ ->
                            Istek.baglanti = null
                            Istek.sayfa = link
                            (activity as? MainActivity)?.tarayiciAc()
                        }
                        .setNeutralButton("Tani paylas") { _, _ ->
                            Arayuz.taniPaylas(requireContext(), "viddown: analiz hatasi")
                        }
                        .setNegativeButton("Kapat", null)
                        .show()
                } else {
                    Arayuz.kaliteSec(this, r) { sec, ses ->
                        Arayuz.iseVer(this, null, r, sec, ses)
                    }
                }
            }
        }.start()
    }

    /** Cihazdan sil: dosya + MediaStore kaydi + liste kaydi. */
    private fun silOnay(x: Is) {
        val c = requireContext()
        AlertDialog.Builder(c)
            .setTitle("Silinsin mi?")
            .setMessage(
                x.ad + "\n\n" + (if (x.bitti && x.hata.isBlank())
                    "Video cihazdan silinecek." else "Indirme iptal edilip kayit silinecek.")
            )
            .setPositiveButton("Sil") { _, _ ->
                val silindi = Medya.sil(c, x.dosya, x.ad)
                Isler.sil(x.id)
                Depo.sil(c, x.id)
                Arayuz.tost(
                    c,
                    if (silindi) "Cihazdan silindi" else "Kayit silindi (dosya bulunamadi)"
                )
                yenile()
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    /** Devam eden isi iptal et / hatali isi yeniden dene. */
    private fun islemSor(x: Is) {
        val c = requireContext()
        val secenekler = ArrayList<String>()
        if (!x.bitti && x.durum == Durum.CALISIYOR) secenekler.add("Iptal et")
        if (x.durum == Durum.HATA || x.hatali) secenekler.add("Yeniden dene")
        if (!x.bitti && x.isJson.isNotBlank()) secenekler.add("One al")
        secenekler.add("Cihazdan sil")
        if (secenekler.size == 1) { silOnay(x); return }

        AlertDialog.Builder(c)
            .setTitle(x.ad)
            .setItems(secenekler.toTypedArray()) { _, i ->
                when (secenekler[i]) {
                    "Iptal et" -> {
                        DownloadService.iptalEt(x.id)
                        Isler.sil(x.id)
                        Arayuz.tost(c, "Iptal edildi")
                        yenile()
                    }
                    "One al" -> {
                        try {
                            DownloadService.oneAl(org.json.JSONObject(x.isJson))
                            Arayuz.tost(c, "Siranin basina alindi")
                        } catch (t: Throwable) {
                            Arayuz.tost(c, "Alinamadi")
                        }
                    }
                    "Yeniden dene" -> {
                        val ham = x.isJson
                        if (ham.isBlank()) {
                            Arayuz.tost(c, "Bu is yeniden baslatilamaz")
                        } else {
                            try {
                                DownloadService.ekle(c, org.json.JSONObject(ham))
                                Isler.sil(x.id)
                                Arayuz.tost(c, "Kuyruga geri eklendi")
                                yenile()
                            } catch (t: Throwable) {
                                Arayuz.tost(c, "Hata: " + (t.message ?: ""))
                            }
                        }
                    }
                    else -> silOnay(x)
                }
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    /** Toplu secim: listeden birden fazla kayit sec, sil veya yildizla. */
    private fun menuAc() {
        val l = Isler.list()
        val hatali = l.count { it.hatali }
        val secenekler = ArrayList<String>()
        secenekler.add("Toplu sec")
        if (hatali > 0) secenekler.add("Hatalilari yeniden dene (" + hatali + ")")
        if (l.any { it.bitti }) secenekler.add("Bitenleri listeden kaldir")
        secenekler.add("Kuyrugu bosalt")

        AlertDialog.Builder(requireContext())
            .setTitle("Islemler")
            .setItems(secenekler.toTypedArray()) { _, i ->
                when (secenekler[i]) {
                    "Toplu sec" -> topluSec()
                    "Bitenleri listeden kaldir" -> {
                        l.filter { it.bitti }.forEach { Isler.sil(it.id) }
                        yenile()
                    }
                    "Kuyrugu bosalt" -> {
                        DownloadService.listeyiTemizle(requireContext())
                        Isler.temizle()
                        yenile()
                        Arayuz.tost(requireContext(), "Kuyruk bosaltildi")
                    }
                    else -> {
                        var n = 0
                        l.filter { it.hatali && it.isJson.isNotBlank() }.forEach {
                            try {
                                DownloadService.ekle(requireContext(), org.json.JSONObject(it.isJson))
                                Isler.sil(it.id)
                                n++
                            } catch (t: Throwable) { }
                        }
                        Arayuz.tost(requireContext(), n.toString() + " is kuyruga eklendi")
                        yenile()
                    }
                }
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    fun topluSec() {
        val l = Isler.list().ifEmpty { Depo.oku(requireContext()) }
        if (l.isEmpty()) { Arayuz.tost(requireContext(), "Liste bos"); return }
        val adlar = l.map {
            (if (it.yildiz) "\u2605 " else "") + it.ad.take(60)
        }.toTypedArray()
        val secili = BooleanArray(l.size)
        AlertDialog.Builder(requireContext())
            .setTitle("Toplu secim")
            .setMultiChoiceItems(adlar, secili) { _, i, v -> secili[i] = v }
            .setPositiveButton("Sil") { _, _ ->
                var n = 0
                l.forEachIndexed { i, x ->
                    if (secili[i]) {
                        Medya.sil(requireContext(), x.dosya, x.ad)
                        Isler.sil(x.id)
                        Depo.sil(requireContext(), x.id)
                        n++
                    }
                }
                Arayuz.tost(requireContext(), n.toString() + " kayit silindi")
                yenile()
            }
            .setNeutralButton("Yildizla") { _, _ ->
                var n = 0
                l.forEachIndexed { i, x ->
                    if (secili[i]) { Depo.yildizla(requireContext(), x.id, true); n++ }
                }
                Arayuz.tost(requireContext(), n.toString() + " kayit yildizlandi")
                onResume()
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    private fun silSor(x: Is) {
        val secenekler = if (x.bitti && x.hata.isBlank()) {
            arrayOf("Ac / oynat", "Listeden kaldir")
        } else if (x.bitti) {
            arrayOf("Hata detayi", "Listeden kaldir")
        } else {
            arrayOf("Durum", "Listeden kaldir")
        }
        AlertDialog.Builder(requireContext())
            .setTitle(x.ad)
            .setItems(secenekler) { _, i ->
                if (i == 0) {
                    if (x.bitti && x.hata.isBlank()) Arayuz.dosyaAc(requireContext(), x.dosya)
                    else if (x.bitti) Arayuz.hata(requireContext(), "Hata", x.hata)
                    else Arayuz.tost(requireContext(), x.asama)
                } else {
                    Isler.sil(x.id)
                    Depo.sil(requireContext(), x.id)
                }
            }
            .setNegativeButton("Kapat", null)
            .show()
    }
}
