package com.dayplayer.dayos

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs

/** Trading-Journal: jeder geplante Trade mit Ergebnis, Fehlern und Notiz. */
object Journal {
    class E(var id: Long, var t: Long, var coin: String, var long: Boolean, var entry: Double, var sl: Double, var tp: Double,
            var risk: Double, var rulesOk: Boolean, var status: Int, var tags: MutableSet<String>, var note: String) {
        // nur Demo-Trades: echtes Ergebnis inkl. Gebühren
        var demo = false; var filled = true; var real: Double? = null; var pnl = 0.0; var exit = 0.0; var tEnd = 0L; var tf = ""; var lev = 0.0; var reason = ""
        /** Felder anderer Geräte (PC: Börse), unverändert durchgereicht. */
        var extra: JSONObject? = null
        /** Ergebnis in R: Gewinn = CRV, Verlust = −1, Breakeven = 0; Demo = tatsächlich erreicht. */
        val r: Double get() = real ?: when (status) {
            1 -> abs(tp - entry) / abs(entry - sl).coerceAtLeast(1e-12)
            -1 -> -1.0
            else -> 0.0
        }
        fun crv() = abs(tp - entry) / abs(entry - sl).coerceAtLeast(1e-12)
    }

    val TAGS = listOf("✓ Nach Plan", "FOMO", "Wiedereinstieg", "Zu groß", "SL verschoben", "Zu früh raus", "Regel gebrochen", "Langeweile")
    val STATUS = mapOf(0 to "offen", 1 to "Gewinn", -1 to "Verlust", 2 to "Breakeven", 3 to "nicht ausgelöst")

    private val KEYS = setOf("id", "t", "coin", "long", "entry", "sl", "tp", "risk", "rulesOk", "status", "tags", "note",
        "demo", "filled", "real", "pnl", "exit", "tEnd", "tf", "lev", "reason")

    private fun p(ctx: Context) = ctx.getSharedPreferences("trading", Context.MODE_PRIVATE)

    fun load(ctx: Context): MutableList<E> {
        val out = ArrayList<E>()
        try {
            val a = JSONArray(p(ctx).getString("journal", "[]"))
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val tg = o.optJSONArray("tags")
                out.add(E(o.getLong("id"), o.getLong("t"), o.getString("coin"), o.getBoolean("long"), o.getDouble("entry"), o.getDouble("sl"),
                    o.getDouble("tp"), o.optDouble("risk", 0.0), o.optBoolean("rulesOk", false), o.optInt("status", 0),
                    (0 until (tg?.length() ?: 0)).map { tg!!.getString(it) }.toMutableSet(), o.optString("note", "")).apply {
                    if (o.optBoolean("demo", false)) {
                        demo = true; filled = o.optBoolean("filled", true); real = if (o.has("real")) o.getDouble("real") else null; pnl = o.optDouble("pnl", 0.0)
                        exit = o.optDouble("exit", 0.0); tEnd = o.optLong("tEnd", 0L); tf = o.optString("tf", ""); lev = o.optDouble("lev", 0.0); reason = o.optString("reason", "")
                    }
                    val x = JSONObject(); for (k in o.keys()) if (k !in KEYS) x.put(k, o.get(k)); if (x.length() > 0) extra = x
                })
            }
        } catch (e: Exception) { }
        return out
    }

    fun save(ctx: Context, l: List<E>) {
        val a = JSONArray()
        for (e in l) a.put(JSONObject(e.extra?.toString() ?: "{}").put("id", e.id).put("t", e.t).put("coin", e.coin).put("long", e.long).put("entry", e.entry)
            .put("sl", e.sl).put("tp", e.tp).put("risk", e.risk).put("rulesOk", e.rulesOk).put("status", e.status)
            .put("tags", JSONArray(e.tags.toList())).put("note", e.note).apply {
                if (e.demo) { put("demo", true).put("filled", e.filled).put("pnl", e.pnl).put("exit", e.exit).put("tEnd", e.tEnd).put("tf", e.tf).put("lev", e.lev).put("reason", e.reason)
                    e.real?.let { put("real", it) } }
            })
        p(ctx).edit().putString("journal", a.toString()).apply()
    }

    /** Einen Eintrag frisch laden, ändern und speichern. */
    fun update(ctx: Context, id: Long, f: (E) -> Unit) { val l = load(ctx); l.firstOrNull { it.id == id }?.let { f(it); save(ctx, l) } }

    fun add(ctx: Context, e: E) { val l = load(ctx); l.add(0, e); save(ctx, l) }

    /** Offenen Trade an echten Kerzen prüfen (5-Minuten, Binance): was kam zuerst – Ziel oder Stop? */
    fun autoCheck(e: E): Int {
        val now = System.currentTimeMillis(); val k = ArrayList<Candle>()
        Binance().pages("Binance:" + e.coin, if (now - e.t > 60 * 86_400_000L) "1h" else "5m", e.t - 300_000, now) { l, _ -> k.addAll(l) }
        return judge(e, k, now)
    }

    /** Ergebnis aus Kerzen ab dem Eintrag. Ein nicht erreichter Einstieg bleibt 7 Tage offen, erst dann gilt er als nicht ausgelöst. */
    fun judge(e: E, k: List<Candle>, now: Long): Int {
        var entered = false
        for (c in k) {
            if (!entered) { if (c.l <= e.entry && c.h >= e.entry) entered = true else continue }
            val hitSl = if (e.long) c.l <= e.sl else c.h >= e.sl
            val hitTp = if (e.long) c.h >= e.tp else c.l <= e.tp
            if (hitSl) return -1
            if (hitTp) return 1
        }
        return if (entered || now - e.t < 7 * 86_400_000L) 0 else 3
    }
}

