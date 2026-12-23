package com.dayplayer.dayos

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Bot-Konten: Rangliste, Einrichten und Ergebnis. Karte antippen → Fenster klappt auf. */
class BotsActivity : Activity() {
    private lateinit var box: LinearLayout
    private var sort = 0
    private var openId: String? = null
    private var openBox: LinearLayout? = null
    private val df = SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY)
    private val day = SimpleDateFormat("dd.MM.yy", Locale.GERMANY)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(24)) }
        setContentView(withTopBar(ScrollView(this).apply { addView(box) }))
    }

    override fun onResume() {
        super.onResume(); Ui.immersive(this)
        Bots.onChange = { draw() }
        Demo.onChange = { draw(); Bots.refresh(this) }       // Sync: Bot am PC oder anderen Gerät geändert
        draw(); Bots.refresh(this)
    }
    override fun onPause() { super.onPause(); Bots.onChange = null; Demo.onChange = null }

    private fun tv(s: Float, c: Int, t: String, bold: Boolean = false) = TextView(this).apply { textSize = s; setTextColor(c); text = t; if (bold) typeface = Typeface.DEFAULT_BOLD }
    private fun card() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.bg(Ui.CARD, dpf(14f), Ui.LINE, 2); setPadding(dp(14), dp(10), dp(14), dp(12)) }
    private fun full(top: Int = 8) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(top) }
    private fun n(v: Double, d: Int) = String.format(Locale.GERMANY, "%.${d}f", v)
    private fun pf(v: Double) = if (v.isInfinite()) "∞" else n(v, 2)
    private fun col(v: Double) = if (v >= 0) Ui.UP else Ui.DN
    private fun toast(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun draw() { list(); val id = openId; val p = openBox; if (id != null && p != null) detail(id, p) }

    private fun list() {
        box.removeAllViews()
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(tv(24f, Ui.INK, "🤖 Bots", true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        head.addView(tv(14f, Ui.BG, "＋ Neuer Bot", true).apply {
            background = Ui.bg(Ui.ACC, dpf(10f)); setPadding(dp(12), dp(10), dp(12), dp(10)); setOnClickListener { form(null) }
        })
        box.addView(head)
        box.addView(tv(13f, Ui.MUT, "Nur Simulation mit Spielgeld, keine echten Orders. Ergebnisse sind rückblickend und keine Prognose; Slippage und Liquidation fehlen.").apply { setPadding(0, dp(4), 0, dp(4)) })
        val bots = Bots.load(this)
        if (bots.isEmpty()) {
            box.addView(card().apply {
                addView(tv(16f, Ui.INK, "Noch kein Bot", true))
                addView(tv(14f, Ui.MUT, "„＋ Neuer Bot“ antippen, Coins und Risiko wählen, fertig. Mit gleicher Sync-Gruppe erscheint er auch am PC und auf deinen anderen Geräten."))
            }, full())
            return
        }
        Sheet.chips(box, listOf("Profit-F.", "Ergebnis", "Treffer", "Rückgang"), sort) { sort = it; list() }
        val key: (Bots.Bot) -> Double = { b ->
            val r = Bots.res[b.id]
            if (r == null || r.st.n == 0) -1e12 else when (sort) { 0 -> if (r.st.pf.isInfinite()) 1e9 else r.st.pf; 1 -> r.book.bal / b.num("start"); 2 -> r.st.wr; else -> -r.book.dd }
        }
        val cols = if (resources.configuration.screenWidthDp >= 700) 2 else 1
        for (row in bots.sortedByDescending(key).chunked(cols)) {
            val l = LinearLayout(this)
            for (i in 0 until cols) l.addView(row.getOrNull(i)?.let { botCard(it) } ?: View(this), LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { if (i > 0) leftMargin = dp(8) })
            box.addView(l, full())
        }
        val f = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        Sheet.toggle(f, "🔔 Meldungen", "Vorwärtstest: Trade eröffnet, beendet, Notbremse. Solange DayOS läuft.", Bots.notes(this)) { Bots.setNotes(this, it) }
        box.addView(f, full(14))
    }

    private fun mode(b: Bots.Bot) = if (b.fwd) "⏩ Vorwärts ${b.num("fwdDays").toInt()} T" else "📜 Backtest ${b.num("backDays").toInt()} T"

    private fun botCard(b: Bots.Bot): View = card().apply {
        val r = Bots.res[b.id]; val p = Bots.busy[b.id]
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(tv(17f, if (b.on) Ui.INK else Ui.MUT, b.name + (if (b.on) "" else " (aus)") + (if ((r?.book?.stopT ?: 0L) > 0) " ⛔" else ""), true).apply { maxLines = 1 }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (p != null) top.addView(tv(13f, Ui.ACC, "rechnet … $p %", true))
        else if (r != null) { val d = r.book.bal - b.num("start"); top.addView(tv(16f, col(d), Ui.pct(d / b.num("start") * 100), true)) }
        addView(top)
        addView(tv(13f, Ui.MUT, "${mode(b)} · ${b.coins.joinToString(", ") { Bots.coin(it) }} · ${b.tf} · 1:${b.num("crv").toInt()}"))
        if (r != null) addView(tv(14f, Ui.INK, if (r.st.n == 0) (if (r.err.isNotEmpty()) "⚠ ${r.err.values.first()}" else if (r.open.isNotEmpty()) "${r.open.size} Trade offen" else "Noch kein Trade")
            else "${r.st.n} Trades · ${n(r.st.wr, 0)} % Treffer · PF ${pf(r.st.pf)} · Rückgang ${n(r.book.dd, 1)} %").apply { setPadding(0, dp(4), 0, 0) })
        setOnClickListener { show(b.id) }
    }

    // ---------- Ergebnis ----------
    private fun show(id: String) {
        val b = Bots.load(this).firstOrNull { it.id == id } ?: return
        Sheet.open(this, "🤖 " + b.name, widthDp = 460, solid = true) { p, d ->
            openId = id; openBox = p; detail(id, p)
            d.setOnDismissListener { openId = null; openBox = null }
            dlg = d
        }
        if (Bots.res[id] == null) Bots.run(this, id)
    }
    private var dlg: Dialog? = null

    private fun detail(id: String, p: LinearLayout) {
        val b = Bots.load(this).firstOrNull { it.id == id } ?: run { dlg?.dismiss(); return }
        val r = Bots.res[id]; p.removeAllViews()
        fun btns(vararg l: Pair<String, () -> Unit>) = p.addView(LinearLayout(this).apply {
            l.forEachIndexed { i, (t, act) -> addView(tv(14f, Ui.INK, t, true).apply { gravity = Gravity.CENTER; background = Ui.bg(0x33000000, dpf(10f), Ui.LINE, 2); setPadding(dp(4), dp(11), dp(4), dp(11)); setOnClickListener { act() } },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = dp(6) }) }
        }, full(6))
        btns("✎ Einstellen" to { dlg?.dismiss(); form(b) }, "⟳ Rechnen" to { Bots.run(this, id) },
            (if (b.on) "⏸ Aus" else "▶ An") to { b.on = !b.on; Bots.save(this, b); draw(); if (b.on) Bots.refresh(this) })
        if (b.fwd) btns("↺ Vorwärtstest neu starten" to { ask("Vorwärtstest neu starten?", "Er zählt ab jetzt wieder bei ${Demo.money(b.num("start"))}.", "Neu starten") { Bots.restart(this, b); draw() } })
        if (r != null && r.book.stopT > 0) {
            p.addView(tv(14f, Ui.DN, "⛔ Notbremse ${if (b.fwd) "ausgelöst" else "hätte gestoppt"} am ${df.format(Date(r.book.stopT))} (Rückgang ${n(r.book.stopDd, 1)} %)", true), full(10))
            if (b.fwd) btns("Notbremse lösen (abschalten)" to { b.o.put("brake", 0).put("braked", false); Bots.save(this, b); Bots.run(this, id) })
        }
        Bots.busy[id]?.let { p.addView(tv(14f, Ui.ACC, "rechnet … $it %", true), full(10)) }
        if (r == null) return
        p.addView(tv(12f, Ui.MUT, "${day.format(Date(r.from))} – ${df.format(Date(r.to))} · ${b.tf} · ${Bots.SIZE[b.size] ?: b.size}"), full(10))
        val d = r.book.bal - b.num("start")
        val cells = listOf(Triple("Ergebnis", Demo.money(d, true), col(d)), Triple("Konto", Demo.money(r.book.bal), Ui.INK), Triple("Rückgang", n(r.book.dd, 1) + " %", Ui.ACC),
            Triple("Trades", "${r.st.n}", Ui.INK), Triple("Treffer", n(r.st.wr, 0) + " %", Ui.INK), Triple("Profit-F.", if (r.st.n > 0) pf(r.st.pf) else "–", if (r.st.pf >= 1) Ui.UP else Ui.DN))
        for (line in cells.chunked(3)) p.addView(LinearLayout(this).apply {
            line.forEachIndexed { i, (t, v, c) -> addView(card().apply { setPadding(dp(10), dp(8), dp(6), dp(8)); addView(tv(11f, Ui.MUT, t)); addView(tv(15f, c, v, true).apply { maxLines = 1 }) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = dp(6) }) }
        }, full(6))
        if (r.st.n in 1 until DemoEngine.GOAL) p.addView(tv(12f, Ui.MUT, "Unter ${DemoEngine.GOAL} Trades ist das nur eine Tendenz."), full(4))
        if (r.st.n > 0) p.addView(LineView(this).apply { values = listOf(b.num("start")) + r.book.trades.map { it.bal }; color = col(d) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(130)).apply { topMargin = dp(6) })
        Sheet.section(p, "Nach Coin")
        for ((k, v) in r.per) line(p, Bots.coin(k), "${v.first} Trades", String.format(Locale.GERMANY, "%+.1f R", v.second), col(v.second))
        for ((k, e) in r.err) line(p, Bots.coin(k), "⚠ $e", "", Ui.DN)
        if (r.open.isNotEmpty()) { Sheet.section(p, "Offen"); for (o in r.open) line(p, "${Bots.coin(o.key)} ${Bots.side(o.long)}", "seit ${df.format(Date(o.t0))}", "@ ${Ui.price(o.e)}", Ui.INK) }
        if (r.st.n > 0) {
            Sheet.section(p, "Letzte Trades")
            for (t in r.book.trades.takeLast(50).reversed()) line(p, "${Bots.coin(t.key)} ${Bots.side(t.long)}", "${df.format(Date(t.t))} · ${t.reason}", String.format(Locale.GERMANY, "%+.1f R · %s", t.r, Demo.money(t.pnl, true)), col(t.pnl))
        }
    }

    private fun line(p: LinearLayout, a: String, m: String, e: String, c: Int) = p.addView(LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(5))
        addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(tv(14f, Ui.INK, a, true)); addView(tv(12f, Ui.MUT, m)) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(tv(14f, c, e, true))
    })

    private fun ask(t: String, m: String, yes: String, act: () -> Unit) {
        AlertDialog.Builder(this, R.style.DayDialog).setTitle(t).setMessage(m).setPositiveButton(yes) { _, _ -> act() }.setNegativeButton("Abbrechen", null).show()
    }

    // ---------- Einrichten ----------
    private fun form(edit: Bots.Bot?) {
        val b = edit?.copy() ?: Bots.create(this)
        Sheet.open(this, if (edit == null) "🤖 Neuer Bot" else "🤖 Bot einstellen", widthDp = 460, solid = true) { p, d ->
            val name = field(p, "Name", b.name, false)
            Sheet.section(p, "Coins")
            val sel = LinkedHashSet(b.coins); val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val all = LinkedHashSet(Bots.favs(this) + b.coins)
            fun coins() {
                grid.removeAllViews()
                for (row in (all.toList() + "+").chunked(4)) grid.addView(LinearLayout(this).apply {
                    for (i in 0 until 4) { val k = row.getOrNull(i); val on = k in sel
                        addView(if (k == null) View(context) else tv(14f, if (on) Ui.BG else Ui.INK, if (k == "+") "＋ Coin" else Bots.coin(k), on).apply {
                            gravity = Gravity.CENTER; maxLines = 1; background = Ui.bg(if (on) Ui.ACC else 0x33000000, dpf(10f), if (on) Ui.ACC else Ui.LINE, 2); setPadding(dp(2), dp(11), dp(2), dp(11))
                            setOnClickListener { if (k == "+") addCoin { c -> all.add(c); sel.add(c); coins() } else { if (!sel.remove(k)) sel.add(k); coins() } }
                        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(5); bottomMargin = dp(5) }) }
                })
            }
            coins(); p.addView(grid)

            fun <T> pick(t: String, vals: List<T>, lbl: (T) -> String, cur: T, set: (T) -> Unit) {
                p.addView(tv(14f, Ui.MUT, t), full(6)); Sheet.chips(p, vals.map(lbl), vals.indexOf(cur)) { set(vals[it]) }
            }
            Sheet.section(p, "Strategie (Trade-Plan)")
            pick("Zeiteinheit", Bots.TF.keys.toList(), { it }, b.tf) { b.tf = it }
            pick("Ziel (Risiko × …)", listOf(2, 3, 4, 5), { "1:$it" }, b.num("crv").toInt()) { b.o.put("crv", it) }
            pick("Mindest-Bewertung der Zone", listOf(1, 2, 3, 4), { "$it ★" }, b.num("minSc").toInt()) { b.o.put("minSc", it) }
            Sheet.toggle(p, "Breakeven", "Stop auf Einstieg ab ⅓ des Ziels", b.flag("be")) { b.o.put("be", it) }
            Sheet.toggle(p, "Teilgewinn", "50 % raus bei ⅔ des Ziels", b.flag("tp1")) { b.o.put("tp1", it) }

            Sheet.section(p, "Geld")
            val nums = LinkedHashMap<String, EditText>()
            fun num(k: String, t: String, into: LinearLayout = p) { nums[k] = field(into, t, n(b.num(k), 4).trimEnd('0').trimEnd(','), true) }
            num("start", "Startkapital $")
            p.addView(tv(14f, Ui.MUT, "Größe je Trade"), full(6))
            val sizes = Bots.SIZE.keys.toList(); val chips = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; p.addView(chips)
            val extra = sizes.associateWith { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; p.addView(this) } }
            num("riskP", "Risiko in % vom Konto", extra.getValue("risk%")); num("risk$", "Max. Verlust $ je Trade", extra.getValue("risk$"))
            num("margin", "Margin $ je Trade", extra.getValue("margin")); num("lev", "Hebel", extra.getValue("margin"))
            fun size(s: String) { b.size = s; for ((k, v) in extra) v.visibility = if (k == s) View.VISIBLE else View.GONE }
            size(b.size.takeIf { it in sizes } ?: "risk%")
            Sheet.chips(chips, Bots.SIZE.values.toList(), sizes.indexOf(b.size)) { size(sizes[it]) }
            num("taker", "Gebühr Markt / Stop %"); num("maker", "Gebühr Limit / Ziel %")
            num("brake", "Notbremse ab Rückgang % (0 = aus)")

            Sheet.section(p, "Zeitraum")
            val span = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            fun spans() {
                span.removeAllViews()
                val k = if (b.fwd) "fwdDays" else "backDays"
                val v = if (b.fwd) listOf(7, 14, 35, 70, 180) else listOf(30, 90, 180, 365, 730)
                Sheet.chips(span, v.map { if (b.fwd && it % 7 == 0) "${it / 7} Wo" else if (it >= 365) "${it / 365} J" else "$it T" }, v.indexOf(b.num(k).toInt())) { b.o.put(k, v[it]) }
                Sheet.note(span, if (b.fwd) "Läuft ab jetzt mit. War das Gerät aus, wird die Zeit nachgerechnet." else "Rechnet die Vergangenheit durch. Lange Zeiträume auf 5m laden viele Daten – am besten im WLAN.")
            }
            Sheet.chips(p, listOf("📜 Backtest", "⏩ Vorwärtstest"), if (b.fwd) 1 else 0) { b.fwd = it == 1; spans() }
            p.addView(span); spans()

            Sheet.button(p, "💾 Speichern & rechnen", true) {
                for ((k, e) in nums) {
                    val v = e.text.toString().replace(',', '.').trim().toDoubleOrNull()
                    if (v == null || v < 0 || v == 0.0 && k !in setOf("taker", "maker", "brake")) {
                        val hidden = extra.any { (s, box) -> s != b.size && box.indexOfChild(e.parent as View) >= 0 }
                        if (hidden) continue
                        toast("Bitte eine gültige Zahl eintragen: ${(e.tag as String)}"); return@button
                    }
                    b.o.put(k, v)
                }
                if (sel.isEmpty()) { toast("Mindestens einen Coin wählen"); return@button }
                b.name = name.text.toString().trim().ifEmpty { "Bot" }; b.coins = sel.toList(); b.o.put("braked", false)
                Bots.save(this, b); d.dismiss(); Bots.run(this, b.id); draw()
            }
            if (edit != null) Sheet.button(p, "🗑 Bot löschen") {
                ask("Bot „${b.name}“ löschen?", "Er verschwindet auf allen Geräten der Sync-Gruppe.", "Löschen") { Bots.delete(this, b.id); d.dismiss(); draw() }
            }
        }
    }

    private fun addCoin(done: (String) -> Unit) {
        val e = EditText(this).apply { hint = "z. B. LINK"; setTextColor(Ui.INK); setHintTextColor(Ui.MUT); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS }
        AlertDialog.Builder(this, R.style.DayDialog).setTitle("Coin hinzufügen").setView(e).setNegativeButton("Abbrechen", null)
            .setPositiveButton("Hinzufügen") { _, _ ->
                val c = e.text.toString().uppercase(Locale.US).filter { it in 'A'..'Z' || it in '0'..'9' }.let { if (it.length > 4) it.removeSuffix("USDT") else it }
                if (c.isNotEmpty()) done(Bots.favs(this).first().substringBefore(':') + ":" + c)
            }.show()
    }

    private fun field(p: LinearLayout, label: String, value: String, number: Boolean): EditText {
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(3), 0, dp(3)) }
        row.addView(tv(14f, Ui.MUT, label), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val e = EditText(this).apply {
            setText(value); tag = label; textSize = 16f; setTextColor(Ui.INK); setSingleLine(); background = Ui.bg(0x33000000, dpf(10f), Ui.LINE, 2); setPadding(dp(10), dp(9), dp(10), dp(9))
            // Komma und Punkt erlauben
            if (number) { keyListener = android.text.method.DigitsKeyListener.getInstance("0123456789.,") }
        }
        row.addView(e, LinearLayout.LayoutParams(dp(150), WRAP_CONTENT)); p.addView(row)
        return e
    }
}
