package dev.viddown

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.app.AlertDialog
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.google.android.material.navigation.NavigationBarView

class MainActivity : AppCompatActivity() {

    private lateinit var altbar: NavigationBarView
    private var yatayMi = false

    private fun etiket(id: Int): String = when (id) {
        R.id.nav_tarayici -> "tar"
        // 6.25: Sosyal sekmesi
        R.id.nav_sosyal -> "sos"
        R.id.nav_gecmis -> "gec"
        R.id.nav_ayarlar -> "aya"
        else -> "ind"
    }

    private fun yeni(e: String): Fragment = when (e) {
        "tar" -> TarayiciFragment()
        "sos" -> SosyalFragment()
        "gec" -> GecmisFragment()
        "aya" -> AyarlarFragment()
        else -> IndirmelerFragment()
    }

    override fun onStop() {
        super.onStop()
        // 6.19: tani — arka plana gecerken kac isin surdugunu kaydet
        try {
            val n = DownloadService.bekleyen()
            if (n > 0) {
                Kayit.ekle(this, "yonetim",
                    "uygulama arka plana alindi · " + n + " is suruyor")
            }
        } catch (t: Throwable) { }
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        setContentView(R.layout.activity_main)
        altbar = findViewById(R.id.altbar)
        yatayMi = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        Yol.kur(this)
        Tercih.yukle(this)
        Profil.yukle(this)
        Engel.yukle(this)
        Oturum.yukle(this)
        TarayiciGecmisi.yukle(this)
        kenarBosluk()

        altbar.setOnItemSelectedListener { m ->
            goster(m.itemId)
            true
        }
        if (s == null) {
            // Oturum: uygulama kaldigi sekmede acilir (varsayilan: Indirmeler)
            altbar.selectedItemId = when (Oturum.sonSekme()) {
                "tar" -> R.id.nav_tarayici
                "sos" -> R.id.nav_sosyal
                "gec" -> R.id.nav_gecmis
                "aya" -> R.id.nav_ayarlar
                else -> R.id.nav_indirmeler
            }
        }

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        }

        if (s == null) paylasim(intent)
        if (s == null) cokmeSor()
        // 6.15: yeni surum varsa uygulama ACILMAZ — once guncelleme kurulmali
        zorunluKapi()

        // Tema
        temaUygula()

        // Bekleyen kuyrugu geri yukle
        DownloadService.geriYukle(this)

        // Uygulama ici artik medya kopyalarini temizle (cift depolamayi onler)
        if (s == null) fazlaKopyaSil()

        // Arka planda yeni surum kontrolu (gunde en fazla bir kez)
        Guncelleme.belkiDenetle(this)

        // #23: filtre listesini haftada bir sessizce tazele
        filtreyiTazele()

