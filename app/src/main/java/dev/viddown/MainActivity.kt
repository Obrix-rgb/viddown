package dev.viddown

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import com.google.android.material.bottomnavigation.BottomNavigationView

class MainActivity : AppCompatActivity() {

    private lateinit var altbar: BottomNavigationView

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
        Yol.kur(this)
        altbar = findViewById(R.id.altbar)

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
