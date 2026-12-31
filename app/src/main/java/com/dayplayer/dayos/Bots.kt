package com.dayplayer.dayos

import android.app.ActivityManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import com.dayplayer.dayos.BotEval.text
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bot-Konten auf Handy und Tablet: anlegen, rechnen, melden. Gleiche Felder wie am PC (web BOT0).
 * Je Bot ein Sync-Feld „trading:bot_<id>“ (JSON-Text); leerer Text = gelöscht. So überschreiben sich zwei Geräte nicht gegenseitig die ganze Liste.
 */
object Bots {
    val TF = linkedMapOf("5m" to 300_000L, "15m" to 900_000L, "1h" to 3_600_000L, "4h" to 14_400_000L, "1d" to 86_400_000L)
    val SIZE = linkedMapOf("risk%" to "Risiko %", "risk$" to "Verlust $", "margin" to "Margin $", "auto" to "Auto 1 %")
    private const val DAY = 86_400_000L
    private const val OFF = "Kurse nicht erreichbar"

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

    private val main by lazy { Handler(Looper.getMainLooper()) }
    val res = ConcurrentHashMap<String, Res>()
    /** Rechnet oder wartet: Bot-ID → Fortschritt 0–100. */
    val busy = ConcurrentHashMap<String, Int>()
    var onChange: (() -> Unit)? = null
    private val pinged = AtomicBoolean()
    /** Ansicht auffrischen, höchstens 4-mal je Sekunde. */
    private fun ping() { if (pinged.compareAndSet(false, true)) main.postDelayed({ pinged.set(false); onChange?.invoke() }, 250) }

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

    fun delete(c: Context, id: String) { sp(c).edit().putString("bot_$id", "").apply(); res.remove(id); file(c, id).delete(); base(c).edit().remove(id).apply() }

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

    // ---------- Hintergrund: Vorrat, Threads, Warteschlange ----------
    private val api = Binance()
    /** Bis wann Binance dieses Gerät gesperrt hat (HTTP 418); 0 = keine Sperre. */
    val ban: Long get() = if (System.currentTimeMillis() < api.ban) api.ban else 0L
    private lateinit var store: CandleStore
    private lateinit var room: Room
    private lateinit var crew: Crew
    private var ready = false
    private fun file(c: Context, id: String) = File(File(c.filesDir, "bots"), id.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".r")

    /** Beim App-Start: gespeicherte Ergebnisse laden. Mehrfach rufen schadet nicht. */
    @Synchronized fun open(c: Context) {
        if (ready) return
        val app = c.applicationContext; val am = app.getSystemService(ActivityManager::class.java)
        store = CandleStore(File(app.cacheDir, "kerzen"), api)
        room = Room((Runtime.getRuntime().maxMemory() / 700).toInt().coerceIn(50_000, 1_000_000))      // grob 350 Byte je Kerze beim Rechnen, höchstens der halbe Speicher
        low = am == null || am.isLowRamDevice || ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem < 3_500_000_000L
        crew = Crew(threads(app)); api.ban = base(app).getLong("ban", 0L)
        val ids = load(app).map { it.id }
        for (id in ids) try { file(app, id).takeIf { it.exists() }?.let { f -> BotFile.read(id, f.readBytes())?.let { res.putIfAbsent(id, it) } } } catch (e: Exception) { }
        val keep = ids.map { file(app, it).name }.toSet(); File(app.filesDir, "bots").listFiles()?.forEach { if (it.name !in keep) it.delete() }
        ready = true
    }
    private var low = false
    /** Gleichzeitig rechnende Bots: 0 = Automatik. */
    fun want(c: Context) = base(c).getInt("threads", 0)
    fun threads(c: Context, want: Int = want(c)) = Crew.threads(Runtime.getRuntime().availableProcessors(), low, want)
    fun most() = if (low) 2 else 4
    fun setWant(c: Context, n: Int) { base(c).edit().putInt("threads", n).apply(); open(c); crew.size(threads(c)) }

    /** Kerzen für den Trade-Chart, unabhängig vom laufenden Rechnen; null = nicht erreichbar. */
    fun candles(key: String, tf: String, from: Long, to: Long, done: (List<Candle>?) -> Unit) {
        Thread { val k = try { ArrayList<Candle>().also { o -> api.pages(key, tf, from, to) { l, _ -> l.filterTo(o) { it.t < to } } } } catch (e: Exception) { null }; main.post { done(k) } }.start()
    }

    /** Offene Aufträge überleben das Beenden der App. */
    private fun queue(c: Context): List<String> = base(c).getString("queue", "")!!.split(",").filter { it.isNotEmpty() }
    @Synchronized private fun queue(c: Context, id: String, add: Boolean) { val l = queue(c); if (id in l != add) base(c).edit().putString("queue", (if (add) l + id else l - id).joinToString(",")).apply() }
    fun pending(c: Context) = queue(c).isNotEmpty()

