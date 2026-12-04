package dev.viddown

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.google.android.material.navigation.NavigationBarView

class MainActivity : AppCompatActivity() {

    private lateinit var altbar: NavigationBarView

    private fun etiket(id: Int): String = when (id) {
        R.id.nav_tarayici -> "tar"
        R.id.nav_gecmis -> "gec"
        R.id.nav_ayarlar -> "aya"
        else -> "ind"
    }

    private fun yeni(e: String): Fragment = when (e) {
        "tar" -> TarayiciFragment()
        "gec" -> GecmisFragment()
        "aya" -> AyarlarFragment()
        else -> IndirmelerFragment()
    }

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        setContentView(R.layout.activity_main)
        altbar = findViewById(R.id.altbar)
        Yol.kur(this)
        Tercih.yukle(this)
        Profil.yukle(this)
        Engel.yukle(this)
        kenarBosluk()

        altbar.setOnItemSelectedListener { m ->
            goster(m.itemId)
            true
        }
        if (s == null) altbar.selectedItemId = R.id.nav_indirmeler

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 7)
        }

        if (s == null) paylasim(intent)
        if (s == null) cokmeSor()
        if (s == null) guncellemeSor()

        // Tema
        temaUygula()

        // Bekleyen kuyrugu geri yukle
        DownloadService.geriYukle(this)

        // Arka planda yeni surum kontrolu (gunde en fazla bir kez)
        Guncelleme.belkiDenetle(this)
    }

    /** Koyu / acik / AMOLED tema. */
    private fun temaUygula() {
        when (Tercih.tema) {
            "acik" -> setTheme(R.style.Tema_Viddown_Acik)
            "amoled" -> setTheme(R.style.Tema_Viddown_Amoled)
            else -> setTheme(R.style.Tema_Viddown)
        }
    }

    /** Status bar / gezinme cubugu altinda kalmamak icin sistem bosluklari. */
    private fun kenarBosluk() {
        val kok = findViewById<android.view.ViewGroup>(R.id.kok)
        val yatay = (kok as? android.widget.LinearLayout)?.orientation ==
            android.widget.LinearLayout.HORIZONTAL
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(kok) { v, insets ->
            val b = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            if (yatay) {
                v.setPadding(b.left, b.top, 0, 0)
            } else {
                v.setPadding(0, b.top, 0, 0)
                (altbar.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let {
                    it.bottomMargin = b.bottom
                    altbar.layoutParams = it
                }
            }
            insets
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
                    Arayuz.hata(this, "Yeni surum: " + s.surum, s.notlar)
                }
            }
        }.start()
    }

    /** Acilista yeni surum varsa bir kez sor. */
    private fun guncellemeSor() {
        Thread {
            val s = Guncelleme.denetle(this) ?: return@Thread
            if (s.surum == Tercih.yokSayilanSurum) return@Thread
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                AlertDialog.Builder(this)
                    .setTitle("Yeni surum: " + s.surum)
                    .setMessage(
                        "Su anki: v" + BuildConfig.VERSION_NAME +
                            (if (s.boyutMb > 0) "\nBoyut: %.1f MB".format(s.boyutMb) else "") +
                            "\n\n" + s.notlar.take(500)
                    )
                    .setPositiveButton("Indir") { _, _ ->
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(s.adres)))
                        } catch (t: Throwable) {
                            Arayuz.tost(this, "Tarayici acilamadi")
                        }
                    }
                    .setNeutralButton("Bu surumu atla") { _, _ ->
                        Tercih.yokSay(s.surum)
                    }
                    .setNegativeButton("Sonra", null)
                    .show()
            }
        }.start()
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
        // "viddown ses" / "sadece ses" ile paylasildiysa mod
        val kucuk = metin.lowercase()
        if (kucuk.contains("ses") || kucuk.contains("audio") || kucuk.contains("mp3")) {
            Istek.mod = "m4a"
        }
        altbar.selectedItemId = R.id.nav_indirmeler
        goster(R.id.nav_indirmeler)
        (supportFragmentManager.findFragmentByTag("ind") as? IndirmelerFragment)?.baglantiAl()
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
        val tr = fm.beginTransaction()
        fm.fragments.forEach { if (it.tag != e) tr.hide(it) }
        val olan = fm.findFragmentByTag(e)
        if (olan == null) tr.add(R.id.kap, yeni(e), e) else tr.show(olan)
        tr.commitAllowingStateLoss()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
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
