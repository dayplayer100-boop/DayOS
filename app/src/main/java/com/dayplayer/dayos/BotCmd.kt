package com.dayplayer.dayos

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Bot-Befehle zum Einfügen: Text „DAYOS-BOTS {…}“ → geprüfte Änderungen mit Vorschau. Gleiche Regeln wie am PC (web botCmd).
 * Nur bekannte Felder mit festen Grenzen; ist irgendetwas falsch, wird gar nichts geändert. Ohne Android-Klassen, damit es als JVM-Test läuft.
 */
object BotCmd {
    private class F(val label: String, val min: Double = 0.0, val max: Double = 0.0, val int: Boolean = false, val opts: List<String>? = null, val bool: Boolean = false)
    private val TFS = listOf("5m", "15m", "1h", "4h", "1d")
    private val FIELDS = linkedMapOf(
        "tf" to F("Zeiteinheit", opts = TFS), "crv" to F("Ziel 1:", 1.0, 10.0), "minSc" to F("Mindest-Bewertung", 1.0, 4.0, true), "be" to F("Breakeven", bool = true), "tp1" to F("Teilgewinn", bool = true),
        "start" to F("Startkapital", 1.0, 1e9), "size" to F("Größe", opts = listOf("risk%", "risk$", "margin", "auto")), "riskP" to F("Risiko %", .01, 100.0), "risk$" to F("Verlust $", .01, 1e9), "margin" to F("Margin $", .01, 1e9),
        "lev" to F("Hebel", 1.0, 125.0), "taker" to F("Gebühr Markt %", 0.0, 1.0), "maker" to F("Gebühr Limit %", 0.0, 1.0), "brake" to F("Notbremse %", 0.0, 100.0),
        "mode" to F("Modus", opts = listOf("back", "fwd")), "backDays" to F("Backtest Tage", 1.0, 730.0, true), "fwdDays" to F("Vorwärts Tage", 1.0, 365.0, true), "on" to F("An", bool = true))

    /** Ergebnis der Prüfung. [save] = fertige Bots, [restart] = Vorwärtstest neu beginnen, [del] = IDs. Bei [err] ist alles andere leer. */
    class Plan(val lines: List<String>, val save: List<JSONObject>, val restart: Set<String>, val del: List<String>, val err: String?)
    private class Bad(m: String) : Exception(m)

    fun show(v: Any?): String = when (v) { true -> "an"; false -> "aus"; is Number -> v.toDouble().let { if (it == Math.rint(it) && Math.abs(it) < 1e12) it.toLong().toString() else it.toString().replace('.', ',') }
        is JSONArray -> (0 until v.length()).joinToString(", ") { v.getString(it).substringAfter(':') }; null, JSONObject.NULL -> "–"; "back" -> "Backtest"; "fwd" -> "Vorwärtstest"; else -> v.toString() }

    private fun json(text: String): JSONObject {
        val a = text.indexOf('{'); val b = text.lastIndexOf('}')
        if (a < 0 || b < a) throw Bad("Kein Befehl gefunden. Er beginnt mit DAYOS-BOTS und enthält { … }.")
        // Messenger machen aus "…" gern „…“
        val s = text.substring(a, b + 1).replace('\u00A0', ' ').let { if ("\"do\"" in it) it else it.replace(Regex("[„“”«»]"), "\"") }
        return try { JSONObject(s) } catch (e: Exception) { throw Bad("Befehl ist unvollständig oder beschädigt – bitte komplett kopieren.") }
    }

    private fun coins(v: Any?): JSONArray {
        val a = v as? JSONArray ?: throw Bad("coins muss eine Liste sein, z. B. [\"BTC\",\"ETH\"]"); val out = LinkedHashSet<String>()
        for (i in 0 until a.length()) {
            val s = a.opt(i).toString().trim(); val ex = if (':' in s) s.substringBeforeLast(':') else "Binance"
            var c = s.substringAfterLast(':').uppercase(Locale.US); if (c.length > 4) c = c.removeSuffix("USDT").trimEnd('/')
            if (ex != "Binance" && ex != "Binance Futures" || !Regex("[A-Z0-9]{1,15}").matches(c)) throw Bad("Unbekannter Coin: $s")
            out.add("$ex:$c")
        }
        if (out.isEmpty() || out.size > 30) throw Bad("Bitte 1 bis 30 Coins angeben")
        return JSONArray(out.toList())
    }

