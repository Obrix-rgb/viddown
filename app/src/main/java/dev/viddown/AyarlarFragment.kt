package dev.viddown

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.FileProvider
import androidx.fragment.app.Fragment
import com.google.android.material.materialswitch.MaterialSwitch
import java.io.File

class AyarlarFragment : Fragment(R.layout.fragment_ayarlar) {

    private val yedekSecici = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { u -> if (u != null) yedekGeriYukle(u) }

    /** #34: JSON yedegini geri yukle. */
    private fun yedekGeriYukle(u: android.net.Uri) {
        val ctx = requireContext()
        val metin = try {
            ctx.contentResolver.openInputStream(u)?.use {
                it.readBytes().toString(Charsets.UTF_8)
            } ?: ""
        } catch (t: Throwable) { "" }
        if (metin.isBlank()) {
            Arayuz.tost(ctx, "Dosya okunamadi")
            return
        }
        val n = Depo.iceAktar(ctx, metin)
        Arayuz.tost(
            ctx,
            if (n > 0) n.toString() + " kayit geri yuklendi"
            else "Yeni kayit yok (hepsi zaten var)"
        )
    }

    private val paralelAdlar = intArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
    private val hizAdlar = intArrayOf(0, 256, 512, 1024, 2048, 4096, 8192, 16384, 32768, 65536, 0)

