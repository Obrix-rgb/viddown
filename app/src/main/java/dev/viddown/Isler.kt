package dev.viddown

import java.util.concurrent.ConcurrentHashMap

class Is(val id: String, val ad: String) {
    @Volatile var pct: Double = 0.0
    @Volatile var mb: Double = 0.0
    @Volatile var toplam: Double = 0.0
    @Volatile var hiz: Double = 0.0
    @Volatile var eta: Int = 0
    @Volatile var asama: String = "Hazirlaniyor"
    @Volatile var hata: String = ""
    @Volatile var dosya: String = ""
    @Volatile var bitti: Boolean = false
}

object Isler {
    private val m = ConcurrentHashMap<String, Is>()

    fun ekle(i: Is) {
        m[i.id] = i
    }

    fun list(): List<Is> = m.values.toList()

    fun temizle() {
        val biten = m.entries.filter { it.value.bitti }.map { it.key }
        biten.forEach { m.remove(it) }
    }

    fun al(id: String): Is? = m[id]
}
