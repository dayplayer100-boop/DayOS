package com.dayplayer.dayos

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.dayplayer.dayos.BotEval.text
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Bot-Konten auf Handy und Tablet: anlegen, rechnen, melden. Gleiche Felder wie am PC (web BOT0).
 * Je Bot ein Sync-Feld „trading:bot_<id>“ (JSON-Text); leerer Text = gelöscht. So überschreiben sich zwei Geräte nicht gegenseitig die ganze Liste.
 */
object Bots {
    val TF = linkedMapOf("5m" to 300_000L, "15m" to 900_000L, "1h" to 3_600_000L, "4h" to 14_400_000L, "1d" to 86_400_000L)
    val SIZE = linkedMapOf("risk%" to "Risiko %", "risk$" to "Verlust $", "margin" to "Margin $", "auto" to "Auto 1 %")
    private const val DAY = 86_400_000L
    private const val MAX_PAGES = 240       // je 1000 Kerzen; reicht für 2 Jahre in 5m

    /** Bot-Einstellungen; unbekannte Felder anderer Geräte bleiben in [o] erhalten. */
    class Bot(val o: JSONObject) {
        val id: String get() = o.getString("id")
        var name: String get() = o.optString("name", "Bot"); set(v) { o.put("name", v) }
        var coins: List<String>
            get() = o.optJSONArray("coins").let { a -> (0 until (a?.length() ?: 0)).map { a!!.getString(it) } }
            set(v) { o.put("coins", JSONArray(v)) }
        var tf: String get() = o.optString("tf", "15m").takeIf { it in TF } ?: "15m"; set(v) { o.put("tf", v) }
        var fwd: Boolean get() = o.optString("mode", "back") == "fwd"; set(v) { o.put("mode", if (v) "fwd" else "back") }
        var size: String get() = o.optString("size", "risk%"); set(v) { o.put("size", v) }
        var on: Boolean get() = o.optBoolean("on", true); set(v) { o.put("on", v) }
        var sigs: List<String> get() = BotCmd.sigs(o); set(v) { o.put("sigs", JSONArray(v)) }
        val side: String get() = o.optString("side", "both"); val stop: String get() = o.optString("stop", "auto")
        fun num(k: String) = o.optDouble(k, DEF.getValue(k))
        fun flag(k: String) = o.optBoolean(k, k == "be")
        val fwdFrom: Long get() = o.optLong("fwdFrom", 0L)
        /** Alles, was das Ergebnis ändert (Name und An/Aus nicht). */
        fun sig(): String = JSONObject(o.toString()).apply { for (k in listOf("name", "on", "braked")) remove(k) }.let { j -> j.keys().asSequence().sorted().joinToString("|") { "$it=${j.get(it)}" } }
        fun copy() = Bot(JSONObject(o.toString()))
    }

    val DEF = mapOf("start" to 1000.0, "taker" to .05, "maker" to .02, "crv" to 3.0, "minSc" to 3.0, "margin" to 100.0, "lev" to 10.0,
        "risk$" to 10.0, "riskP" to 1.0, "backDays" to 90.0, "fwdDays" to 35.0, "brake" to 25.0, "win" to 3.0, "slX" to 1.5, "tp1R" to 0.0)

    class Res(val sig: String, val from: Long, val to: Long, val book: BotEngine.Book, val st: BotEngine.Stats, val open: List<BotEngine.Open>,
              val per: Map<String, Pair<Int, Double>>, val err: Map<String, String>)

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    val res = ConcurrentHashMap<String, Res>()
    /** Läuft gerade: Bot-ID → Fortschritt 0–100. */
    val busy = ConcurrentHashMap<String, Int>()
    var onChange: (() -> Unit)? = null
    private fun ping() { main.post { onChange?.invoke() } }

    private fun sp(c: Context) = c.getSharedPreferences("trading", Context.MODE_PRIVATE)

    fun load(c: Context): List<Bot> = sp(c).all.entries.filter { it.key.startsWith("bot_") }
        .mapNotNull { (_, v) -> try { (v as? String)?.takeIf { it.isNotEmpty() }?.let { Bot(JSONObject(it)).also { b -> b.id } } } catch (e: Exception) { null } }
        .sortedBy { it.id }