    private var wake: PowerManager.WakeLock? = null
    /** Gerät nur wach halten, während gerechnet wird. Verfällt nach 10 Minuten ohne Fortschritt von selbst. */
    @Synchronized private fun awake(c: Context, on: Boolean) { try {
        if (on) (wake ?: c.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "DayOS:Bots").apply { setReferenceCounted(false); wake = this }).acquire(10 * 60_000L)
        else wake?.takeIf { it.isHeld }?.release()
    } catch (e: Exception) { } }

    private var all = 0; private var done = 0; private var shown = 0L
    /** Stand in der Dauer-Benachrichtigung, höchstens 1-mal je Sekunde. */
    @Synchronized private fun show(c: Context, force: Boolean = false) {
        val now = System.currentTimeMillis(); if (!force && now - shown < 1000) return; shown = now
        if (all == 0) { KeepAlive.work(c, null, 0); return }
        val p = ((done * 100L + busy.values.sum()) / all).toInt().coerceIn(0, 100); KeepAlive.work(c, "$done von $all Bots · $p %", p)
    }
    @Synchronized private fun begin(c: Context) { all++; awake(c, true); show(c, true) }
    @Synchronized private fun finish(c: Context) { done++; if (busy.isEmpty()) { all = 0; done = 0; awake(c, false) }; show(c, true) }

    // ---------- Rechnen ----------
    fun run(c: Context, id: String) {
        val app = c.applicationContext; open(app); if (busy.putIfAbsent(id, 0) != null) return
        val fwd = load(app).firstOrNull { it.id == id }?.fwd; if (fwd == null) { busy.remove(id); queue(app, id, false); return }
        queue(app, id, true); begin(app); ping()
        crew.add(if (fwd) 0 else 1) {
            var hold = false
            try {
                load(app).firstOrNull { it.id == id }?.let { b ->
                    if (b.fwd && b.fwdFrom <= 0) save(app, b)
                    val r = calc(b, System.currentTimeMillis(), store, room, res[id]) { p -> if (busy.put(id, p) != p) { ping(); show(app); awake(app, true) } }
                    if (load(app).any { it.id == id }) { res[id] = r; keep(app, id, r); if (b.fwd && r.err.isEmpty()) news(app, b, r) }
                }
            } catch (e: Binance.Banned) { hold = true; banned(app, e.until) }
            catch (e: Throwable) { load(app).firstOrNull { it.id == id }?.let { b -> val t = if (e is OutOfMemoryError) "zu wenig Arbeitsspeicher – kürzeren Zeitraum wählen" else "Fehler: ${e.message}"
                val now = System.currentTimeMillis(); res[id] = failed(res[id], b.sig(), now, now, b.num("start"), mapOf(b.coins.firstOrNull().orEmpty() to t)) } }
            finally { if (!hold) queue(app, id, false); busy.remove(id); finish(app); ping() }
            // während des Rechnens geändert → gleich mit den neuen Einstellungen noch einmal
            val b = load(app).firstOrNull { it.id == id }; val r = res[id]; if (!hold && b != null && b.on && r != null && r.sig != b.sig()) run(app, id)
        }
    }
    private fun keep(c: Context, id: String, r: Res) { try { val f = file(c, id); f.parentFile?.mkdirs(); BotFile.put(f, BotFile.write(id, r)) } catch (e: Exception) { } }
    /** Sperre merken und einmal melden; die Aufträge bleiben offen und laufen danach weiter. */
    @Synchronized private fun banned(c: Context, until: Long) { if (base(c).getLong("ban", 0L) == until) return
        base(c).edit().putLong("ban", until).apply()
        Updater.notify(c, "🤖 Bots angehalten", "Binance hat dieses Gerät wegen zu vieler Anfragen bis ${java.text.SimpleDateFormat("HH:mm", Locale.GERMANY).format(java.util.Date(until))} Uhr gesperrt. Danach geht es von selbst weiter.", false, 1999) }

    /** Alles rechnen, was noch kein passendes Ergebnis hat (beim Öffnen der Ansicht und nach einem Sync). Backtests einmal am Tag neu. */
    fun refresh(c: Context) { val now = System.currentTimeMillis(); open(c); if (ban > 0) return
        for (b in load(c)) if (b.on) { val r = res[b.id]; if (r == null || r.sig != b.sig() || if (b.fwd) stale(b, r, now) else now - r.to > DAY) run(c, b.id) } }

    private fun end(b: Bot, now: Long) = minOf(now, b.fwdFrom + b.num("fwdDays").toLong() * DAY)
    private fun stale(b: Bot, r: Res, now: Long): Boolean = r.book.stopT == 0L && end(b, now) / TF.getValue(b.tf) != r.to / TF.getValue(b.tf)

    /** Fehler, ohne ein vorhandenes Ergebnis mit gleichen Einstellungen zu verlieren. */
    private fun failed(old: Res?, sig: String, from: Long, to: Long, start: Double, err: Map<String, String>) =
        if (old != null && old.sig == sig && old.st.n + old.per.size > 0) Res(sig, old.from, old.to, old.book, old.st, old.open, old.per, err)
        else Res(sig, from, to, BotEngine.Book(emptyList(), start, 0.0, 0L, 0.0), BotEngine.stats(emptyList()), emptyList(), emptyMap(), err)

    /** Ein Bot-Konto rechnen. Hängt nur von Einstellungen, [now] und Kerzen ab, nicht von anderen Bots oder der Zahl der Threads. */
    fun calc(b: Bot, now: Long, store: CandleStore, room: Room, old: Res?, prog: (Int) -> Unit): Res {
        val step = TF.getValue(b.tf); val sig = b.sig()
        val to = if (b.fwd) end(b, now) else now
        val from = if (b.fwd) b.fwdFrom else to - b.num("backDays").toLong() * DAY; val warm = from - 400 * step
        fun o(f: BotSig.Flows?) = BotEngine.Opt(b.num("crv"), b.num("minSc").toInt(), b.flag("be"), b.flag("tp1"), b.num("maker"), b.num("taker"), if (b.tf == "1d") 7 * DAY else DAY,
            b.sigs, b.num("win").toInt(), b.side, b.stop, b.num("slX"), f, b.num("tp1R"))
        val all = ArrayList<BotEngine.Trade>(); val open = ArrayList<BotEngine.Open>(); val per = LinkedHashMap<String, Pair<Int, Double>>(); val err = LinkedHashMap<String, String>(); var net = false
        val cs = b.coins; val two = BotSig.needsFlow(b.sigs)
        cs.forEachIndexed { i, key ->
            try { room.use((to - warm) / step * (if (two) 2 else 1)) {
                val k = store.get(key, b.tf, warm, to) { p -> prog(((i + p) * 99 / cs.size).toInt()) }
                if (k.size < 60) { err[key] = "zu wenig Kursdaten"; return@use }
                // AIO braucht Käufe/Verkäufe von Spot und Futures; gibt es den Coin dort nicht, zählt nur der andere Markt
                val flow = if (two) { val fut = key.startsWith("Binance Futures:")
                    val x = try { store.get((if (fut) "Binance:" else "Binance Futures:") + coin(key), b.tf, warm, to) } catch (e: Exception) { if (e.message == "HTTP 400") emptyList() else throw e }
                    if (fut) BotSig.Flows(x, k) else BotSig.Flows(k, x) } else null
                val r = BotEngine.run(k, o(flow), key)
                val t = r.trades.filter { it.t0 >= from }
                BotEval.context(k, t); all.addAll(t); per[key] = t.size to t.sumOf { it.r }
                r.open?.takeIf { it.t0 >= from }?.let { open.add(it) }
            } } catch (e: Binance.Banned) { throw e } catch (e: Exception) { if (e.message == "HTTP 400") err[key] = "gibt es bei Binance nicht" else { err[key] = OFF; net = true } }
            prog((i + 1) * 100 / cs.size)
        }
        if (net && old != null && old.sig == sig && old.st.n + old.per.size > 0) return failed(old, sig, from, to, 0.0, err)
        val bk = BotEngine.book(b.num("start"), BotEngine.Size(b.size, b.num("riskP"), b.num("risk$"), b.num("margin"), b.num("lev")), b.num("brake"), all)
        return Res(sig, from, to, bk, BotEngine.stats(bk.trades), if (bk.stopT > 0) emptyList() else open, per, err)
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
    /** Alle 10 s von der App gerufen: Unterbrochenes fortsetzen; Vorwärtstests höchstens alle 5 Minuten und nur bei neuer Kerze nachrechnen. */
    fun tick(c: Context) {
        if (!ready || ban > 0) return
        for (id in queue(c)) if (!busy.containsKey(id)) run(c, id)
        val now = System.currentTimeMillis()
        if (now - last < 300_000L) return
        last = now
        for (b in load(c)) if (b.fwd && b.on && !b.o.optBoolean("braked")) { val r = res[b.id]; if (r == null || r.sig != b.sig() || r.err.containsValue(OFF) || stale(b, r, now)) run(c, b.id) }
    }
}
