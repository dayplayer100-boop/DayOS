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
        val EXT_ALL = doubleArrayOf(1.0, 1.272, 1.414, *EXT_DEF, 2.618)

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

/** Vorlagen fürs Zeichnen: fertige je Werkzeug, eigene und die Standard-Vorlage für neue Zeichnungen (Sync trading:dtpl, gleich wie S.dtj am PC). */
class DrawTpl(val name: String, val color: Int, val width: Float, val dash: Boolean, val levels: String, val own: Boolean = false) {
    fun apply(d: Drawing) { d.color = color; d.width = width; d.dash = dash; if (levels.isNotEmpty()) d.levels = levels }
    fun same(o: DrawTpl) = color == o.color && Math.abs(width - o.width) < .01f && dash == o.dash && levels == o.levels

    companion object {
        private val STD = mapOf(
            "fib" to listOf("0,5 · 0,618 · 0,786" to "0.5,0.618,0.786", "SK-Level" to "0.5,0.559,0.618,0.667", "Standard (0 bis 1 + SK)" to "0,0.5,0.559,0.618,0.667,1"),
            "ext" to listOf("SK-Ziele" to "1.618,1.809,2", "Normal" to "1,1.272,1.414,1.618,2,2.618"))
        fun can(t: String) = t !in setOf("text", "emoji", "long", "short", "alarm")
        private fun p(c: android.content.Context) = c.getSharedPreferences("trading", 0)
        private fun js(c: android.content.Context) = try { JSONObject(p(c).getString("dtpl", "") ?: "") } catch (e: Exception) { JSONObject() }
        private fun put(c: android.content.Context, o: JSONObject) = p(c).edit().putString("dtpl", o.toString()).apply()
        private fun base(t: String) = if (t == "fib") STD.getValue("fib")[2].second else if (t == "ext") STD.getValue("ext")[0].second else ""
        private fun of(t: String, o: JSONObject, own: Boolean = false) = DrawTpl(o.optString("n"), try { android.graphics.Color.parseColor(o.optString("color")) } catch (e: Exception) { Drawing.defColor(t) },
            o.optDouble("width", 1.6).toFloat().let { if (it > 0) it else 1.6f }, o.optBoolean("dash"), if (t == "fib" || t == "ext") o.optString("levels").ifEmpty { base(t) } else "", own)
        private fun of(d: Drawing) = DrawTpl("", if (d.color == 0) Drawing.defColor(d.type) else d.color, if (d.width > 0) d.width else 1.6f, d.dash, if (d.type == "fib" || d.type == "ext") d.levels.ifEmpty { base(d.type) } else "")
        private fun json(t: DrawTpl, name: Boolean) = JSONObject().apply { if (name) put("n", t.name); put("color", String.format("#%06X", t.color and 0xFFFFFF)); put("width", Math.round(t.width * 100) / 100.0); put("dash", t.dash); put("levels", t.levels) }
        /** Standard für neue Zeichnungen; null = nie gewählt. */
        fun def(c: android.content.Context, t: String): DrawTpl? = if (!can(t)) null else js(c).optJSONObject("def")?.optJSONObject(t)?.let { of(t, it) }
        private fun own(c: android.content.Context, t: String) = js(c).optJSONObject("own")?.optJSONArray(t)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { of(t, it, true) } } ?: emptyList()
        fun list(c: android.content.Context, t: String): List<DrawTpl> {
            val col = Drawing.defColor(t)
            return (STD[t]?.map { (n, l) -> DrawTpl(n, col, 1.6f, false, l) } ?: if (t == "rect" || t == "hline") listOf(DrawTpl("Unterstützung", 0xFF16C784.toInt(), 1.6f, false, ""), DrawTpl("Widerstand", 0xFFEA3943.toInt(), 1.6f, false, ""), DrawTpl("Neutral", col, 1.6f, false, "")) else emptyList()) + own(c, t)
        }
        private fun sub(o: JSONObject, k: String) = o.optJSONObject(k) ?: JSONObject().also { o.put(k, it) }
        /** Ab jetzt Standard für neue Zeichnungen dieses Werkzeugs. */
        fun use(c: android.content.Context, t: String, x: DrawTpl) { val o = js(c); sub(o, "def").put(t, json(x, false)); put(c, o) }
        private fun saveOwn(c: android.content.Context, t: String, l: List<DrawTpl>) { val o = js(c); sub(o, "own").put(t, JSONArray(l.takeLast(12).map { json(it, true) })); put(c, o) }

        /** Vorlage für eine Zeichnung wählen, eigene speichern oder löschen. */
        fun sheet(a: android.app.Activity, d: Drawing, before: () -> Unit) {
            Sheet.open(a, "🧩 Vorlage", side = false, widthDp = 340) { p, dlg ->
                val cur = of(d); Sheet.note(p, "Antippen = übernehmen. Gilt danach auch für neue Zeichnungen dieser Art.")
                for (x in list(a, d.type)) {
                    val b = Sheet.button(p, (if (x.same(cur)) "✓ " else "") + x.name, x.same(cur)) { before(); x.apply(d); use(a, d.type, x); before(); dlg.dismiss() }
                    if (x.own) b.setOnLongClickListener { android.app.AlertDialog.Builder(a, R.style.DayDialog).setTitle("Vorlage „${x.name}“ löschen?").setPositiveButton("Löschen") { _, _ -> saveOwn(a, d.type, own(a, d.type).filter { it.name != x.name }); dlg.dismiss() }.setNegativeButton("Abbrechen", null).show(); true }
                }
                if (own(a, d.type).isNotEmpty()) Sheet.note(p, "Eigene Vorlage löschen: lange drücken.")
                Sheet.button(p, "＋ Eigene Vorlage…") {
                    val e = android.widget.EditText(a).apply { hint = "Name der Vorlage"; setTextColor(Ui.INK); setHintTextColor(Ui.MUT) }
                    android.app.AlertDialog.Builder(a, R.style.DayDialog).setTitle("Eigene Vorlage").setView(e).setPositiveButton("Speichern") { _, _ ->
                        val n = e.text.toString().trim().take(30); if (n.isNotEmpty()) { val x = DrawTpl(n, cur.color, cur.width, cur.dash, cur.levels, true); saveOwn(a, d.type, own(a, d.type).filter { it.name != n } + x); use(a, d.type, x); dlg.dismiss() }
                    }.setNegativeButton("Abbrechen", null).show()
                }
            }
        }
    }
}