    fun create(c: Context): Bot {
        val b = Bot(JSONObject().put("id", "b" + System.currentTimeMillis()))
        for ((k, v) in DEF) b.o.put(k, v)
        b.name = "Bot ${load(c).size + 1}"; b.coins = favs(c).take(3); b.tf = "15m"; b.fwd = false; b.size = "risk%"; b.on = true
        b.o.put("be", true).put("tp1", false)
        return b
    }

    /** Watchlist des Geräts in Bot-Schreibweise „Börse:Coin“ (Kursdaten kommen immer von Binance). */
    fun favs(c: Context): List<String> {
        val ex = if (sp(c).getString("ex", "Binance") == "Binance Futures") "Binance Futures" else "Binance"
        val l = sp(c).getString("coins", null)?.split(",")?.filter { it.isNotBlank() }?.takeIf { it.isNotEmpty() } ?: listOf("BTC", "ETH", "SOL", "XRP", "BNB", "DOGE")
        return l.map { "$ex:$it" }
    }
    fun coin(key: String) = key.substringAfter(':')

    fun save(c: Context, b: Bot) {
        val old = load(c).firstOrNull { it.id == b.id }
        if (old != null && (old.fwd != b.fwd || b.fwd && old.tf != b.tf)) b.o.remove("fwdFrom")
        if (b.fwd && b.fwdFrom <= 0) b.o.put("fwdFrom", System.currentTimeMillis())
        sp(c).edit().putString("bot_" + b.id, b.o.toString()).apply()
    }

    fun delete(c: Context, id: String) { sp(c).edit().putString("bot_$id", "").apply(); res.remove(id); base(c).edit().remove(id).apply() }

    /** Geprüften Befehl ausführen ([BotCmd]). */
    fun apply(c: Context, p: BotCmd.Plan) {
        for (id in p.del) delete(c, id)
        for (o in p.save) { val b = Bot(o); save(c, b); if (b.id in p.restart) { b.o.put("fwdFrom", System.currentTimeMillis()); save(c, b) } }
        for (o in p.save) if (Bot(o).on) run(c, Bot(o).id)
    }
    fun parse(c: Context, text: String) = BotCmd.parse(text, load(c).map { it.o }, DEF + mapOf("tf" to "15m", "mode" to "back", "size" to "risk%", "be" to true, "tp1" to false, "on" to true, "side" to "both", "stop" to "auto", "sigs" to BotSig.DEFAULT), System.currentTimeMillis())

    /** Text für Claude: Anleitung + aktueller Stand. */
    fun forClaude(c: Context, only: String? = null): String = BotCmd.HELP + "\n\nMeine Bots:\n" + load(c).filter { only == null || it.id == only }.joinToString("\n\n") { b ->
        val r = res[b.id]; BotCmd.export(b.o, r?.let { String.format(Locale.US, "%d Trades, Treffer %.0f %%, Profit-Faktor %.2f, Ergebnis %+.2f $, max. Rückgang %.1f %%, offen %d", it.st.n, it.st.wr, it.st.pf, it.book.bal - b.num("start"), it.book.dd, it.open.size) }, r?.book?.trades ?: emptyList(), r?.let { BotEval.of(b.num("taker") + b.num("maker"), it.book.trades, it.from, it.to) }?.text() ?: "")
    }.ifEmpty { "(noch keine)" }

    /** Vorwärtstest ab jetzt neu beginnen. */
    fun restart(c: Context, b: Bot) { b.o.put("fwdFrom", System.currentTimeMillis()).put("braked", false); save(c, b); run(c, b.id) }

    // ---------- Kerzen ----------
    private class Hist(val from: Long, val k: ArrayList<Candle>)
    /** Vorrat: viele Bots auf denselben Coins laden nur einmal, danach nur neue Kerzen. Zusammen höchstens [CANDLES]. */
    private val cache = LinkedHashMap<String, Hist>(16, .75f, true)
    private const val CANDLES = 300_000

