package com.dayplayer.dayos

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Demo-Konto: reine Rechenlogik (ohne Android, dadurch einzeln testbar). Kein Kontakt zu einer Börse außer Kursen lesen. */
object DemoEngine {
    /** Demo-Position oder wartende Limit-Order (open = false). risk = Verlust bei SL in $ ohne Gebühren = 1R. */
    class Pos(val id: Long, val ex: String, val coin: String, val long: Boolean, var margin: Double, val lev: Double, var entry: Double,
              var sl: Double, var tp: Double, var risk: Double, var open: Boolean, var since: Long) {
        var checked = since; var fillT = -1L; var fillDur = 0L; var feeIn = 0.0; var last = entry; var filledAt = since
        /** 1R als Kursabstand (Einstieg → ursprünglicher Stop); bleibt, auch wenn der Stop später auf Breakeven geht. */
        var rDist = Math.abs(entry - sl)
        /** Trade-Management dieser Position (Breakeven, Teil-TP, Full-TP bei x R). */
        var mg: MutableList<Mgmt> = ArrayList()
        /** Bereits durch Teil-Gewinne verbuchter Gewinn (nach Gebühren). */
        var realized = 0.0
        /** Felder anderer Geräte (PC: ursprünglicher Stop, Zeitrahmen, Tags), unverändert durchgereicht. */
        var extra: org.json.JSONObject? = null
        val qty get() = margin * lev / entry
        fun pnl(price: Double) = (if (long) price - entry else entry - price) * qty
        fun lvl(r: Double) = if (long) entry + r * rDist else entry - r * rDist
    }

    /** Management-Regel: bei r × R → kind 0 = Stop auf Breakeven, 1 = Teil-TP (pct %), 2 = komplett schließen. */
    class Mgmt(var r: Double, var kind: Int, var pct: Int = 50, var on: Boolean = true, var done: Boolean = false) {
        fun label() = when (kind) { 0 -> "BE"; 1 -> "TP $pct %"; else -> "Full TP" } + " @ " + String.format(Locale.GERMANY, "%.1fR", r)
    }

    class Acc(var start: Double, var bal: Double, var taker: Double = 0.05, var maker: Double = 0.02, val pos: MutableList<Pos> = ArrayList()) {
        val used get() = pos.sumOf { it.margin }
        val free get() = bal - used
        fun equity(price: (Pos) -> Double) = bal + pos.filter { it.open }.sumOf { it.pnl(price(it)) }
    }

    /** Kurs-Abschnitt; done = Kerze ist abgeschlossen. */
    class Bar(val c: Candle, val dur: Long, val done: Boolean)

    class Done(val pos: Pos, val exit: Double, val reason: String, val pnl: Double, val t: Long) {
        val r = if (pos.risk > 0) pnl / pos.risk else 0.0
        /** Wie im Journal: 1 Gewinn, −1 Verlust, 2 Breakeven. */
        val status = if (abs(pnl) < pos.risk * 0.1) 2 else if (pnl > 0) 1 else -1
    }

    /** Grobe Liquidation (isolierte Margin, 0,5 % Erhaltungsmarge). */
    fun liq(entry: Double, lev: Double, long: Boolean): Double { val d = 1 / lev - 0.005; return if (long) entry * (1 - d) else entry * (1 + d) }

    /** null = in Ordnung, sonst der Grund, warum die Order nicht geht. price = Einstieg bzw. aktueller Kurs bei Änderung. */
    fun check(long: Boolean, entry: Double, lev: Double, price: Double, sl: Double, tp: Double): String? = when {
        listOf(entry, price, sl, tp).any { it.isNaN() || it <= 0 } -> "Stop-Loss und Ziel eintragen"
        long && sl >= price -> "Beim Long muss der Stop unter dem Kurs liegen"
        !long && sl <= price -> "Beim Short muss der Stop über dem Kurs liegen"
        long && tp <= price -> "Beim Long muss das Ziel über dem Kurs liegen"
        !long && tp >= price -> "Beim Short muss das Ziel unter dem Kurs liegen"
        long && sl <= liq(entry, lev, true) || !long && sl >= liq(entry, lev, false) -> "Stop liegt hinter der Liquidation – kleinerer Hebel oder engerer Stop"
        else -> null
    }

