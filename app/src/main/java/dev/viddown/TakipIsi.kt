package dev.viddown

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Takip listesini ARKA PLANDA kontrol eder.
 *
 * Onceden kontrol yalnizca uygulama acilisinda calisiyordu: uygulamayi bir
 * hafta acmazsan yeni bolum fark edilmiyordu. WorkManager 6 saatte bir
 * calisir; indirme kuyruguna dokunmaz, yalnizca yeni bolum bulunca isi
 * kuyruga birakir.
 */
class TakipIsi(ctx: Context, p: WorkerParameters) : Worker(ctx, p) {

    override fun doWork(): Result {
        return try {
            val c = applicationContext
            Yol.kur(c)
            Tercih.yukle(c)
            Profil.yukle(c)
            Takip.yukle(c)
            if (!Tercih.arkaPlanTakip) return Result.success()
            val m = Takip.kontrolBlokla(c)
            Kayit.ekle(c, "takip", "arka plan: " + m)
            Result.success()
        } catch (t: Throwable) {
            Kayit.ekle(applicationContext, "takip", "arka plan hata: " + (t.message ?: ""))
            Result.success()
        }
    }

    companion object {
        private const val AD = "viddown-takip"

        /** 6 saatte bir, ag varsa. Zaten kuruluysa degistirmez. */
        fun kur(c: Context) {
            try {
                val istek = PeriodicWorkRequestBuilder<TakipIsi>(6, TimeUnit.HOURS)
                    .setConstraints(
                        Constraints.Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .build()
                    )
                    .build()
                WorkManager.getInstance(c).enqueueUniquePeriodicWork(
                    AD, ExistingPeriodicWorkPolicy.KEEP, istek
                )
            } catch (t: Throwable) { }
        }

        fun durdur(c: Context) {
            try {
                WorkManager.getInstance(c).cancelUniqueWork(AD)
            } catch (t: Throwable) { }
        }

        fun kuruluMu(c: Context): Boolean = Tercih.arkaPlanTakip
    }
}
