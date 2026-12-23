package com.dayplayer.dayos

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.method.DigitsKeyListener
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Demo-Trading mit Spielgeld auf echten Kursen: Konto, Positionen und automatisches Journal.
 * Läuft nur auf dem Gerät, sendet keine Order an eine Börse. Rechenlogik: [DemoEngine].
 */
object Demo {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var busy = false
    private var acc: DemoEngine.Acc? = null
    private var raw: String? = null      // gespeicherter Stand, zu dem acc gehört (Sicherung laden ändert ihn von außen)
    /** Offene Ansicht (Journal/Analyse), die nach einer Änderung neu aufgebaut werden soll. */
    var onChange: (() -> Unit)? = null

    private fun sp(c: Context) = c.getSharedPreferences("demo", Context.MODE_PRIVATE)

    /** Konto laden; null = noch keins angelegt. Nur im Hauptthread benutzen. */
    fun acc(c: Context): DemoEngine.Acc? {
        val s = sp(c).getString("acc", null)
        if (s == null) { acc = null; raw = null; return null }
        if (s == raw) acc?.let { return it }
        return try {
            val o = JSONObject(s); val a = o.getJSONArray("pos")
            DemoEngine.Acc(o.getDouble("start"), o.getDouble("bal"), o.getDouble("taker"), o.getDouble("maker"), (0 until a.length()).map {
                val p = a.getJSONObject(it)
                DemoEngine.Pos(p.getLong("id"), p.getString("ex"), p.getString("coin"), p.getBoolean("long"), p.getDouble("margin"), p.getDouble("lev"),
                    p.getDouble("entry"), p.getDouble("sl"), p.getDouble("tp"), p.getDouble("risk"), p.getBoolean("open"), p.getLong("since")).apply {
                    checked = p.getLong("checked"); fillT = p.getLong("fillT"); fillDur = p.getLong("fillDur"); feeIn = p.getDouble("feeIn"); last = p.getDouble("last")
                    if (p.has("rDist")) rDist = p.getDouble("rDist")
                    realized = p.optDouble("real", 0.0); mg = mgFrom(p.optJSONArray("mg")); filledAt = p.optLong("filledAt", since)
                    val x = JSONObject(); for (k in p.keys()) if (k !in POS_KEYS) x.put(k, p.get(k)); if (x.length() > 0) extra = x
                }
            }.toMutableList()).also { acc = it; raw = s }
        } catch (e: Exception) { null }
    }

    private val POS_KEYS = setOf("id", "ex", "coin", "long", "margin", "lev", "entry", "sl", "tp", "risk", "open", "since", "checked",
        "fillT", "fillDur", "feeIn", "last", "rDist", "real", "mg", "filledAt")

    private fun save(c: Context, a: DemoEngine.Acc) {
        acc = a
        val l = JSONArray()
        for (p in a.pos) l.put(JSONObject(p.extra?.toString() ?: "{}").put("id", p.id).put("ex", p.ex).put("coin", p.coin).put("long", p.long).put("margin", p.margin).put("lev", p.lev)
            .put("entry", p.entry).put("sl", p.sl).put("tp", p.tp).put("risk", p.risk).put("open", p.open).put("since", p.since).put("checked", p.checked)
            .put("fillT", p.fillT).put("fillDur", p.fillDur).put("feeIn", p.feeIn).put("last", p.last)
            .put("rDist", p.rDist).put("real", p.realized).put("mg", mgTo(p.mg)).put("filledAt", p.filledAt))
        raw = JSONObject().put("start", a.start).put("bal", a.bal).put("taker", a.taker).put("maker", a.maker).put("pos", l).toString()
        sp(c).edit().putString("acc", raw).apply()
    }

    // ---------- Trade-Management (Breakeven / Teil-TP / Full-TP bei x R) ----------

    fun mgFrom(a: JSONArray?): MutableList<DemoEngine.Mgmt> = if (a == null) ArrayList() else (0 until a.length()).map {
        val o = a.getJSONObject(it); DemoEngine.Mgmt(o.getDouble("r"), o.getInt("k"), o.optInt("p", 50), o.optBoolean("on", true), o.optBoolean("d", false)) }.toMutableList()
    fun mgTo(l: List<DemoEngine.Mgmt>) = JSONArray().apply { for (m in l) put(JSONObject().put("r", m.r).put("k", m.kind).put("p", m.pct).put("on", m.on).put("d", m.done)) }

    /** Vorlage aus den Einstellungen; Standard: BE bei 1R, 50 % bei 2R, Rest bei 3R. */
    fun mgTemplate(c: Context): MutableList<DemoEngine.Mgmt> =
        sp(c).getString("mg", null)?.let { try { mgFrom(JSONArray(it)) } catch (e: Exception) { null } }
            ?: mutableListOf(DemoEngine.Mgmt(1.0, 0), DemoEngine.Mgmt(2.0, 1, 50), DemoEngine.Mgmt(3.0, 2))
    fun mgOn(c: Context) = sp(c).getBoolean("mgOn", true)
    /** R-Wert der aktiven Full-TP-Regel (wird dann zum Ziel). */
    fun mgFull(c: Context): Double? = if (!mgOn(c)) null else mgTemplate(c).filter { it.on && it.kind == 2 }.minOfOrNull { it.r }

