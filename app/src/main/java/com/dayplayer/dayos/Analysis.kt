package com.dayplayer.dayos

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Auswertung vom PC-Forschungsprogramm („DAYOS-AUSWERTUNG {…}“): prüfen, je Markt speichern, im Chart zeigen.
 * Gleiche Regeln wie am PC (web anaCmd). Ein Fehler = nichts wird gespeichert; unbekannte Felder fallen weg.
 */
object Analysis {
    val VERDICT = linkedMapOf("gut" to ("Gut" to 0xFF22C55E.toInt()), "schwach" to ("Schwach" to 0xFFFACC15.toInt()), "vorlaeufig" to ("Vorläufig" to 0xFF38BDF8.toInt()), "keins" to ("Kein Vorteil" to 0xFF7F8C9B.toInt()))
    private val INDS = setOf("ema", "sma", "vwap", "bb", "rsi", "macd", "stoch", "vol", "zones", "lux", "lor", "aio", "sk", "plan", "brk", "btc15", "eth15", "liq", "liqlv", "liqlive", "sf", "anker", "welle")
    private val TFS = listOf("1m", "5m", "15m", "1h", "4h", "1d", "1w")
    private class N(val lo: Double, val hi: Double, val int: Boolean = false)
    private val NUM = linkedMapOf("wr" to N(0.0, 100.0), "avgR" to N(-100.0, 100.0), "sumR" to N(-1e5, 1e5), "n" to N(0.0, 1e6, true), "pf" to N(0.0, 1e4), "dd" to N(0.0, 1e5), "days" to N(1.0, 1e4, true), "tested" to N(0.0, 1e12, true))
    private val TXT = linkedMapOf("from" to 10, "to" to 10, "wait" to 160, "hours" to 160, "levels" to 160)
    private val EX = setOf("Binance", "Binance Futures", "OKX", "Bybit", "BingX", "Kraken", "CME")
    private class Bad(m: String) : Exception(m)
    class Plan(val list: List<JSONObject>, val lines: List<String>, val err: String?)