    override fun onViewCreated(v: View, s: Bundle?) {
        val ctx = requireContext()
        Yol.kur(ctx)
        Tercih.yukle(ctx)
        Profil.yukle(ctx)
        Engel.yukle(ctx)

        // ---- indirme ----
        v.findViewById<MaterialSwitch>(R.id.wifi).apply {
            isChecked = Tercih.wifiOnly
            setOnCheckedChangeListener { _, a -> Tercih.wifiKaydet(a) }
        }
        v.findViewById<MaterialSwitch>(R.id.pil).apply {
            isChecked = Tercih.pilDostu
            setOnCheckedChangeListener { _, a -> Tercih.pilKaydet(a) }
        }
        val paralelDeger = v.findViewById<TextView>(R.id.paralelDeger)
        val paralelBar = v.findViewById<SeekBar>(R.id.paralel)
        paralelBar.progress = (Tercih.paralel - 1).coerceIn(0, 9)
        fun paralelYenile() {
            paralelDeger.text = "Ayni anda indirme: " + paralelAdlar[paralelBar.progress]
        }
        paralelYenile()
        paralelBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) = paralelYenile()
            override fun onStartTrackingTouch(sb: SeekBar?) { }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                Tercih.paralelKaydet(paralelAdlar[paralelBar.progress])
            }
        })

        val hizDeger = v.findViewById<TextView>(R.id.hizDeger)
        val hizBar = v.findViewById<SeekBar>(R.id.hiz)
        hizBar.progress = hizAdlar.indexOfFirst { it == Tercih.hizSiniriKb }.coerceAtLeast(0)
        fun hizYenile() {
            val kb = hizAdlar[hizBar.progress]
            hizDeger.text = if (kb == 0) "Hiz siniri: yok" else
                "Hiz siniri: " + (if (kb >= 1024) (kb / 1024).toString() + " MB/s"
                else kb.toString() + " KB/s")
        }
        hizYenile()
        hizBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, u: Boolean) = hizYenile()
            override fun onStartTrackingTouch(sb: SeekBar?) { }
            override fun onStopTrackingTouch(sb: SeekBar?) {
                Tercih.hizKaydet(hizAdlar[hizBar.progress])
            }
        })

        // ---- varsayilan kalite ----
        val kaliteDugme =
            v.findViewById<com.google.android.material.button.MaterialButton>(R.id.kaliteVarsayilan)
        fun kaliteYenile() {
            kaliteDugme.text = "Varsayilan kalite: " + Tercih.kaliteMetni()
        }
        kaliteYenile()
        kaliteDugme.setOnClickListener {
            val yukler = arrayOf("En iyi", "1080p", "720p", "480p", "360p")
            val yukDeger = intArrayOf(0, 1080, 720, 480, 360)
            val bicimler = arrayOf("MP4", "MKV", "Ses (M4A)")
            val bicimKod = arrayOf("mp4", "mkv", "m4a")
            val adlar = ArrayList<String>()
            yukler.forEach { adlar.add("Kalite: " + it) }
            bicimler.forEach { adlar.add("Bicim: " + it) }
            AlertDialog.Builder(ctx)
                .setTitle("Varsayilan kalite")
                .setMessage(
                    "Site icin daha once sectigin kalite varsa o kullanilir. " +
                        "Buradaki deger yeni siteler icindir."
                )
                .setSingleChoiceItems(adlar.toTypedArray(), -1) { d, i ->
                    if (i < yukler.size) {
                        Tercih.varsayilanYukKaydet(yukDeger[i])
                    } else {
                        Tercih.varsayilanModKaydet(bicimKod[i - yukler.size])
                    }
                    kaliteYenile()
                    d.dismiss()
                    Arayuz.tost(ctx, "Kalite: " + Tercih.kaliteMetni())
                }
                .setNegativeButton("Kapat", null)
                .show()
        }

        // ---- ayni siteden eszamanli ----
        val hostDugme =
            v.findViewById<com.google.android.material.button.MaterialButton>(R.id.hostParalel)
        fun hostYenile() {
            hostDugme.text = "Ayni siteden eszamanli: " +
                (if (Tercih.hostParalel == 0) "sinir yok" else Tercih.hostParalel.toString())
        }
        hostYenile()
        hostDugme.setOnClickListener {
            val degerler = arrayOf(
                "Sinir yok (genel ayarla ayni)",
                "1", "2", "3", "4", "5", "6", "7", "8", "9", "10"
            )
            AlertDialog.Builder(ctx)
                .setTitle("Ayni siteden eszamanli indirme")
                .setMessage(
                    "Dizi siteleri cok istekte 429/ban verir. Sinir koymak " +
                        "guvenli olabilir; 'sinir yok' ise en hizlisi."
                )
                .setSingleChoiceItems(degerler, Tercih.hostParalel) { d, i ->
                    Tercih.hostParalelKaydet(i)
                    hostYenile()
                    d.dismiss()
                }
                .setNegativeButton("Vazgec", null)
                .show()
        }

        // ---- 6.42: akistan es zamanli parca sayisi ----
        val parcaDugme =
            v.findViewById<com.google.android.material.button.MaterialButton>(R.id.parcaIsci)
        fun parcaYenile() {
            parcaDugme.text = "Parca sayisi (eszamanli): " + Tercih.parcaIsci
        }
        parcaYenile()
        parcaDugme.setOnClickListener {
            val degerler = arrayOf("4", "6", "8", "12", "16", "24")
            val secili = degerler.indexOfFirst { it.toInt() == Tercih.parcaIsci }
                .coerceAtLeast(0)
            AlertDialog.Builder(ctx)
                .setTitle("Akistan es zamanli parca sayisi")
                .setMessage(
                    "Bir film/dizi akisindan ayni anda kac parca indirilecegi. " +
                        "Yuksek deger daha hizli; sunucu/yavas baglanti 429/ban verebilir. " +
                        "Varsayilan 8."
                )
                .setSingleChoiceItems(degerler, secili) { d, i ->
                    Tercih.parcaKaydet(degerler[i].toInt())
                    parcaYenile()
                    d.dismiss()
                }
                .setNegativeButton("Vazgec", null)
                .show()
        }

        // ---- depolama kurallari ----
        v.findViewById<View>(R.id.depolama).setOnClickListener {
            val adlar = ArrayList<String>()
            adlar.add("Dizi basina bolum siniri: " +
                (if (Tercih.diziTut > 0) Tercih.diziTut.toString() else "yok"))
            adlar.add("Bos alan esigi: " +
                (if (Tercih.bosEsikMb > 0) Tercih.bosEsikMb.toString() + " MB" else "yok"))
            adlar.add("Kurallari simdi uygula")
            AlertDialog.Builder(ctx)
                .setTitle("Depolama kurallari")
                .setMessage(
                    Temizlik.kuralMetni() +
                        "\nArsiv: " + Temizlik.arsivMb(ctx) + " MB · " +
                        "klasor: " + Temizlik.klasorMb(ctx) + " MB · " +
                        "bos alan: " + Arayuz.bosAlanMb(ctx) + " MB"
                )
                .setItems(adlar.toTypedArray()) { _, i ->
                    when (i) {
                        0 -> {
                            val sec = arrayOf("Kapali", "3", "5", "10", "20", "50")
                            val deger = intArrayOf(0, 3, 5, 10, 20, 50)
                            AlertDialog.Builder(ctx)
                                .setTitle("Dizi basina son kac bolum kalsin?")
                                .setItems(sec) { d2, j ->
                                    Tercih.diziTutKaydet(deger[j])
                                    d2.dismiss()
                                    Arayuz.tost(ctx, Temizlik.kuralMetni())
                                }
                                .show()
                        }
                        1 -> {
                            val sec = arrayOf("Kapali", "500 MB", "1 GB", "2 GB", "5 GB")
                            val deger = intArrayOf(0, 500, 1024, 2048, 5120)
                            AlertDialog.Builder(ctx)
                                .setTitle("Bos alan bu esigin altina dusunce temizle")
                                .setItems(sec) { d2, j ->
                                    Tercih.bosEsikKaydet(deger[j])
                                    d2.dismiss()
                                    Arayuz.tost(ctx, Temizlik.kuralMetni())
                                }
                                .show()
                        }
                        else -> Arayuz.tost(ctx, Temizlik.elleUygula(ctx))
                    }
                }
                .setNegativeButton("Kapat", null)
                .show()
        }

        // ---- uygulama ici kopyalari temizle ----
        val icDugme =
            v.findViewById<com.google.android.material.button.MaterialButton>(R.id.icTemizle)
        fun icYenile() {
            icDugme.text = "Uygulama ici kopyalar: " + Medya.icBoyutMb(ctx) + " MB · temizle"
        }
        icYenile()
        icDugme.setOnClickListener {
            val pd = Arayuz.yukleniyor(ctx, "Temizleniyor...")
            Thread {
                val (n, mb) = Medya.temizle(ctx)
                activity?.runOnUiThread {
                    try { pd.dismiss() } catch (t: Throwable) { }
                    if (!isAdded) return@runOnUiThread
                    icYenile()
                    Arayuz.hata(
                        ctx, "Uygulama ici kopyalar",
                        if (n == 0) {
                            "Silinecek dosya yok.\n\nIndirilenler Downloads/Viddown " +
                                "klasorunde tutuluyor, uygulama icinde kopya birakilmiyor."
                        } else {
                            n.toString() + " dosya silindi · " + mb + " MB kazanildi.\n\n" +
                                "Videolarin Downloads/Viddown klasorunde duruyor."
                        }
                    )
                }
            }.start()
        }

        // ---- takip listesi ----
        v.findViewById<View>(R.id.takipListe).setOnClickListener {
            Takip.pencere(this)
        }

        // ---- dosya ----
        val sablon = v.findViewById<EditText>(R.id.sablon)
        sablon.setText(Tercih.dosyaSablonu)
        sablon.setOnFocusChangeListener { _, odak ->
            if (!odak) Tercih.sablonKaydet(sablon.text.toString())
        }
        v.findViewById<MaterialSwitch>(R.id.klasorla).apply {
            isChecked = Tercih.otomatikKlasor
            setOnCheckedChangeListener { _, a -> Tercih.klasorKaydet(a) }
        }
        v.findViewById<View>(R.id.klasor).setOnClickListener {
            val d = File(ctx.getExternalFilesDir("Download") ?: ctx.filesDir, "")
                .apply { mkdirs() }
            try {
                val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".fd", d)
                startActivity(Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(u, "resource/folder")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                })
            } catch (e: Throwable) {
                Arayuz.tost(ctx, d.absolutePath)
            }
        }

        // ---- tarayici ----
        val reklamSayi = v.findViewById<TextView>(R.id.reklamSayi)
        fun reklamYenile() {
            reklamSayi.text = if (Engel.acik)
                "Acik · " + Engel.sayi() + " istek engellendi"
            else "Kapali"
        }
        v.findViewById<MaterialSwitch>(R.id.reklam).apply {
            isChecked = Engel.acik
            reklamYenile()
            setOnCheckedChangeListener { _, a ->
                Tercih.reklamKaydet(a)
                reklamYenile()
            }
        }
        v.findViewById<MaterialSwitch>(R.id.gizli).apply {
            isChecked = Tercih.gizliMod
            setOnCheckedChangeListener { _, a ->
                Tercih.gizliKaydet(a)
                Arayuz.tost(
                    ctx,
                    if (a) "Gizli mod: cerez/gecmis tutulmaz" else "Gizli mod kapali"
                )
            }
        }

        val motorDugme =
            v.findViewById<com.google.android.material.button.MaterialButton>(R.id.motorDegis)
        fun motorYenile() {
            val i = Tercih.motorAnahtarlari().indexOf(Tercih.aramaMotoru).coerceAtLeast(0)
            motorDugme.text = "Arama motoru: " + Tercih.motorAdlari()[i]
        }
        motorYenile()
        motorDugme.setOnClickListener {
            val adlar = Tercih.motorAdlari()
            val i = Tercih.motorAnahtarlari().indexOf(Tercih.aramaMotoru).coerceAtLeast(0)
            AlertDialog.Builder(ctx)
                .setTitle("Arama motoru")
                .setSingleChoiceItems(adlar, i) { d, sec ->
                    Tercih.aramaKaydet(ctx, Tercih.motorAnahtarlari()[sec])
                    motorYenile()
                    d.dismiss()
                }
                .setNegativeButton("Vazgec", null)
                .show()
        }

        // ---- #23: uzak filtre listesi ----
        val filtreDugme =
            v.findViewById<com.google.android.material.button.MaterialButton>(R.id.filtre)
        val filtreBilgi = v.findViewById<TextView>(R.id.filtreBilgi)
        fun filtreYenile() {
            val zaman = if (Engel.guncelleme > 0) {
                java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", java.util.Locale.US)
                    .format(java.util.Date(Engel.guncelleme))
            } else "hic guncellenmedi"
            filtreBilgi.text = "surum: " + Engel.surum + " · ek kural: " +
                Engel.ekSayi() + " · " + zaman
        }
        filtreYenile()
        filtreDugme.setOnClickListener {
            val pd = Arayuz.yukleniyor(ctx, "Filtre indiriliyor...")
            Thread {
                val r = Engel.guncelle(ctx)
                activity?.runOnUiThread {
                    try { pd.dismiss() } catch (t: Throwable) { }
                    if (!isAdded) return@runOnUiThread
                    if (r.has("hata")) {
                        Arayuz.hata(ctx, "Filtre guncellenemedi", r.optString("hata"))
                    } else {
                        filtreYenile()
                        Arayuz.tost(
                            ctx,
                            "Filtre " + r.optString("surum") + " · " +
                                r.optInt("alan") + " alan adi · " + r.optInt("yol") + " yol"
                        )
                    }
                }
            }.start()
        }

        // ---- #2: site profilleri ----
        val profilDugme =
            v.findViewById<com.google.android.material.button.MaterialButton>(R.id.profiller)
        fun profilYenile() {
            profilDugme.text = "Site profilleri (" + Profil.liste().size + ")"
        }
        profilYenile()
        profilDugme.setOnClickListener {
            val l = Profil.liste()
            if (l.isEmpty()) {
                Arayuz.tost(ctx, "Henuz profil yok. Tarayicida bir video ac, kendiliginden ogrenir.")
                return@setOnClickListener
            }
            val adlar = l.map {
                it.host + "  ·  " + (if (it.sayi > 0) it.sayi.toString() + " indirme" else "gozlem")
            }.toTypedArray()
            AlertDialog.Builder(ctx)
                .setTitle("Site profilleri")
                .setItems(adlar) { _, i ->
                    val k = l[i]
                    AlertDialog.Builder(ctx)
                        .setTitle(k.host)
                        .setMessage(
                            "User-Agent: " + (if (k.ua.isBlank()) "yok" else "var") +
                                "\nReferer: " + k.referer.ifBlank { "yok" } +
                                "\nCerez: " + (if (k.cerez.isBlank()) "yok" else k.cerez.length.toString() + " bayt") +
                                "\nBasarili indirme: " + k.sayi
                        )
                        .setPositiveButton("Sil") { _, _ ->
                            Profil.sil(k.host)
                            profilYenile()
                        }
                        .setNegativeButton("Kapat", null)
                        .show()
                }
                .setNeutralButton("Tumunu temizle") { _, _ ->
                    Profil.temizle()
                    profilYenile()
                    Arayuz.tost(ctx, "Profiller temizlendi")
                }
                .setNegativeButton("Kapat", null)
                .show()
        }

        // ---- gorunum ----
        val temaDugme =
            v.findViewById<com.google.android.material.button.MaterialButton>(R.id.tema)
        fun temaYenile() {
            temaDugme.text = "Tema: " + when (Tercih.tema) {
                "acik" -> "Acik"
                "amoled" -> "AMOLED siyah"
                else -> "Koyu"
            }
        }
        temaYenile()
        temaDugme.setOnClickListener {
            val adlar = arrayOf("Koyu", "Acik", "AMOLED siyah")
            val anahtarlar = arrayOf("koyu", "acik", "amoled")
            val i = anahtarlar.indexOf(Tercih.tema).coerceAtLeast(0)
            AlertDialog.Builder(ctx)
                .setTitle("Tema")
                .setSingleChoiceItems(adlar, i) { d, sec ->
                    Tercih.temaKaydet(anahtarlar[sec])
                    temaYenile()
                    d.dismiss()
                    Arayuz.tost(ctx, "Tema kaydedildi (uygulama yeniden acilinca tam uygulanir)")
                }
                .setNegativeButton("Vazgec", null)
                .show()
        }
        v.findViewById<MaterialSwitch>(R.id.titresim).apply {
            isChecked = Tercih.titresim
            setOnCheckedChangeListener { _, a -> Tercih.titresimKaydet(a) }
        }

        // ---- cerez ----
        val cerez = v.findViewById<EditText>(R.id.cerez)
        val cf = File(ctx.filesDir, "cookies.txt")
        if (cf.isFile) cerez.setText(cf.readText())
        v.findViewById<View>(R.id.cerezKaydet).setOnClickListener {
            val t = cerez.text.toString().trim()
            try {
                if (t.isEmpty()) {
                    cf.delete()
                    Arayuz.tost(ctx, "Cerez silindi")
                } else {
                    cf.writeText(t)
                    cf.setReadable(false, false)
                    cf.setReadable(true, true)
                    Arayuz.tost(ctx, "Cerez kaydedildi (" + t.length + " bayt)")
                }
                Yol.kur(ctx)
            } catch (e: Throwable) {
                Arayuz.tost(ctx, "Yazilamadi: " + (e.message ?: ""))
            }
        }

        // ---- #3: tarayici cerezlerini ice aktar ----
        v.findViewById<View>(R.id.cerezTarayici).setOnClickListener {
            try {
                val n = Cerez.kaydet(ctx)
                if (n > 0) {
                    if (cf.isFile) cerez.setText(cf.readText())
                    Yol.kur(ctx)
                    Arayuz.tost(ctx, n.toString() + " cerez cookies.txt'ye eklendi")
                } else {
                    Arayuz.tost(
                        ctx,
                        "Aktarilacak cerez yok. Once Tarayici sekmesinde siteye gir."
                    )
                }
            } catch (t: Throwable) {
                Arayuz.tost(ctx, "Aktarilamadi: " + (t.message ?: ""))
            }
        }

        // ---- 6.37: tarayici verilerini temizle (bayat cerez -> Cloudflare dongusu) ----
        v.findViewById<View>(R.id.webTemizle)?.setOnClickListener {
            try {
                AlertDialog.Builder(ctx)
                    .setTitle("Tarayici verilerini temizle")
                    .setMessage(
                        "Bütün site çerezleri ve tarayıcı deposu silinir.\n\n" +
                            "• Cloudflare doğrulama döngüsü / \"site sürekli yenileniyor\" sorununu çözer\n" +
                            "• Sosyal sekmedeki hesapların (Instagram/TikTok/Facebook) girişi korunur\n" +
                            "• Indirmeler, geçmiş ve ayarlar silinmez"
                    )
                    .setPositiveButton("Temizle") { _, _ ->
                        Arayuz.webVeriTemizle(ctx)
                        try { Kayit.ekle(ctx, "web", "tarayici verileri temizlendi (ayarlar)") } catch (t: Throwable) { }
                        Arayuz.tost(ctx, "Tarayıcı verileri temizlendi — tarayıcıyı yenile")
                    }
                    .setNegativeButton("Vazgeç", null)
                    .show()
            } catch (t: Throwable) {
                Arayuz.tost(ctx, "Temizlenemedi: " + (t.message ?: ""))
            }
        }

        // ---- SAF klasor ----
        val safDugme =
            v.findViewById<com.google.android.material.button.MaterialButton>(R.id.saf)
        fun safYenile() {
            safDugme.text = if (Medya.agac.isBlank()) "Kayit klasoru sec (SD kart dahil)"
            else "Kayit klasoru: secili"
        }
        safYenile()
        safDugme.setOnClickListener {
            try {
                startActivityForResult(
                    Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                        addFlags(
                            Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                        )
                    },
                    77
                )
            } catch (t: Throwable) {
                Arayuz.tost(ctx, "Klasor secici acilamadi")
            }
        }

        // ---- zamanlanmis indirme ----
        val zamanDugme =
            v.findViewById<com.google.android.material.button.MaterialButton>(R.id.zaman)
        fun zamanYenile() {
            zamanDugme.text = "Zamanlanmis indirme: " + Zamanlanan.metin()
        }
        zamanYenile()
        zamanDugme.setOnClickListener {
            if (Zamanlanan.ayarli()) {
                Zamanlanan.kapat()
                zamanYenile()
                Arayuz.tost(ctx, "Zamanlama kapatildi")
            } else {
                val simdi = java.util.Calendar.getInstance()
                android.app.TimePickerDialog(
                    ctx,
                    { _, saat, dk ->
                        val cal = java.util.Calendar.getInstance()
                        cal.set(java.util.Calendar.HOUR_OF_DAY, saat)
                        cal.set(java.util.Calendar.MINUTE, dk)
                        cal.set(java.util.Calendar.SECOND, 0)
                        if (cal.timeInMillis <= System.currentTimeMillis()) {
                            cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
                        }
                        Zamanlanan.baslangic = cal.timeInMillis
                        zamanYenile()
                        Arayuz.tost(ctx, "Kuyruk " + Zamanlanan.metin() + " baslayacak")
                    },
                    simdi.get(java.util.Calendar.HOUR_OF_DAY),
                    simdi.get(java.util.Calendar.MINUTE),
                    true
                ).show()
            }
        }

        // ---- sistem ----
        v.findViewById<View>(R.id.guncelleme).setOnClickListener {
            (activity as? MainActivity)?.guncellemeDenetleElle()
        }
        // ---- 6.15: GitHub uzerinden hata / istek ----
        v.findViewById<View>(R.id.hataBildir).setOnClickListener {
            GeriBildirim.sorDialog(ctx, hata = true)
        }
        v.findViewById<View>(R.id.istekGonder).setOnClickListener {
            GeriBildirim.sorDialog(ctx, hata = false)
        }
        v.findViewById<TextView>(R.id.geriBilgi).text =
            "github.com/" + GeriBildirim.REPO + "/issues · uygulama bilgisi forma " +
                "otomatik eklenir, silebilirsin"
        v.findViewById<View>(R.id.saglik).setOnClickListener { saglik(ctx) }
        v.findViewById<View>(R.id.taniPaylas).setOnClickListener {
            Arayuz.taniPaylas(ctx, "viddown tani")
        }
        v.findViewById<View>(R.id.yedekle).setOnClickListener { yedekle(ctx) }
        v.findViewById<View>(R.id.ytGuncelle).setOnClickListener { ytGuncelle(ctx) }

        // ---- ffmpeg guncelleme ----
        val ffDugme =
            v.findViewById<com.google.android.material.button.MaterialButton>(R.id.ffmpegGuncelle)
        val ffBilgi = v.findViewById<TextView>(R.id.ffmpegBilgi)
        fun ffYenile() {
            ffBilgi.text = "ffmpeg: " + Yol.ffmpegMetin()
            ffDugme.text = if (Yol.ffmpeg.isNotBlank()) {
                "ffmpeg hazir: " + Yol.ffmpegSurum.ifBlank { "var" } +
                    " (" + Yol.ffmpegKaynak + ")"
            } else "ffmpeg bu cihazda calistirilamiyor · detay"
        }
        ffYenile()
        // ffmpeg'in gercekten calisip calismadigini goster (uzun bas)
        ffBilgi.setOnLongClickListener {
            val g = Yol.test(File(Yol.ffmpeg.ifBlank { "/yok" }))
            Arayuz.hata(
                ctx, "ffmpeg testi",
                "Yol: " + Yol.ffmpeg.ifBlank { "(yok)" } +
                    "\nCalisiyor: " + (if (g.first) "EVET" else "HAYIR") +
                    (if (Yol.gomuluHata.isNotBlank())
                        "\nGomulu hata: " + Yol.gomuluHata.take(300) else "") +
                    "\n\n" + Yol.ffmpegTest.take(900) +
                    "\n\nNot: ffmpeg calismazsa video+ses ayri iner ve " +
                    "Android'in MediaMuxer'i ile birlestirilir."
            )
            true
        }
        ffDugme.setOnClickListener {
            if (Yol.ffmpeg.isNotBlank()) {
                Arayuz.hata(
                    ctx, "ffmpeg hazir",
                    "Surum: " + Yol.ffmpegSurum.ifBlank { "var" } +
                        " (" + Yol.ffmpegKaynak + ")" +
                        "\n\nffmpeg calisiyor; guncellemeye gerek yok." +
                        "\nGomulu ffmpeg APK'nin icinde gelir ve her yeni surumde yenilenir."
                )
                return@setOnClickListener
            }
            // Calisan ffmpeg yok: Android 10+ uygulama klasorunden program
            // calistirmayi engelliyor (W^X). 30 MB indirmek sonucu degistirmez.
            Arayuz.hata(
                ctx, "ffmpeg calistirilamiyor",
                "Gomulu ffmpeg bu cihazda baslatilamadi" +
                    (if (Yol.gomuluHata.isNotBlank()) "\n" + Yol.gomuluHata.take(300) else ".") +
                    "\n\nAndroid 10+ uygulama klasorunden program calistirmayi engelledigi " +
                    "icin indirilen ikili de calistirilamaz.\n\n" +
                    "Yapilacak bir sey yok: video+ses birlestirme Android'in kendi " +
                    "MediaMuxer'i ile yapiliyor; ffmpeg gerekmiyor."
            )
        }

        // ---- davranis anahtarlari ----
        v.findViewById<MaterialSwitch>(R.id.tekDokunus).apply {
            isChecked = Tercih.tekDokunus
            setOnCheckedChangeListener { _, a -> Tercih.tekDokunusKaydet(a) }
        }
        v.findViewById<MaterialSwitch>(R.id.altyaziDosya).apply {
            isChecked = Tercih.altyaziDosya
            setOnCheckedChangeListener { _, a -> Tercih.altyaziKaydet(a) }
        }
        // 6.20: eski uydu alicisi / TV uyumu (Main profil, <=30 fps, <=1080p)
        v.findViewById<MaterialSwitch>(R.id.uydu).apply {
            isChecked = Tercih.uyduUyum
            setOnCheckedChangeListener { _, a -> Tercih.uyduKaydet(a) }
        }
        // Varsayilan alt yazi dili: indirme penceresinde hazir secili gelir
        v.findViewById<MaterialSwitch>(R.id.altyaziDosya).setOnLongClickListener {
            val adlar = arrayOf("Yok", "Turkce (tr)", "Ingilizce (en)", "Otomatik: Turkce",
                "Otomatik: Ingilizce")
            val diller = arrayOf("", "tr", "en", "tr", "en")
            val otolar = intArrayOf(0, 0, 0, 1, 1)
            var secili = 0
            for (i in diller.indices) {
                if (diller[i] == Tercih.altyaziDil && otolar[i] == Tercih.altyaziOto) secili = i
            }
            AlertDialog.Builder(ctx)
                .setTitle("Varsayilan alt yazi")
                .setSingleChoiceItems(adlar, secili) { d, w ->
                    Tercih.altyaziDilKaydet(diller[w], otolar[w])
                    Arayuz.tost(ctx, "Alt yazi: " + adlar[w])
                    d.dismiss()
                }
                .setNegativeButton("Kapat", null)
                .show()
            true
        }
        v.findViewById<MaterialSwitch>(R.id.arkaTakip).apply {
            isChecked = Tercih.arkaPlanTakip
            setOnCheckedChangeListener { _, a ->
                Tercih.arkaTakipKaydet(a)
                if (a) TakipIsi.kur(ctx) else TakipIsi.durdur(ctx)
                Arayuz.tost(ctx, if (a) "Arka plan takibi acik" else "Arka plan takibi kapali")
            }
        }

        v.findViewById<TextView>(R.id.olaylar).text =
            Kayit.oku(ctx, 50).ifBlank { "Henuz olay yok." }

        val kaza = v.findViewById<TextView>(R.id.kaza)
        val k = Kaza.oku(ctx)
        kaza.text = if (k.isBlank()) "" else "COKME:\n" + k.take(700)

        v.findViewById<TextView>(R.id.hakkinda).text = buildString {
            val ff = File(ctx.applicationInfo.nativeLibraryDir, "libffmpeg.so").isFile
            appendLine("viddown " + BuildConfig.VERSION_NAME)
            appendLine("Android " + android.os.Build.VERSION.SDK_INT +
                " · " + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL)
            appendLine("ffmpeg: " + if (ff) "var" else "yok")
            appendLine("bos alan: " + Arayuz.bosAlanMb(ctx) + " MB")
            appendLine()
            appendLine("Desteklenmeyen: DRM korumali servisler (Netflix, Exxen, BluTV, Disney+).")
            appendLine("GitHub: github.com/" + GeriBildirim.REPO)
        }
    }

    override fun onActivityResult(istek: Int, sonuc: Int, veri: Intent?) {
        super.onActivityResult(istek, sonuc, veri)
        if (istek == 77 && sonuc == android.app.Activity.RESULT_OK) {
            val u = veri?.data ?: return
            try {
                requireContext().contentResolver.takePersistableUriPermission(
                    u,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (t: Throwable) { }
            Medya.agac = u.toString()
            Arayuz.tost(requireContext(), "Kayit klasoru secildi")
        }
    }

    private fun saglik(ctx: android.content.Context) {
        val pd = Arayuz.yukleniyor(ctx, "Kontrol ediliyor...")
        Thread {
            val r = try {
                Arayuz.py(ctx, "tani", Yol.ffmpeg)
            } catch (t: Throwable) {
                org.json.JSONObject().put("hata", t.message ?: "")
            }
            activity?.runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (!isAdded) return@runOnUiThread
                val mesaj = buildString {
                    appendLine("Python: " + r.optString("python"))
                    appendLine("yt-dlp: " + r.optString("yt_dlp"))
                    appendLine("ffmpeg: " + (if (r.optBoolean("ffmpeg")) "var" else "YOK"))
                    if (r.optString("ffmpeg_surum").isNotBlank())
                        appendLine("  " + r.optString("ffmpeg_surum"))
                    appendLine("cerez: " + (if (r.optBoolean("cerez")) "var" else "yok"))
                    appendLine("bos alan: " + Arayuz.bosAlanMb(ctx) + " MB")
                    // hiz siniri hangi yolda uygulanabiliyor?
                    try {
                        val h = Arayuz.py(ctx, "hiz_destek", Yol.ffmpeg)
                        appendLine(
                            "hiz siniri: yt-dlp ✓ · segment ✓ · HLS/ffmpeg " +
                                (if (h.optBoolean("ffmpeg")) "✓" else "✗ (bu ffmpeg surumu desteklemiyor)")
                        )
                    } catch (t: Throwable) { }
                    if (r.has("hata")) appendLine("HATA: " + r.optString("hata"))
                }
                Arayuz.hata(ctx, "Saglik kontrolu", mesaj)
            }
        }.start()
    }

    private fun yedekle(ctx: android.content.Context) {
        val json = Depo.disaAktar(ctx)
        val f = File(ctx.filesDir, "gecmis-yedek.json")
        try {
            f.writeText(json)
        } catch (t: Throwable) { }
        AlertDialog.Builder(ctx)
            .setTitle("Gecmis yedegi")
            .setMessage(
                Depo.oku(ctx).size.toString() + " kayit · " +
                    (json.length / 1024) + " KB\n\nPaylasmak ister misin?"
            )
            .setPositiveButton("Paylas") { _, _ ->
                try {
                    val i = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(
                            Intent.EXTRA_STREAM,
                            FileProvider.getUriForFile(ctx, ctx.packageName + ".fd", f)
                        )
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    startActivity(Intent.createChooser(i, "Yedegi paylas"))
                } catch (t: Throwable) {
                    Arayuz.tost(ctx, "Paylasilamadi")
                }
            }
            .setNeutralButton("Geri yukle") { _, _ ->
                try {
                    yedekSecici.launch(arrayOf("application/json", "text/plain", "*/*"))
                } catch (t: Throwable) {
                    Arayuz.tost(ctx, "Secici acilamadi")
                }
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    private fun ytGuncelle(ctx: android.content.Context) {
        val pd = Arayuz.yukleniyor(ctx, "yt-dlp indiriliyor...")
        val hedef = File(ctx.filesDir, "ytdlp").apply { mkdirs() }
        Thread {
            val r = try {
                Arayuz.py(ctx, "guncelle", hedef.absolutePath)
            } catch (t: Throwable) {
                org.json.JSONObject().put("hata", t.message ?: "")
            }
            activity?.runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (!isAdded) return@runOnUiThread
                if (r.has("hata")) {
                    Arayuz.hata(ctx, "yt-dlp guncellenemedi", r.optString("hata"))
                } else {
                    Tercih.ytDlpKaydet(r.optString("surum"))
                    Kayit.ekle(ctx, "guncelleme", "yt-dlp " + r.optString("surum"))
                    Arayuz.hata(
                        ctx, "yt-dlp guncellendi",
                        "Surum: " + r.optString("surum") +
                            "\nBoyut: " + r.optDouble("boyut") + " MB" +
                            "\n\nYeni surum bir sonraki indirmede kullanilir."
                    )
                }
            }
        }.start()
    }
}
