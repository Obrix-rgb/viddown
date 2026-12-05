package dev.viddown

import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Dizi takip listesi.
 *
 * Zamanlanmis indirmeden BAGIMSIZ calisir: indirme kuyruguna hic dokunmaz,
 * yalnizca yeni bolum bulunca isi kuyruga ekler. Kuyruk bosken de, doluyken de
 * normal indirme ayni sekilde calismaya devam eder.
 */
object Takip {

    class Kayit(
        var id: String = "",
        var ad: String = "",
        var url: String = "",
        var site: String = "",
        var otomatik: Boolean = true,      // yeni bolumu kendiliginden indir
        var aktif: Boolean = true,
        var sonKontrol: Long = 0L,
        var sonBolum: String = "",
        var yeni: Int = 0,
        var hata: String = ""
    ) {
        val gorulen = LinkedHashSet<String>()
    }

    private const val DOSYA = "takip.json"
    private const val KANAL = "takip"
    private const val BILDIRIM = 303
    private const val ARALIK_MS = 6L * 60 * 60 * 1000     // 6 saat

    private val kayitlar = CopyOnWriteArrayList<Kayit>()
    @Volatile private var hazir = false
    @Volatile private var ctx: Context? = null
    @Volatile private var calisiyor = false

    fun yukle(c: Context) {
        ctx = c.applicationContext
        if (hazir) return
        hazir = true
        try {
            val f = File(c.filesDir, DOSYA)
            if (!f.isFile) return
            val a = JSONArray(f.readText())
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val k = Kayit(
                    o.optString("id"),
                    o.optString("ad"),
                    o.optString("url"),
                    o.optString("site"),
                    o.optBoolean("otomatik", true),
                    o.optBoolean("aktif", true),
                    o.optLong("sonKontrol"),
                    o.optString("sonBolum"),
                    o.optInt("yeni"),
                    o.optString("hata")
                )
                val g = o.optJSONArray("gorulen")
                if (g != null) for (j in 0 until g.length()) {
                    val s = g.optString(j)
                    if (s.isNotBlank()) k.gorulen.add(s)
                }
                kayitlar.add(k)
            }
        } catch (t: Throwable) { }
    }

    private fun yaz() {
        val c = ctx ?: return
        try {
            val a = JSONArray()
            kayitlar.forEach { k ->
                a.put(JSONObject().apply {
                    put("id", k.id)
                    put("ad", k.ad)
                    put("url", k.url)
                    put("site", k.site)
                    put("otomatik", k.otomatik)
                    put("aktif", k.aktif)
                    put("sonKontrol", k.sonKontrol)
                    put("sonBolum", k.sonBolum)
                    put("yeni", k.yeni)
                    put("hata", k.hata)
                    put("gorulen", JSONArray(k.gorulen.toList().takeLast(400)))
                })
            }
            File(c.filesDir, DOSYA).writeText(a.toString())
        } catch (t: Throwable) { }
    }

    fun liste(): List<Kayit> = kayitlar.toList()

    fun al(id: String): Kayit? = kayitlar.firstOrNull { it.id == id }

    fun ekle(ad: String, url: String): Kayit {
        val k = Kayit(
            id = "t" + System.currentTimeMillis(),
            ad = ad.ifBlank { url.substringAfter("//").take(60) },
            url = url,
            site = host(url)
        )
        kayitlar.add(k)
        yaz()
        return k
    }

    fun sil(id: String) {
        kayitlar.removeAll { it.id == id }
        yaz()
    }

    fun guncelle(k: Kayit) {
        yaz()
    }

    private fun host(u: String): String = try {
        (android.net.Uri.parse(u).host ?: "").lowercase()
    } catch (t: Throwable) { "" }

    // ------------------------------------------------ kontrol

    /**
     * Takip edilen dizilerin sayfalarini tarar.
     * @param zorla true ise 6 saat sinirini yok sayar (elle kontrol)
     * @param bitince (mesaj) -> ana thread'de cagrilir
     */
    fun kontrol(c: Context, zorla: Boolean, bitince: ((String) -> Unit)? = null) {
        val app = c.applicationContext
        Thread {
            val mesaj = kontrolBlokla(app, zorla)
            try {
                (c as? android.app.Activity)?.runOnUiThread { bitince?.invoke(mesaj) }
                    ?: bitince?.invoke(mesaj)
            } catch (t: Throwable) { }
        }.start()
    }

    /**
     * Ayni isi cagiran thread'de yapar (WorkManager icin).
     * @return kisa sonuc metni
     */
    @Synchronized
    fun kontrolBlokla(c: Context, zorla: Boolean = true): String {
        val app = c.applicationContext
        yukle(app)
        if (calisiyor) return "Kontrol zaten calisiyor"
        val hedef = kayitlar.filter {
            it.aktif && (zorla || System.currentTimeMillis() - it.sonKontrol > ARALIK_MS)
        }
        if (hedef.isEmpty()) {
            return if (kayitlar.isEmpty()) "Takip listesi bos" else "Yakinda kontrol edildi"
        }
        calisiyor = true
        var yeniSayi = 0
        var kontrol = 0
        try {
            for (k in hedef) {
                val r = try {
                    Arayuz.py(
                        app, "bolum_tara", k.url,
                        Profil.basliklar(k.url, k.url).toString(),
                        app.filesDir.absolutePath, ""
                    )
                } catch (t: Throwable) {
                    JSONObject().put("hata", t.message ?: "hata")
                }
                kontrol++
                k.sonKontrol = System.currentTimeMillis()
                if (r.has("hata")) {
                    k.hata = r.optString("hata").take(160)
                    continue
                }
                k.hata = ""
                val bolumler = r.optJSONArray("bolumler") ?: JSONArray()
                // Ilk kontrol: mevcut bolumleri "gorulen" olarak kaydet, indirme yok.
                if (k.gorulen.isEmpty()) {
                    for (i in 0 until bolumler.length()) {
                        val u = bolumler.optJSONObject(i)?.optString("url") ?: ""
                        if (u.isNotBlank()) k.gorulen.add(u)
                    }
                    if (bolumler.length() > 0) {
                        k.sonBolum = bolumler.optJSONObject(bolumler.length() - 1)
                            ?.optString("ad", "") ?: ""
                    }
                    continue
                }
                val yeniListe = ArrayList<JSONObject>()
                for (i in 0 until bolumler.length()) {
                    val o = bolumler.optJSONObject(i) ?: continue
                    val u = o.optString("url")
                    if (u.isBlank() || k.gorulen.contains(u)) continue
                    yeniListe.add(o)
                }
                if (yeniListe.isEmpty()) continue
                k.yeni = yeniListe.size
                yeniSayi += yeniListe.size
                k.sonBolum = yeniListe.last().optString("ad", "")
                yeniListe.forEach { o ->
                    val u = o.optString("url")
                    if (u.isNotBlank()) k.gorulen.add(u)
                }
                // Kazara tum arsivi indirmemek icin tek turda en fazla 5 bolum
                val indirilecek = yeniListe.take(5)
                if (k.otomatik) {
                    indirilecek.forEach { o ->
                        // Kalite site hafizasindan gelir (Profil) -> "otomatik zincir"
                        Arayuz.otoKuyruk(
                            app,
                            o.optString("url"),
                            k.ad + " " + o.optString("ad"),
                            k.site
                        )
                    }
                }
                bildir(app, k, yeniListe.size, indirilecek.size)
            }
        } finally {
            yaz()
            calisiyor = false
        }
        return when {
            kontrol == 0 -> "Kontrol edilecek dizi yok"
            yeniSayi == 0 -> kontrol.toString() + " dizi kontrol edildi, yeni bolum yok"
            else -> kontrol.toString() + " dizi kontrol edildi · " +
                yeniSayi + " yeni bolum bulundu"
        }
    }

    private fun bildir(c: Context, k: Kayit, yeni: Int, eklenen: Int) {
        try {
            val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                nm.createNotificationChannel(
                    NotificationChannel(KANAL, "Takip", NotificationManager.IMPORTANCE_DEFAULT)
                )
            }
            val ac = PendingIntent.getActivity(
                c, 0, c.packageManager.getLaunchIntentForPackage(c.packageName),
                PendingIntent.FLAG_IMMUTABLE
            )
            nm.notify(
                BILDIRIM + (k.id.hashCode() and 0xFF),
                NotificationCompat.Builder(c, KANAL)
                    .setSmallIcon(android.R.drawable.ic_popup_sync)
                    .setContentTitle(k.ad + ": " + yeni + " yeni bolum")
                    .setContentText(
                        if (eklenen > 0) eklenen.toString() + " bolum kuyruga eklendi"
                        else "Indirmek icin dokun"
                    )
                    .setContentIntent(ac)
                    .setAutoCancel(true)
                    .build()
            )
        } catch (t: Throwable) { }
    }

    // ------------------------------------------------ arayuz

    /** Takip listesi penceresi (Indirmeler menusunden acilir). */
    fun pencere(f: androidx.fragment.app.Fragment) {
        val c = f.requireContext()
        yukle(c)
        val l = liste()
        val adlar = ArrayList<String>()
        l.forEach { k ->
            val d = StringBuilder()
            d.append(if (k.aktif) "" else "(duraklatildi) ")
            d.append(k.ad)
            if (k.yeni > 0) d.append("  ·  ").append(k.yeni).append(" yeni")
            if (k.hata.isNotBlank()) d.append("  ·  hata")
            adlar.add(d.toString())
        }
        if (l.isEmpty()) adlar.add("(liste bos — asagidan ekle)")

        AlertDialog.Builder(c)
            .setTitle("Takip listesi")
            .setItems(adlar.toTypedArray()) { _, i ->
                val k = l.getOrNull(i) ?: return@setItems
                kayitPenceresi(f, k)
            }
            .setPositiveButton("Simdi kontrol et") { _, _ ->
                kontrol(c, true) { m -> Arayuz.tost(c, m) }
            }
            .setNeutralButton("Yeni ekle") { _, _ -> eklePenceresi(f, "") }
            .setNegativeButton("Kapat", null)
            .show()
    }

    fun kayitPenceresi(f: androidx.fragment.app.Fragment, k: Kayit) {
        val c = f.requireContext()
        val sec = ArrayList<String>()
        sec.add(if (k.otomatik) "Otomatik indirme: ACIK" else "Otomatik indirme: KAPALI")
        sec.add(if (k.aktif) "Takip: ACIK" else "Takip: DURAKLATILDI")
        sec.add("Simdi kontrol et")
        sec.add("Bu diziyi sil")
        AlertDialog.Builder(c)
            .setTitle(k.ad)
            .setMessage(
                k.url + "\n\nSon kontrol: " + zaman(k.sonKontrol) +
                    (if (k.sonBolum.isNotBlank()) "\nSon yeni bolum: " + k.sonBolum else "") +
                    (if (k.hata.isNotBlank()) "\nHata: " + k.hata else "")
            )
            .setItems(sec.toTypedArray()) { _, i ->
                when (i) {
                    0 -> {
                        k.otomatik = !k.otomatik
                        guncelle(k)
                        kayitPenceresi(f, k)
                    }
                    1 -> {
                        k.aktif = !k.aktif
                        guncelle(k)
                        kayitPenceresi(f, k)
                    }
                    2 -> {
                        k.sonKontrol = 0L
                        guncelle(k)
                        kontrol(c, true) { m -> Arayuz.tost(c, m) }
                    }
                    else -> {
                        sil(k.id)
                        Arayuz.tost(c, "Silindi")
                    }
                }
            }
            .setNegativeButton("Kapat", null)
            .show()
    }

    fun eklePenceresi(f: androidx.fragment.app.Fragment, baslangic: String) {
        val c = f.requireContext()
        val g = android.widget.EditText(c).apply {
            setText(baslangic)
            hint = "https://... (dizinin bolum listesi sayfasi)"
            textSize = 13f
            minLines = 1
            maxLines = 3
        }
        val ad = android.widget.EditText(c).apply {
            hint = "Dizi adi (bos birakilirsa adresten alinir)"
            textSize = 13f
            setSingleLine()
        }
        val kutu = android.widget.LinearLayout(c).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(40, 16, 40, 8)
            addView(ad)
            addView(g)
        }
        AlertDialog.Builder(c)
            .setTitle("Takip et")
            .setMessage(
                "Dizinin bolum listesinin oldugu sayfayi ver. viddown gunde birkaç kez " +
                    "bu sayfayi tarar, yeni bolum cikinca kuyruga ekler."
            )
            .setView(kutu)
            .setPositiveButton("Ekle") { _, _ ->
                val u = Link.duzelt(g.text.toString().trim())
                if (u == null) {
                    Arayuz.tost(c, "Gecerli bir adres gir")
                    return@setPositiveButton
                }
                val k = ekle(ad.text.toString().trim(), u)
                Arayuz.tost(c, "Takibe alindi: " + k.ad)
                // ilk kontrol: mevcut bolumleri ogren (indirme yapmaz)
                kontrol(c, true) { m -> Arayuz.tost(c, m) }
            }
            .setNegativeButton("Vazgec", null)
            .show()
    }

    private fun zaman(t: Long): String =
        if (t <= 0) "hic" else java.text.SimpleDateFormat(
            "dd.MM HH:mm", java.util.Locale.US
        ).format(java.util.Date(t))
}