    /** Regeln bearbeiten: an/aus, R-Wert, Art, Anteil; hinzufügen/entfernen. */
    fun mgEditor(a: Activity, changed: () -> Unit) {
        val l = mgTemplate(a)
        fun store() { sp(a).edit().putString("mg", mgTo(l.sortedBy { it.r }).toString()).apply(); changed() }
        Sheet.open(a, "Trade-Management", widthDp = 400, solid = true) { p, _ ->
            fun build() {
                p.removeAllViews()
                Sheet.toggle(p, "Management aktiv", "gilt für neue Demo-Orders", mgOn(a)) { on -> sp(a).edit().putBoolean("mgOn", on).apply(); changed() }
                Sheet.note(p, "Stufen in R (1R = Abstand Einstieg → Stop). Beispiel: 1R Breakeven, 2R Teil-TP 50 %, 3R Full TP.")
                for (m in l.sortedBy { it.r }) {
                    val c = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = Ui.bg(0x33000000, a.dpf(12f), Ui.LINE); setPadding(a.dp(10), a.dp(6), a.dp(10), a.dp(8)) }
                    Sheet.toggle(c, m.label(), null, m.on) { on -> m.on = on; store() }
                    Sheet.chips(c, listOf("Breakeven", "Teil-TP", "Full TP"), m.kind) { i -> m.kind = i; store(); build() }
                    val rf = field(a, c, "bei R", plain(m.r)); onText(rf) { num(rf.text.toString())?.takeIf { it > 0 }?.let { m.r = it; store() } }
                    if (m.kind == 1) { val pf = field(a, c, "Anteil schließen (%)", m.pct.toString()); onText(pf) { num(pf.text.toString())?.let { m.pct = it.toInt().coerceIn(1, 99); store() } } }
                    Sheet.button(c, "🗑 Stufe entfernen") { l.remove(m); store(); build() }
                    p.addView(c, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = a.dp(8) })
                }
                Sheet.button(p, "＋ Stufe hinzufügen") { l.add(DemoEngine.Mgmt((l.maxOfOrNull { it.r } ?: 0.0) + 1, 1, 50)); store(); build() }
            }
            build()
        }
    }

    /** Stop, Ziel oder (bei wartendem Limit) Einstieg im Chart verschoben. which: 0 Einstieg, 1 Stop, 2 Ziel. null = ok, sonst Grund. */
    fun move(c: Context, id: Long, which: Int, v: Double, price: Double): String? {
        val ac = acc(c) ?: return "Kein Demo-Konto"
        val x = ac.pos.firstOrNull { it.id == id } ?: return "Position nicht mehr offen"
        if (which == 0 && x.open) return "Einstieg ist schon ausgeführt"
        val E = if (which == 0) v else x.entry; val S = if (which == 1) v else x.sl; val T = if (which == 2) v else x.tp
        val err = DemoEngine.check(x.long, E, x.lev, if (x.open) price else E, S, T)
        if (err != null) return err
        if (!x.open && which == 0 && (if (x.long) E >= price else E <= price)) return "Limit muss " + (if (x.long) "unter" else "über") + " dem Kurs liegen"
        val worse = which == 1 && DemoEngine.worseSl(x.long, x.sl, S)
        x.entry = E; x.sl = S; x.tp = T
        if (!x.open) { x.rDist = abs(E - S); x.risk = x.rDist / E * x.margin * x.lev; x.last = E }
        else if (x.ex != "CME") { x.since = System.currentTimeMillis(); x.fillT = -1L }
        save(c, ac)
        Journal.update(c, id) { it.entry = E; it.sl = S; it.tp = T; if (x.open && worse) it.tags.add("SL verschoben") }
        return null
    }

    // ---------- Kurse ----------

    private val DUR = linkedMapOf("1m" to 60_000L, "5m" to 300_000L, "15m" to 900_000L, "1h" to 3_600_000L, "4h" to 14_400_000L, "1T" to 86_400_000L)

    /** Alle 1-Minuten-Kerzen ab [from] von Binance (blockweise). */
    private fun binance(futures: Boolean, coin: String, from: Long): List<Candle> {
        val out = ArrayList<Candle>(); var t = from / 60_000 * 60_000
        val base = if (futures) "https://fapi.binance.com/fapi/v1" else "https://api.binance.com/api/v3"
        for (i in 0 until 12) {
            val a = JSONArray(Net.get("$base/klines?symbol=${coin}USDT&interval=1m&startTime=$t&limit=1000"))
            for (j in 0 until a.length()) { val k = a.getJSONArray(j)
                out.add(Candle(k.getLong(0), k.getString(1).toDouble(), k.getString(2).toDouble(), k.getString(3).toDouble(), k.getString(4).toDouble(), 0.0)) }
            if (a.length() < 1000) break
            t = out.last().t + 60_000
        }
        return out
    }

    /** Verlauf seit [from]: möglichst 1-Minuten-Kerzen; war die App lange zu, erst gröbere, der Rest dann wieder fein. */
    private fun bars(ex: String, coin: String, from: Long, depth: Int = 0): List<DemoEngine.Bar> {
        val now = System.currentTimeMillis()
        val bin = ex == "Binance" || ex == "TradFi" || ex == "Binance Futures"
        val cap = when { bin -> 11_000; ex == "OKX" -> 290; ex == "CME" -> 5_000; else -> 690 }
        fun n(tf: String) = ((now - from) / DUR[tf]!!).toInt() + 3
        val tf = if (depth >= 3) "1m" else DUR.keys.firstOrNull { n(it) <= (if (it == "1m") cap else min(cap, 690)) } ?: "1T"
        val dur = DUR[tf]!!
        if (tf == "1m") {
            val cs = if (bin) binance(ex != "Binance", coin, from) else Api.klinesEx(ex, coin, "1m", max(4, min(n("1m"), cap)))
            return cs.filter { it.t + dur > from }.let { l -> l.mapIndexed { i, c -> DemoEngine.Bar(c, dur, i < l.size - 1) } }
        }
        val end = if (ex == "CME") now - 1_200_000 else now        // CME-Kurse kommen ca. 10 Min später
        val co = Api.klinesEx(ex, coin, tf, n(tf)).filter { it.t + dur > from && it.t + dur <= end }.map { DemoEngine.Bar(it, dur, true) }
        return co + bars(ex, coin, if (co.isEmpty()) from else co.last().c.t + dur, if (co.isEmpty()) 3 else depth + 1)
    }

    /** Positionen und Limit-Orders an echten Kerzen prüfen – auch rückwirkend für die Zeit, in der die App zu war. */
    fun sync(ctx: Context, done: (List<String>) -> Unit = {}) {
        val c = ctx.applicationContext
        val a = acc(c)
        if (a == null || a.pos.isEmpty() || busy) { done(emptyList()); return }
        busy = true
        val jobs = a.pos.map { Triple(it.id, it.ex to it.coin, max(it.since, it.checked)) }
        io.execute {
            val res = jobs.map { (id, m, from) -> id to try { bars(m.first, m.second, from) } catch (e: Exception) { emptyList() } }
            main.post {
                busy = false
                val msg = ArrayList<String>()
                val b = acc(c)
                if (b != null) {
                    for ((id, l) in res) {
                        val p = b.pos.firstOrNull { it.id == id } ?: continue
                        val was = p.open
                        val d = try { DemoEngine.run(b, p, l) } catch (e: Exception) { null }
                        if (!was && p.open) {
                            msg.add("${p.coin}: Limit ausgelöst bei ${Ui.price(p.entry)}")
                            Journal.update(c, id) { it.t = p.filledAt; it.filled = true }
                        }
                        if (d != null) { book(c, d); msg.add(text(d)) }
                    }
                    save(c, b)
                }
                done(msg)
                if (msg.isNotEmpty()) onChange?.invoke()
            }
        }
    }

    private fun text(d: DemoEngine.Done) = "Demo ${d.pos.coin}: ${d.reason} · ${money(d.pnl, true)} (${String.format(Locale.GERMANY, "%+.1f R", d.r)})"

    /** Ergebnis ins Journal schreiben. */
    private fun book(c: Context, d: DemoEngine.Done) {
        if (d.status == -1) sp(c).edit().putLong("lastLoss", d.t).apply()
        // Am PC eröffnete Position: hier noch kein Journal-Eintrag → anlegen, damit das Ergebnis nicht verloren geht
        if (Journal.load(c).none { it.id == d.pos.id }) {
            val x = d.pos.extra; val tg = x?.optJSONArray("tags")
            Journal.add(c, Journal.E(d.pos.id, d.pos.filledAt, d.pos.coin, d.pos.long, d.pos.entry, x?.optDouble("sl0", d.pos.sl) ?: d.pos.sl, d.pos.tp, d.pos.risk, false, 0,
                (0 until (tg?.length() ?: 0)).map { tg!!.getString(it) }.toMutableSet(), "").apply {
                demo = true; tf = x?.optString("tf", "") ?: ""; lev = d.pos.lev; extra = JSONObject().put("ex", d.pos.ex) })
        }
        Journal.update(c, d.pos.id) {
            it.status = d.status; it.real = d.r; it.pnl = d.pnl; it.exit = d.exit; it.tEnd = d.t; it.reason = d.reason; it.filled = true
            if (d.reason == "Von Hand" && d.pnl > 0) it.tags.add("Zu früh raus")
            if (it.rulesOk && it.tags.isEmpty()) it.tags.add(DemoEngine.PLAN)
        }
    }

    /** Neue Order. limit = null → zum aktuellen Kurs; tp0 = null → Ziel 3R ab dem echten Einstieg. crvOk = Plan hatte mind. 3:1. Meldet null bei Erfolg, sonst den Grund. */
    private fun order(ctx: Context, ex: String, coin: String, tf: String, long: Boolean, limit: Double?, margin: Double, lev: Double, sl: Double, tp0: Double?,
                      rules: Boolean, crvOk: Boolean, done: (String?) -> Unit) {
        val c = ctx.applicationContext
        io.execute {
            val k = try { Api.klinesEx(ex, coin, "1m", 3).lastOrNull() } catch (e: Exception) { null }
            main.post {
                val a = acc(c)
                if (a == null) { done("Kein Demo-Konto"); return@post }
                if (k == null) { done("Kein Kurs – Internet prüfen"); return@post }
                val px = k.c; val now = System.currentTimeMillis()
                // Limit auf der falschen Seite würde sofort ausgeführt → wie Markt behandeln
                val wait = limit != null && (if (long) limit < px else limit > px)
                val entry = if (wait) limit!! else px
                val full = mgFull(c)
                val tp = tp0 ?: (entry + (entry - sl) * (full ?: 3.0))
                val err = DemoEngine.check(long, entry, lev, entry, sl, tp)
                if (err != null) { done(err); return@post }
                if (margin + margin * lev * a.taker / 100 > a.free) { done("Nicht genug frei: ${money(a.free)}"); return@post }
                val risk = abs(entry - sl) / entry * margin * lev
                val p = DemoEngine.Pos(now, ex, coin, long, margin, lev, entry, sl, tp, risk, false, if (ex == "CME") k.t + 60_000 else now)
                if (mgOn(c)) p.mg = mgTemplate(c).filter { it.on }.map { DemoEngine.Mgmt(it.r, it.kind, it.pct) }.toMutableList()
                val eq = a.equity { it.last }
                a.pos.add(p)
                if (!wait) DemoEngine.fill(a, p, false)
                save(c, a)
                val tags = LinkedHashSet<String>()
                if (now - sp(c).getLong("lastLoss", 0L) < 30 * 60_000) tags.add("Wiedereinstieg")
                if (eq > 0 && risk / eq > 0.02) tags.add("Zu groß")
                val good = rules && crvOk
                if (!good) tags.add("Regel gebrochen")
                Journal.add(c, Journal.E(now, now, coin, long, entry, sl, tp, risk, good, 0, tags, "").apply { demo = true; this.tf = tf; this.lev = lev; filled = !wait })
                done(null)
            }
        }
    }

    // ---------- Trades per Sprache (Google Drive) ----------

    private fun ts(c: Context) = c.getSharedPreferences("trading", Context.MODE_PRIVATE)
    /** ID des freigegebenen Drive-Ordners; liegt bei den Trading-Einstellungen und wandert per Geräte-Sync mit. Leer = aus. */
    fun voiceFolder(c: Context): String = ts(c).getString("voiceFolder", "") ?: ""
    fun setVoiceFolder(c: Context, id: String) { ts(c).edit().putString("voiceFolder", id).apply(); sp(c).edit().remove("voiceMsg").apply(); voiceAt = 0L; voiceLast = 0L }
    fun voiceStatus(c: Context): String = sp(c).getString("voiceMsg", "") ?: ""
    private var voiceAt = 0L
    private var voiceBusy = false
    /** Letzte abgeschlossene Prüfung (ms), 0 = seit dem Start noch keine. */
    var voiceLast = 0L; private set
    fun voiceNow(c: Context, say: (String) -> Unit) { voiceAt = 0L; voiceTick(c, say) }

    /** Alle 10 s aufrufen; schaut höchstens jede Minute in den Ordner. Neue Trades landen im Demo-Konto, say meldet Ergebnis oder Fehler. */
    fun voiceTick(ctx: Context, say: (String) -> Unit) {
        val c = ctx.applicationContext; val folder = voiceFolder(c); val now = System.currentTimeMillis()
        if (folder.isEmpty() || voiceBusy || now - voiceAt < (if (voiceOpen) 10_000 else 60_000)) return
        voiceAt = now; voiceBusy = true
        val seen = (sp(c).getString("voiceSeen", "") ?: "").split(',').filter { it.isNotEmpty() }
        io.execute {
            var err: String? = null
            val res = ArrayList<Triple<String, VoiceTrade.Order?, Any?>>()      // Datei, Auftrag, Kurs bzw. Fehlertext
            val cmds = ArrayList<Pair<String, VoiceTrade.Cmd>>()
            try {
                val html = Net.get("https://drive.google.com/embeddedfolderview?id=$folder")
                if (!html.contains("<title", true) || html.contains("accounts.google.com/v3/signin")) throw RuntimeException("Ordner nicht freigegeben")
                for ((id, name) in VoiceTrade.files(html)) {
                    if (id in seen) continue
                    if (name.startsWith(VoiceTrade.CMD)) {
                        try { VoiceTrade.parseCmd(id, name, now).let { if (now - it.t > 7 * 86_400_000L) res.add(Triple(id, null, null)) else cmds.add(id to it) } }
                        catch (e: VoiceTrade.Bad) { res.add(Triple(id, null, e.message)) }
                        continue
                    }
                    if (!name.startsWith(VoiceTrade.PREFIX)) continue
                    val o = try { VoiceTrade.parse(id, name, now) } catch (e: VoiceTrade.Bad) { res.add(Triple(id, null, e.message)); continue }
                    if (now - o.t > 7 * 86_400_000L) { res.add(Triple(id, null, null)); continue }      // alte Dateien nicht nachholen
                    res.add(Triple(id, o, o.entry ?: try { priceAt(o.ex, o.coin, o.t) } catch (e: Exception) { null }))
                }
            } catch (e: Exception) { err = "Drive: ${e.message}" }
            main.post {
                voiceBusy = false; voiceLast = System.currentTimeMillis()
                val done = ArrayList<String>(); val msg = ArrayList<String>(); voiceOpen = false
                for ((id, o, x) in res.sortedBy { it.second?.t ?: 0L }) {
                    if (o == null) { done.add(id); if (x != null) msg.add("✗ Sprachbefehl: $x"); continue }
                    if (voiceKnown(c, o.id)) { done.add(id); continue }
                    // Konto oder Kurs fehlt → Datei bleibt offen, nächste Minute neuer Versuch
                    if (acc(c) == null) { err = "Erst ein Demo-Konto anlegen"; continue }
                    if (x == null) { err = "Kein Kurs für ${o.coin} (${o.ex})"; continue }
                    if (o.id.toString() in voiceNo(c)) { done.add(id); continue }
                    // Unter 3:1 → erst fragen, dann eintragen (schon beendete Trades werden nur markiert)
                    val pl = VoiceTrade.plan(o, x as Double, mgFull(c) ?: 3.0)
                    if (o.exit == null && !pl.ok && DemoEngine.check(o.long, pl.entry, o.lev ?: 1.0, pl.entry, o.sl, pl.tp) == null) {
                        voiceOpen = true; err = "Antwort offen: ${o.coin} unter 3:1"; voiceAskTrade(c, id, o, x, pl, say); continue
                    }
                    val e = voicePlace(c, o, x)
                    done.add(id)
                    msg.add(if (e == null) "✓ Demo-${if (o.long) "Long" else "Short"} ${o.coin} eingetragen" else "✗ ${o.coin}: $e")
                }
                val time = java.text.SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY).format(java.util.Date())
                val ed = sp(c).edit()
                if (done.isNotEmpty()) ed.putString("voiceSeen", (seen + done).takeLast(500).joinToString(","))
                val st = err?.let { "✗ $it" } ?: msg.lastOrNull()
                if (st != null) ed.putString("voiceMsg", "$time · $st") else if (voiceStatus(c).let { it.isEmpty() || "✗ Drive" in it || "✗ Kein Kurs" in it || "✗ Erst" in it || "✗ Antwort" in it }) ed.putString("voiceMsg", "$time · ✓ verbunden")
                ed.apply()
                msg.forEach(say)
                // Befehle erst, wenn keine Rückfrage zu einem neuen Trade offen ist (er könnte gemeint sein)
                if (cmds.isNotEmpty() && acc(c) != null && !voiceOpen) { voiceBusy = true; voiceCmds(c, cmds.sortedBy { it.second.t }, say) }
                if (msg.any { it.startsWith("✓") }) { onChange?.invoke(); sync(c) { l -> l.forEach(say) } }
            }
        }
    }

    private var voiceOpen = false                       // eine Rückfrage wartet auf Antwort
    private var voiceDlg: Pair<Activity, AlertDialog>? = null
    private val voiceNoted = HashSet<Long>()
    /** Abgelehnte Trades; liegt bei den Trading-Einstellungen, damit andere Geräte nicht nochmal fragen. */
    private fun voiceNo(c: Context) = (ts(c).getString("voiceNo", "") ?: "").split(',').filter { it.isNotEmpty() }

    private fun voiceStamp(c: Context, file: String?, text: String) {
        val ed = sp(c).edit().putString("voiceMsg", java.text.SimpleDateFormat("dd.MM. HH:mm", Locale.GERMANY).format(java.util.Date()) + " · " + text)
        if (file != null) ed.putString("voiceSeen", ((sp(c).getString("voiceSeen", "") ?: "").split(',').filter { it.isNotEmpty() } + file).takeLast(500).joinToString(","))
        ed.apply()
    }
    /** Auf allen Geräten als erledigt merken (Trade abgelehnt oder Befehl ausgeführt). */
    private fun voiceSettled(c: Context, id: Long) { ts(c).edit().putString("voiceNo", (voiceNo(c) + id.toString()).takeLast(100).joinToString(",")).apply() }

    private fun voiceAskTrade(c: Context, file: String, o: VoiceTrade.Order, px: Double, pl: VoiceTrade.Plan, say: (String) -> Unit) {
        val crv = String.format(Locale.GERMANY, "1:%.1f", pl.crv); val dir = if (o.long) "Long" else "Short"
        voiceAsk(c, file, o.id, "${o.coin}-$dir unter 3:1 ($crv)", "Demo-$dir ${o.coin}\nEinstieg ${Ui.price(pl.entry)} · Stop ${Ui.price(o.sl)} · Ziel ${Ui.price(pl.tp)}\n\nCRV nur $crv. " +
            "Für 3:1 müsste das Ziel bei ${Ui.price(pl.tp3)} liegen.\n\nDer Trade ist noch nicht eingetragen.", "Nicht eintragen", "Trotzdem eintragen", "${o.coin} nicht eingetragen (unter 3:1)", say) {
            val e = if (voiceKnown(c, o.id)) null else voicePlace(c, o, px)
            if (e == null) "✓ Demo-$dir ${o.coin} eingetragen" else "✗ ${o.coin}: $e"
        }
    }

    /** Rückfrage bei Regelbruch; ist DayOS nicht offen, kommt eine Meldung und die Frage beim nächsten Öffnen. */
    private fun voiceAsk(c: Context, file: String, id: Long, head: String, text: String, no: String, yes: String, noMsg: String, say: (String) -> Unit, act: () -> String) {
        voiceDlg?.let { (a, d) -> if (d.isShowing && !a.isDestroyed) return }
        val a = App.resumed
        if (a == null || a is ScreensaverActivity) {
            if (voiceNoted.add(id)) Updater.notify(c, "⚠ $head", "Tippen zum Entscheiden", false, 43)
            return
        }
        fun finish(t: String) { voiceStamp(c, file, t); voiceAt = 0L; say(t) }
        val d = AlertDialog.Builder(a, R.style.DayDialog).setTitle("⚠ Unter deiner 3:1-Regel").setCancelable(false).setMessage(text)
            .setPositiveButton(no) { _, _ -> voiceSettled(c, id); finish(noMsg) }
            .setNegativeButton(yes) { _, _ -> finish(act()); onChange?.invoke(); sync(c) { l -> l.forEach(say) } }.create()
        voiceDlg = a to d
        d.show()
    }

    // ---------- Befehle: schließen, Stop/Ziel/Limit ändern ----------

    private fun voiceCmds(c: Context, l: List<Pair<String, VoiceTrade.Cmd>>, say: (String) -> Unit) {
        val head = l.firstOrNull()
        if (head == null) { voiceBusy = false; onChange?.invoke(); sync(c) { m -> m.forEach(say) }; return }
        val (file, k) = head
        fun next() = voiceCmds(c, l.drop(1), say)
        fun end(t: String) { voiceStamp(c, file, t); say(t); next() }
        if (k.id.toString() in voiceNo(c)) { sp(c).edit().putString("voiceSeen", (sp(c).getString("voiceSeen", "") ?: "") + ",$file").apply(); next(); return }
        val a = acc(c) ?: run { voiceBusy = false; return }
        val ps = try { VoiceTrade.pick(k, a.pos) } catch (e: VoiceTrade.Bad) { end("✗ ${e.message}"); return }
        val jobs = ps.map { listOf(it.id, it.ex, it.coin, max(it.since, it.checked)) }
        io.execute {
            // Erst bis zur Ansage nachrechnen (Stop oder Ziel könnten vorher erreicht sein), dann zum Kurs von da ausführen
            val res = jobs.map { j -> val ex = j[1] as String; val coin = j[2] as String; val from = j[3] as Long
                Triple(j[0] as Long, try { priceAt(ex, coin, k.t) } catch (e: Exception) { null },
                    if (from >= k.t) emptyList() else try { bars(ex, coin, from).filter { it.c.t + it.dur <= k.t } } catch (e: Exception) { null }) }
            main.post {
                val b = acc(c)
                if (b == null || res.any { it.second == null || it.third == null }) {
                    voiceStamp(c, null, "✗ Kein Kurs für ${k.coin ?: "alle Coins"} – neuer Versuch"); voiceBusy = false; return@post
                }
                val out = ArrayList<String>()
                for ((id, px, br) in res) {
                    val p = b.pos.firstOrNull { it.id == id } ?: continue
                    val was = p.open
                    val d = DemoEngine.run(b, p, br!!)
                    if (!was && p.open) Journal.update(c, id) { it.t = p.filledAt; it.filled = true }
                    if (d != null) { save(c, b); book(c, d); out.add("${p.coin} war schon raus: ${text(d)}"); continue }
                    if (!k.close) {
                        val E = k.limit ?: p.entry; val S = if (k.be) p.entry else k.sl ?: p.sl; val T = k.tp ?: p.tp
                        if (voiceCheck(p, k, E, S, T, px!!) == null && VoiceTrade.breaks(p, E, S, T)) {
                            save(c, b); voiceOpen = true; voiceBusy = false
                            voiceStamp(c, null, "✗ Antwort offen: ${p.coin} unter 3:1")
                            val risk = if (!p.open || DemoEngine.worseSl(p.long, p.sl, S)) abs(E - S) else p.rDist
                            val crv = String.format(Locale.GERMANY, "1:%.1f", abs(T - E) / risk)
                            voiceAsk(c, file, k.id, "${p.coin}: Änderung unter 3:1 ($crv)", "${p.coin} ${if (p.long) "Long" else "Short"}\nEinstieg ${Ui.price(E)}\nStop ${Ui.price(p.sl)} → ${Ui.price(S)}\nZiel ${Ui.price(p.tp)} → ${Ui.price(T)}\n\n" +
                                "CRV dann nur $crv. Noch ist nichts geändert.", "Nicht ändern", "Trotzdem ändern", "${p.coin} nicht geändert (unter 3:1)", say) {
                                voiceSettled(c, k.id); voiceApply(c, id, k, px)
                            }
                            return@post
                        }
                    }
                    save(c, b); out.add(voiceApply(c, id, k, px!!))
                }
                voiceSettled(c, k.id)
                end(out.joinToString("\n").ifEmpty { "✗ Trade nicht mehr offen" })
            }
        }
    }

    private fun voiceCheck(p: DemoEngine.Pos, k: VoiceTrade.Cmd, E: Double, S: Double, T: Double, px: Double): String? = when {
        k.limit != null && p.open -> "Einstieg ist schon ausgeführt"
        k.be && !p.open -> "Limit wartet noch, Breakeven geht erst nach dem Einstieg"
        k.limit != null && (if (p.long) E >= px else E <= px) -> "Limit muss " + (if (p.long) "unter" else "über") + " dem Kurs liegen"
        else -> DemoEngine.check(p.long, E, p.lev, if (p.open) px else E, S, T)
    }

    /** Befehl auf eine Position anwenden; liefert die Meldung. */
    private fun voiceApply(c: Context, id: Long, k: VoiceTrade.Cmd, px: Double): String {
        val a = acc(c) ?: return "✗ Kein Demo-Konto"
        val p = a.pos.firstOrNull { it.id == id } ?: return "✗ Trade nicht mehr offen"
        if (k.close) {
            if (!p.open) {
                if (k.part != null) return "✗ ${p.coin}: Limit wartet noch, Teil schließen geht nicht"
                a.pos.remove(p); save(c, a); Journal.update(c, id) { it.status = 3; it.tEnd = k.t; it.reason = "Limit gelöscht" }
                return "✓ ${p.coin}: Limit gelöscht"
            }
            if (k.part != null) { DemoEngine.partial(a, p, px, k.part); save(c, a); return "✓ ${p.coin}: ${k.part} % geschlossen bei ${Ui.price(px)}" }
            val d = DemoEngine.close(a, p, px, false, "Von Hand", max(k.t, p.filledAt)); save(c, a); book(c, d)
            return "✓ ${text(d)}"
        }
        val E = k.limit ?: p.entry; val S = if (k.be) p.entry else k.sl ?: p.sl; val T = k.tp ?: p.tp
        voiceCheck(p, k, E, S, T, px)?.let { return "✗ ${p.coin}: $it" }
        val worse = p.open && DemoEngine.worseSl(p.long, p.sl, S); val bad = VoiceTrade.breaks(p, E, S, T)
        p.entry = E; p.sl = S; p.tp = T
        if (!p.open) { p.rDist = abs(E - S); p.risk = p.rDist / E * p.margin * p.lev; p.last = E }
        if (p.ex != "CME") { p.since = max(k.t, p.since); p.fillT = -1L }      // neue Marken gelten ab der Ansage
        save(c, a)
        Journal.update(c, id) { it.entry = E; it.sl = S; it.tp = T; if (!p.open) it.risk = p.risk
            if (worse) it.tags.add("SL verschoben"); if (bad) { it.tags.add("Regel gebrochen"); it.rulesOk = false } }
        return "✓ ${p.coin}: " + listOfNotNull(k.limit?.let { "Limit ${Ui.price(it)}" }, if (k.be) "Stop auf Einstieg" else k.sl?.let { "Stop ${Ui.price(it)}" }, k.tp?.let { "Ziel ${Ui.price(it)}" }).joinToString(" · ")
    }

    /** Schon eingetragen (auch von einem anderen Gerät) oder im Journal gelöscht? */
    private fun voiceKnown(c: Context, id: Long) = acc(c)?.pos?.any { it.id == id } == true || Journal.load(c).any { it.id == id } ||
        try { JSONObject(c.getSharedPreferences("sync", Context.MODE_PRIVATE).getString("jdel", "{}") ?: "{}").has(id.toString()) } catch (e: Exception) { false }

    /** Kurs zur Zeit t aus der 1-Minuten-Kerze; null = (noch) keiner. */
    private fun priceAt(ex: String, coin: String, t: Long): Double? {
        if (ex == "Binance" || ex == "TradFi" || ex == "Binance Futures") return binance(ex != "Binance", coin, t).firstOrNull()?.takeIf { it.t <= t }?.c
        val n = ((System.currentTimeMillis() - t) / 60_000).toInt() + 5
        return Api.klinesEx(ex, coin, "1m", min(n, 1000)).lastOrNull { it.t <= t }?.takeIf { t - it.t < if (ex == "CME") 1_800_000 else 120_000 }?.c
    }

    /** Auftrag ins Demo-Konto. Gerechnet ab der Zeit, zu der er angesagt wurde – die Verzögerung über Drive ändert das Ergebnis nicht. */
    private fun voicePlace(c: Context, o: VoiceTrade.Order, px: Double): String? {
        val a = acc(c) ?: return "Kein Demo-Konto"
        val pl = VoiceTrade.plan(o, px, mgFull(c) ?: 3.0)
        val wait = pl.wait; val E = pl.entry; val T = pl.tp
        val lev = o.lev ?: sp(c).getInt("lev", 10).toDouble()
        DemoEngine.check(o.long, E, lev, E, o.sl, T)?.let { return it }
        val size = o.size ?: sp(c).getFloat("margin", 0f).toDouble().takeIf { it > 0 } ?: (a.start * 0.1)
        val M = when (o.unit) { 1 -> a.bal * size / 100; 2 -> a.bal * size / 100 / (abs(E - o.sl) / E * lev); else -> size }
        if (M + M * lev * a.taker / 100 > a.free) return "Nicht genug frei: ${money(a.free)}"
        val risk = abs(E - o.sl) / E * M * lev
        val eq = a.equity { it.last }
        val p = DemoEngine.Pos(o.id, o.ex, o.coin, o.long, M, lev, E, o.sl, T, risk, false, o.t)
        if (mgOn(c)) p.mg = mgTemplate(c).filter { it.on }.map { DemoEngine.Mgmt(it.r, it.kind, it.pct) }.toMutableList()
        a.pos.add(p)
        if (!wait) DemoEngine.fill(a, p, false)
        val tags = LinkedHashSet<String>()
        if (o.t - sp(c).getLong("lastLoss", 0L) in 0 until 30 * 60_000L) tags.add("Wiedereinstieg")
        if (eq > 0 && risk / eq > 0.02) tags.add("Zu groß")
        val crvOk = pl.ok
        if (o.rules == false || !crvOk) tags.add("Regel gebrochen")
        Journal.add(c, Journal.E(o.id, o.t, o.coin, o.long, E, o.sl, T, risk, o.rules == true && crvOk, 0, tags, "🎙 per Sprache").apply { demo = true; tf = o.tf; this.lev = lev; filled = !wait })
        if (o.exit != null && o.tExit != null) { val d = DemoEngine.close(a, p, o.exit, false, "Nachgetragen", o.tExit); save(c, a); book(c, d) } else save(c, a)
        return null
    }

    // ---------- Anzeige ----------

    fun money(v: Double, sign: Boolean = false) = String.format(Locale.GERMANY, if (sign) "%+,.${dec(v)}f $" else "%,.${dec(v)}f $", v)
    private fun dec(v: Double) = if (v != 0.0 && abs(v) < 1) 3 else 2
    private fun num(s: String) = s.replace(',', '.').trim().toDoubleOrNull()
    private fun plain(v: Double): String {
        val d = when { v >= 1000 -> 2; v >= 1 -> 4; v >= 0.001 -> 6; else -> 10 }
        return String.format(Locale.US, "%.${d}f", v).trimEnd('0').trimEnd('.').replace('.', ',')
    }
    private fun toast(a: Context, t: String) = Toast.makeText(a, t, Toast.LENGTH_LONG).show()

    private fun tv(a: Activity, s: Float, c: Int, t: String, bold: Boolean = false) = TextView(a).apply { textSize = s; setTextColor(c); text = t; if (bold) typeface = Typeface.DEFAULT_BOLD }

    private fun field(a: Activity, p: LinearLayout, label: String, value: String, hint: String = ""): EditText {
        val row = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, a.dp(2), 0, a.dp(2)) }
        row.addView(tv(a, 14f, Ui.MUT, label), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val e = EditText(a).apply {
            keyListener = DigitsKeyListener.getInstance("0123456789.,")
            setRawInputType(InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
            this.hint = hint; textSize = 16f; setTextColor(Ui.INK); setHintTextColor(Ui.MUT); gravity = Gravity.END; setSelectAllOnFocus(true); setSingleLine()
            background = Ui.bg(0x33000000, a.dpf(8f), Ui.LINE, 1); setPadding(a.dp(10), a.dp(6), a.dp(10), a.dp(6)); setText(value)
        }
        row.addView(e, LinearLayout.LayoutParams(a.dp(150), WRAP_CONTENT))
        p.addView(row)
        return e
    }

    /** Feld für Datum/Uhrzeit (TT.MM.JJJJ HH:MM). */
    private fun tfield(a: Activity, p: LinearLayout, label: String, value: String): EditText = field(a, p, label, value, "TT.MM.JJJJ HH:MM").apply {
        keyListener = DigitsKeyListener.getInstance("0123456789.: "); setRawInputType(InputType.TYPE_CLASS_DATETIME)
    }

    /** 📜 Vergangenen Trade eintragen. Mit Ausstieg → sofort abgeschlossen; ohne → läuft ab Einstieg weiter (sync rechnet nach). Meldet null bei Erfolg. */
    private fun retroSave(c: Activity, ex: String, coin: String, tf: String, long: Boolean, t0: Long?, E: Double?, S: Double, T: Double, M: Double, lev: Double,
                          hasExit: Boolean, tx: Long?, X: Double?, rules: Boolean): String? {
        val a = acc(c) ?: return "Kein Demo-Konto"
        val now = System.currentTimeMillis()
        if (t0 == null) return "Einstiegszeit als TT.MM.JJJJ HH:MM eintragen"
        if (t0 >= now) return "Einstiegszeit muss in der Vergangenheit liegen"
        if (E == null || E <= 0) return "Einstiegspreis eintragen"
        DemoEngine.check(long, E, lev, E, S, T)?.let { return it }
        if (hasExit || X != null) {
            if (tx == null || X == null || X <= 0) return "Für den Ausstieg Zeit und Preis eintragen (oder beides leer)"
            if (tx <= t0) return "Ausstieg muss nach dem Einstieg liegen"
            if (tx > now) return "Ausstieg darf nicht in der Zukunft liegen"
        }
        if (M + M * lev * a.taker / 100 > a.free) return "Nicht genug frei: ${money(a.free)}"
        val risk = abs(E - S) / E * M * lev
        val p = DemoEngine.Pos(now, ex, coin, long, M, lev, E, S, T, risk, false, t0)
        if (mgOn(c)) p.mg = mgTemplate(c).filter { it.on }.map { DemoEngine.Mgmt(it.r, it.kind, it.pct) }.toMutableList()
        a.pos.add(p); DemoEngine.fill(a, p, false); p.filledAt = t0
        Journal.add(c, Journal.E(now, t0, coin, long, E, S, T, risk, rules, 0, linkedSetOf("Nachgetragen"), "").apply { demo = true; this.tf = tf; this.lev = lev; filled = true })
        if (X != null && tx != null) { val d = DemoEngine.close(a, p, X, false, "Nachgetragen", tx); save(c, a); book(c, d) } else save(c, a)
        return null
    }

    private fun onText(e: EditText, f: () -> Unit) = e.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
        override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
        override fun afterTextChanged(s: Editable?) = f()
    })

    fun openChart(a: Activity) = a.startActivity(Intent(a, TradingActivity::class.java).putExtra("demo", true))

    /** Menü der Kachel „Demo-Trading“. */
    fun menu(a: Activity) {
        val ac = acc(a)
        Sheet.open(a, "🎮 Demo-Trading", side = false, widthDp = 420, solid = true) { p, d ->
            Sheet.note(p, if (ac == null) "Spielgeld auf echten Kursen. Nichts davon geht an eine Börse."
                else "Konto ${money(ac.equity { it.last })} (Start ${money(ac.start)}) · ${ac.pos.count { it.open }} offen · ${ac.pos.count { !it.open }} Limit")
            for ((t, act) in listOf<Pair<String, () -> Unit>>(
                "📈   Trading\nChart mit Long und Short" to { openChart(a) },
                "🤖   Bots\neinrichten, Backtest, Vorwärtstest" to { a.startActivity(Intent(a, BotsActivity::class.java)) },
                "📊   Analyse\nbeste Uhrzeit, Fehler, Verlauf" to { a.startActivity(Intent(a, DemoStatsActivity::class.java)) },
                "📒   Journal\nalle Demo-Trades" to { a.startActivity(Intent(a, JournalActivity::class.java).putExtra("demo", true)) })) {
                p.addView(tv(a, 16f, Ui.INK, t).apply {
                    setPadding(a.dp(16), a.dp(14), a.dp(16), a.dp(14)); background = Ui.bg(0x33000000, a.dpf(12f), Ui.LINE)
                    setOnClickListener { d.dismiss(); act() }
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = a.dp(6) })
            }
        }
    }

    /** Konto anlegen, Gebühren ändern oder neu starten. */
    fun account(a: Activity, changed: () -> Unit) {
        val cur = acc(a)
        Sheet.open(a, if (cur == null) "🎮 Demo-Konto anlegen" else "🎮 Demo-Konto", side = false, widthDp = 400, solid = true) { p, d ->
            if (cur != null) Sheet.note(p, "Stand ${money(cur.equity { it.last })} · Start ${money(cur.start)} · frei ${money(cur.free)}")
            val st = field(a, p, "Kontogröße ($)", plain(cur?.start ?: 10.0))
            val tk = field(a, p, "Gebühr Markt / Stop (%)", plain(cur?.taker ?: 0.05))
            val mk = field(a, p, "Gebühr Limit / Ziel (%)", plain(cur?.maker ?: 0.02))
            Sheet.note(p, "Gebühren wie an der Börse, sonst sieht die Demo zu gut aus. Funding wird nicht mitgerechnet.")
            fun fees(x: DemoEngine.Acc) { x.taker = (num(tk.text.toString()) ?: 0.05).coerceIn(0.0, 1.0); x.maker = (num(mk.text.toString()) ?: 0.02).coerceIn(0.0, 1.0) }
            fun start() {
                val v = num(st.text.toString())
                if (v == null || v <= 0) { toast(a, "Kontogröße eintragen"); return }
                save(a, DemoEngine.Acc(v, v).also { fees(it) }); d.dismiss(); changed()
            }
            if (cur == null) Sheet.button(p, "Konto starten", true) { start() }
            else {
                Sheet.button(p, "Gebühren speichern", true) { acc(a)?.let { fees(it); save(a, it) }; d.dismiss(); changed() }
                Sheet.button(p, "↺ Neu starten mit dieser Kontogröße") {
                    if (acc(a)?.pos?.isNotEmpty() == true) { toast(a, "Erst offene Positionen und Limits schließen"); return@button }
                    AlertDialog.Builder(a, R.style.DayDialog).setTitle("Demo-Konto neu starten?").setMessage("Der Kontostand wird zurückgesetzt. Journal und Analyse bleiben.")
                        .setPositiveButton("Neu starten") { _, _ -> start() }.setNegativeButton("Abbrechen", null).show()
                }
            }
        }
    }

    /** Order-Fenster. Einstieg, Stop und Ziel kommen aus einer angetippten Long/Short-Zeichnung, sonst 1 % Stop und 3R Ziel. */
    fun ticket(a: Activity, ex: String, coin: String, tf: String, long: Boolean, price: Double, dr: Drawing?, changed: () -> Unit) {
        val ac = acc(a) ?: return account(a) { changed(); ticket(a, ex, coin, tf, long, price, dr, changed) }
        val s = sp(a)
        val dir = if (long) 1 else -1
        val use = dr != null && dr.pts.size >= 2 && dr.type == (if (long) "long" else "short")
        val e0 = if (use) dr!!.pts[0].second else price
        var isLimit = use && (if (long) e0 < price * 0.9995 else e0 > price * 1.0005)
        val sl0 = if (use) dr!!.pts[1].second else price * (1 - dir * 0.01)
        val tp0 = if (use && dr!!.pts.size >= 3) dr.pts[2].second else e0 + (e0 - sl0) * 3
        var lev = s.getInt("lev", 10)
        var ok = false
        var own = use && dr!!.pts.size >= 3        // Ziel von Hand gesetzt → nicht mehr automatisch 3R
        var auto = false
        Sheet.open(a, (if (long) "▲ Demo-Long · " else "▼ Demo-Short · ") + coin, widthDp = 400, solid = true) { p, d ->
            var calc: () -> Unit = {}
            val lim = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            fun showLim() { lim.visibility = if (isLimit) android.view.View.VISIBLE else android.view.View.GONE }
            var retro = false
            val rbox = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; visibility = android.view.View.GONE }
            Sheet.chips(p, listOf("Markt (jetzt)", "Limit-Order", "📜 Nachtragen"), if (isLimit) 1 else 0) { i -> isLimit = i == 1; retro = i == 2; showLim(); rbox.visibility = if (retro) android.view.View.VISIBLE else android.view.View.GONE; calc() }
            p.addView(lim); showLim()
            p.addView(rbox)
            val ent = field(a, lim, "Limit-Preis", plain(e0))
            // 📜 Trade nachtragen: Einstieg (und optional Ausstieg) in der Vergangenheit
            val dfm = java.text.SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY)
            Sheet.note(rbox, "Vergangenen Trade eintragen. Ohne Ausstieg läuft er ab dem Einstieg weiter – Stop/Ziel werden mit echten Kerzen nachgerechnet.")
            val rT = tfield(a, rbox, "Einstieg Zeit", dfm.format(java.util.Date(System.currentTimeMillis() - 3_600_000L)))
            val rE = field(a, rbox, "Einstieg Preis", plain(e0))
            val rXT = tfield(a, rbox, "Ausstieg Zeit (optional)", "")
            val rX = field(a, rbox, "Ausstieg Preis (optional)", "")
            fun pt(e: EditText): Long? = try { dfm.parse(e.text.toString().trim())?.time } catch (x: Exception) { null }
            Sheet.button(rbox, "⟳ Kurs zur Einstiegszeit holen") {
                val t0 = pt(rT) ?: run { toast(a, "Zeit als TT.MM.JJJJ HH:MM eintragen"); return@button }
                io.execute {
                    val k = try {
                        if (ex == "Binance" || ex == "Binance Futures" || ex == "TradFi") binance(ex != "Binance", coin, t0).firstOrNull()
                        else Api.klinesEx(ex, coin, "1m", 1000).lastOrNull { it.t <= t0 }?.takeIf { t0 - it.t < 120_000 }
                    } catch (x: Exception) { null }
                    main.post { if (k == null) toast(a, "Kein Kurs für diese Zeit gefunden – bitte eintragen") else rE.setText(plain(k.o)) }
                }
            }
            // Größe: Margin in $, Margin in % vom Konto oder Risiko in % vom Konto (bis zum Stop)
            var mode = s.getInt("szMode", 0)
            val modeNames = listOf("Margin $", "Margin %", "Risiko %")
            Sheet.note(p, "Größe festlegen über")
            lateinit var mar: EditText
            Sheet.chips(p, modeNames, mode) { i -> mode = i; s.edit().putInt("szMode", i).apply(); mar.setText(plain(s.getFloat("szV$i", if (i == 0) 0f else if (i == 1) 10f else 1f).toDouble().let { if (i == 0 && it <= 0) ac.start * 0.1 else it })); calc() }
            mar = field(a, p, "Wert", plain(if (mode == 0) min(s.getFloat("margin", 0f).toDouble().let { if (it > 0) it else ac.start * 0.1 }, max(0.01, ac.free * 0.95)) else s.getFloat("szV$mode", if (mode == 1) 10f else 1f).toDouble()))
            Sheet.note(p, "Hebel")
            val levs = listOf(1, 2, 3, 5, 10)
            val res = tv(a, 14.5f, Ui.INK, "").apply { setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8)); background = Ui.bg(0x33000000, a.dpf(12f)) }
            Sheet.chips(p, levs.map { "${it}x" }, levs.indexOf(lev)) { i -> lev = levs[i]; calc() }
            val sl = field(a, p, "Stop-Loss", plain(sl0))
            val tp = field(a, p, "Ziel (Take-Profit)", plain(tp0))
            p.addView(res, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = a.dp(6); bottomMargin = a.dp(6) })
            fun entry() = if (retro) num(rE.text.toString()) ?: Double.NaN else if (isLimit) num(ent.text.toString()) ?: Double.NaN else price
            /** Margin in $ aus der gewählten Größen-Art. */
            fun marginOf(v: Double, E: Double, S: Double): Double = when (mode) {
                1 -> ac.bal * v / 100
                2 -> { val d = abs(E - S) / E * lev; if (d > 0) ac.bal * v / 100 / d else Double.NaN }
                else -> v
            }
            calc = {
                val E = entry(); val S = num(sl.text.toString()) ?: Double.NaN; val M = marginOf(num(mar.text.toString()) ?: Double.NaN, E, S)
                if (!own && !E.isNaN() && !S.isNaN()) { auto = true; tp.setText(plain(max(0.0, E + (E - S) * (mgFull(a) ?: 3.0)))); auto = false }
                val T = num(tp.text.toString()) ?: Double.NaN
                val err = if (M.isNaN() || M <= 0) "Einsatz eintragen" else DemoEngine.check(long, E, lev.toDouble(), E, S, T)
                if (err != null) { res.text = "⚠ $err"; res.setTextColor(Ui.ACC) } else {
                    val size = M * lev; val x = DemoEngine.Pos(0, ex, coin, long, M, lev.toDouble(), E, S, T, 0.0, true, 0)
                    val fi = DemoEngine.fee(x, E, if (isLimit) ac.maker else ac.taker)
                    val loss = -x.pnl(S) + fi + DemoEngine.fee(x, S, ac.taker); val win = x.pnl(T) - fi - DemoEngine.fee(x, T, ac.maker)
                    val eq = ac.equity { it.last }; val crv = abs(T - E) / abs(E - S)
                    val w = ArrayList<String>()
                    if (crv < 2.95) w.add("⚠ CRV unter 3:1")
                    if (eq > 0 && loss / eq > 0.02) w.add("⚠ mehr als 2 % vom Konto riskiert")
                    if (M > ac.free) w.add("⚠ mehr als frei ist (${money(ac.free)})")
                    res.text = "Margin ${money(M)} · ${String.format(Locale.GERMANY, "%.2f", if (ac.bal > 0) M / ac.bal * 100 else 0.0)} % vom Konto · frei danach ${money(ac.free - M)}\n" +
                        "Position ${money(size)} · CRV 1:${String.format(Locale.GERMANY, "%.1f", crv)}\n" +
                        "Stop: ${money(-loss, true)} (${String.format(Locale.GERMANY, "%.1f", if (eq > 0) loss / eq * 100 else 0.0)} % vom Konto)\nZiel: ${money(win, true)}   inkl. Gebühren\n" +
                        "Liquidation ca. ${Ui.price(DemoEngine.liq(E, lev.toDouble(), long))}" + (if (w.isEmpty()) "" else "\n" + w.joinToString("\n"))
                    res.setTextColor(if (w.isEmpty()) Ui.INK else Ui.ACC)
                }
            }
            onText(tp) { if (!auto) { own = true; calc() } }
            for (f in listOf(ent, mar, sl, rE)) onText(f) { calc() }
            calc()
            val mgTv = tv(a, 13f, Ui.MUT, "").apply { setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8)); background = Ui.bg(0x33000000, a.dpf(12f), Ui.LINE) }
            fun mgText() { mgTv.text = "⚙ Management: " + if (!mgOn(a)) "aus" else mgTemplate(a).filter { it.on }.sortedBy { it.r }.joinToString(" · ") { it.label() }.ifEmpty { "keine Stufe" } }
            mgText(); mgTv.setOnClickListener { mgEditor(a) { mgText(); calc() } }
            p.addView(mgTv, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = a.dp(6) })
            Sheet.toggle(p, "Setup passt zu meinen Regeln", "ehrlich antworten – die Analyse vergleicht das später", false) { ok = it }
            var sending = false
            Sheet.button(p, if (long) "▲ Long eröffnen (Demo)" else "▼ Short eröffnen (Demo)", true) {
                val S = num(sl.text.toString()); val T = num(tp.text.toString()); val V = num(mar.text.toString()); val E = num(ent.text.toString())
                if (sending) return@button
                val M = if (S == null || V == null) null else marginOf(V, entry(), S).takeIf { it.isFinite() }
                if (S == null || T == null || M == null || M <= 0 || isLimit && E == null) { toast(a, "Felder ausfüllen"); return@button }
                s.edit().putInt("lev", lev).putFloat("szV$mode", V!!.toFloat()).apply()
                if (mode == 0) s.edit().putFloat("margin", M.toFloat()).apply()
                if (retro) {
                    val err = retroSave(a, ex, coin, tf, long, pt(rT), num(rE.text.toString()), S, T, M, lev.toDouble(), rXT.text.isNotBlank(), pt(rXT), num(rX.text.toString()), ok)
                    if (err != null) toast(a, "✗ $err") else { d.dismiss(); toast(a, "✓ Nachgetragen · im Journal"); changed() }
                    return@button
                }
                val plan = if (isLimit) E!! else price
                sending = true
                order(a, ex, coin, tf, long, if (isLimit) E else null, M, lev.toDouble(), S, if (own) T else null, ok, abs(T - plan) / abs(plan - S) >= 2.95) { r ->
                    sending = false
                    if (a.isFinishing) return@order
                    if (r != null) toast(a, "✗ $r") else { d.dismiss(); toast(a, "✓ Demo-${if (long) "Long" else "Short"} $coin · im Journal eingetragen"); changed() }
                }
            }.apply { background = Ui.bg(if (long) Ui.UP else Ui.DN, a.dpf(12f)) }
        }
    }

    /** Offene Positionen und wartende Limits. price = aktueller Kurs, falls der Chart ihn kennt. */
    fun positions(a: Activity, price: (DemoEngine.Pos) -> Double, changed: () -> Unit) {
        Sheet.open(a, "Demo-Positionen", solid = true) { p, d ->
            val live = ArrayList<() -> Unit>()
            fun build() {
                p.removeAllViews(); live.clear()
                val ac = acc(a)
                if (ac == null || ac.pos.isEmpty()) { Sheet.note(p, "Nichts offen."); return }
                for (x in ac.pos.toList()) {
                    val c = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = Ui.bg(0x33000000, a.dpf(12f), Ui.LINE); setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(10)) }
                    c.addView(tv(a, 16f, if (x.long) Ui.UP else Ui.DN, "${if (x.long) "▲ LONG" else "▼ SHORT"} ${x.coin} · ${x.lev.toInt()}x" + if (x.open) "" else " · Limit wartet", true))
                    c.addView(tv(a, 13f, Ui.MUT, "Einstieg ${Ui.price(x.entry)} · Margin ${money(x.margin)} (${String.format(Locale.GERMANY, "%.2f", if (ac.bal > 0) x.margin / ac.bal * 100 else 0.0)} % vom Konto)\nStop ${Ui.price(x.sl)} · Ziel ${Ui.price(x.tp)} · Risiko ${money(x.risk)}"))
                    val v = tv(a, 18f, Ui.INK, "", true); c.addView(v)
                    live.add { val g = if (x.open) x.pnl(price(x)) else 0.0
                        v.text = if (x.open) "${money(g, true)}   ${String.format(Locale.GERMANY, "%+.1f R", if (x.risk > 0) g / x.risk else 0.0)}" else "Kurs ${Ui.price(price(x))}"
                        v.setTextColor(if (!x.open) Ui.INK else if (g >= 0) Ui.UP else Ui.DN) }
                    Sheet.button(c, "✎ Stop / Ziel ändern") { edit(a, x, price(x)) { build(); changed() } }
                    Sheet.button(c, if (x.open) "Position schließen" else "Limit-Order löschen") {
                        val now = acc(a) ?: return@button
                        if (x !in now.pos) { build(); return@button }
                        if (x.open && x.ex != "CME" && System.currentTimeMillis() - max(x.checked, x.since) > 150_000) { toast(a, "Kurs wird noch geladen – gleich nochmal"); return@button }
                        if (x.open) { val r = DemoEngine.close(now, x, price(x), false, "Von Hand", System.currentTimeMillis()); save(a, now); book(a, r); toast(a, text(r)) }
                        else { now.pos.remove(x); save(a, now); Journal.update(a, x.id) { it.status = 3; it.tEnd = System.currentTimeMillis(); it.reason = "Limit gelöscht" } }
                        build(); changed()
                    }
                    p.addView(c, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = a.dp(8) })
                }
                live.forEach { it() }
            }
            build()
            var n = acc(a)?.pos?.count { it.open }
            val tick = object : Runnable { override fun run() {
                if (!d.isShowing) return
                val m = acc(a)?.pos?.let { l -> l.size * 100 + l.count { it.open } }
                if (m != n) { n = m; build() } else live.forEach { it() }
                main.postDelayed(this, 1000)
            } }
            main.post(tick)
        }
    }

    private fun edit(a: Activity, x: DemoEngine.Pos, price: Double, changed: () -> Unit) {
        Sheet.open(a, "Stop / Ziel · ${x.coin}", side = false, widthDp = 360, solid = true) { p, d ->
            val sl = field(a, p, "Stop-Loss", plain(x.sl)); val tp = field(a, p, "Ziel", plain(x.tp))
            Sheet.button(p, "Speichern", true) {
                val ac = acc(a)
                if (ac == null || x !in ac.pos) { d.dismiss(); changed(); return@button }
                val S = num(sl.text.toString()) ?: Double.NaN; val T = num(tp.text.toString()) ?: Double.NaN
                val err = DemoEngine.check(x.long, x.entry, x.lev, if (x.open) price else x.entry, S, T)
                if (err != null) { toast(a, "✗ $err"); return@button }
                val worse = if (x.long) S < x.sl else S > x.sl
                x.sl = S; x.tp = T
                if (x.open && x.ex != "CME") { x.since = System.currentTimeMillis(); x.fillT = -1L }      // neue Marken gelten erst ab jetzt
                save(a, ac)
                if (x.open && worse) Journal.update(a, x.id) { it.tags.add("SL verschoben") }
                d.dismiss(); changed()
            }
        }
    }
}

