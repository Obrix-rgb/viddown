package dev.viddown

import com.chaquo.python.android.PyApplication

/**
 * Chaquopy'nin Python motorunu uygulama acilisinda baslatir.
 * Bu sinif olmadan Python.getInstance() "GenericPlatform" hatasi verir.
 */
class VdApp : PyApplication() {
    override fun onCreate() {
        super.onCreate()
        try {
            Yol.kur(this)
        } catch (t: Throwable) {
            // Yol.kur basarisiz olsa da Python baslatilmis olur
        }
    }
}