    private fun value(k: String, v: Any?): Any {
        val f = FIELDS[k] ?: throw Bad("Unbekannte Einstellung: $k")
        if (f.bool) return v as? Boolean ?: throw Bad("$k muss true oder false sein")
        f.opts?.let { return (v as? String)?.takeIf { s -> s in it } ?: throw Bad("$k muss eins davon sein: ${it.joinToString(", ")}") }
        val d = (v as? Number)?.toDouble() ?: throw Bad("$k muss eine Zahl sein")
        if (!(d >= f.min && d <= f.max) || f.int && d != Math.rint(d)) throw Bad("$k muss ${if (f.int) "eine ganze Zahl " else ""}zwischen ${show(f.min)} und ${show(f.max)} liegen")
        return if (d == Math.rint(d)) d.toLong() else d
    }

    fun parse(text: String, bots: List<JSONObject>, def: Map<String, Any>, now: Long): Plan = try {
        val ops = json(text).optJSONArray("do") ?: throw Bad("Im Befehl fehlt die Liste „do“.")
        if (ops.length() !in 1..50) throw Bad("Ein Befehl braucht 1 bis 50 Schritte.")
        val cur = LinkedHashMap<String, JSONObject>(); for (b in bots) cur[b.getString("id")] = JSONObject(b.toString())
        val lines = ArrayList<String>(); val touched = LinkedHashSet<String>(); val restart = LinkedHashSet<String>(); val del = ArrayList<String>(); val fresh = HashSet<String>()
        fun nm(b: JSONObject) = "„${b.optString("name", "Bot")}“"
        fun find(o: JSONObject, all: Boolean): List<JSONObject> {
            val r = o.optString("bot").trim(); if (r.isEmpty()) throw Bad("Es fehlt, welcher Bot gemeint ist (\"bot\").")
            if (all && r.lowercase(Locale.GERMANY) == "alle") return cur.values.toList().ifEmpty { throw Bad("Es gibt noch keine Bots.") }
            cur[r]?.let { return listOf(it) }
            val m = cur.values.filter { it.optString("name").trim().equals(r, true) }
            if (m.isEmpty()) throw Bad("Bot „$r“ gibt es nicht."); if (m.size > 1) throw Bad("Es gibt mehrere Bots „$r“ – bitte die ID benutzen."); return m
        }
        fun set(b: JSONObject, o: JSONObject): List<String> {
            val ch = ArrayList<String>()
            for (k in o.keys().asSequence().toList()) {
                if (k == "op" || k == "bot") continue
                val v: Any = when (k) { "name" -> o.optString(k).trim().take(40).ifEmpty { throw Bad("Name ist leer") }; "coins" -> coins(o.opt(k)); else -> value(k, o.opt(k)) }
                val old = b.opt(k) ?: def[k]
                if (show(old) != show(v) || k == "coins" && old.toString() != v.toString()) ch.add("${when (k) { "name" -> "Name"; "coins" -> "Coins"; else -> FIELDS.getValue(k).label }} ${show(old)} → ${show(v)}")
                b.put(k, v)
            }
            return ch
        }
        for (i in 0 until ops.length()) {
            val o = ops.optJSONObject(i) ?: throw Bad("Schritt ${i + 1} ist ungültig.")
            when (val op = o.optString("op")) {
                "new" -> {
                    val b = JSONObject(def).put("id", "b${now + i}").put("name", "Bot ${cur.size + 1}"); if (!o.has("coins")) throw Bad("Neuer Bot: coins fehlen"); set(b, o)
                    val id = b.getString("id"); cur[id] = b; touched.add(id); fresh.add(id)
                    lines.add("＋ Neu ${nm(b)}: ${show(b.get("coins"))} · ${b.get("tf")} · Ziel 1:${show(b.get("crv"))} · ab ${show(b.get("minSc"))}★ · ${risk(b)} · ${show(b.get("mode"))} ${show(b.get(if (b.get("mode") == "fwd") "fwdDays" else "backDays"))} Tage")
                }
                "edit" -> for (b in find(o, true)) { if (o.has("name") && o.optString("bot").trim().equals("alle", true)) throw Bad("Name geht nur für einen einzelnen Bot."); val n = nm(b); val ch = set(b, o); touched.add(b.getString("id")); lines.add("✎ $n: " + ch.joinToString(" · ").ifEmpty { "nichts zu ändern" }) }
                "on", "off" -> for (b in find(o, true)) { b.put("on", op == "on"); touched.add(b.getString("id")); lines.add((if (op == "on") "▶ " else "⏸ ") + nm(b) + (if (op == "on") " einschalten" else " ausschalten")) }
                "restart" -> for (b in find(o, true)) { if (b.optString("mode") != "fwd") { if (o.optString("bot").trim().equals("alle", true)) continue; throw Bad("${nm(b)} ist kein Vorwärtstest.") }; restart.add(b.getString("id")); touched.add(b.getString("id")); lines.add("↺ ${nm(b)}: Vorwärtstest neu starten") }
                "del" -> for (b in find(o, false)) { val id = b.getString("id"); cur.remove(id); touched.remove(id); restart.remove(id); if (id !in fresh) del.add(id); lines.add("🗑 ${nm(b)} löschen") }
                else -> throw Bad("Unbekannter Schritt: ${op.ifEmpty { "(leer)" }}")
            }
        }
        Plan(lines, touched.map { cur.getValue(it).put("braked", false) }, restart, del, null)
    } catch (e: Bad) { Plan(emptyList(), emptyList(), emptySet(), emptyList(), e.message) }

