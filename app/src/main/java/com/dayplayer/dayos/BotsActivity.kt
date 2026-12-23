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
        box.addView(LinearLayout(this).apply {
            listOf<Pair<String, () -> Unit>>("⌨ Befehl einfügen" to { command() }, "📊 Auswertung für Claude kopieren" to { copyFor(null) }).forEachIndexed { i, (t, act) ->
                addView(tv(14f, Ui.INK, t, true).apply { gravity = Gravity.CENTER; background = Ui.bg(0x33000000, dpf(10f), Ui.LINE, 2); setPadding(dp(4), dp(11), dp(4), dp(11)); setOnClickListener { act() } },
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = dp(8) }) }
        }, full())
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

    /** Zahl ohne überflüssige Nullen: 3 → „3“, 2.5 → „2,5“. */
    private fun num(v: Double) = BotCmd.show(v)

    private fun icon(t: String, hint: String, act: () -> Unit) = tv(17f, Ui.INK, t).apply { gravity = Gravity.CENTER; contentDescription = hint; background = Ui.bg(0x33000000, dpf(10f), Ui.LINE, 2); setOnClickListener { act() } }

    private fun botCard(b: Bots.Bot): View = card().apply {
        val r = Bots.res[b.id]; val p = Bots.busy[b.id]
        orientation = LinearLayout.HORIZONTAL
        val l = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(tv(17f, if (b.on) Ui.INK else Ui.MUT, b.name + (if (b.on) "" else " (aus)") + (if ((r?.book?.stopT ?: 0L) > 0) " ⛔" else ""), true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (p != null) top.addView(tv(13f, Ui.ACC, "rechnet … $p %", true))
        else if (r != null) { val d = r.book.bal - b.num("start"); top.addView(tv(16f, col(d), Ui.pct(d / b.num("start") * 100), true)) }
        l.addView(top)
        l.addView(tv(13f, Ui.ACC, BotSig.label(b.sigs) + (if (b.side == "long") " · nur Long" else if (b.side == "short") " · nur Short" else ""), true))
        l.addView(tv(13f, Ui.MUT, "${mode(b)} · ${b.coins.joinToString(", ") { Bots.coin(it) }} · ${b.tf} · 1:${num(b.num("crv"))} · ${BotCmd.risk(b.o)}"))
        if (r != null) {
            l.addView(tv(14f, Ui.INK, if (r.st.n == 0) (if (r.err.isNotEmpty()) "⚠ ${r.err.values.first()}" else if (r.open.isNotEmpty()) "Noch kein Trade beendet" else "Noch kein Trade")
                else "${r.st.n} Trades${if (r.st.n < 30) " (wenig)" else ""} · ${n(r.st.wr, 0)} % Treffer · PF ${pf(r.st.pf)} · Rückgang ${n(r.book.dd, 1)} %").apply { setPadding(0, dp(4), 0, 0) })
            if (r.st.n > 1) l.addView(LineView(context).apply { values = listOf(b.num("start")) + r.book.trades.map { it.bal }; color = col(r.book.bal - b.num("start")) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(56)))
            for (o in r.open.take(3)) l.addView(tv(13f, Ui.ACC, "● Offen: ${Bots.coin(o.key)} ${Bots.side(o.long)} @ ${Ui.price(o.e)}"))
            r.book.trades.lastOrNull()?.let { t -> l.addView(tv(13f, col(t.pnl), "Zuletzt: ${Bots.coin(t.key)} ${Bots.side(t.long)} · ${t.reason} · ${Demo.money(t.pnl, true)}")) }
        }
        addView(l, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL
            for ((i, x) in listOf(icon("✎", "Bearbeiten") { form(b) }, icon("⚙", "Mehr") { more(b) }, icon("🗑", "Löschen") { remove(b) {} }).withIndex()) addView(x, LinearLayout.LayoutParams(dp(42), dp(40)).apply { if (i > 0) topMargin = dp(6) })
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(10) })
        setOnClickListener { show(b.id) }
    }

    private fun remove(b: Bots.Bot, then: () -> Unit) = ask("Bot „${b.name}“ löschen?", "Er verschwindet auf allen Geräten der Sync-Gruppe.", "Löschen") { Bots.delete(this, b.id); then(); draw() }

    /** ⚙ am Bot: alles außer Einstellen und Löschen. */
    private fun more(b: Bots.Bot) {
        val l = ArrayList<Pair<String, () -> Unit>>()
        l.add((if (b.on) "⏸  Ausschalten" else "▶  Einschalten") to { b.on = !b.on; Bots.save(this, b); draw(); if (b.on) Bots.refresh(this) })
        l.add("⟳  Neu rechnen" to { Bots.run(this, b.id) })
        if (b.fwd) l.add("↺  Vorwärtstest neu starten" to { again(b) })
        l.add("⧉  Kopie anlegen" to { val c = b.copy(); c.o.put("id", "b" + System.currentTimeMillis()).put("braked", false); c.o.remove("fwdFrom"); c.name = b.name.take(32) + " Kopie"; Bots.save(this, c); draw(); Bots.refresh(this) })
        l.add("📊  Auswertung für Claude kopieren" to { copyFor(b.id) })
        AlertDialog.Builder(this, R.style.DayDialog).setTitle("🤖 ${b.name}").setItems(l.map { it.first }.toTypedArray()) { _, i -> l[i].second() }.show()
    }
    private fun again(b: Bots.Bot) = ask("Vorwärtstest neu starten?", "Er zählt ab jetzt wieder bei ${Demo.money(b.num("start"))}.", "Neu starten") { Bots.restart(this, b); draw() }

    // ---------- Befehl von Claude ----------
    private fun copyFor(id: String?) {
        getSystemService(android.content.ClipboardManager::class.java)?.setPrimaryClip(android.content.ClipData.newPlainText("DayOS Bots", Bots.forClaude(this, id)))
        toast("📊 Auswertung kopiert. In Claude einfügen, Wunsch dazuschreiben und die Antwort hier unter „Befehl einfügen“ einsetzen.")
    }

    private fun command() {
        Sheet.open(this, "⌨ Bot-Befehl", widthDp = 460, solid = true) { p, d ->
            Sheet.note(p, "1. „Auswertung für Claude kopieren“ antippen, in Claude einfügen und dazuschreiben, was du willst.\n2. Den Befehl aus der Antwort kopieren und hier einfügen.\n3. Vorschau prüfen, übernehmen.")
            val e = EditText(this).apply { hint = "DAYOS-BOTS\n{ … }"; textSize = 13f; typeface = Typeface.MONOSPACE; setTextColor(Ui.INK); setHintTextColor(Ui.MUT); gravity = Gravity.TOP; minLines = 5; maxLines = 9
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS; background = Ui.bg(0x33000000, dpf(10f), Ui.LINE, 2); setPadding(dp(10), dp(10), dp(10), dp(10)) }
            Sheet.button(p, "📋 Aus Zwischenablage einfügen") {
                val t = getSystemService(android.content.ClipboardManager::class.java)?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)
                if (t.isNullOrBlank()) toast("Zwischenablage ist leer") else e.setText(t)
            }
            p.addView(e, full())
            val out = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; p.addView(out)
            fun check() {
                out.removeAllViews(); val t = e.text.toString(); if (t.isBlank()) return
                val r = Bots.parse(this, t)
                if (r.err != null) { out.addView(tv(14f, Ui.DN, "✗ ${r.err}\nEs wird nichts geändert.", true), full(10)); return }
                Sheet.section(out, "Vorschau")
                for (x in r.lines) out.addView(tv(14f, if (x.startsWith("🗑")) Ui.DN else Ui.INK, x).apply { setPadding(0, dp(4), 0, dp(4)) })
                // beim Übernehmen neu prüfen: inzwischen kann ein Sync etwas geändert haben
                Sheet.button(out, "✓ Übernehmen & rechnen", true) { val q = Bots.parse(this, t); if (q.lines != r.lines) { check(); toast("Die Bots haben sich inzwischen geändert – bitte Vorschau noch einmal prüfen.") } else { Bots.apply(this, q); d.dismiss(); draw(); toast("✓ ${q.lines.size} Änderung${if (q.lines.size == 1) "" else "en"} übernommen") } }
            }
            e.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(s: android.text.Editable?) = check() })
        }
    }

    // ---------- Ergebnis ----------
    private fun show(id: String) {
        val b = Bots.load(this).firstOrNull { it.id == id } ?: return
        val sw = resources.configuration.screenWidthDp
        chart = BotChart(this); shown = 50; win = null; pick = null
        Sheet.open(this, "🤖 " + b.name, widthDp = if (sw >= 900) 720 else if (sw >= 700) 620 else 460, solid = true) { p, d ->
            openId = id; openBox = p; detail(id, p)
            d.setOnDismissListener { openId = null; openBox = null; chart = null }
            dlg = d
        }
        if (Bots.res[id] == null) Bots.run(this, id)
    }
    private var dlg: Dialog? = null

    // ---------- Trade-Chart ----------
    private var chart: BotChart? = null
    /** Gewählter Trade („Coin@Einstiegszeit“) bzw. nur Coin („Coin@0“); null = neuester. */
    private var pick: String? = null
    /** Geladener Ausschnitt: Coin|Zeiteinheit, von, bis, Kerzen. */
    private class Win(val key: String, val from: Long, val to: Long, val k: List<Candle>?)
    private var win: Win? = null; private var loading: String? = null
    /** Fehlgeschlagenen Abruf vergessen, damit Antippen neu lädt. */
    private fun retry() { if (win?.k.isNullOrEmpty()) win = null }
    private fun tid(k: String, t: Long) = "$k@$t"

    private fun chartPart(b: Bots.Bot, r: Bots.Res, p: LinearLayout) {
        val v = chart ?: return; val ts = r.book.trades; val ids = ts.map { tid(it.key, it.t0) } + r.open.map { tid(it.key, it.t0) }
        if (pick == null || pick !in ids && !pick!!.endsWith("@0")) pick = ids.lastOrNull() ?: b.coins.firstOrNull { it in r.per }?.let { tid(it, 0) } ?: return
        val i = ids.indexOf(pick); val t = ts.getOrNull(i); val o = if (t == null && i >= 0) r.open.getOrNull(i - ts.size) else null
        val key = pick!!.substringBeforeLast('@'); val step = Bots.TF.getValue(b.tf)
        fun go(j: Int) { pick = ids[j]; retry(); draw() }
        p.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            fun nav(s: String, j: Int) = addView(icon(s, if (s == "◀") "Trade davor" else "Trade danach") { if (j in ids.indices) go(j) }.apply { alpha = if (j in ids.indices) 1f else .3f }, LinearLayout.LayoutParams(dp(46), dp(40)))
            nav("◀", if (i < 0) -1 else i - 1)
            addView(tv(15f, if (t != null) col(t.pnl) else Ui.ACC, when { t != null -> "${Bots.coin(key)} ${Bots.side(t.long)} · ${String.format(Locale.GERMANY, "%+.1f R", t.r)}\nTrade ${i + 1} von ${ids.size}"; o != null -> "${Bots.coin(key)} ${Bots.side(o.long)} · offen\nTrade ${i + 1} von ${ids.size}"; else -> "${Bots.coin(key)} · wartet auf Einstieg" }, true).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            nav("▶", if (i < 0) -1 else i + 1)
        }, full(10))
        p.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, dp(300)).apply { topMargin = dp(6) })
        // Kerzen passend zum Trade; Ausschnitt nur neu laden, wenn der Trade außerhalb liegt
        val t0 = t?.t0 ?: o?.t0 ?: (r.to - 200 * step); val t1 = t?.t ?: r.to; val wk = "$key|${b.tf}"
        val marks = ts.filter { it.key == key }.map { it to BotChart.Mark(it.long, it.e, it.sl, it.tp, it.t0, it.t, it.exit, it.pnl >= 0) } + r.open.filter { it.key == key }.map { it to BotChart.Mark(it.long, it.e, it.sl, it.tp, it.t0, 0L, 0.0, true) }
        val sel = marks.firstOrNull { it.first === t || it.first === o }?.second
        val w = win?.takeIf { it.key == wk && it.from <= t0 - 30 * step && it.to >= t1 }
        if (w != null) { if (w.k.isNullOrEmpty()) v.msg = "Kurse nicht erreichbar – Trade noch einmal antippen" else if (v.tag != "$pick|${ts.size}|${w.to}") { v.tag = "$pick|${ts.size}|${w.to}"; v.show(w.k, marks.map { it.second }, sel) } }
        else {
            val from = t0 - 250 * step; val to = minOf(maxOf(t1 + 120 * step, from + 900 * step), System.currentTimeMillis()); val job = "$wk|$from"
            v.msg = "Lade Kerzen …"; v.tag = null
            if (loading != job) { loading = job; Bots.candles(key, b.tf, from, to) { k -> if (loading == job) { loading = null; win = Win(wk, from, maxOf(to, t1), k); if (chart === v) draw() } } }
        }
        val dt = { x: Long -> df.format(Date(x)) }
        fun facts(vararg l: Pair<String, String>) = l.toList().chunked(4).forEach { row -> p.addView(LinearLayout(this).apply { row.forEach { (a, c) -> addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(tv(11f, Ui.MUT, a)); addView(tv(13f, Ui.INK, c, true).apply { maxLines = 1 }) }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)) } }, full(6)) }
        if (t != null) {
            facts("Einstieg" to Ui.price(t.e), "Stop" to Ui.price(t.sl), "Ziel" to Ui.price(t.tp), "Ausstieg" to Ui.price(t.exit), "Risiko" to Demo.money(t.risk), "Ergebnis" to Demo.money(t.pnl, true), "Dauer" to dur(t.t - t.t0), "Konto danach" to Demo.money(t.bal))
            Sheet.note(p, "${dt(t.t0)}: ${why(b, t.long, t.sc)}\n${dt(t.t)}: " + when (t.reason) { "Ziel" -> "Ziel erreicht."; "Teilgewinn" -> "Hälfte war schon mit Gewinn raus, der Rest ging am Einstieg raus."; "Breakeven" -> "Stop lag schon auf dem Einstieg, Kurs kam zurück → ohne großen Verlust raus."; else -> "Stop-Loss erreicht." })
        } else if (o != null) {
            facts("Einstieg" to Ui.price(o.e), "Stop" to Ui.price(if (o.beOn) o.e else o.sl), "Ziel" to Ui.price(o.tp), "Seit" to dt(o.t0))
            Sheet.note(p, "${why(b, o.long, o.sc)}${if (o.beOn) " Stop liegt schon auf dem Einstieg." else ""}")
        } else Sheet.note(p, "Noch kein Trade. Der Bot wartet auf: ${BotSig.label(b.sigs)}")
    }
    private fun why(b: Bots.Bot, long: Boolean, sc: Int) = if (sc == 0) "Signal ${BotSig.label(b.sigs)} → ${Bots.side(long)} zum Marktpreis der nächsten Kerze."
        else "Kurs lief in die ${if (long) "Kauf" else "Verkauf"}szone (Bewertung $sc von 4)${(b.sigs - "zone").let { if (it.isEmpty()) "" else ", bestätigt durch " + BotSig.label(it) }} → ${Bots.side(long)} per Limit-Order."
    private fun dur(ms: Long): String { val m = ms / 60_000; return if (m < 60) "$m min" else if (m < 2880) "${m / 60} h ${m % 60} min" else "${m / 1440} T ${m / 60 % 24} h" }

    private fun detail(id: String, p: LinearLayout) {
        val b = Bots.load(this).firstOrNull { it.id == id } ?: run { dlg?.dismiss(); return }
        val r = Bots.res[id]; p.removeAllViews()
        fun btns(vararg l: Pair<String, () -> Unit>) = p.addView(LinearLayout(this).apply {
            l.forEachIndexed { i, (t, act) -> addView(tv(14f, Ui.INK, t, true).apply { gravity = Gravity.CENTER; background = Ui.bg(0x33000000, dpf(10f), Ui.LINE, 2); setPadding(dp(4), dp(11), dp(4), dp(11)); setOnClickListener { act() } },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = dp(6) }) }
        }, full(6))
        btns("✎ Bearbeiten" to { dlg?.dismiss(); form(b) }, "⚙ Mehr" to { more(b) }, "🗑 Löschen" to { remove(b) { dlg?.dismiss() } })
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
        Sheet.section(p, "Chart & Trades"); chartPart(b, r, p)
        fun to(x: String) { pick = x; retry(); draw(); chart?.let { c -> c.post { c.requestRectangleOnScreen(android.graphics.Rect(0, -dp(60), c.width, c.height)) } } }
        BotEval.of(b.num("taker") + b.num("maker"), r.book.trades, r.from, r.to)?.let { v ->
            Sheet.section(p, "📊 Auswertung")
            Sheet.note(p, "Welches Ziel hätte wie oft vor dem Stop geklappt? Strich = nötige Quote inkl. Gebühren (Ø ${n(v.fee, 2)} R je Trade). Grün = darüber.")
            p.addView(LinearLayout(this).apply { for (g in v.goal) addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; val c = if (g.hit >= g.need) Ui.UP else Ui.DN
                addView(tv(11f, c, n(g.hit, 0) + " %", true).apply { gravity = Gravity.CENTER }); addView(GoalBar(context, g.hit, g.need, c), LinearLayout.LayoutParams(MATCH_PARENT, dp(80))); addView(tv(11f, Ui.MUT, num(g.r) + " R").apply { gravity = Gravity.CENTER })
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(3) }) }, full(6))
            for ((t, l) in v.sec) { p.addView(tv(12f, Ui.MUT, t, true), full(8)); for (x in l) line(p, x.name, "${x.st.n} Trades${if (x.st.n < 30) " (wenig)" else ""} · ${n(x.st.wr, 0)} % · PF ${pf(x.st.pf)}", String.format(Locale.GERMANY, "Ø %+.2f R", x.st.avg), col(x.st.avg)) }
            btns("📊 Auswertung für Claude kopieren" to { copyFor(id) })
        }
        Sheet.section(p, "Nach Coin · antippen = Chart")
        for ((k, v) in r.per) line(p, Bots.coin(k), "${v.first} Trades", String.format(Locale.GERMANY, "%+.1f R", v.second), col(v.second)) { to(r.book.trades.lastOrNull { it.key == k }?.let { tid(k, it.t0) } ?: r.open.firstOrNull { it.key == k }?.let { tid(k, it.t0) } ?: tid(k, 0)) }
        for ((k, e) in r.err) line(p, Bots.coin(k), "⚠ $e", "", Ui.DN)
        if (r.open.isNotEmpty()) { Sheet.section(p, "Offen"); for (o in r.open) line(p, "${Bots.coin(o.key)} ${Bots.side(o.long)}", "seit ${df.format(Date(o.t0))}", "@ ${Ui.price(o.e)}", Ui.INK) { to(tid(o.key, o.t0)) } }
        if (r.st.n > 0) {
            Sheet.section(p, "Alle Trades · antippen = Chart")
            for (t in r.book.trades.takeLast(shown).reversed()) line(p, "${Bots.coin(t.key)} ${Bots.side(t.long)}", "${df.format(Date(t.t))} · ${t.reason}", String.format(Locale.GERMANY, "%+.1f R · %s", t.r, Demo.money(t.pnl, true)), col(t.pnl)) { to(tid(t.key, t.t0)) }
            if (r.st.n > shown) btns("Ältere Trades zeigen (${r.st.n - shown})" to { shown += 100; draw() })
        }
    }

    private var shown = 50
    private fun line(p: LinearLayout, a: String, m: String, e: String, c: Int, tap: (() -> Unit)? = null) = p.addView(LinearLayout(this).apply {
        if (tap != null) setOnClickListener { tap() }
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
            Sheet.section(p, "Signale · alle gewählten müssen passen")
            val sigs = LinkedHashSet(b.sigs); val sg = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }; p.addView(sg)
            fun signals(info: String?) {
                sg.removeAllViews()
                for ((t, l) in listOf("Einstieg" to BotSig.ALL.filter { it.kind == 0 }, "Filter" to BotSig.ALL.filter { it.kind > 0 })) {
                    sg.addView(tv(14f, Ui.MUT, t), full(6))
                    for (row in l.chunked(3)) sg.addView(LinearLayout(this).apply {
                        for (i in 0 until 3) { val s = row.getOrNull(i); val cur = s?.let { x -> sigs.firstOrNull { it.substringBefore(':') == x.id } }
                            addView(if (s == null) View(context) else tv(13f, if (cur != null) Ui.BG else Ui.INK, BotSig.name(cur ?: s.id), cur != null).apply {
                                gravity = Gravity.CENTER; background = Ui.bg(if (cur != null) Ui.ACC else 0x33000000, dpf(10f), if (cur != null) Ui.ACC else Ui.LINE, 2); setPadding(dp(3), dp(9), dp(3), dp(9))
                                setOnClickListener { if (cur != null) sigs.remove(cur) else sigs.add(s.id); signals("${s.name}: ${s.info}") }
                            }, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginEnd = dp(5); bottomMargin = dp(5) }) }
                    })
                }
                Sheet.note(sg, info ?: "Antippen = an/aus mit Erklärung. Eigene Werte (z. B. RSI 7/25) gehen per Befehl.")
            }
            signals(null)
            pick("Signale dürfen auseinander liegen (Kerzen)", (listOf(1, 2, 3, 5, 8) + b.num("win").toInt()).distinct().sorted(), { "$it" }, b.num("win").toInt()) { b.o.put("win", it) }
            pick("Richtung", listOf("both", "long", "short"), { mapOf("both" to "Beide", "long" to "Nur Long", "short" to "Nur Short").getValue(it) }, b.side) { b.o.put("side", it) }
            pick("Stop (bei Zone: hinter der Zone)", listOf("auto", "atr", "swing"), { mapOf("auto" to "Auto", "atr" to "ATR", "swing" to "Tief / Hoch").getValue(it) }, b.stop) { b.o.put("stop", it) }
            pick("ATR-Faktor (nur Stop über ATR)", (listOf(1.0, 1.5, 2.0, 3.0) + b.num("slX")).distinct().sorted(), { "× ${num(it)}" }, b.num("slX")) { b.o.put("slX", it) }

            Sheet.section(p, "Ziel & Verwaltung")
            pick("Zeiteinheit", Bots.TF.keys.toList(), { it }, b.tf) { b.tf = it }
            pick("Ziel (Risiko × …)", (listOf(2.0, 3.0, 4.0, 5.0) + b.num("crv")).distinct().sorted(), { "1:${num(it)}" }, b.num("crv")) { b.o.put("crv", it) }
            pick("Mindest-Bewertung (nur bei Signal „Zone“)", listOf(1, 2, 3, 4), { "$it ★" }, b.num("minSc").toInt()) { b.o.put("minSc", it) }
            Sheet.toggle(p, "Breakeven", "Stop auf Einstieg ab ⅓ des Ziels", b.flag("be")) { b.o.put("be", it) }
            Sheet.toggle(p, "Teilgewinn", "50 % früher raus = höhere Trefferquote", b.flag("tp1")) { b.o.put("tp1", it) }
            pick("Teilgewinn bei (danach Stop auf Einstieg, wenn Breakeven an)", (listOf(0.0, .35, .5, .75, 1.0) + b.num("tp1R")).distinct().sorted(), { if (it == 0.0) "⅔ Ziel" else "${num(it)} R" }, b.num("tp1R")) { b.o.put("tp1R", it) }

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
                val v = ((if (b.fwd) listOf(7, 14, 35, 70, 180) else listOf(30, 90, 180, 365, 730, 1825)) + b.num(k).toInt()).distinct().sorted()
                Sheet.chips(span, v.map { if (b.fwd && it % 7 == 0) "${it / 7} Wo" else if (it % 365 == 0) "${it / 365} J" else "$it T" }, v.indexOf(b.num(k).toInt())) { b.o.put(k, v[it]) }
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
                BotSig.check(sigs.toList())?.let { toast(it); return@button }; b.sigs = sigs.toList()
                if (sel.isEmpty()) { toast("Mindestens einen Coin wählen"); return@button }
                if (!b.fwd) BotCmd.tooLong(b.tf, b.num("backDays"))?.let { toast(it); return@button }
                b.name = name.text.toString().trim().ifEmpty { "Bot" }; b.coins = sel.toList(); b.o.put("braked", false)
                Bots.save(this, b); d.dismiss(); Bots.run(this, b.id); draw()
            }
            if (edit != null) Sheet.button(p, "🗑 Bot löschen") {
                remove(b) { d.dismiss() }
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

/** Säule der Zielkurve: erreichte Quote, gestrichelt die nötige. */
private class GoalBar(c: android.content.Context, val hit: Double, val need: Double, val color: Int) : View(c) {
    private val p = android.graphics.Paint(1)
    override fun onDraw(c: android.graphics.Canvas) {
        val w = width.toFloat(); val h = height.toFloat(); p.color = 0x1F7F8C9B; c.drawRoundRect(0f, 0f, w, h, 8f, 8f, p)
        p.color = color; p.alpha = 190; c.drawRoundRect(0f, h * (1 - hit.toFloat() / 100), w, h, 8f, 8f, p)
        p.color = Ui.INK; val y = h * (1 - need.toFloat() / 100); val s = w / 5; for (i in 0 until 3) c.drawRect(i * 2 * s, y - 2, i * 2 * s + s, y + 2, p)
    }
}