    fun id(key: String) = key.replace(Regex("[^A-Za-z0-9]"), "_")
    fun isAna(t: String) = Regex("DAYOS-AUSWERTUNG", RegexOption.IGNORE_CASE).containsMatchIn(t) || Regex("[\"„“”]markets[\"„“”]").containsMatchIn(t) && !Regex("DAYOS-BOTS", RegexOption.IGNORE_CASE).containsMatchIn(t)
    private fun isDay(s: Any?) = s is String && Regex("\\d{4}-\\d{2}-\\d{2}").matches(s) && try { LocalDate.parse(s); true } catch (e: Exception) { false }
    fun list(o: JSONObject, k: String): List<String> = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.get(it).toString() } } ?: emptyList()
    /** Bot-Vorschlag → Befehl für BotCmd. */
    fun bot(m: JSONObject, t: JSONObject): String {
        val o = JSONObject().put("op", "new").put("name", (m.getString("key").substringAfterLast(':') + " " + t.getString("tf") + " Auswertung").take(40)).put("coins", JSONArray().put(m.getString("key"))).put("tf", t.getString("tf")).put("mode", "fwd")
        val b = t.getJSONObject("bot"); for (k in b.keys()) o.put(k, b.get(k))
        return "DAYOS-BOTS\n" + JSONObject().put("do", JSONArray().put(o))
    }
    private fun num(v: Any): Any { val d = (v as Number).toDouble(); return if (d == Math.rint(d) && Math.abs(d) < 1e15) d.toLong() else d }

    /** [botErr]: Prüfung eines Bot-Befehls, null = in Ordnung. */
    fun parse(text: String, label: (String) -> String = { it.substringAfterLast(':') }, botErr: (String) -> String?): Plan = try {
        if (text.length > 200_000) throw Bad("Die Auswertung ist zu groß (höchstens 200.000 Zeichen).")
        val a = text.indexOf('{'); val z = text.lastIndexOf('}'); if (a < 0 || z < a) throw Bad("Keine Auswertung gefunden. Sie beginnt mit DAYOS-AUSWERTUNG und enthält { … }.")
        val s = text.substring(a, z + 1).replace('\u00A0', ' ').let { if ("\"markets\"" in it) it else it.replace(Regex("[„“”«»]"), "\"") }
        val j = try { JSONObject(s) } catch (e: Exception) { throw Bad("Auswertung ist unvollständig oder beschädigt – bitte komplett kopieren.") }
        if ((j.opt("v") as? Number)?.toDouble() != 1.0) throw Bad("Unbekannte Version der Auswertung."); if (!isDay(j.opt("at"))) throw Bad("Das Datum der Auswertung („at“) fehlt oder ist falsch.")
        val ms = j.optJSONArray("markets"); if (ms == null || ms.length() !in 1..60) throw Bad("Die Auswertung braucht 1 bis 60 Märkte.")
        val seen = HashSet<String>(); val out = ArrayList<JSONObject>(); val lines = ArrayList<String>()
        fun str(v: Any?, n: Int, w: String) = (v as? String ?: throw Bad("$w muss Text sein")).trim().take(n)
        fun has(o: JSONObject, k: String) = o.has(k) && !o.isNull(k)
        for (i in 0 until ms.length()) {
            val m = ms.optJSONObject(i); val key = m?.opt("key") as? String ?: throw Bad("Markt ${i + 1} ist ungültig."); val ex = key.substringBeforeLast(':', ""); val c = key.substringAfterLast(':')
            if (ex !in EX || !Regex("[A-Z0-9]{1,15}").matches(c)) throw Bad("Unbekannter Markt: ${key.take(40)}"); if (!seen.add(key)) throw Bad("$key kommt doppelt vor.")
            val ts = m.optJSONArray("tfs"); if (ts == null || ts.length() !in 1..7) throw Bad("$c: 1 bis 7 Zeiteinheiten nötig.")
            val o = JSONObject().put("key", key).put("at", j.getString("at")); if (has(m, "note")) o.put("note", str(m.get("note"), 400, "$c: note")); val st = HashSet<String>(); val tl = ArrayList<JSONObject>()
            for (x in 0 until ts.length()) {
                val t = ts.optJSONObject(x); val tf = t?.opt("tf") as? String; if (tf == null || tf !in TFS) throw Bad("$c: unbekannte Zeiteinheit."); val w = "$c $tf"; if (!st.add(tf)) throw Bad("$w kommt doppelt vor.")
                val vd = t.opt("verdict") as? String; if (vd == null || vd !in VERDICT) throw Bad("$w: verdict muss gut, schwach, vorlaeufig oder keins sein")
                val q = JSONObject().put("tf", tf).put("verdict", vd).put("how", str(t.opt("how"), 400, "$w: how").ifEmpty { throw Bad("$w: „how“ fehlt") })
                for ((k, f) in NUM) if (has(t, k)) { val d = (t.get(k) as? Number)?.toDouble(); if (d == null || !(d >= f.lo && d <= f.hi) || f.int && d != Math.rint(d)) throw Bad("$w: $k ist keine gültige Zahl"); q.put(k, num(t.get(k))) }
                for ((k, n) in TXT) if (has(t, k)) { val v = str(t.get(k), n, "$w: $k"); if (n == 10 && !isDay(v)) throw Bad("$w: $k ist kein Datum"); q.put(k, v) }
                for (k in listOf("good", "bad")) if (has(t, k)) { val l = t.optJSONArray(k); if (l == null || l.length() > 12) throw Bad("$w: $k muss eine Liste mit höchstens 12 Einträgen sein"); q.put(k, JSONArray((0 until l.length()).map { str(l.get(it), 40, "$w: $k") }.filter { it.isNotEmpty() })) }
                if (has(t, "show")) { val l = t.optJSONArray("show") ?: throw Bad("$w: show muss eine Liste sein"); val r = (0 until l.length()).map { l.get(it).toString() }; r.firstOrNull { it !in INDS }?.let { throw Bad("$w: unbekannter Indikator ${it.take(20)}") }; q.put("show", JSONArray(r.distinct())) }
                if (vd == "gut" && !(q.optDouble("n", 0.0) >= 30 && q.optDouble("avgR", 0.0) > 0)) throw Bad("$w: „gut“ braucht mindestens 30 Trades und ein positives Ø R")
                if (has(t, "bot")) {
                    val b = t.optJSONObject("bot") ?: throw Bad("$w: bot ist ungültig"); if (vd == "keins") throw Bad("$w: ohne Vorteil kein Bot"); if (tf == "1m" || tf == "1w" || !ex.startsWith("Binance")) throw Bad("$w: dafür gibt es keine Bots")
                    for (k in listOf("op", "bot", "name", "coins", "tf", "mode", "combos", "id")) if (b.has(k)) throw Bad("$w: „$k“ setzt DayOS selbst"); if (!has(b, "sigs")) throw Bad("$w: beim Bot fehlen die Signale")
                    q.put("bot", JSONObject(b.toString())); botErr(bot(o, q))?.let { throw Bad("$w (Bot): $it") }
                }
                tl.add(q)
            }
            tl.sortBy { TFS.indexOf(it.getString("tf")) }; o.put("tfs", JSONArray(tl)); out.add(o)
            lines.add("📊 ${label(key)}: " + tl.joinToString(" · ") { it.getString("tf") + " " + VERDICT.getValue(it.getString("verdict")).first + if (it.has("wr")) " ${n(it.getDouble("wr"), 0)} %" else "" })
        }
        Plan(out, lines, null)
    } catch (e: Bad) { Plan(emptyList(), emptyList(), e.message) }

    fun n(v: Double, d: Int): String = String.format(Locale.GERMANY, "%,.${d}f", v)
    private fun sg(v: Double, d: Int) = (if (v > 0) "+" else "") + n(v, d)

    // ---------- Speichern (Sync-Feld trading:ana_<Markt>, leer = gelöscht) ----------
    private fun prefs(c: Context) = c.getSharedPreferences("trading", Context.MODE_PRIVATE)
    private fun botErr(c: Context): (String) -> String? = { Bots.parse(c, it).err }
    fun load(c: Context): List<JSONObject> = prefs(c).all.filter { it.key.startsWith("ana_") && (it.value as? String).orEmpty().isNotEmpty() }.mapNotNull { (k, v) ->
        try { val m = JSONObject(v as String); parse(JSONObject().put("v", 1).put("at", m.opt("at")).put("markets", JSONArray().put(m)).toString()) { null }.list.firstOrNull()?.takeIf { "ana_" + id(it.getString("key")) == k } } catch (e: Exception) { null } }
    fun save(c: Context, p: Plan) { val e = prefs(c).edit(); for (m in p.list) e.putString("ana_" + id(m.getString("key")), m.toString()); e.apply() }
    /** Auswertung zum Markt: genau dieser, sonst derselbe Coin von einer anderen Krypto-Börse. */
    fun of(c: Context, ex: String, coin: String): JSONObject? {
        val l = load(c); fun tradfi(e: String, s: String) = e == "TradFi" || e == "Binance Futures" && Api.tradfi.containsKey(s)
        val key = (if (ex == "TradFi") "Binance Futures" else ex) + ":" + coin; l.firstOrNull { it.getString("key") == key }?.let { return it }
        if (ex == "CME" || tradfi(ex, coin)) return null
        return l.firstOrNull { val k = it.getString("key"); val e = k.substringBeforeLast(':'); val s = k.substringAfterLast(':'); s == coin && e != "CME" && !tradfi(e, s) }
    }
    fun tfOf(tf: String) = when (tf) { "1T" -> "1d"; "1W" -> "1w"; else -> tf }
    fun tfTo(tf: String) = when (tf) { "1d" -> "1T"; "1w" -> "1W"; else -> tf }

    // ---------- Einfügen: Bot-Befehl oder Auswertung ----------
    private fun Activity.tv(size: Float, color: Int, t: String, bold: Boolean = false) = TextView(this).apply { text = t; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD }
    private fun full(a: Activity, top: Int = 8) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = a.dp(top) }
    private fun Activity.toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    fun paste(a: Activity, preset: String = "", done: () -> Unit) {
        Sheet.open(a, "⌨ Befehl / Auswertung einfügen", widthDp = 460, solid = true) { p, d ->
            Sheet.note(p, "1. „Auswertung für Claude kopieren“ antippen, in Claude einfügen und dazuschreiben, was du willst.\n2. Den Befehl aus der Antwort kopieren und hier einfügen.\n3. Vorschau prüfen, übernehmen.\nAuch die Auswertung vom PC-Forschungsprogramm (DAYOS-AUSWERTUNG) kommt hier hinein.")
            val e = EditText(a).apply { hint = "DAYOS-BOTS { … }  oder  DAYOS-AUSWERTUNG { … }"; textSize = 13f; typeface = Typeface.MONOSPACE; setTextColor(Ui.INK); setHintTextColor(Ui.MUT); gravity = Gravity.TOP; minLines = 5; maxLines = 9
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; background = Ui.bg(0x33000000, a.dpf(10f), Ui.LINE, 2); setPadding(a.dp(10), a.dp(10), a.dp(10), a.dp(10)) }
            Sheet.button(p, "📋 Aus Zwischenablage einfügen") {
                val t = a.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(a)
                if (t.isNullOrBlank()) a.toast("Zwischenablage ist leer") else e.setText(t)
            }
            p.addView(e, full(a))
            val out = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }; p.addView(out)
            fun check() {
                out.removeAllViews(); val t = e.text.toString(); if (t.isBlank()) return
                fun bad(m: String) = out.addView(a.tv(14f, Ui.DN, "✗ $m\nEs wird nichts geändert.", true), full(a, 10))
                fun show(l: List<String>) { Sheet.section(out, "Vorschau"); for (x in l) out.addView(a.tv(14f, if (x.startsWith("🗑")) Ui.DN else Ui.INK, x).apply { setPadding(0, a.dp(4), 0, a.dp(4)) }) }
                if (isAna(t)) {
                    val r = parse(t, botErr = botErr(a)); r.err?.let { bad(it); return }; show(r.lines)
                    Sheet.button(out, "✓ Auswertung speichern", true) { save(a, r); d.dismiss(); done(); a.toast("✓ Auswertung für ${r.list.size} ${if (r.list.size == 1) "Markt" else "Märkte"} gespeichert – im Chart über ⓘ") }
                    return
                }
                val r = Bots.parse(a, t); r.err?.let { bad(it); return }; show(r.lines)
                // beim Übernehmen neu prüfen: inzwischen kann ein Sync etwas geändert haben
                Sheet.button(out, "✓ Übernehmen & rechnen", true) { val q = Bots.parse(a, t); if (q.lines != r.lines) { check(); a.toast("Die Bots haben sich inzwischen geändert – bitte Vorschau noch einmal prüfen.") } else { Bots.apply(a, q); d.dismiss(); done(); a.toast("✓ ${q.lines.size} Änderung${if (q.lines.size == 1) "" else "en"} übernommen") } }
            }
            e.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(s: android.text.Editable?) = check() })
            if (preset.isNotEmpty()) e.setText(preset)
        }
    }

    // ---------- Fenster im Chart ----------
    /** [show] = Indikatoren einschalten und Zeiteinheit wählen (leere Liste = nur Zeiteinheit). */
    fun sheet(a: Activity, ex: String, coin: String, tf: String, changed: () -> Unit, show: (List<String>, String) -> Unit) {
        val m = of(a, ex, coin)
        Sheet.open(a, "ⓘ Auswertung · $coin", widthDp = 420, solid = true) { p, d ->
            if (m == null) { Sheet.note(p, "Für diesen Markt gibt es noch keine Auswertung. Dein PC-Forschungsprogramm erstellt sie, hier fügst du sie ein."); Sheet.button(p, "📋 Auswertung einfügen", true) { d.dismiss(); paste(a, done = changed) }; return@open }
            if (m.has("note")) p.addView(a.tv(14f, Ui.INK, m.getString("note")), full(a, 4))
            val ts = m.getJSONArray("tfs").let { l -> (0 until l.length()).map { l.getJSONObject(it) } }; val cur = ts.firstOrNull { it.getString("tf") == tfOf(tf) } ?: ts[0]
            for (t in ts) card(a, p, m, t, t === cur, d, tf, changed, show)
            val at = LocalDate.parse(m.getString("at")); val f = DateTimeFormatter.ofPattern("d.M.yyyy"); val old = at.isBefore(LocalDate.now().minusDays(30)); val src = m.getString("key").substringBeforeLast(':')
            p.addView(a.tv(12f, if (old) 0xFFFACC15.toInt() else Ui.MUT, (if (old) "⚠ Älter als 30 Tage – neu prüfen. " else "") + "Stand ${at.format(f)}" + (if (src != ex) " · Daten: $src" else "") + " · Rückblick, keine Garantie."), full(a, 10))
            Sheet.button(p, "📋 Neue einfügen") { d.dismiss(); paste(a, done = changed) }
            Sheet.button(p, "🗑 Löschen") { android.app.AlertDialog.Builder(a, R.style.DayDialog).setTitle("Auswertung für $coin löschen?").setMessage("Sie verschwindet auf allen Geräten der Sync-Gruppe.").setPositiveButton("Löschen") { _, _ -> prefs(a).edit().putString("ana_" + id(m.getString("key")), "").apply(); d.dismiss(); changed() }.setNegativeButton("Abbrechen", null).show() }
        }
    }
    private fun card(a: Activity, p: LinearLayout, m: JSONObject, t: JSONObject, open: Boolean, d: android.app.Dialog, tf: String, changed: () -> Unit, show: (List<String>, String) -> Unit) {
        val (vn, vc) = VERDICT.getValue(t.getString("verdict")); val my = t.getString("tf")
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = Ui.bg(0x22000000, a.dpf(12f), (0x99 shl 24) or (vc and 0xFFFFFF), 2); setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10)) }
        val head = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(a.tv(16f, Ui.INK, my, true), LinearLayout.LayoutParams(a.dp(44), WRAP_CONTENT))
        head.addView(a.tv(12f, vc, vn, true).apply { background = Ui.bg(0, a.dpf(8f), vc, 2); setPadding(a.dp(8), a.dp(2), a.dp(8), a.dp(2)) })
        val wr = t.optDouble("wr"); val bar = LinearLayout(a).apply { background = Ui.bg(0x22FFFFFF, a.dpf(4f)) }
        if (!wr.isNaN()) { bar.addView(android.view.View(a).apply { background = Ui.bg(vc, a.dpf(4f)) }, LinearLayout.LayoutParams(0, a.dp(6), wr.toFloat())); bar.addView(android.view.View(a), LinearLayout.LayoutParams(0, a.dp(6), (100 - wr).toFloat())) } else bar.alpha = 0f
        head.addView(bar, LinearLayout.LayoutParams(0, a.dp(6), 1f).apply { leftMargin = a.dp(10); rightMargin = a.dp(10) })
        head.addView(a.tv(16f, Ui.INK, if (wr.isNaN()) "▾" else n(wr, 0) + " %", true)); box.addView(head)
        val b = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = if (open) android.view.View.VISIBLE else android.view.View.GONE }; box.addView(b)
        head.setOnClickListener { b.visibility = if (b.visibility == android.view.View.VISIBLE) android.view.View.GONE else android.view.View.VISIBLE }
        b.addView(a.tv(15f, Ui.INK, t.getString("how")), full(a, 6))
        if (t.has("n") && t.getDouble("n") < 30) b.addView(a.tv(13f, 0xFFFACC15.toInt(), "⚠ Unter 30 Trades – noch Zufall."), full(a, 4))
        val k = ArrayList<Triple<String, String, Int>>(); fun c(v: Boolean) = if (v) Ui.UP else Ui.DN
        if (t.has("avgR")) k.add(Triple("Ø je Trade", sg(t.getDouble("avgR"), 2) + " R", c(t.getDouble("avgR") > 0))); if (t.has("sumR")) k.add(Triple(if (t.has("days")) "${t.getLong("days")} Tage" else "Summe", sg(t.getDouble("sumR"), 1) + " R", c(t.getDouble("sumR") > 0)))
        if (t.has("pf")) k.add(Triple("Profit-Faktor", n(t.getDouble("pf"), 2), c(t.getDouble("pf") > 1))); if (t.has("dd")) k.add(Triple("Rückgang", "−" + n(t.getDouble("dd"), 1) + " R", Ui.INK)); if (t.has("n")) k.add(Triple("Trades", n(t.getDouble("n"), 0), Ui.INK))
        for (row in k.chunked(3)) b.addView(LinearLayout(a).apply { for (i in 0..2) { val x = row.getOrNull(i); addView(LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; if (x != null) { background = Ui.bg(0x14FFFFFF, a.dpf(8f)); setPadding(a.dp(8), a.dp(5), a.dp(8), a.dp(5)); addView(a.tv(11f, Ui.MUT, x.first)); addView(a.tv(14f, x.third, x.second, true)) } }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = a.dp(6) }) } }, full(a, 6))
        for ((q, w) in listOf("wait" to "⏳ Abwarten: ", "hours" to "🕒 Beste Zeit: ", "levels" to "📍 Level: ")) if (t.has(q)) b.addView(a.tv(13f, Ui.INK, w + t.getString(q)), full(a, 6))
        list(t, "good").takeIf { it.isNotEmpty() }?.let { b.addView(a.tv(13f, 0xFF4ADE80.toInt(), "✓ " + it.joinToString(" · ")), full(a, 6)) }; list(t, "bad").takeIf { it.isNotEmpty() }?.let { b.addView(a.tv(13f, 0xFFFF8A9A.toInt(), "✗ " + it.joinToString(" · ")), full(a, 3)) }
        val sh = list(t, "show")
        if (sh.isNotEmpty()) Sheet.button(b, "Indikatoren einschalten") { d.dismiss(); show(sh, tfTo(my)) }
        if (t.has("bot")) Sheet.button(b, "🤖 Bot anlegen", true) { d.dismiss(); paste(a, bot(m, t), changed) }
        if (my != tfOf(tf)) Sheet.button(b, "Chart auf ${tfTo(my)}") { d.dismiss(); show(emptyList(), tfTo(my)) }
        if (t.has("from") && t.has("to")) { val f = DateTimeFormatter.ofPattern("d.M.yyyy"); b.addView(a.tv(12f, Ui.MUT, "Geprüft ${LocalDate.parse(t.getString("from")).format(f)} – ${LocalDate.parse(t.getString("to")).format(f)}" + if (t.has("tested")) " · ${n(t.getDouble("tested"), 0)} Varianten getestet" else ""), full(a, 8)) }
        p.addView(box, full(a))
    }
}