        // #F: takip listesi — yeni bolum var mi? (indirme kuyruguna dokunmaz)
        if (s == null) {
            Takip.yukle(this)
            Takip.kontrol(this, false) { m ->
                if (m.contains("yeni bolum bulundu")) Arayuz.tost(this, m)
            }
            // Arka planda 6 saatte bir kontrol
            if (Tercih.arkaPlanTakip) TakipIsi.kur(this)
            else TakipIsi.durdur(this)
            // Haftada bir otomatik yedek
            otomatikYedek()
        }
    }

    /** #J: Downloads/Viddown'a kopyalanmis dosyalarin uygulama ici kopyalari. */
    private fun fazlaKopyaSil() {
        Thread {
            try {
                val once = Medya.icBoyutMb(this)
                if (once < 5) return@Thread
                val (sayi, mb) = Medya.temizle(this)
                if (sayi > 0) {
                    Kayit.ekle(
                        this, "depolama",
                        sayi.toString() + " fazla kopya silindi (" + mb + " MB)"
                    )
                    runOnUiThread {
                        Arayuz.tost(
                            this,
                            sayi.toString() + " fazla kopya silindi · " + mb + " MB kazanildi"
                        )
                    }
                }
            } catch (t: Throwable) { }
        }.start()
    }

    /** Haftada bir gecmisi Downloads/Viddown/Yedek icine JSON olarak yazar. */
    private fun otomatikYedek() {
        val hafta = 7L * 24 * 60 * 60 * 1000
        if (System.currentTimeMillis() - Tercih.sonYedek < hafta) return
        Thread {
            try {
                val l = Depo.oku(this)
                if (l.isEmpty()) return@Thread
                val ad = "gecmis-yedek-" +
                    java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.US)
                        .format(java.util.Date()) + ".json"
                val yol = Medya.metinYaz(this, ad, Depo.disaAktar(this))
                if (yol.isNotBlank()) {
                    Tercih.yedekZamani(System.currentTimeMillis())
                    Kayit.ekle(this, "yedek", l.size.toString() + " kayit yedeklendi")
                }
            } catch (t: Throwable) { }
        }.start()
    }

    private fun filtreyiTazele() {
        val eski = Engel.guncelleme
        val hafta = 7L * 24 * 60 * 60 * 1000
        if (eski > 0 && System.currentTimeMillis() - eski < hafta) return
        Thread {
            val r = try { Engel.guncelle(this) } catch (t: Throwable) {
                org.json.JSONObject().put("hata", t.message ?: "")
            }
            if (!r.has("hata")) {
                Kayit.ekle(this, "filtre", "guncellendi: " + r.optString("surum"))
            }
        }.start()
    }

    /** Koyu / acik / AMOLED tema. */
    private fun temaUygula() {
        when (Tercih.tema) {
            "acik" -> setTheme(R.style.Tema_Viddown_Acik)
            "amoled" -> setTheme(R.style.Tema_Viddown_Amoled)
            else -> setTheme(R.style.Tema_Viddown)
        }
    }

    /**
     * Status bar / gezinme cubugu altinda kalmamak icin sistem bosluklari.
     *
     * DIKKAT: Material'in BottomNavigationView'i alt sistem cubugu boslugunu
     * KENDISI padding olarak ekliyor. Buraya ayrica margin eklenince bosluk
     * iki katina cikiyor ve cubuk ekranin ortasina dogru yukseliyordu.
     * Artik tek yerden yonetiliyor: kok yalnizca ust bosluk alir, cubuk kendi
     * alt padding'ini bizim dinleyicimizle alir (Material'inki ezilir).
     */
    private fun kenarBosluk() {
        val kok = findViewById<android.view.ViewGroup>(R.id.kok)
        val yatay = (kok as? android.widget.LinearLayout)?.orientation ==
            android.widget.LinearLayout.HORIZONTAL

        // Onceki surumlerden kalan margin'leri sifirla
        (altbar.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let {
            it.bottomMargin = 0
            it.marginStart = 0
            it.marginEnd = 0
            altbar.layoutParams = it
        }

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(kok) { v, insets ->
            val b = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            // Yatayda raylı duzen: solu ray kendi yonetiyor, cakismasin.
            if (yatay) v.setPadding(0, b.top, b.right, 0)
            else v.setPadding(0, b.top, 0, 0)
            insets
        }

        // Cubuk: alt boslugu yalnizca BIR kez uygula, gerisini yut.
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(altbar) { v, insets ->
            val b = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            if (yatay) {
                v.setPadding(b.left, 0, 0, 0)
            } else {
                // Yalnizca BIR kez: Material'in kendi ekledigi padding ezilir.
                v.setPadding(0, 0, 0, b.bottom)
            }
            androidx.core.view.WindowInsetsCompat.CONSUMED
        }
        // Insets'i hemen uygula (dinleyici ilk karede gelmezse diye)
        androidx.core.view.ViewCompat.requestApplyInsets(kok)
    }

    /** #29: yon degisince layout-land (dikey ray) devreye girsin. */
    override fun onConfigurationChanged(yeni: android.content.res.Configuration) {
        super.onConfigurationChanged(yeni)
        val simdi = yeni.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        if (simdi != yatayMi) {
            yatayMi = simdi
            recreate()
        }
    }

    /** Elle "Guncelleme denetle" icin: sonucu diyalogla goster. */
    fun guncellemeDenetleElle() {
        val pd = Arayuz.yukleniyor(this, "Guncelleme denetleniyor...")
        Thread {
            val s = Guncelleme.denetle(this)
            runOnUiThread {
                try { pd.dismiss() } catch (t: Throwable) { }
                if (s == null) {
                    Arayuz.hata(this, "Guncelleme", "Yeni surum yok (v" +
                        BuildConfig.VERSION_NAME + ") ya da sunucuya ulasilamadi.")
                } else {
                    // Yeni surum = ZORUNLU. Kapali kapidan baska yol yok.
                    Tercih.zorunluKaydet(s.surum, s.adres, s.notlar)
                    zorunluGoster(s)
                }
            }
        }.start()
    }

    // ------------------------------------------------ 6.15 zorunlu guncelleme

    private var zorunluDiyalog: android.app.Dialog? = null

    /**
     * ZORUNLU GUNCELLEME KAPISI (6.15+).
     *
     * Yeni surum yayinlandiginda uygulama kullanilamaz hale gelir: ekrani
     * kaplayan, kapatilamayan bir diyalog cikar. Surum kurulana kadar ana
     * ekran, sekmeler, tarayici — hicbirine erisilemez.
     */
    private fun zorunluKapi() {
        val onbellek = Tercih.zorunluSurum
        if (onbellek.isNotBlank() &&
            Guncelleme.dahaYeni(BuildConfig.VERSION_NAME, onbellek)
        ) {
            zorunluGoster(
                Guncelleme.Sonuc(onbellek, Tercih.zorunluAdres, Tercih.zorunluNot, 0.0)
            )
        }
        Thread {
            val s = try { Guncelleme.zorunluKontrol(this) } catch (t: Throwable) { null }
                ?: return@Thread
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                zorunluGoster(s)
            }
        }.start()
    }

    private fun zorunluGoster(s: Guncelleme.Sonuc) {
        if (isFinishing || isDestroyed) return
        if (zorunluDiyalog?.isShowing == true) return

        // 6.29: modern kart diyalogu (eski duz AlertDialog metin yigini gitti)
        val v = layoutInflater.inflate(R.layout.dialog_guncelleme, null)
        val rozet = v.findViewById<TextView>(R.id.guncRozet)
        rozet.text = "v" + s.surum

        val alt = v.findViewById<TextView>(R.id.guncAlt)
        alt.text = "v" + s.surum + " yayınlandı. Bu sürüm artık kullanılamaz — " +
            "devam etmek için güncellemen gerekiyor."

        val kaydir = v.findViewById<ScrollView>(R.id.guncKaydir)
        val notTV = v.findViewById<TextView>(R.id.guncNotlar)
        val notlar = s.notlar.trim()
        if (notlar.isBlank()) {
            kaydir.visibility = View.GONE
        } else {
            notTV.text = Guncelleme.notlariBicimle(this, notlar)
            // baglantilar tiklanabilsin
            notTV.movementMethod = android.text.method.LinkMovementMethod.getInstance()
            // uzun notlarda pencere ekrani kaplamasin: en cok %34 yukseklik
            notTV.post {
                try {
                    val enCok = (resources.displayMetrics.heightPixels * 0.34).toInt()
                    if (kaydir.height > enCok) {
                        kaydir.layoutParams.height = enCok
                        kaydir.requestLayout()
                    }
                } catch (t: Throwable) { }
            }
        }

        val bilgi = v.findViewById<TextView>(R.id.guncBilgi)
        bilgi.text = buildString {
            append("Şu anki sürüm: v").append(BuildConfig.VERSION_NAME)
            if (s.boyutMb > 0) append("  \u00b7  ").append("%.1f MB".format(s.boyutMb))
        }

        val d = android.app.Dialog(this, R.style.Tema_Viddown_Guncelleme)
        d.setContentView(v)
        d.setCancelable(false)
        d.setCanceledOnTouchOutside(false)
        try {
            d.window?.setBackgroundDrawable(
                android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)
            )
        } catch (t: Throwable) { }

        // Butonlar diyalogu KAPATMAZ: guncelleme kurulana kadar ekran kapali kalir.
        v.findViewById<View>(R.id.guncIndir).setOnClickListener {
            val adres = s.adres.ifBlank { Guncelleme.githubYeniSurumSayfasi() }
            try {
                startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(adres)))
            } catch (t: Throwable) {
                try {
                    val cm = getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(
                        android.content.ClipData.newPlainText("viddown", adres)
                    )
                } catch (x: Throwable) { }
                Arayuz.tost(this, "Tarayıcı açılamadı — adres panoya kopyalandı")
            }
        }
        v.findViewById<View>(R.id.guncCikis).setOnClickListener {
            try { d.dismiss() } catch (t: Throwable) { }
            finishAffinity()
        }

        d.show()
        try {
            val en = (resources.displayMetrics.widthPixels * 0.92).toInt()
            d.window?.setLayout(en, ViewGroup.LayoutParams.WRAP_CONTENT)
        } catch (t: Throwable) { }
        zorunluDiyalog = d
    }

    override fun onResume() {
        super.onResume()
        // Guncelleme kurulmadan geri donulduyse kapi yine kapanir.
        val gs = Tercih.zorunluSurum
        if (gs.isNotBlank() && Guncelleme.dahaYeni(BuildConfig.VERSION_NAME, gs)) {
            zorunluGoster(
                Guncelleme.Sonuc(gs, Tercih.zorunluAdres, Tercih.zorunluNot, 0.0)
            )
        }
    }

    /** Onceki oturumda cokme olduysa sebebini goster. */
    private fun cokmeSor() {
        val k = Kaza.oku(this)
        if (k.isBlank()) return
        AlertDialog.Builder(this)
            .setTitle("Gecen sefer kapandi")
            .setMessage("Uygulama beklenmedik sekilde kapanmis. Kayit:\n\n" + k.take(900))
            .setPositiveButton("Paylas") { _, _ -> Arayuz.taniPaylas(this, "viddown cokme") }
            .setNeutralButton("Sil") { _, _ -> Kaza.sil(this) }
            .setNegativeButton("Kapat", null)
            .show()
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        paylasim(i)
    }

    private fun paylasim(i: Intent?) {
        if (i?.action != Intent.ACTION_SEND) return
        val metin = i.getStringExtra(Intent.EXTRA_TEXT) ?: return
        val u = Regex("https?://[^\\s\"']+").find(metin)?.value ?: return
        Istek.baglanti = u
        // #35: "viddown: sadece ses" paylasim hedefinden geldiyse
        if (i.getBooleanExtra("viddown_ses", false)) Istek.mod = "m4a"
        // Metinde net bir "sadece ses" isareti varsa (URL icindeki rastgele
        // "session" gibi kelimeler yuzunden yanlis tetiklenmesin).
        val kucuk = metin.lowercase()
        if (kucuk.contains("sadece ses") || kucuk.contains("viddown ses") ||
            kucuk.contains("ses olarak") || kucuk.contains("audio only")
        ) {
            Istek.mod = "m4a"
        }
        altbar.selectedItemId = R.id.nav_indirmeler
        goster(R.id.nav_indirmeler)
        (supportFragmentManager.findFragmentByTag("ind") as? IndirmelerFragment)?.baglantiAl()
    }

    /** Indirmeler sekmesini acar; Istek.baglanti doluysa analizi baslatir. */
    fun indirmelereGit() {
        altbar.selectedItemId = R.id.nav_indirmeler
        goster(R.id.nav_indirmeler)
        (supportFragmentManager.findFragmentByTag("ind") as? IndirmelerFragment)
            ?.baglantiAl()
    }

    /** Tarayici sekmesini acar; Istek.sayfa doluysa o adresi yukler. */
    fun tarayiciAc() {
        altbar.selectedItemId = R.id.nav_tarayici
        goster(R.id.nav_tarayici)
        val u = Istek.sayfa
        Istek.sayfa = null
        if (u != null) {
            (supportFragmentManager.findFragmentByTag("tar") as? TarayiciFragment)?.adresYukle(u)
        }
    }

    private fun goster(id: Int) {
        val fm = supportFragmentManager
        val e = etiket(id)
        Oturum.sekmeKaydet(e)
        val tr = fm.beginTransaction()
        fm.fragments.forEach { if (it.tag != e) tr.hide(it) }
        val olan = fm.findFragmentByTag(e)
        if (olan == null) tr.add(R.id.kap, yeni(e), e) else tr.show(olan)
        tr.commitAllowingStateLoss()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 6.27: Sosyal sekmesinde geri tusu: sayfa geri -> servis listesi -> sekme degistir
        val s = supportFragmentManager.findFragmentByTag("sos")
        if (s is SosyalFragment && s.isVisible && s.geriMi()) return
        val f = supportFragmentManager.findFragmentByTag("tar")
        if (f is TarayiciFragment && f.isVisible && f.geri()) return
        if (altbar.selectedItemId != R.id.nav_indirmeler) {
            altbar.selectedItemId = R.id.nav_indirmeler
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }
}
