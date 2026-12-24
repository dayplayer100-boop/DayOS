package com.dayplayer.dayos

import org.json.JSONArray
import org.json.JSONObject

/**
 * Zeichnung im Chart. Punkte = (Zeit, Preis).
 * Typen: "line" Trendlinie (2), "hline" Horizontale (1), "rect" Rechteck (2), "fib" Fibonacci (2),
 * "ext" Fib-Extension (3), "long"/"short" Position (Einstieg, Stop, Ziel, Ende), "alarm" (1).
 */
class Drawing(val type: String, val pts: MutableList<Pair<Long, Double>>, var color: Int = 0, var levels: String = "") {
    /** Beschriftung (Text/Emoji oder Etikett an Linie/Box). */
    var text = ""
    /** Linienstärke in dp (0 = Standard) bzw. Schriftgröße-Faktor bei Text. */
    var width = 0f
    var dash = false
    /** 🔒 fixiert: nicht verschiebbar/löschbar; beim Tippen haben bewegliche Zeichnungen Vorrang. */
    var lock = false
    /** Alarm: aus (off) bzw. schon ausgelöst (fired). */
    var off = false
    var fired = false
    /** Felder anderer Geräte (z. B. PC: Zeitrahmen-Sichtbarkeit), unverändert durchgereicht, damit der Sync nichts verliert. */
    var extra = JSONObject()

    fun toJson(): JSONObject = JSONObject(extra.toString()).put("type", type).put("color", color).put("levels", levels)
        .put("text", text).put("width", width.toDouble()).put("dash", dash).put("lock", lock).put("off", off).put("fired", fired)
        .put("pts", JSONArray().apply { pts.forEach { put(JSONArray().put(it.first).put(it.second)) } })

    /** Gewählte Fib-Stufen (leer = Standard). */
    fun levelList(def: DoubleArray): DoubleArray {
        if (levels.isBlank()) return def
        return levels.split(",").mapNotNull { it.trim().replace(',', '.').toDoubleOrNull() }.toDoubleArray()
    }

    companion object {
        /** SK-System: 0 = A, 1 = Punkt 0 (Stop), dazwischen die vier Einstiege der GKL-Zone; Extension ab B: Zielzone für C. Gleich in web/index.html. */
        val GKL = doubleArrayOf(0.5, 0.559, 0.618, 0.667)
        val FIB_DEF = doubleArrayOf(0.0, *GKL, 1.0)
        val FIB_ALL = doubleArrayOf(0.0, *GKL, 0.786, 1.0)
        val EXT_DEF = doubleArrayOf(1.618, 1.809, 2.0)
        val EXT_ALL = EXT_DEF

        /** Standardfarben je Werkzeug. */
        fun defColor(type: String): Int = when (type) {
            "line" -> 0xFF5C8DFF.toInt()
            "hline" -> 0xFFFFD54F.toInt()
            "rect" -> 0xFFB388FF.toInt()
            "alarm" -> 0xFFF7931A.toInt()
            "brush" -> 0xFFFF6B9A.toInt()
            "text", "emoji" -> 0xFFE8EEF4.toInt()
            "arrow", "ray" -> 0xFF00BCD4.toInt()
            "vline" -> 0xFF9AA8B6.toInt()
            "circle" -> 0xFFFFD54F.toInt()
            "measure" -> 0xFF5C8DFF.toInt()
            else -> 0xFF7F8C9B.toInt()
        }

        val EMOJIS = listOf("😀", "😎", "🚀", "🔥", "💰", "💎", "🎯", "⚠️", "✅", "❌", "📈", "📉", "🐂", "🐻", "⭐", "❗", "❓", "🤔", "😱", "💪", "🛑", "👀", "🏁", "⏳")

        val COLORS = intArrayOf(0xFF5C8DFF.toInt(), 0xFF16C784.toInt(), 0xFFEA3943.toInt(), 0xFFF7931A.toInt(),
            0xFFFFD54F.toInt(), 0xFFB388FF.toInt(), 0xFF00BCD4.toInt(), 0xFFE8EEF4.toInt())

        fun listFromJson(s: String?): MutableList<Drawing> {
            val out = mutableListOf<Drawing>()
            if (s.isNullOrEmpty()) return out
            try {
                val a = JSONArray(s)
                for (i in 0 until a.length()) {
                    val o = a.getJSONObject(i)
                    val p = o.getJSONArray("pts")
                    val pts = (0 until p.length()).map { val q = p.getJSONArray(it); q.getLong(0) to q.getDouble(1) }.toMutableList()
                    out.add(Drawing(o.getString("type"), pts, o.optInt("color", 0), o.optString("levels", "")).apply {
                        text = o.optString("text", ""); width = o.optDouble("width", 0.0).toFloat(); dash = o.optBoolean("dash", false); lock = o.optBoolean("lock", false); off = o.optBoolean("off", false); fired = o.optBoolean("fired", false)
                        for (k in o.keys()) if (k !in KNOWN) extra.put(k, o.get(k))
                    })
                }
            } catch (e: Exception) { }
            return out
        }

        private val KNOWN = setOf("type", "color", "levels", "text", "width", "dash", "lock", "off", "fired", "pts")

        fun listToJson(l: List<Drawing>): String = JSONArray().apply { l.forEach { put(it.toJson()) } }.toString()
    }
}