    /** Stop vom Nutzer in die Verlust-Richtung verschoben (mehr Risiko)? */
    fun worseSl(long: Boolean, old: Double, new: Double) = if (long) new < old else new > old

    fun fee(p: Pos, price: Double, pct: Double) = p.qty * price * pct / 100

    fun fill(a: Acc, p: Pos, maker: Boolean) { p.open = true; p.feeIn = fee(p, p.entry, if (maker) a.maker else a.taker); a.bal -= p.feeIn }

    fun close(a: Acc, p: Pos, exit: Double, maker: Boolean, reason: String, t: Long): Done {
        val gross = max(p.pnl(exit), -p.margin)          // isoliert: mehr als der Einsatz geht nicht verloren
        val out = fee(p, exit, if (maker) a.maker else a.taker)
        a.bal = max(0.0, a.bal + gross - out)
        a.pos.remove(p)
        return Done(p, exit, reason, gross - p.feeIn - out + p.realized, t)
    }

    /** Teil der Position zum Preis schließen (pct %), Gewinn sofort aufs Konto. */
    fun partial(a: Acc, p: Pos, price: Double, pct: Int) {
        val f = (pct.coerceIn(1, 99)) / 100.0
        val gross = p.pnl(price) * f
        val out = fee(p, price, a.maker) * f
        a.bal = max(0.0, a.bal + gross - out)
        p.realized += gross - out
        p.margin *= (1 - f)
    }

    /**
     * Kerzen der Reihe nach abarbeiten: Limit ausgelöst? Stop oder Ziel erreicht?
     * Vorsichtig gerechnet: treffen Stop und Ziel dieselbe Kerze, zählt der Stop. Liegt der Einstieg mitten in einer Kerze,
     * zählt von ihr nur der Schlusskurs (Hoch/Tief können vor dem Einstieg gewesen sein).
     */
    fun run(a: Acc, p: Pos, bars: List<Bar>): Done? {
        for (b in bars) {
            val c = b.c
            if (c.t + b.dur <= p.since || c.t < p.checked && c.t + b.dur <= p.checked) continue
            p.last = c.c
            val fillBar = c.t == p.fillT && b.dur == p.fillDur
            val part = c.t < p.since && !fillBar
            var lo = if (part) c.c else c.l
            var hi = if (part) c.c else c.h
            var inFill = fillBar
            if (!p.open) {
                if (if (p.long) lo > p.entry else hi < p.entry) { p.checked = if (b.done) c.t + b.dur else c.t; continue }
                fill(a, p, true); p.filledAt = max(c.t, p.since)
                if (!part) { p.fillT = c.t; p.fillDur = b.dur; p.since = c.t + 1; inFill = true }
            }
            // Kerze des Limit-Einstiegs: Stop liegt hinter dem Einstieg → sicher danach; Ziel nur per Schlusskurs
            if (inFill) { if (p.long) hi = c.c else lo = c.c }
            val hitSl = if (p.long) lo <= p.sl else hi >= p.sl
            val hitTp = if (p.long) hi >= p.tp else lo <= p.tp
            if (hitSl) {
                val gap = !part && !inFill
                val be = abs(p.sl - p.entry) < p.rDist * 0.01
                return close(a, p, if (!gap) p.sl else if (p.long) min(p.sl, c.o) else max(p.sl, c.o), false, if (be) "Breakeven" else "Stop-Loss", c.t)
            }
            // Trade-Management: Stufen in R der Reihe nach (vorsichtig: erst nach der Stop-Prüfung dieser Kerze)
            for (m in p.mg.filter { it.on && !it.done }.sortedBy { it.r }) {
                val lv = p.lvl(m.r)
                if (if (p.long) lv >= p.tp else lv <= p.tp) break      // Stufen ab dem Ziel: das Ziel füllt zuerst
                if (if (p.long) hi < lv else lo > lv) break
                m.done = true
                when (m.kind) {
                    0 -> if (if (p.long) p.sl < p.entry else p.sl > p.entry) p.sl = p.entry
                    1 -> partial(a, p, lv, m.pct)
                    else -> return close(a, p, lv, true, "Full TP " + String.format(Locale.GERMANY, "%.1fR", m.r), c.t)
                }
            }
            if (hitTp) return close(a, p, p.tp, true, "Ziel erreicht", c.t)
            p.checked = if (b.done) c.t + b.dur else c.t
        }
        return null
    }