    private fun hist(key: String, tf: String, from: Long, to: Long, keep: Boolean, prog: (Double) -> Unit): List<Candle> {
        val fut = key.startsWith("Binance Futures:"); val step = TF.getValue(tf); val ck = "$key|$tf"
        val h = (if (keep) cache[ck]?.takeIf { it.from <= from } else null) ?: Hist(from, ArrayList())
        val l = h.k
        if (l.isNotEmpty()) l.removeAt(l.size - 1)              // die letzte Kerze war evtl. noch nicht fertig
        var f = if (l.isEmpty()) h.from else l.last().t + step
        val f0 = f; var n = 0
        while (f < to && n++ < MAX_PAGES) {
            val base = if (fut) "https://fapi.binance.com/fapi/v1" else "https://api.binance.com/api/v3"
            val a = JSONArray(page("$base/klines?symbol=${coin(key)}USDT&interval=$tf&limit=1000&startTime=$f"))
            if (a.length() == 0) break
            for (i in 0 until a.length()) {
                val x = a.getJSONArray(i); val t = x.getLong(0)
                if (t < to && (l.isEmpty() || t > l.last().t)) l.add(Candle(t, x.getDouble(1), x.getDouble(2), x.getDouble(3), x.getDouble(4), x.getDouble(7), 2 * x.getDouble(9) - x.getDouble(5)))
            }
            val nx = a.getJSONArray(a.length() - 1).getLong(0) + step
            if (nx <= f) break
            f = nx; prog(((f - f0).toDouble() / (to - f0)).coerceIn(0.0, 1.0))
        }
        if (!keep) return l
        cache[ck] = h; var sum = cache.values.sumOf { it.k.size }
        val it = cache.entries.iterator(); while (sum > CANDLES && it.hasNext()) { val e = it.next(); if (e.value !== h) { sum -= e.value.k.size; it.remove() } }
        val a = l.indexOfFirst { x -> x.t >= from }; return if (a <= 0) (if (a < 0) emptyList() else l) else l.subList(a, l.size)
    }

    /** Kerzen für den Trade-Chart, unabhängig vom laufenden Rechnen; null = nicht erreichbar. */
    fun candles(key: String, tf: String, from: Long, to: Long, done: (List<Candle>?) -> Unit) {
        Thread { val k = try { hist(key, tf, from, to, false) {} } catch (e: Exception) { null }; main.post { done(k) } }.start()
    }

    /** Eine Seite Kerzen; bei wackligem Netz zweiter Versuch. Fehlt danach etwas, gilt der Coin als „keine Daten“ statt halb gerechnet. */
    private fun page(u: String) = try { Net.get(u) } catch (e: Exception) { if (e.message == "HTTP 400") throw e; Thread.sleep(1200); Net.get(u) }

    // ---------- Rechnen ----------
    fun run(c: Context, id: String) { val app = c.applicationContext; if (busy.putIfAbsent(id, 0) != null) return; ping()
        io.execute { try { load(app).firstOrNull { it.id == id }?.let { calc(app, it) } } finally { busy.remove(id); ping() }
            // während des Rechnens geändert → gleich mit den neuen Einstellungen noch einmal
            val b = load(app).firstOrNull { it.id == id }; val r = res[id]; if (b != null && b.on && r != null && r.sig != b.sig()) run(app, id) } }

    /** Alles rechnen, was noch kein passendes Ergebnis hat (beim Öffnen der Ansicht und nach einem Sync). */
    fun refresh(c: Context) { val now = System.currentTimeMillis()
        for (b in load(c)) if (b.on) { val r = res[b.id]; if (r == null || r.sig != b.sig() || b.fwd && stale(b, r, now)) run(c, b.id) } }

    private fun end(b: Bot, now: Long) = minOf(now, b.fwdFrom + b.num("fwdDays").toLong() * DAY)
    private fun stale(b: Bot, r: Res, now: Long): Boolean = r.book.stopT == 0L && end(b, now) / TF.getValue(b.tf) != r.to / TF.getValue(b.tf)

