package dev.viddown

import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton
import org.json.JSONObject
import java.io.File

class IndirmelerFragment : Fragment(R.layout.fragment_indirmeler) {

    private lateinit var adapter: IndirmeAdapter
    private lateinit var liste: RecyclerView
    private lateinit var bos: View
    private lateinit var ozet: TextView
    private lateinit var ara: EditText
    private var sorgu = ""
    private var tasinacakId: String? = null

    /** #14: dosyayi baska klasore tasima (SAF). */
    private val klasorSecici =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { u ->
            if (u != null) tasi(u)
        }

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
                if (x.durum == Durum.DURAKLATILDI) {
                    Arayuz.tost(requireContext(), "Duraklatildi — devam etmek icin Devam'a bas")
                } else if (x.bitti && x.hata.isBlank())
                    Arayuz.dosyaAc(requireContext(), x.dosya, x.altyazi)
                else if (x.hata.isNotBlank())
                    Arayuz.hataGoster(requireContext(), x.ad, x.hata, x)
                else Arayuz.tost(requireContext(), x.asama)
            },
            { x -> islemSor(x) },
            { x -> silOnay(x) },
            { x -> durdurAc(x) }
        )
        liste.layoutManager = duzen()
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

    private fun yenile() {
        if (!isAdded || !this::adapter.isInitialized) return
        val tum = Isler.list()
        val l = if (sorgu.isBlank()) tum else tum.filter {
            it.ad.contains(sorgu, true) || it.site.contains(sorgu, true)
        }
        adapter.guncelle(l)
        bos.visibility = if (tum.isEmpty()) View.VISIBLE else View.GONE
        val duraklatilan = l.count { it.durum == Durum.DURAKLATILDI }
        val calisan = l.count { !it.bitti && it.durum != Durum.DURAKLATILDI }
        val bitti = l.count {
            it.bitti && it.hata.isBlank() && it.durum != Durum.DURAKLATILDI
        }
        val hatali = l.count { it.hata.isNotBlank() }
        ozet.text = buildString {
            if (calisan > 0) append(calisan).append(" indiriliyor")
            if (duraklatilan > 0) {
                if (isNotEmpty()) append("  ·  ")
                append(duraklatilan).append(" duraklatildi")
            }
            if (bitti > 0) { if (isNotEmpty()) append("  ·  "); append(bitti).append(" tamamlandi") }
            if (hatali > 0) { if (isNotEmpty()) append("  ·  "); append(hatali).append(" hatali") }
            // 6.41: hiz siniri aciksa neden yavas indirdigi gorunsun
            if (Tercih.hizSiniriKb > 0) {
                if (isNotEmpty()) append("  ·  ")
                append("hız sınırı ").append(Tercih.hizSiniriKb).append(" KB/s")
            }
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
            hint = "https://...  (birden fazla baglanti yapistirabilirsin)"
            textSize = 14f
            minLines = 2
            maxLines = 6
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
            setPadding(10, 10, 10, 10)
        }
        AlertDialog.Builder(c)
            .setTitle("Baglantidan indir")
            .setView(g)
            .setPositiveButton("Analiz et") { _, _ ->
                val ham = g.text.toString().trim()
                val linkler = Regex("https?://[^\\s\"'<>]+")
                    .findAll(ham).map { it.value }.toList()
                if (linkler.size > 1) {
                    // #B: coklu baglanti
                    Arayuz.cokluKuyruk(this, linkler)
                    return@setPositiveButton
                }
                val tek = linkler.firstOrNull() ?: ham
                if (!Link.adresMi(tek)) {
                    Arayuz.tost(c, "Gecerli bir adres gir (ornek: site.com/video/123)")
                    return@setPositiveButton
                }
                Link.duzelt(tek)?.let { analiz(it) }
            }
            .setNeutralButton("Tek dokunusla") { _, _ ->
                val linkler2 = Regex("https?://[^\\s\"'<>]+")
                    .findAll(g.text.toString()).map { it.value }.toList()
                if (linkler2.isEmpty()) {
                    Arayuz.tost(c, "Gecerli bir adres gir")
                } else {
                    linkler2.forEach { ham ->
                        val tek2 = Link.duzelt(ham) ?: ham
                        Arayuz.otoKuyruk(c.applicationContext, tek2,
                            tek2.substringAfter("//").take(50))
                    }
                    Arayuz.tost(c, linkler2.size.toString() + " baglanti kuyruga eklendi")
                }
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    private fun analiz(link: String) {
        val act = activity ?: return
        val ctx = requireContext().applicationContext
        Istek.site = try {
            (android.net.Uri.parse(link).host ?: "").lowercase()
        } catch (t: Throwable) { "" }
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
                } else if (r.optBoolean("playlist")) {
                    // #A: playlist ise tumunu ekleme secenegi
                    Arayuz.listeSor(this, link, org.json.JSONObject(), r) {
                        Arayuz.kaliteSec(this, r) { sec, ses ->
                            Arayuz.iseVer(this, null, r, sec, ses)
                        }
                    }
                } else if (Tercih.tekDokunus) {
                    Arayuz.tekDokunusKuyruk(this, link, r)
                } else {
                    Arayuz.kaliteSec(this, r) { sec, ses ->
                        Arayuz.iseVer(this, null, r, sec, ses)
                    }
                }
            }
        }.start()
    }

    /** Cihazdan sil: dosya + MediaStore kaydi + liste kaydi. */
    /**
     * 6.16: Kart uzerindeki Durdur / Devam dugmesi.
     *
     * Calisan is -> durdurulur (kaldigi yerden devam edebilir, segmentler
     * saklanir; diger indirmeler etkilenmez).
     * Duraklatilmis is -> kaldigi yerden devam ettirilir.
     */
    private fun durdurAc(x: Is) {
        val c = requireContext()
        if (x.durum == Durum.DURAKLATILDI) {
            if (DownloadService.duraklatildiMi()) {
                Arayuz.tost(c, "Kuyruk duraklatilmis — once kuyrugu devam ettir")
                return
            }
            val oldu = DownloadService.devamJob(c, x.url)
            if (oldu) {
                Isler.sil(x.id)
                Arayuz.tost(c, "Devam ediyor: " + x.ad.take(40))
            } else {
                Arayuz.tost(c, "Devam ettirilemedi (is kuyrukta bulunamadi)")
            }
            yenile()
            return
        }
        if (x.bitti || x.hata.isNotBlank()) return
        DownloadService.duraklatJob(c, x.id)
        x.asama = "Durduruluyor..."
        Isler.haber()
        Arayuz.titret(requireView())
        Arayuz.tost(c, "Durduruluyor — kaldigi yerden devam edebilir")
    }

    private fun silOnay(x: Is) {
        val c = requireContext()
        AlertDialog.Builder(c)
            .setTitle("Silinsin mi?")
            .setMessage(
                x.ad + "\n\n" + (if (x.bitti && x.hata.isBlank())
                    "Video cihazdan silinecek." else "Indirme iptal edilip kayit silinecek.")
            )
            .setPositiveButton("Sil") { _, _ ->
                // 6.16: calisan is silinirse indirme de durmali (eskiden arka
                // planda devam edip bitince listeye geri geliyordu).
                if (x.durum == Durum.DURAKLATILDI) {
                    // duraklatilmis is kuyruktan da cikarilsin (yoksa sonsuz bekler)
                    try { DownloadService.duraklatSil(c, x.url) } catch (t: Throwable) { }
                } else if (!x.bitti) {
                    try { DownloadService.iptalEt(x.id) } catch (t: Throwable) { }
                }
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
        if (x.hata.isNotBlank()) secenekler.add("Hatayi goruntule")
        if (!x.bitti && x.durum == Durum.CALISIYOR) {
            secenekler.add("Durdur (kaldigi yerden devam eder)")
            secenekler.add("Iptal et")
        }
        if (x.durum == Durum.DURAKLATILDI) secenekler.add("Devam ettir")
        if (x.durum == Durum.HATA || x.hatali) secenekler.add("Yeniden dene")
        if (!x.bitti && x.isJson.isNotBlank()) secenekler.add("One al")
        if (x.bitti && x.hata.isBlank() && x.dosya.isNotBlank()) {
            secenekler.add("Yeniden adlandir")
            secenekler.add("Baska klasore tasi")
        }
        secenekler.add("Cihazdan sil")
        if (secenekler.size == 1) { silOnay(x); return }

        AlertDialog.Builder(c)
            .setTitle(x.ad)
            .setItems(secenekler.toTypedArray()) { _, i ->
                when (secenekler[i]) {
                    "Hatayi goruntule" ->
                        Arayuz.hataGoster(c, x.ad, x.hata, x)
                    "Durdur (kaldigi yerden devam eder)" -> durdurAc(x)
                    "Devam ettir" -> durdurAc(x)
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
                    "Yeniden adlandir" -> adDegistir(x)
                    "Baska klasore tasi" -> {
                        tasinacakId = x.id
                        try {
                            klasorSecici.launch(null)
                        } catch (t: Throwable) {
                            Arayuz.tost(c, "Klasor secici acilamadi")
                        }
                    }
                    "Yeniden dene" -> {
                        val ham = x.isJson
                        if (ham.isBlank()) {
                            Arayuz.tost(c, "Bu is yeniden baslatilamaz")
                        } else {
                            try {
                                // Hata kaydinda "devam" klasoru varsa korunur:
                                // yeniden denerken bastan indirmez.
                                val eklendi = DownloadService.ekle(
                                    c, org.json.JSONObject(ham))
                                Isler.sil(x.id)
                                Arayuz.tost(
                                    c,
                                    if (eklendi) "Kuyruga geri eklendi"
                                    else "Bu adres zaten kuyrukta"
                                )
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
        secenekler.add("Takip listesi (" + Takip.liste().size + ")")
        secenekler.add("Toplu sec")
        if (hatali > 0) secenekler.add("Hatalilari yeniden dene (" + hatali + ")")
        if (l.any { it.bitti }) secenekler.add("Bitenleri listeden kaldir")
        secenekler.add(
            if (DownloadService.duraklatildiMi()) "Kuyrugu devam ettir"
            else "Kuyrugu duraklat"
        )
        secenekler.add("Kuyrugu bosalt")

        AlertDialog.Builder(requireContext())
            .setTitle("Islemler")
            .setItems(secenekler.toTypedArray()) { _, i ->
                val sec = secenekler[i]
                when {
                    sec.startsWith("Takip listesi") -> Takip.pencere(this)
                    sec == "Toplu sec" -> topluSec()
                    sec.startsWith("Kuyrugu duraklat") -> {
                        DownloadService.eylem(requireContext(), DownloadService.EYLEM_DURAKLAT)
                        Arayuz.tost(requireContext(), "Kuyruk duraklatildi")
                    }
                    sec == "Kuyrugu devam ettir" -> {
                        DownloadService.eylem(requireContext(), DownloadService.EYLEM_DEVAM)
                        Arayuz.tost(requireContext(), "Kuyruk devam ediyor")
                    }
                    sec.startsWith("Bitenleri") -> {
                        l.filter { it.bitti && it.durum != Durum.DURAKLATILDI }
                            .forEach { Isler.sil(it.id) }
                        yenile()
                    }
                    sec == "Kuyrugu bosalt" -> {
                        DownloadService.listeyiTemizle(requireContext())
                        Isler.temizle()
                        yenile()
                        Arayuz.tost(requireContext(), "Kuyruk bosaltildi")
                    }
                    else -> {
                        var n = 0
                        l.filter { it.hatali && it.isJson.isNotBlank() }.forEach {
                            try {
                                if (DownloadService.ekle(
                                        requireContext(), org.json.JSONObject(it.isJson)
                                    )
                                ) {
                                    Isler.sil(it.id)
                                    n++
                                }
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

    /** #14: indirilen dosyayi yeniden adlandir. */
    private fun adDegistir(x: Is) {
        val c = requireContext()
        val g = EditText(c).apply {
            setText(x.ad)
            setSelectAllOnFocus(true)
            textSize = 14f
            setSingleLine()
        }
        AlertDialog.Builder(c)
            .setTitle("Yeniden adlandir")
            .setMessage("Uzanti yazmazsan dosyanin mevcut uzantisi korunur.")
            .setView(g)
            .setPositiveButton("Kaydet") { _, _ ->
                val yeni = g.text.toString().trim()
                if (yeni.isBlank()) return@setPositiveButton
                val gorunen = Medya.gorunenAd(c, x.dosya)
                val uzanti = gorunen.substringAfterLast('.', "")
                val tam = if (uzanti.isNotBlank() && uzanti.length <= 5 &&
                    !yeni.lowercase().endsWith("." + uzanti.lowercase())
                ) yeni + "." + uzanti else yeni
                val yol = Medya.yenidenAdlandir(c, x.dosya, tam)
                if (yol.isBlank()) {
                    Arayuz.tost(c, "Yeniden adlandirilamadi (dosya bulunamadi)")
                } else {
                    x.ad = if (tam.contains('.')) tam.substringBeforeLast('.') else tam
                    x.dosya = yol
                    Depo.ekle(c, x)
                    Isler.haber()
                    Arayuz.tost(c, "Yeniden adlandirildi")
                    yenile()
                }
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    /** #14: dosyayi secilen SAF klasorune tasir (kopyalar, sonra eskiyi siler). */
    private fun tasi(agac: Uri) {
        val id = tasinacakId ?: return
        tasinacakId = null
        val c = requireContext()
        val app = c.applicationContext
        val x = Isler.list().firstOrNull { it.id == id }
            ?: Depo.oku(c).firstOrNull { it.id == id }
        if (x == null) {
            Arayuz.tost(c, "Kayit bulunamadi")
            return
        }
        val eski = x.dosya
        if (eski.isBlank()) {
            Arayuz.tost(c, "Dosya yolu bos")
            return
        }
        val pd = Arayuz.yukleniyor(c, "Tasinıyor...")
        Thread {
            val yerel = Medya.yerelKopya(app, eski)
            var yeni = ""
            if (yerel != null) {
                val gorunen = Medya.gorunenAd(app, eski)
                val uz = gorunen.substringAfterLast('.', "mp4")
                val ad = if (x.ad.contains('.')) x.ad else x.ad + "." + uz
                yeni = Medya.safKopyalaTo(app, agac, yerel, ad)
            }
            if (yeni.isNotBlank()) {
                try {
                    if (eski.startsWith("content://")) {
                        app.contentResolver.delete(Uri.parse(eski), null, null)
                    } else {
                        File(eski).delete()
                    }
                } catch (t: Throwable) { }
            }
            val sonuc = yeni
            activity?.runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (!isAdded) return@runOnUiThread
                if (sonuc.isBlank()) {
                    Arayuz.tost(requireContext(), "Tasinamadi (klasor yazma izni?)")
                } else {
                    x.dosya = sonuc
                    Depo.ekle(requireContext(), x)
                    Isler.haber()
                    Arayuz.tost(requireContext(), "Yeni klasore tasindi")
                    yenile()
                }
            }
        }.start()
    }
}

