package dev.viddown

import com.chaquo.python.android.PyApplication

/**
 * Chaquopy'nin Python motorunu uygulama acilisinda baslatir.
 * Bu sinif olmadan Python.getInstance() "GenericPlatform" hatasi verir.
 */
class VdApp : PyApplication() {
    override fun onCreate() {
        super.onCreate()
        // Yakalanmayan her hatayi dosyaya yaz: uygulama kapansa da kanit kalir
        val onceki = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { Kaza.yaz(this, "thread:" + (t?.name ?: "?"), e) } catch (x: Throwable) { }
            onceki?.uncaughtException(t, e)
        }
        try {
            Yol.kur(this)
        } catch (t: Throwable) {
            // Yol.kur basarisiz olsa da Python baslatilmis olur
        }
    }
}