    private fun calc(c: Context, b: Bot) {
        val now = System.currentTimeMillis(); val step = TF.getValue(b.tf)
        if (b.fwd && b.fwdFrom <= 0) save(c, b)
        val to = if (b.fwd) end(b, now) else now
        val from = if (b.fwd) b.fwdFrom else to - b.num("backDays").toLong() * DAY
        fun o(f: BotSig.Flows?) = BotEngine.Opt(b.num("crv"), b.num("minSc").toInt(), b.flag("be"), b.flag("tp1"), b.num("maker"), b.num("taker"), if (b.tf == "1d") 7 * DAY else DAY,
            b.sigs, b.num("win").toInt(), b.side, b.stop, b.num("slX"), f, b.num("tp1R"))
        val all = ArrayList<BotEngine.Trade>(); val open = ArrayList<BotEngine.Open>(); val per = LinkedHashMap<String, Pair<Int, Double>>(); val err = LinkedHashMap<String, String>()
        val cs = b.coins
        cs.forEachIndexed { i, key ->
            try {
                val k = hist(key, b.tf, from - 400 * step, to, true) { p -> busy[b.id] = ((i + p) * 100 / cs.size).toInt(); ping() }
                if (k.size < 60) { err[key] = "zu wenig Kursdaten"; return@forEachIndexed }
                // AIO braucht Käufe/Verkäufe von Spot und Futures; gibt es den Coin dort nicht, zählt nur der andere Markt
                val flow = if (BotSig.needsFlow(b.sigs)) { val fut = key.startsWith("Binance Futures:"); val me = k.toList()
                    val x = try { hist((if (fut) "Binance:" else "Binance Futures:") + coin(key), b.tf, from - 400 * step, to, true) {} } catch (e: Exception) { if (e.message == "HTTP 400") emptyList() else throw e }
                    if (fut) BotSig.Flows(x, me) else BotSig.Flows(me, x) } else null
                val r = BotEngine.run(k, o(flow), key)
                val t = r.trades.filter { it.t0 >= from }
                BotEval.context(k, t); all.addAll(t); per[key] = t.size to t.sumOf { it.r }
                r.open?.takeIf { it.t0 >= from }?.let { open.add(it) }
            } catch (e: Exception) { err[key] = if (e.message == "HTTP 400") "gibt es bei Binance nicht" else "Kurse nicht erreichbar" }
        }
        val bk = BotEngine.book(b.num("start"), BotEngine.Size(b.size, b.num("riskP"), b.num("risk$"), b.num("margin"), b.num("lev")), b.num("brake"), all)
        val r = Res(b.sig(), from, to, bk, BotEngine.stats(bk.trades), if (bk.stopT > 0) emptyList() else open, per, err)
        res[b.id] = r
        if (b.fwd && err.isEmpty()) news(c, b, r)
    }

    // ---------- Meldungen (Vorwärtstest) ----------
    private fun base(c: Context) = c.getSharedPreferences("bots", Context.MODE_PRIVATE)
    fun notes(c: Context) = base(c).getBoolean("notes", true)
    fun setNotes(c: Context, on: Boolean) { base(c).edit().putBoolean("notes", on).apply() }

    /** Mit dem zuletzt gemeldeten Stand vergleichen; der erste Lauf nach Anlegen/Ändern meldet nichts. */
    private fun news(c: Context, b: Bot, r: Res) {
        val key = { o: BotEngine.Open -> "${o.key}@${o.t0}" }
        val old = try { JSONObject(base(c).getString(b.id, "") ?: "") } catch (e: Exception) { null }
        base(c).edit().putString(b.id, JSONObject().put("sig", r.sig).put("n", r.book.trades.size).put("open", JSONArray(r.open.map(key))).put("stop", r.book.stopT).toString()).apply()
        if (old == null || old.optString("sig") != r.sig || !notes(c)) return
        val seen = old.optJSONArray("open")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        val msg = r.book.trades.drop(old.optInt("n")).map { "${coin(it.key)} ${side(it.long)} beendet: ${it.reason} · ${Demo.money(it.pnl, true)}" } +
            r.open.filter { key(it) !in seen }.map { "${coin(it.key)} ${side(it.long)} eröffnet @ ${Ui.price(it.e)}" } +
            (if (r.book.stopT > 0 && old.optLong("stop") == 0L) listOf(String.format(Locale.GERMANY, "⛔ Notbremse: Rückgang %.1f %% – Bot pausiert", r.book.stopDd)) else emptyList())
        if (msg.isNotEmpty()) Updater.notify(c, "🤖 ${b.name}", if (msg.size > 2) "${msg.size} neue Ereignisse · zuletzt: ${msg.last()}" else msg.joinToString("\n"), false, 2000 + (b.id.hashCode() and 0xFFF))
    }
    fun side(long: Boolean) = if (long) "Long" else "Short"

    @Volatile private var last = 0L
    /** Alle 10 s von der App gerufen: Vorwärtstests höchstens alle 5 Minuten und nur bei neuer Kerze nachrechnen. */
    fun tick(c: Context) {
        val now = System.currentTimeMillis()
        if (now - last < 300_000L) return
        last = now
        for (b in load(c)) if (b.fwd && b.on && !b.o.optBoolean("braked")) { val r = res[b.id]; if (r == null || r.sig != b.sig() || r.err.isNotEmpty() || stale(b, r, now)) run(c, b.id) }
    }
}