    fun risk(b: JSONObject): String = when (b.optString("size")) { "risk$" -> "${show(b.opt("risk$"))} $ Verlust"; "margin" -> "${show(b.opt("margin"))} $ × ${show(b.opt("lev"))}"; "auto" -> "Auto 1 %"; else -> "${show(b.opt("riskP"))} % Risiko" }

    /** Anleitung für Claude – identisch in web/index.html (BOTHELP). */
    const val HELP = """Du hilfst mir, meine Demo-Bots in DayOS einzustellen (nur Simulation, kein echtes Geld).
Ich sage dir, was ich will. Du antwortest kurz und mit EINEM Codeblock, den ich in DayOS → Bots → „⌨ Befehl“ einfüge. Beispiel:

DAYOS-BOTS
{"do":[
{"op":"new","name":"ETH ruhig","coins":["ETH","SOL"],"tf":"1h","crv":3,"minSc":3,"be":true,"size":"risk%","riskP":0.5,"mode":"back","backDays":180},
{"op":"edit","bot":"Bot 1","tf":"4h","riskP":1},
{"op":"off","bot":"Bot 2"}
]}

Schritte (op): new, edit, on, off, restart (Vorwärtstest neu), del. "bot" = Name oder ID; bei edit/on/off/restart auch "alle".
Einstellungen: name, coins (Liste, Binance-USDT-Paare), tf 5m|15m|1h|4h|1d, crv 1–10 (Ziel = Risiko × crv), minSc 1–4 (Mindest-Bewertung der Zone), be true/false (Stop auf Einstieg ab ⅓ des Ziels), tp1 true/false (50 % raus bei ⅔ des Ziels), start (Kapital $), size risk%|risk$|margin|auto, riskP (% je Trade), risk$ (max. Verlust $), margin ($), lev 1–125, taker/maker (Gebühr %), brake (Notbremse ab Rückgang %, 0 = aus), mode back|fwd, backDays 1–730, fwdDays 1–365.
Andere Felder gibt es nicht. Strategie: Limit-Order an Order-Block-Zonen; Bewertung 1–4 = Zone + Volumenknoten + VWAP-Band + Liquidationslevel.
Beachte: wenige Trades sagen wenig aus, und viele Varianten auf denselben Zeitraum zu testen führt zu Überanpassung – weise mich darauf hin."""

    /** Stand eines Bots für Claude: Einstellungen, Ergebnis, letzte Trades. */
    fun export(b: JSONObject, r: String?, trades: List<BotEngine.Trade>): String {
        val s = JSONObject(); s.put("id", b.optString("id")).put("name", b.optString("name")).put("coins", b.opt("coins")); for (k in FIELDS.keys) if (b.has(k)) s.put(k, b.get(k))
        val df = SimpleDateFormat("dd.MM.yy HH:mm", Locale.GERMANY)
        return s.toString() + "\nErgebnis: ${r ?: "noch nicht gerechnet"}" + (if (trades.isEmpty()) "" else "\nLetzte Trades:\n" + trades.takeLast(20).joinToString("\n") {
            String.format(Locale.US, "%s %s %s → %s | Einstieg %s Stop %s Ziel %s Ausstieg %s | %s | %+.2fR", it.key.substringAfter(':'), if (it.long) "Long" else "Short", df.format(Date(it.t0)), df.format(Date(it.t)), p(it.e), p(it.sl), p(it.tp), p(it.exit), it.reason, it.r) })
    }
    private fun p(v: Double) = java.math.BigDecimal(v).round(java.math.MathContext(7)).stripTrailingZeros().toPlainString()
}