/** Journal-Ansicht mit Statistik, R-Kurve und Einträgen. */
class JournalActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private lateinit var box: LinearLayout
    private var filter = 0
    private var demo = false
    private val df = SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        demo = intent.getBooleanExtra("demo", false)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(24)) }
        setContentView(withTopBar(ScrollView(this).apply { addView(box) }))
    }

    override fun onResume() { super.onResume(); Ui.immersive(this); Demo.onChange = { build() }; build(); Demo.sync(this) }
    override fun onPause() { super.onPause(); Demo.onChange = null }

    private fun tv(s: Float, c: Int, t: String, bold: Boolean = false) = TextView(this).apply {
        textSize = s; setTextColor(c); text = t; if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; background = Ui.bg(Ui.CARD, dpf(14f), Ui.LINE, 2)
        setPadding(dp(14), dp(10), dp(14), dp(10))
    }

    private fun build() {
        box.removeAllViews()
        val all = Journal.load(this).filter { it.demo == demo }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(tv(24f, Ui.INK, "📒 Trading-Journal", true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(tv(14f, Ui.BG, if (demo) "📊 Analyse" else "⟳ Offene prüfen", true).apply {
            background = Ui.bg(Ui.ACC, dpf(10f)); setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { if (demo) startActivity(android.content.Intent(this@JournalActivity, DemoStatsActivity::class.java)) else checkOpen() }
        })
        box.addView(head)
        val kind = LinearLayout(this); box.addView(kind)
        Sheet.chips(kind, listOf("Echt", "🎮 Demo"), if (demo) 1 else 0) { i -> demo = i == 1; build() }
        box.addView(tv(13f, Ui.MUT, if (demo) "Demo-Trades trägt DayOS selbst ein, Ergebnis inkl. Gebühren. Fehler kannst du antippen." else "Neue Einträge: im Chart „✓ Check“ → „📒 Ins Journal“. Ziel: 50–100 Trades mit gleichen Regeln."))

        val done = all.filter { it.status == 1 || it.status == -1 || it.status == 2 }
        val wins = done.count { it.status == 1 }; val loss = done.count { it.status == -1 }
        val sumR = done.sumOf { it.r }
        val rules = if (all.isEmpty()) 0 else all.count { it.rulesOk && "Regel gebrochen" !in it.tags } * 100 / all.size
        val stats = LinearLayout(this).apply { setPadding(0, dp(10), 0, dp(8)) }
        fun stat(t: String, v: String, c: Int) = stats.addView(card().apply {
            addView(tv(12f, Ui.MUT, t)); addView(tv(22f, c, v, true))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        stat("Trades", "${all.size}", Ui.INK)
        stat("Trefferquote", if (wins + loss > 0) "${wins * 100 / (wins + loss)} %" else "–", if (wins >= loss) Ui.UP else Ui.DN)
        stat("Summe", String.format(Locale.GERMANY, "%+.1f R", sumR), if (sumR >= 0) Ui.UP else Ui.DN)
        stat("Regel-Treue", "$rules %", if (rules >= 80) Ui.UP else Ui.ACC)
        box.addView(stats)
        if (done.size >= 2) {
            var acc = 0.0
            val curve = listOf(0.0) + done.reversed().map { acc += it.r; acc }
            box.addView(card().apply {
                addView(tv(13f, Ui.MUT, "R-Kurve (abgeschlossene Trades, alt → neu)"))
                addView(LineView(this@JournalActivity).apply { values = curve; color = if (acc >= 0) Ui.UP else Ui.DN }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(130)))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        }
        val tagCount = all.flatMap { it.tags }.groupingBy { it }.eachCount().filterKeys { it != "✓ Nach Plan" }
        if (tagCount.isNotEmpty()) box.addView(tv(13f, Ui.ACC, "Häufigste Fehler: " + tagCount.entries.sortedByDescending { it.value }.take(3).joinToString(" · ") { "${it.key} ${it.value}×" }).apply { setPadding(0, 0, 0, dp(8)) })

        val fl = LinearLayout(this)
        box.addView(fl)
        Sheet.chips(fl, listOf("Alle", "Offen", "Abgeschlossen"), filter) { i -> filter = i; build() }
        val shown = when (filter) { 1 -> all.filter { it.status == 0 }; 2 -> all.filter { it.status != 0 }; else -> all }
        if (shown.isEmpty()) box.addView(tv(15f, Ui.MUT, "Noch keine Einträge.").apply { setPadding(0, dp(16), 0, 0) })
        for (e in shown) box.addView(entryView(e), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })
    }

    private fun edit(e: Journal.E, f: (Journal.E) -> Unit) { Journal.update(this, e.id, f); build() }

    private fun entryView(e: Journal.E): View {
        val c = card()
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(tv(17f, if (e.long) Ui.UP else Ui.DN, (if (e.long) "LONG " else "SHORT ") + e.coin, true))
        top.addView(tv(13f, Ui.MUT, "   " + df.format(Date(e.t)) + "   1:" + String.format(Locale.GERMANY, "%.1f", e.crv()) +
            (if (e.risk > 0) String.format(Locale.GERMANY, "   Risiko %.2f $", e.risk) else "") + if (e.rulesOk) "   ✓ Checkliste" else "   ✗ Checkliste"),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val st = if (e.demo && e.status == 0 && !e.filled) "Limit wartet" else if (e.demo && e.status == 1 || e.demo && e.status == -1) e.reason else Journal.STATUS[e.status] ?: ""
        top.addView(tv(14f, when (e.status) { 1 -> Ui.UP; -1 -> Ui.DN; else -> Ui.MUT }, if (e.status == 1 || e.status == -1 || e.status == 2) String.format(Locale.GERMANY, "%s %+.1f R", st, e.r) else st, true))
        c.addView(top)
        c.addView(tv(13f, Ui.INK, "Einstieg ${Ui.price(e.entry)}   SL ${Ui.price(e.sl)}   Ziel ${Ui.price(e.tp)}" +
            (if (e.demo) "\n${e.lev.toInt()}x · ${e.tf}" + (if (e.real != null) "   Ausstieg ${Ui.price(e.exit)}   ${Demo.money(e.pnl, true)}" else "") else "")).apply { setPadding(0, dp(4), 0, dp(4)) })
        val sl = LinearLayout(this); c.addView(sl)
        val codes = listOf(1, -1, 2, 0)
        if (!e.demo) Sheet.chips(sl, listOf("✓ Gewinn", "✗ Verlust", "○ BE", "offen"), codes.indexOf(e.status)) { i -> edit(e) { it.status = codes[i] } }
        val tags = LinearLayout(this).apply { setPadding(0, dp(2), 0, dp(2)) }
        val hs = android.widget.HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(tags) }
        for (t in Journal.TAGS) {
            val on = t in e.tags
            tags.addView(tv(12f, if (on) Ui.BG else Ui.INK, t).apply {
                background = Ui.bg(if (on) (if (t.startsWith("✓")) Ui.UP else Ui.DN) else 0x33000000, dpf(8f), Ui.LINE, 1)
                setPadding(dp(8), dp(5), dp(8), dp(5))
                setOnClickListener { edit(e) { if (t in it.tags) it.tags.remove(t) else it.tags.add(t) } }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(5) })
        }
        c.addView(hs)
        val bottom = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(4), 0, 0) }
        bottom.addView(tv(13f, if (e.note.isEmpty()) Ui.MUT else Ui.INK, if (e.note.isEmpty()) "✎ Notiz hinzufügen" else "✎ " + e.note).apply {
            setOnClickListener {
                val ed = EditText(this@JournalActivity).apply { setText(e.note); setTextColor(Ui.INK); hint = "Was lief gut, was nicht?"; setHintTextColor(Ui.MUT) }
                AlertDialog.Builder(this@JournalActivity, R.style.DayDialog).setTitle("Notiz").setView(ed)
                    .setPositiveButton("Speichern") { _, _ -> edit(e) { it.note = ed.text.toString() } }
                    .setNegativeButton("Abbrechen", null).show()
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (!e.demo || e.status != 0) bottom.addView(tv(16f, Ui.DN, "🗑").apply {
            setPadding(dp(10), dp(4), dp(4), dp(4))
            setOnClickListener {
                AlertDialog.Builder(this@JournalActivity, R.style.DayDialog).setTitle("Eintrag löschen?")
                    .setPositiveButton("Löschen") { _, _ -> Journal.save(this@JournalActivity, Journal.load(this@JournalActivity).filter { it.id != e.id }); build() }
                    .setNegativeButton("Abbrechen", null).show()
            }
        })
        c.addView(bottom)
        return c
    }

    private fun checkOpen() {
        val all = Journal.load(this)
        val open = all.filter { it.status == 0 && !it.demo }
        if (open.isEmpty()) { Toast.makeText(this, "Keine offenen Trades", Toast.LENGTH_SHORT).show(); return }
        Toast.makeText(this, "Prüfe ${open.size} offene Trades an echten Kerzen …", Toast.LENGTH_SHORT).show()
        io.execute {
            var n = 0; val res = HashMap<Long, Int>()
            for (e in open) try { val r = Journal.autoCheck(e); if (r != 0) { res[e.id] = r; n++ } } catch (x: Exception) { }
            // frisch laden: inzwischen gebuchte Demo-Trades oder Änderungen nicht überschreiben
            main.post { if (n > 0) { val l = Journal.load(this); for (e in l) if (e.status == 0) res[e.id]?.let { e.status = it }; Journal.save(this, l) }; build(); Toast.makeText(this, "$n Trades aktualisiert", Toast.LENGTH_SHORT).show() }
        }
    }
}