/** Auswertung der Demo-Trades: Verlauf, beste Uhrzeit, Fehler, Regeln. */
class DemoStatsActivity : Activity() {
    private lateinit var box: LinearLayout

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(24)) }
        setContentView(withTopBar(ScrollView(this).apply { addView(box) }))
    }

    override fun onResume() { super.onResume(); Ui.immersive(this); Demo.onChange = { build() }; build(); Demo.sync(this) }
    override fun onPause() { super.onPause(); Demo.onChange = null }

    private fun tv(s: Float, c: Int, t: String, bold: Boolean = false) = TextView(this).apply { textSize = s; setTextColor(c); text = t; if (bold) typeface = Typeface.DEFAULT_BOLD }
    private fun card() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; background = Ui.bg(Ui.CARD, dpf(14f), Ui.LINE, 2); setPadding(dp(14), dp(10), dp(14), dp(12)) }
    private fun add(v: android.view.View) = box.addView(v, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
    private fun r(v: Double) = String.format(Locale.GERMANY, "%+.1f R", v)

    private fun build() {
        box.removeAllViews()
        val cal = Calendar.getInstance()
        val es = Journal.load(this).filter { it.demo && (it.status == 1 || it.status == -1 || it.status == 2) }.sortedBy { it.tEnd }
        val rows = es.map { cal.timeInMillis = it.t
            DemoEngine.Row(it.t, cal.get(Calendar.HOUR_OF_DAY), (cal.get(Calendar.DAY_OF_WEEK) + 5) % 7, it.long, it.coin, it.tf, it.r, it.pnl, it.rulesOk, it.tags) }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(tv(22f, Ui.INK, "📊 Demo-Analyse", true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        for ((t, act) in listOf<Pair<String, () -> Unit>>("📈 Trading" to { Demo.openChart(this) },
            "📒 Journal" to { startActivity(Intent(this, JournalActivity::class.java).putExtra("demo", true)) }))
            head.addView(tv(13f, Ui.INK, t, true).apply { background = Ui.bg(Ui.CARD, dpf(10f), Ui.LINE, 2); setPadding(dp(10), dp(8), dp(10), dp(8)); setOnClickListener { act() } },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(6) })
        box.addView(head)

        add(card().apply {
            addView(tv(15f, Ui.ACC, "Fazit", true))
            for (t in DemoEngine.insights(rows)) addView(tv(14f, Ui.INK, t).apply { setPadding(0, dp(5), 0, 0) })
        })
        if (rows.isEmpty()) return

        val wins = rows.count { it.pnl > 0 }; val sum = rows.sumOf { it.r }; val pf = DemoEngine.factor(rows)
        val cells = listOf(
            Triple("Trades", "${rows.size} / ${DemoEngine.GOAL}", Ui.INK),
            Triple("Im Plus", "${wins * 100 / rows.size} %", Ui.INK),
            Triple("Ergebnis", r(sum), if (sum >= 0) Ui.UP else Ui.DN),
            Triple("Gewinn / Verlust", Demo.money(rows.sumOf { it.pnl }, true), if (rows.sumOf { it.pnl } >= 0) Ui.UP else Ui.DN),
            Triple("Profitfaktor", pf?.let { String.format(Locale.GERMANY, "%.2f", it) } ?: "–", if ((pf ?: 1.0) >= 1) Ui.UP else Ui.DN),
            Triple("Größter Rückgang", String.format(Locale.GERMANY, "%.1f R", DemoEngine.drawdown(rows)), Ui.ACC))
        for (line in cells.chunked(if (resources.configuration.screenWidthDp >= 700) 6 else 3)) {
            val l = LinearLayout(this)
            line.forEachIndexed { i, (t, v, c) -> l.addView(card().apply { setPadding(dp(10), dp(8), dp(6), dp(8)); addView(tv(11f, Ui.MUT, t).apply { maxLines = 1 }); addView(tv(17f, c, v, true).apply { maxLines = 1 }) },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (i > 0) leftMargin = dp(6) }) }
            add(l)
        }
        if (rows.size >= 2) {
            var s = 0.0
            val curve = listOf(0.0) + rows.map { s += it.r; s }
            add(card().apply {
                addView(tv(13f, Ui.MUT, "Verlauf in R inkl. Gebühren (alt → neu)"))
                addView(LineView(this@DemoStatsActivity).apply { values = curve; color = if (s >= 0) Ui.UP else Ui.DN }, LinearLayout.LayoutParams(MATCH_PARENT, dp(140)))
            })
        }
        section("🕒 Uhrzeit des Einstiegs", DemoEngine.hours(rows))
        section("📅 Wochentag", DemoEngine.days(rows))
        section("⚠ Fehler und was sie gekostet haben", DemoEngine.mistakes(rows), "Keine Fehler markiert. Einige erkennt DayOS selbst, weitere tippst du im Journal an.")
        section("📋 Nach Regeln?", DemoEngine.group(rows) { if (it.rules) "Ja" else "Nein" }.sortedBy { it.name })
        section("↕ Richtung", DemoEngine.group(rows) { if (it.long) "Long" else "Short" }.sortedBy { it.name })
        section("🪙 Coin", DemoEngine.group(rows) { it.coin }.sortedByDescending { it.n }.take(8))
        section("⏱ Zeiteinheit im Chart", DemoEngine.group(rows) { it.tf.ifEmpty { "–" } }.sortedByDescending { it.n })
        box.addView(tv(12f, Ui.MUT, "1 R = dein geplanter Verlust am Stop. Blasse Zeilen haben unter ${DemoEngine.MIN} Trades und zählen nicht fürs Fazit.").apply { setPadding(0, dp(12), 0, 0) })
    }

    /** Balken je Gruppe: links Verlust, rechts Gewinn (Summe in R). */
    private fun section(title: String, g: List<DemoEngine.Group>, empty: String = "") {
        add(card().apply {
            addView(tv(15f, Ui.INK, title, true).apply { setPadding(0, 0, 0, dp(4)) })
            if (g.isEmpty()) addView(tv(13f, Ui.MUT, empty))
            val m = g.maxOfOrNull { abs(it.r) } ?: 1.0
            for (x in g) {
                val l = LinearLayout(this@DemoStatsActivity).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(3), 0, dp(3)); alpha = if (x.n < DemoEngine.MIN) 0.5f else 1f }
                l.addView(tv(13f, Ui.INK, x.name).apply { maxLines = 2 }, LinearLayout.LayoutParams(dp(104), WRAP_CONTENT))
                l.addView(CenterBar(this@DemoStatsActivity).apply { maxAbs = m; value = x.r }, LinearLayout.LayoutParams(0, dp(20), 1f))
                l.addView(tv(13f, if (x.r >= 0) Ui.UP else Ui.DN, r(x.r), true).apply { gravity = Gravity.END; maxLines = 1 }, LinearLayout.LayoutParams(dp(62), WRAP_CONTENT))
                l.addView(tv(11f, Ui.MUT, "${x.n}× · ${x.hit} %").apply { gravity = Gravity.END; maxLines = 1 }, LinearLayout.LayoutParams(dp(72), WRAP_CONTENT))
                addView(l)
            }
        })
    }
}
