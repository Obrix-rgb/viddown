package dev.viddown

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews

/** Ana ekran widget'i: bekleyen/tamamlanan sayaci + uygulamayi acar. */
class Widget : AppWidgetProvider() {

    override fun onUpdate(c: Context, m: AppWidgetManager, idler: IntArray) {
        idler.forEach { ciz(c, m, it) }
    }

    companion object {
        fun ciz(c: Context, m: AppWidgetManager, id: Int) {
            val g = RemoteViews(c.packageName, R.layout.widget)
            val bekleyen = DownloadService.bekleyen()
            val gecmis = try {
                Depo.oku(c).count { it.hata.isBlank() }
            } catch (t: Throwable) { 0 }
            g.setTextViewText(
                R.id.wDurum,
                if (bekleyen > 0) bekleyen.toString() + " indiriliyor" else "Hazir"
            )
            g.setTextViewText(R.id.wAlt, gecmis.toString() + " tamamlanan")
            val i = Intent(c, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val pi = PendingIntent.getActivity(
                c, 0, i,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            g.setOnClickPendingIntent(R.id.wKok, pi)
            g.setOnClickPendingIntent(R.id.wDurum, pi)
            m.updateAppWidget(id, g)
        }

        fun yenile(c: Context) {
            try {
                val m = AppWidgetManager.getInstance(c)
                val idler = m.getAppWidgetIds(ComponentName(c, Widget::class.java))
                if (idler != null && idler.isNotEmpty()) {
                    idler.forEach { ciz(c, m, it) }
                }
            } catch (t: Throwable) { }
        }
    }
}
