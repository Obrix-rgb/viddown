package dev.viddown

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity

/**
 * #35: Paylasim menusunde ayri hedef — "viddown: sadece ses".
 *
 * Kullanici bir baglantiyi paylasirken bu hedefi secerse indirme m4a (ses)
 * modunda baslar. Akis MainActivity'ye devredilir; orada viddown_ses
 * bayragi okunur.
 */
class SesActivity : AppCompatActivity() {

    override fun onCreate(s: Bundle?) {
        super.onCreate(s)
        val metin = intent?.getStringExtra(Intent.EXTRA_TEXT) ?: ""
        val g = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, metin)
            putExtra("viddown_ses", true)
            addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        try {
            startActivity(g)
        } catch (t: Throwable) { }
        finish()
    }
}