    // ---------- Auswertung ----------

    class Row(val t: Long, val hour: Int, val dow: Int, val long: Boolean, val coin: String, val tf: String, val r: Double, val pnl: Double, val rules: Boolean, val tags: Set<String>)
    class Group(val name: String, val rows: List<Row>) {
        val n = rows.size
        val r = rows.sumOf { it.r }
        val avg = if (n > 0) r / n else 0.0
        val hit = if (n > 0) rows.count { it.pnl > 0 } * 100 / n else 0
    }

    const val MIN = 5          // ab so vielen Trades wird eine Gruppe bewertet
    const val GOAL = 50        // ab so vielen Trades sagt das Ergebnis langsam etwas aus
    const val PLAN = "✓ Nach Plan"
    val DAYS = listOf("Mo", "Di", "Mi", "Do", "Fr", "Sa", "So")

    fun group(rows: List<Row>, key: (Row) -> String): List<Group> = rows.groupBy(key).map { Group(it.key, it.value) }
    fun hours(rows: List<Row>) = group(rows) { val h = it.hour / 3 * 3; "%02d–%02d Uhr".format(h, h + 3) }.sortedBy { it.name }
    fun days(rows: List<Row>) = group(rows) { DAYS[it.dow] }.sortedBy { DAYS.indexOf(it.name) }
    fun mistakes(rows: List<Row>) = rows.flatMap { it.tags }.distinct().filter { it != PLAN }
        .map { t -> Group(t, rows.filter { t in it.tags }) }.sortedBy { it.r }

    fun drawdown(rows: List<Row>): Double { var s = 0.0; var top = 0.0; var dd = 0.0; for (x in rows) { s += x.r; top = max(top, s); dd = max(dd, top - s) }; return dd }
    fun factor(rows: List<Row>): Double? { val l = rows.filter { it.pnl < 0 }.sumOf { -it.pnl }; return if (l > 0) rows.filter { it.pnl > 0 }.sumOf { it.pnl } / l else null }

    private fun f(v: Double) = String.format(Locale.GERMANY, "%+.1f R", v)

    /** Klartext-Fazit; Gruppen unter [MIN] Trades werden nicht bewertet. */
    fun insights(rows: List<Row>): List<String> {
        if (rows.isEmpty()) return listOf("Noch keine abgeschlossenen Demo-Trades.")
        val out = ArrayList<String>()
        val sum = rows.sumOf { it.r }
        out.add(if (rows.size < GOAL) "${rows.size} von $GOAL Trades – noch zu wenig, um das System zu beurteilen. Alles hier ist nur eine Tendenz."
            else if (sum > 0) "Nach ${rows.size} Trades ${f(sum)} inkl. Gebühren. Gutes Zeichen, aber keine Garantie für echtes Geld."
            else "Nach ${rows.size} Trades ${f(sum)} inkl. Gebühren. Das System verdient so kein Geld – mit echtem Geld wäre es auch weg.")
        fun bw(g: List<Group>, what: String) {
            val ok = g.filter { it.n >= MIN }
            if (ok.size < 2) return
            val b = ok.maxBy { it.avg }; val w = ok.minBy { it.avg }
            if (b.avg > 0) out.add("🟢 $what am besten: ${b.name} (${f(b.r)} aus ${b.n} Trades)")
            if (w.avg < 0) out.add("🔴 $what am schlechtesten: ${w.name} (${f(w.r)} aus ${w.n} Trades)")
        }
        bw(hours(rows), "Uhrzeit"); bw(days(rows), "Wochentag"); bw(group(rows) { it.coin }, "Coin")
        mistakes(rows).firstOrNull { it.r < 0 }?.let { out.add("⚠ Teuerster Fehler: ${it.name} – ${it.n}×, zusammen ${f(it.r)}") }
        val y = Group("", rows.filter { it.rules }); val n = Group("", rows.filter { !it.rules })
        if (y.n >= MIN && n.n >= MIN) out.add("📋 Nach Regeln im Schnitt ${f(y.avg)}, ohne Regeln ${f(n.avg)} je Trade")
        return out
    }
}
