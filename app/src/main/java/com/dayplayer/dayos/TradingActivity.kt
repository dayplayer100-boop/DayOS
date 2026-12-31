package com.dayplayer.dayos

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Typeface
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max

class TradingActivity : Activity() {
    data class Tick(val p: Double, val ch: Double, val h: Double, val l: Double, val v: Double)

    private val main = Handler(Looper.getMainLooper())
    private companion object {
        /** Zusatzdaten (Ampel, CVD, AIO …), Kerzen und Kursliste getrennt: Der Chart wartet nie auf die anderen. */
        val io = Executors.newFixedThreadPool(3)
        val chartIo = Executors.newFixedThreadPool(3)
        val tickIo = Executors.newSingleThreadExecutor()
    }
    private lateinit var prefs: SharedPreferences

    private val tfs = linkedMapOf(
        "1m" to "1m", "5m" to "5m", "15m" to "15m", "1h" to "1h", "4h" to "4h", "1T" to "1d", "1W" to "1w"
    )
    private var coins = listOf("BTC", "ETH", "SOL", "XRP", "BNB", "DOGE")
    private var sel = "BTC"
    private var tf = "15m"
    private val ticks = HashMap<String, Tick>()
    private var busy = false
    private var needFull = true
    private var loadedKey = ""
    private val loading = HashSet<String>()
    private var dataAt = 0L
    private var tickOk = true
    private var barsOk = true
    private val cacheDir2 by lazy { java.io.File(cacheDir, "chart") }
    private fun cacheKey() = "$ex|$sel|$tf"
    private fun longTf(t: String) = t == "4h" || t == "1T" || t == "1W"

    /** Gespeicherte Kerzen sofort zeigen; bis die frischen da sind, gelten sie als alt (keine Order, keine Alarme). */
    private fun showCached() {
        if (replayOn || loadedKey == ex + sel + tf && !needFull || chart.candles.isNotEmpty()) return
        val l = ChartCache.get(cacheDir2, cacheKey()) ?: return
        if (l.size < 2) return
        chart.set(l, longTf(tf), true); markStale()
    }

    private fun markStale() {
        val last = chart.candles.lastOrNull()?.t ?: return
        chart.stale = java.text.SimpleDateFormat(if (System.currentTimeMillis() - last < 86_400_000L) "HH:mm" else "dd.MM. HH:mm", java.util.Locale.GERMANY).format(java.util.Date(last))
    }

    private fun saveCache() {
        if (!replayOn && loadedKey == ex + sel + tf && !needFull && chart.stale.isEmpty()) ChartCache.put(cacheDir2, cacheKey(), chart.candles)
    }

    private lateinit var panel: LinearLayout
    private lateinit var symTv: TextView
    private lateinit var priceTv: TextView
    private lateinit var chgTv: TextView
    private lateinit var statsTv: TextView
    private lateinit var dot: TextView
    private lateinit var tfRow: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var chart: ChartView
    private val rows = HashMap<String, Array<TextView>>()
    private val toolBtns = HashMap<String, TextView>()
    private var emaBtn: TextView? = null

    private val loop = object : Runnable {
        override fun run() {
            refresh(); main.postDelayed(this, Sys.refreshMs(this@TradingActivity))
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        prefs = getSharedPreferences("trading", MODE_PRIVATE)
        prefs.getString("coins", null)?.split(",")?.filter { it.isNotBlank() }?.let { if (it.isNotEmpty()) coins = it }
        sel = prefs.getString("startCoin", "").takeUnless { it.isNullOrEmpty() } ?: prefs.getString("sel", coins[0]) ?: coins[0]
        if (sel !in coins) sel = coins[0]
        tf = prefs.getString("startTf", "").takeUnless { it.isNullOrEmpty() } ?: prefs.getString("tf", "15m") ?: "15m"
        if (tf !in tfs) tf = "15m"
        build()
    }

    private fun label(size: Float, color: Int = Ui.INK, bold: Boolean = false) = TextView(this).apply {
        textSize = size; setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun chip(text: String, on: Boolean, click: () -> Unit) = label(if (narrow) 11.5f else 14f, if (on) Ui.BG else Ui.INK, on).apply {
        this.text = text; gravity = Gravity.CENTER
        if (narrow) setPadding(dp(8), dp(3), dp(8), dp(3)) else setPadding(dp(12), dp(6), dp(12), dp(6))
        background = Ui.bg(if (on) Ui.ACC else Ui.BG, dpf(8f), if (on) Ui.ACC else Ui.LINE)
        setOnClickListener { click() }
    }

    private fun styleChip(v: TextView, on: Boolean) {
        v.setTextColor(if (on) Ui.BG else Ui.INK)
        v.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        v.background = Ui.bg(if (on) Ui.ACC else Ui.BG, dpf(8f), if (on) Ui.ACC else Ui.LINE)
    }

    private var ex = "Binance"
    private var full = false
    private lateinit var headBox: LinearLayout
    private lateinit var toolCol: android.view.View
    /** Lasche am Chart-Rand, wenn die Werkzeugleiste eingeklappt ist. */
    private var toolTab: TextView? = null
    private lateinit var bodyRow: LinearLayout
    private lateinit var chartFrame: android.view.View
    private lateinit var magBtn: TextView
    private lateinit var exBtn: TextView

    /** Werkzeuge links wie bei TradingView: (Schlüssel, Symbol, Name). */
    /** Handy (schmal): kleinere Werkzeugleiste, weniger Text oben. */
    private val narrow by lazy { resources.configuration.smallestScreenWidthDp < 600 }
    private val toolW by lazy { if (narrow) 32 else 44 }

    private val toolDefs = listOf(
        Triple("", "✛", "Zeiger"), Triple("line", "╱", "Trendlinie"), Triple("hline", "―", "Horizontale"),
        Triple("rect", "▭", "Box"), Triple("channel", "⫽", "Kanal"), Triple("fib", "Fib", "Fibonacci"),
        Triple("ext", "Ext", "Fib-Extension"), Triple("abc", "0ABC", "0-A-B-C"), Triple("long", "L▲", "Long"),
        Triple("short", "S▼", "Short"), Triple("alarm", "⏰", "Alarm"),
        Triple("brush", "✏", "Pinsel (frei zeichnen)"), Triple("text", "T", "Textfeld"), Triple("emoji", "😀", "Emoji / Smiley"),
        Triple("arrow", "➚", "Pfeil"), Triple("ray", "↗", "Strahl"), Triple("vline", "│", "Vertikale Linie"),
        Triple("circle", "◯", "Kreis / Ellipse"), Triple("measure", "⇕", "Messen: Preis + Zeit")
    )

    private fun build() {
        ex = prefs.getString("startEx", "").takeUnless { it.isNullOrEmpty() } ?: prefs.getString("ex", "Binance") ?: "Binance"
        Api.instr(ex)?.let { m -> sel = prefs.getString("sel", "")?.takeIf { m.containsKey(it) } ?: m.keys.first() }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ui.BG)
            setPadding(dp(4), dp(2), dp(4), dp(4))
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.bg(Ui.CARD, dpf(10f))
            setPadding(dp(6), dp(4), dp(6), dp(4))
        }

        // Kopf: Coin, Börse, Preis, Indikatoren, Magnet, Vollbild
        headBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val home = label(20f, Ui.MUT).apply { text = "⌂"; setPadding(dp(4), 0, dp(10), 0); setOnClickListener { finish() } }
        dot = label(14f, Ui.DN).apply { text = "●"; setPadding(dp(4), 0, dp(8), 0) }
        symTv = label(16f, Ui.ACC, true).apply {
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = Ui.bg(Ui.BG, dpf(8f), Ui.ACC)
            setOnClickListener { if (Api.isInstr(ex)) pickCme() else openPicker() }
        }
        exBtn = chip(Api.exLabel(ex) + " ▾", false) { pickExchange() }
        priceTv = label(if (narrow) 16f else 22f, Ui.INK, true).apply {
            setPadding(dp(if (narrow) 6 else 10), 0, dp(6), 0)
            setOnClickListener { if (Api.isCme(ex)) Cme.sheet(this@TradingActivity, sel) }
        }
        chgTv = label(if (narrow) 12f else 15f, Ui.INK, true)
        val portraitPhone = narrow && resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE
        portrait = portraitPhone
        head.addView(home); head.addView(dot); head.addView(symTv)
        head.addView(exBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(6) })
        magBtn = chip("🧲", prefs.getBoolean("magnet", true)) { toggleMagnet() }
        if (portraitPhone) {
            // Handy hochkant: nichts seitlich schieben – Funktionen in einer aufklappbaren Liste (☰), Kurs in eigener Zeile
            head.addView(TextView(this), LinearLayout.LayoutParams(0, 1, 1f))
            lateinit var menuB: TextView
            menuB = chip("☰ ▾", false) { headMenu(menuB) }
            head.addView(menuB)
            headBox.addView(head)
            val row2 = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(3), 0, 0) }
            priceTv.setPadding(dp(4), 0, dp(6), 0)
            row2.addView(priceTv); row2.addView(chgTv)
            row2.addView(TextView(this), LinearLayout.LayoutParams(0, 1, 1f))
            sessBox = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            row2.addView(sessBox)
            headBox.addView(row2)
        } else {
            head.addView(priceTv); head.addView(chgTv)
            head.addView(TextView(this), LinearLayout.LayoutParams(0, 1, 1f))
            val lp = { LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(if (narrow) 4 else 6) } }
            head.addView(chip("ƒx", false) { pickIndicators() }, lp())
            head.addView(chip("✓", false) { openCheck() }, lp())
            head.addView(chip("★", false) { toggleFav() }, lp())
            head.addView(magBtn, lp())
            head.addView(chip("✎", false) { openEdit() }, lp())
            head.addView(chip("⋯ Mehr", false) { openMore() }, lp())
            head.addView(chip("⛶", false) { setFull(true) })
            headBox.addView(head)
        }
        // zweite Zeile: 24h-Werte links, Zeitrahmen-Ampel rechts
        val statsRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        statsTv = label(if (narrow) 10f else 11f, Ui.MUT).apply { setPadding(dp(4), dp(2), 0, dp(2)); maxLines = 1 }
        statsRow.addView(statsTv, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        ampelTv = label(if (narrow) 10.5f else 12f, Ui.INK, true).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(2), dp(8), dp(2)); background = Ui.bg(0x33000000, dpf(8f), Ui.LINE)
            setOnLongClickListener { Toast.makeText(this@TradingActivity, "Trend je Zeiteinheit: EMA 20 über/unter EMA 50 und Kurs über/unter EMA 50", Toast.LENGTH_LONG).show(); true }
        }
        statsRow.addView(ampelTv)
        headBox.addView(statsRow)
        tfRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        headBox.addView(tfRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        panel.addView(headBox)
        buildTf()

        // Werkzeugleiste links + Chart
        val body = LinearLayout(this)
        val tcol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // « einklappen (wieder öffnen über die Lasche » am Chart-Rand)
        tcol.addView(label(if (narrow) 13f else 16f, Ui.MUT, true).apply {
            text = if (prefs.getInt("tpTools", 0) == 1) "»" else "«"; gravity = Gravity.CENTER; setPadding(0, dp(3), 0, dp(3))
            background = Ui.bg(0x22000000, dpf(8f)); setOnClickListener { toggleTools() }
            setOnLongClickListener { Toast.makeText(this@TradingActivity, "Werkzeugleiste einklappen", Toast.LENGTH_SHORT).show(); true }
        }, LinearLayout.LayoutParams(dp(toolW), WRAP_CONTENT).apply { bottomMargin = dp(4) })
        for ((key, sym, name) in toolDefs) {
            val v = label(if (sym.length > 2) (if (narrow) 10f else 12f) else (if (narrow) 13f else 17f), Ui.INK, true).apply {
                text = sym; gravity = Gravity.CENTER
                setPadding(0, dp(if (narrow) 4 else 7), 0, dp(if (narrow) 4 else 7))
                background = Ui.bg(Ui.BG, dpf(8f), Ui.LINE)
                setOnClickListener { toggleTool(key) }
                setOnLongClickListener { Toast.makeText(this@TradingActivity, name, Toast.LENGTH_SHORT).show(); true }
            }
            if (key.isNotEmpty()) toolBtns[key] = v
            tcol.addView(v, LinearLayout.LayoutParams(dp(toolW), WRAP_CONTENT).apply { bottomMargin = dp(4) })
        }
        tcol.addView(label(17f, Ui.INK, true).apply {
            text = "↶"; gravity = Gravity.CENTER; setPadding(0, dp(7), 0, dp(7))
            background = Ui.bg(Ui.BG, dpf(8f), Ui.LINE); setOnClickListener { chart.undo() }
        }, LinearLayout.LayoutParams(dp(toolW), WRAP_CONTENT).apply { bottomMargin = dp(4) })
        tcol.addView(label(17f, Ui.INK, true).apply {
            text = "↷"; gravity = Gravity.CENTER; setPadding(0, dp(7), 0, dp(7))
            background = Ui.bg(Ui.BG, dpf(8f), Ui.LINE); setOnClickListener { chart.redo() }
        }, LinearLayout.LayoutParams(dp(toolW), WRAP_CONTENT).apply { bottomMargin = dp(4) })
        tcol.addView(label(17f, Ui.DN, true).apply {
            text = "🗑"; gravity = Gravity.CENTER; setPadding(0, dp(7), 0, dp(7))
            background = Ui.bg(Ui.BG, dpf(8f), Ui.LINE); setOnClickListener { confirmClear() }
        }, LinearLayout.LayoutParams(dp(toolW), WRAP_CONTENT))
        toolCol = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(tcol) }
        body.addView(toolCol, LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT).apply { rightMargin = dp(6) })
        if (!prefs.getBoolean("showTools", true)) toolCol.visibility = android.view.View.GONE

        chart = ChartView(this)
        chart.magnet = prefs.getBoolean("magnet", true)
        chart.showEma = prefs.getBoolean("ema", true)
        chart.showVol = prefs.getBoolean("vol", true)
        chart.showVwap = prefs.getBoolean("vwap", false)
        chart.showRsi = prefs.getBoolean("rsi", false)
        chart.showBb = prefs.getBoolean("bb", false)
        chart.showSma = prefs.getBoolean("sma", false)
        chart.showMacd = prefs.getBoolean("macd", false)
        chart.showStoch = prefs.getBoolean("stoch", false)
        chart.showLor = prefs.getBoolean("lor", false)
        chart.zones = prefs.getBoolean("zones", true)
        chart.liqOn = prefs.getBoolean("liq", true)
        chart.showLux = prefs.getBoolean("lux", false)
        chart.showAio = prefs.getBoolean("aio", false)
        applyLvl(); chart.showAnker = prefs.getBoolean("anker", false); chart.showLiqLv = prefs.getBoolean("liqlv", false); chart.showWave = prefs.getBoolean("welle", false)
        chart.showSf = prefs.getBoolean("sf", false)
        chart.setSk(prefs.getInt("skLen", 10), prefs.getFloat("skTgt", 0.618f).toDouble(), prefs.getBoolean("skGood", true))
        chart.showSk = prefs.getBoolean("sk", true)
        chart.showPlan = prefs.getBoolean("plan", false)
        applySig()
        chart.planCrv = prefs.getFloat("crv", 3f).toDouble(); chart.planTp1 = prefs.getBoolean("tp1", false)
        chart.loupeOn = prefs.getBoolean("loupe", true); chart.loupeZoom = prefs.getFloat("loupeZ", 2.4f)
        chart.showLiqLive = prefs.getBoolean("liqlive", false)
        applyHeat()
        chart.onDrawingsChanged = { saveDrawings() }
        chart.onToolDone = { for ((_, v) in toolBtns) styleChip(v, false); refreshFav() }
        val frame = android.widget.FrameLayout(this)
        frame.addView(chart)
        // Vollbild: schwebende Leiste mit Werkzeugen ein/aus, Indikatoren, Design, Check und Vollbild beenden
        val fsBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = android.view.View.GONE; tag = "exitFs"
            background = Ui.bg(Sheet.GLASS, dpf(12f), Ui.LINE); setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        fun fb(t: String, hint: String, click: () -> Unit) = fsBar.addView(label(16f, Ui.INK, true).apply {
            text = t; gravity = Gravity.CENTER
            setOnClickListener { click() }
            setOnLongClickListener { Toast.makeText(this@TradingActivity, hint, Toast.LENGTH_SHORT).show(); true }
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        fb("⛶", "Vollbild beenden") { setFull(false) }
        fb("✎", "Werkzeugleiste ein/aus") { toggleTools() }
        fb("★", "Favoriten-Leiste ein/aus") { toggleFav() }
        fb("☰", "Watchlist ein/aus") { toggleWatch() }
        fb("▶", "Replay") { if (replayOn) stopReplay() else startReplay() }
        fb("🧩", "Vorlagen") { pickTemplates() }
        fb("🧪", "Backtest") { openBacktest() }
        fb("ƒx", "Indikatoren") { pickIndicators() }
        fb("🎨", "Chart-Design") { pickLook() }
        fb("✓", "Pre-Trade-Check") { openCheck() }
        frame.addView(fsBar, android.widget.FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START; setMargins(dp(4), 0, 0, 0)
        })
        // ★ Favoriten-Leiste unten im Chart
        favRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), dp(3), dp(2), dp(3)) }
        favBox = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(favRow)
            background = Ui.bg(Sheet.GLASS, dpf(12f), Ui.LINE)
        }
        frame.addView(favBox, android.widget.FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; setMargins(dp(90), 0, dp(90), dp(24))
        })
        // ↶ Zurück / ↷ Wiederholen – erscheint, sobald es etwas rückgängig zu machen gibt
        val hist = LinearLayout(this)
        fun hb(t: String, click: () -> Unit) = label(15f, Ui.INK, true).apply {
            text = t; gravity = Gravity.CENTER
            background = Ui.bg(Sheet.GLASS, dpf(10f), Ui.LINE)
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setOnClickListener { click() }
        }
        val undoB = hb("↶ Zurück") { chart.undo() }
        val redoB = hb("↷ Vor") { chart.redo() }
        hist.addView(undoB); hist.addView(redoB, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(6) })
        frame.addView(hist, android.widget.FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.BOTTOM or Gravity.START; setMargins(dp(6), 0, 0, dp(30))
        })
        undoB.alpha = 0.35f; redoB.alpha = 0.35f
        chart.onHistory = { u, r ->
            // immer sichtbar; ausgegraut, wenn es nichts zurückzunehmen bzw. zu wiederholen gibt
            undoB.alpha = if (u) 1f else 0.35f; redoB.alpha = if (r) 1f else 0.35f
        }
        toolTab = label(16f, Ui.INK, true).apply {
            text = "»"; gravity = Gravity.CENTER
            background = Ui.bg(Sheet.GLASS, dpf(10f), Ui.LINE); setPadding(dp(6), dp(14), dp(6), dp(14))
            setOnClickListener { toggleTools() }
            setOnLongClickListener { Toast.makeText(this@TradingActivity, "Werkzeugleiste öffnen", Toast.LENGTH_SHORT).show(); true }
        }
        frame.addView(toolTab, android.widget.FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { gravity = Gravity.TOP or Gravity.START; topMargin = dp(56) })
        infoB = label(16f, Ui.MUT, true).apply { text = "ⓘ"; gravity = Gravity.CENTER; setOnClickListener { openInfo() }; contentDescription = "Auswertung für diesen Markt" }
        frame.addView(infoB, android.widget.FrameLayout.LayoutParams(dp(30), dp(30)).apply { gravity = Gravity.TOP or Gravity.END; setMargins(0, dp(2), dp(14), 0) })
        body.addView(frame, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        bodyRow = body; chartFrame = frame
        tabUi()
        buildReplayBar(frame)
        chart.onSignal = { k, key, t -> signal(k, key, t) }
        chart.onDemoTrade = { long, price -> demoAtPrice(long, price) }
        chart.onDemoMove = { id, which, v ->
            val p = Demo.acc(this)?.pos?.firstOrNull { it.id == id }
            val err = if (p == null) "Position nicht mehr offen" else Demo.move(this, id, which, v, demoPrice(p))
            if (err != null) Toast.makeText(this, "✗ $err", Toast.LENGTH_SHORT).show()
            else Toast.makeText(this, (when (which) { 0 -> "Limit"; 1 -> "Stop"; else -> "Ziel" }) + " → " + Ui.price(v), Toast.LENGTH_SHORT).show()
            demoAt = 0L; updDemo()
        }
        panel.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = dp(4) })
        if (demo) buildDemoBar()
        loadDrawings()
        refreshFav()
        intent.getStringExtra("coin")?.let { c ->
            val ie = intent.getStringExtra("ex")
            if (ie != null && Api.instr(ie)?.containsKey(c) == true) {
                if (!Api.isInstr(ex)) { prefs.edit().putString("selCrypto", sel).apply() }
                ex = ie; prefs.edit().putString("ex", ex).apply(); exBtn.text = Api.exLabel(ex) + " ▾"
                main.post { sel = ""; select(c) }
                return@let
            }
            if (Api.isInstr(ex)) { ex = "Binance"; prefs.edit().putString("ex", ex).apply(); exBtn.text = Api.exLabel(ex) + " ▾" }
            main.post { select(c) }
        }

        // Watchlist rechts (ein-/ausblendbar mit ☰): Kurs, %, Mini-Verlauf 24 h, Funding
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        watchBox = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false; addView(list)
            visibility = if (prefs.getBoolean("watch", false)) android.view.View.VISIBLE else android.view.View.GONE
        }
        body.addView(watchBox, LinearLayout.LayoutParams(dp(if (narrow) 140 else 180), MATCH_PARENT).apply { leftMargin = dp(6) })

        root.addView(panel, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        arrangePanels()
        setContentView(withTopBar(root))
        buildList()
        updMain()
        if (!prefs.getBoolean("hint4", false)) {
            Toast.makeText(this, "Zeichnung antippen = auswählen, ziehen = verschieben, Punkte ziehen = ändern · Preisachse/Zeitleiste ziehen = strecken", Toast.LENGTH_LONG).show()
            prefs.edit().putBoolean("hint4", true).apply()
        }
    }

    /** Anordnung: Werkzeuge links/rechts, Watchlist rechts/links, Kopfleiste oben/unten. */
    private fun arrangePanels() {
        val toolsRight = prefs.getInt("tpTools", 0) == 1
        val watchLeft = prefs.getInt("tpWatch", 0) == 1
        val headBottom = prefs.getInt("tpHead", 0) == 1
        for (v in listOf(toolCol, watchBox, chartFrame)) bodyRow.removeView(v)
        val seq = ArrayList<android.view.View>()
        if (!toolsRight) seq.add(toolCol)
        if (watchLeft) seq.add(watchBox)
        seq.add(chartFrame)
        if (!watchLeft) seq.add(watchBox)
        if (toolsRight) seq.add(toolCol)
        for (v in seq) {
            val lp = when (v) {
                chartFrame -> LinearLayout.LayoutParams(0, MATCH_PARENT, 1f)
                watchBox -> LinearLayout.LayoutParams(dp(if (resources.configuration.smallestScreenWidthDp < 600) 140 else 180), MATCH_PARENT)
                else -> LinearLayout.LayoutParams(WRAP_CONTENT, MATCH_PARENT)
            }
            if (v !== chartFrame) { if (seq.indexOf(v) < seq.indexOf(chartFrame)) lp.rightMargin = dp(6) else lp.leftMargin = dp(6) }
            bodyRow.addView(v, lp)
        }
        panel.removeView(headBox)
        if (headBottom) panel.addView(headBox) else panel.addView(headBox, 0)
        tabUi()
        (bodyRow.layoutParams as? LinearLayout.LayoutParams)?.let { it.topMargin = if (headBottom) 0 else dp(4); it.bottomMargin = if (headBottom) dp(4) else 0 }
    }

    private fun pickArrangement() {
        val opts = arrayOf(
            "✎ Werkzeuge: " + (if (prefs.getInt("tpTools", 0) == 1) "rechts" else "links"),
            "☰ Watchlist: " + (if (prefs.getInt("tpWatch", 0) == 1) "links" else "rechts"),
            "▭ Kopfleiste: " + (if (prefs.getInt("tpHead", 0) == 1) "unten" else "oben"))
        android.app.AlertDialog.Builder(this, R.style.DayDialog).setTitle("▦ Anordnung · antippen = wechseln")
            .setItems(opts) { _, w ->
                val k = arrayOf("tpTools", "tpWatch", "tpHead")[w]
                prefs.edit().putInt(k, 1 - prefs.getInt(k, 0)).apply()
                arrangePanels(); pickArrangement()
            }.setPositiveButton("Fertig", null).show()
    }

    /** Vollbild: nur noch der Chart, ohne Leisten. */
    private fun setFull(on: Boolean) {
        full = on
        val vis = if (on) android.view.View.GONE else android.view.View.VISIBLE
        headBox.visibility = vis
        toolCol.visibility = if (prefs.getBoolean(if (on) "fsTools" else "showTools", true)) android.view.View.VISIBLE else android.view.View.GONE
        tabUi()
        val content = findViewById<android.view.ViewGroup>(android.R.id.content).getChildAt(0) as? android.view.ViewGroup
        content?.getChildAt(0)?.visibility = vis    // DayOS-Leiste oben
        panel.findViewWithTag<android.view.View>("exitFs")?.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = if (on) (android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or android.view.View.SYSTEM_UI_FLAG_FULLSCREEN
            or android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE) else
            (android.view.View.SYSTEM_UI_FLAG_FULLSCREEN or android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
    }

    /** ⏰ Alarm-Liste aller Coins: an/aus, antippen = Coin öffnen und Alarm auswählen, löschen. */
    private fun openAlarms() {
        Sheet.open(this, "⏰ Alarme", side = false, widthDp = 420) { p, dlg ->
            fun fill() {
                p.removeAllViews()
                val keys = prefs.all.keys.filter { it.startsWith("dr_") }.sorted()
                var n = 0
                for (k in keys) {
                    val c = k.removePrefix("dr_")
                    val list = if (c == sel) chart.drawings else Drawing.listFromJson(prefs.getString(k, null))
                    for (d in list.filter { it.type == "alarm" && it.pts.isNotEmpty() }) {
                        n++
                        val st = if (d.off) "aus" else if (d.fired) "ausgelöst ✓" else "aktiv"
                        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(6), dp(6), dp(6)); background = Ui.bg(0x22000000, dpf(10f)) }
                        row.addView(label(15f, Ui.INK).apply {
                            text = "$c · ${Ui.price(d.pts[0].second)}  "; append(st)
                            setTextColor(if (d.off) Ui.MUT else Ui.INK)
                            setOnClickListener { dlg.dismiss(); if (c != sel) select(c); main.postDelayed({ chart.selectDrawing(chart.drawings.firstOrNull { it.type == "alarm" && it.pts[0].second == d.pts[0].second }) }, 600) }
                        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                        fun save() { if (c == sel) { saveDrawings(); chart.invalidate() } else prefs.edit().putString(k, Drawing.listToJson(list)).apply() }
                        row.addView(label(17f, Ui.INK, true).apply {
                            text = if (d.off || d.fired) "▶" else "⏸"; setPadding(dp(12), dp(6), dp(12), dp(6))
                            setOnClickListener { if (d.off || d.fired) { d.off = false; d.fired = false } else d.off = true; save(); fill() }
                        })
                        row.addView(label(17f, Ui.DN, true).apply {
                            text = "🗑"; setPadding(dp(10), dp(6), dp(10), dp(6))
                            setOnClickListener { if (c == sel) chart.drawings.remove(d) else list.remove(d); save(); fill() }
                        })
                        p.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(5) })
                    }
                }
                if (n == 0) Sheet.note(p, "Keine Alarme. Werkzeug ⏰ in der Leiste links, dann in den Chart tippen.")
                Sheet.note(p, "Geprüft wird bei jedem Kurs-Update der Coins aus Chart und Watchlist. ▶ = aktivieren, ⏸ = ausschalten.")
            }
            fill()
        }
    }

    /** ☰ aufklappbare Liste (Handy hochkant) statt seitlich scrollender Knopfleiste. */
    private fun headMenu(anchor: android.view.View) {
        val pm = android.widget.PopupMenu(this, anchor)
        val acts = listOf<Pair<String, () -> Unit>>(
            "ƒx  Indikatoren" to { pickIndicators() }, "✓  Pre-Trade-Check" to { openCheck() },
            "★  Favoriten-Leiste ein/aus" to { toggleFav() }, (if (chart.magnet) "🧲  Magnet ausschalten" else "🧲  Magnet einschalten") to { toggleMagnet() },
            "ⓘ  Auswertung zum Markt" to { openInfo() }, "⏰  Alarme" to { openAlarms() }, "✎  Bearbeiten" to { openEdit() }, "⛶  Vollbild" to { setFull(true) },
            "☰  Watchlist ein/aus" to { toggleWatch() }, "⋯  Mehr …" to { openMore() })
        acts.forEachIndexed { i, (t, _) -> pm.menu.add(0, i, i, t) }
        pm.setOnMenuItemClickListener { acts[it.itemId].second(); true }
        pm.show()
    }

    private fun toggleMagnet() {
        chart.magnet = !chart.magnet; prefs.edit().putBoolean("magnet", chart.magnet).apply(); styleChip(magBtn, chart.magnet)
        Toast.makeText(this, if (chart.magnet) "Magnet an: Punkte rasten an Open/High/Low/Close ein" else "Magnet aus", Toast.LENGTH_SHORT).show()
    }

    /** Alle weiteren Funktionen als Kachel-Raster – nichts muss mehr seitlich gescrollt werden. */
    private fun openMore() {
        Sheet.open(this, "Mehr", side = false, widthDp = 460) { p, d ->
            val items = listOf(
                Triple("☰", "Watchlist") { toggleWatch() }, Triple("▶", if (replayOn) "Replay beenden" else "Replay") { if (replayOn) stopReplay() else startReplay() },
                Triple("🧪", "Backtest") { openBacktest() }, Triple("🔍", "Scanner") { startActivity(android.content.Intent(this, ScannerActivity::class.java)) },
                Triple("🧩", "Vorlagen") { pickTemplates() }, Triple("🎨", "Design") { pickLook() },
                Triple("✎", "Werkzeuge ein/aus") { toggleTools() }, Triple("📒", "Journal") { startActivity(android.content.Intent(this, JournalActivity::class.java)) },
                Triple("📰", "Termine & News") { startActivity(android.content.Intent(this, NewsActivity::class.java)) },
                Triple("▦", "Anordnung") { pickArrangement() }, Triple("⏰", "Alarme") { openAlarms() }
            )
            for (row in items.chunked(3)) {
                val r = LinearLayout(this)
                for ((ic, name, act) in row) r.addView(label(14f, Ui.INK, true).apply {
                    text = "$ic\n$name"; gravity = Gravity.CENTER; setPadding(dp(6), dp(12), dp(6), dp(12))
                    background = Ui.bg(0x33000000, dpf(12f), Ui.LINE)
                    setOnClickListener { d.dismiss(); act() }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
                p.addView(r)
            }
        }
    }

    /** Werkzeugleiste links ein- oder ausblenden (getrennt gemerkt für Vollbild und normal). */
    private fun toggleTools() {
        val key = if (full) "fsTools" else "showTools"
        val on = !prefs.getBoolean(key, true)
        prefs.edit().putBoolean(key, on).apply()
        toolCol.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
        tabUi()
    }

    /** Lasche zeigen, wenn die Leiste eingeklappt ist (im Vollbild übernimmt das die Vollbild-Leiste). */
    private fun tabUi() {
        val t = toolTab ?: return
        val right = prefs.getInt("tpTools", 0) == 1
        t.text = if (right) "«" else "»"
        (t.layoutParams as? android.widget.FrameLayout.LayoutParams)?.let { it.gravity = Gravity.TOP or (if (right) Gravity.END else Gravity.START); t.layoutParams = it }
        t.visibility = if (!full && toolCol.visibility != android.view.View.VISIBLE) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun pickExchange() {
        val l = Api.exchanges
        AlertDialog.Builder(this, R.style.DayDialog)
            .setTitle("Börse / Markt")
            .setItems(l.map { Api.exLabel(it) }.toTypedArray()) { _, i ->
                val was = ex
                ex = l[i]; prefs.edit().putString("ex", ex).apply()
                exBtn.text = Api.exLabel(ex) + " ▾"
                when {
                    Api.isInstr(ex) -> { pickCme(); return@setItems }
                    Api.isInstr(was) -> { select(prefs.getString("selCrypto", coins[0]) ?: coins[0]); return@setItems }
                }
                chart.clear(); needFull = true; loadedKey = ""; showCached(); refreshSoon()
            }.show()
    }

    /** CME-Futures wie bei FundedNext (Kurse ca. 10 Min verzögert, kostenlos). */
    private fun pickCme() {
        if (Api.isCme(ex)) {
            Cme.picker(this, sel) { k ->
                if (Api.instr("CME")?.containsKey(sel) != true && Api.tradfi[sel] == null) prefs.edit().putString("selCrypto", sel).apply()
                sel = ""; select(k)
            }
            return
        }
        val m = Api.instr(ex) ?: return
        val keys = m.keys.toList()
        AlertDialog.Builder(this, R.style.DayDialog)
            .setTitle(if (Api.isCme(ex)) "CME-Futures · ca. 10 Min verzögert" else "TradFi 24/7 · Binance Futures, live")
            .setItems(keys.map { "$it   ${m[it]}" }.toTypedArray()) { _, i ->
                if (Api.instr("CME")?.containsKey(sel) != true && Api.tradfi[sel] == null) prefs.edit().putString("selCrypto", sel).apply()
                sel = ""; select(keys[i])
            }.show()
    }

    /** ✎ Bearbeiten-Modus am Gerät: Elemente ein/aus + Größe. Position setzt nur das PC-Terminal (Master). */
    private fun openEdit() {
        chart.editLayout = true
        val els = listOf("legend" to "Legende", "ohlc" to "OHLC-Zeile", "wm" to "Wasserzeichen", "sess" to "Sitzungs-Label",
            "tag" to "Preis-Tag + Countdown", "axis" to "Preisachse", "dash" to "AIO-Box", "osc" to "Oszillator-Bereich")
        val lay = try { org.json.JSONObject(prefs.getString("layout", "{}") ?: "{}") } catch (e: Exception) { org.json.JSONObject() }
        fun save() { prefs.edit().putString("layout", lay.toString()).apply(); chart.loadLook() }
        Sheet.open(this, "✎ Bearbeiten") { p, d ->
            d.setOnDismissListener { chart.editLayout = false }
            Sheet.note(p, "Am Gerät: ein/aus und Größe. Verschieben und Vorgaben für alle Geräte → PC-Terminal (Master).")
            for ((id, name) in els) {
                val o = lay.optJSONObject(id) ?: org.json.JSONObject().also { lay.put(id, it) }
                if (id == "wm") {
                    Sheet.toggle(p, name, null, prefs.getBoolean("chWm", true)) { on -> prefs.edit().putBoolean("chWm", on).apply(); chart.loadLook() }
                    continue
                }
                Sheet.toggle(p, name, null, o.optBoolean("on", true)) { on -> o.put("on", on); save() }
                val s = o.optInt("s", 100).let { if (it <= 0) 100 else it }.coerceIn(30, 300)
                Sheet.slider(p, "Größe", s - 30, 270, { "${it + 30} %" }) { v -> o.put("s", v + 30); save() }
            }
            Sheet.chips(p, listOf("Alles zurücksetzen"), -1) { _ ->
                for ((id, _) in els) lay.optJSONObject(id)?.let { it.remove("s"); it.remove("on") }
                save(); d.dismiss()
            }
        }
    }

    // ---------- Echtzeit: Binance-WebSocket (Spot + TradFi-Perps), sonst REST-Abfrage ----------
    private var streamKey = ""
    @Volatile private var wsAt = 0L
    @Volatile private var wsPending: Candle? = null
    private val wsFlush = Runnable {
        val c = wsPending ?: return@Runnable
        wsPending = null
        if (replayOn || loadedKey != streamKey) return@Runnable
        chart.merge(listOf(c)); val now = System.currentTimeMillis(); if (now - dataAt < 60_000) dataAt = now; barAlarm()
        if (ticks[sel] == null || ex != "Binance") { priceTv.text = Ui.price(c.c) }
    }
    private fun ensureStream() {
        val key = ex + sel + tf
        if (key == streamKey) return
        Stream.stop(); streamKey = key; wsAt = 0L
        if (ex != "Binance" && ex != "TradFi" && ex != "Binance Futures") return
        Stream.start(ex != "Binance", sel, tf) { c ->
            wsAt = System.currentTimeMillis()
            val first = wsPending == null
            wsPending = c
            if (first) main.postDelayed(wsFlush, 250)
        }
    }

    /** Indikatoren als halbdurchsichtige Leiste rechts: jeder Schalter wirkt sofort, Chart bleibt sichtbar. */
    private fun pickIndicators() {
        Sheet.open(this, "Indikatoren") { p, d ->
            d.setOnDismissListener { refreshFav() }
            fun t(key: String, name: String, sub: String?, def: Boolean = false, apply: (Boolean) -> Unit) =
                Sheet.toggle(p, name, sub, prefs.getBoolean(key, def)) { on -> prefs.edit().putBoolean(key, on).apply(); apply(on) }
            /** Schalter mit aufklappbaren Einstellungen darunter (nur sichtbar, wenn an). */
            fun g(key: String, name: String, sub: String?, def: Boolean = false, apply: (Boolean) -> Unit, opts: (LinearLayout) -> Unit) {
                val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, dp(6)); visibility = android.view.View.GONE }
                lateinit var more: TextView
                fun st() { more.visibility = if (prefs.getBoolean(key, def)) android.view.View.VISIBLE else android.view.View.GONE; if (more.visibility != android.view.View.VISIBLE) box.visibility = android.view.View.GONE; more.text = "⚙ Einstellen " + if (box.visibility == android.view.View.VISIBLE) "▴" else "▾" }
                t(key, name, sub, def) { apply(it); st() }
                more = label(13f, Ui.ACC, true).apply { setPadding(dp(12), dp(4), dp(12), dp(8)); setOnClickListener { if (box.childCount == 0) opts(box); box.visibility = if (box.visibility == android.view.View.VISIBLE) android.view.View.GONE else android.view.View.VISIBLE; st() } }
                p.addView(more); p.addView(box); st()
            }
            Sheet.section(p, "DayOS-Analyse")
            g("anker", "⚓ Anker", "VWAPs, EMAs, Zonen, Volumen-Kerzen", apply = { applyInd("anker", it) }) { b ->
                for ((k, n) in ANKER) Sheet.toggle(b, n, null, prefs.getBoolean("ak_$k", k != "eng" && k != "cvd")) { prefs.edit().putBoolean("ak_$k", it).apply(); applyLvl() }
                for ((k, n) in listOf("c1" to "Eigene EMA 1", "c2" to "Eigene EMA 2")) Sheet.slider(b, n, prefs.getInt("ak_$k", 0), 400, { if (it < 2) "aus" else "$it" }) { prefs.edit().putInt("ak_$k", if (it < 2) 0 else it).apply(); applyLvl() }
            }
            g("liq", "🔥 Liq-Heatmap", "wo viele Positionen liquidiert würden (Schätzung)", apply = { applyInd("liq", it) }) { heatControls(it) }
            g("liqlv", "🎯 Liquidation Levels", "hoher, mittlerer, niedriger Hebel (Schätzung)", apply = { applyInd("liqlv", it) }) { b ->
                for (z in Levels.LEV) Sheet.toggle(b, "${z.name}er Hebel (${z.x}x)", null, prefs.getBoolean("ll_${z.id}", true)) { prefs.edit().putBoolean("ll_${z.id}", it).apply(); applyLvl() }
                Sheet.toggle(b, "Schon berührte Level blass zeigen", null, prefs.getBoolean("ll_old", true)) { prefs.edit().putBoolean("ll_old", it).apply(); applyLvl() }
            }
            g("welle", "🌊 Wellenanker", "Schwung, Geldfluss, Punkte im Extrem, sechs Zeiteinheiten", apply = { applyInd("welle", it) }) { b ->
                for ((k, n) in WAVE) Sheet.toggle(b, n, null, prefs.getBoolean("wv_$k", true)) { prefs.edit().putBoolean("wv_$k", it).apply(); applyLvl() }
            }
            t("zones", "Zonen-Score", "Order Blocks, meistgehandelter Preis, Vector Candles") { applyInd("zones", it) }
            g("sk", "📐 SK-Sequenzen · GKL 50", "0→A impulsiv, Einstieg bei Berührung GKL 50, SL Punkt 0", apply = { applyInd("sk", it) }) { b ->
                Sheet.note(b, "Swing-Länge (Kerzen links/rechts)")
                val lens = listOf(5, 10, 15, 20)
                Sheet.chips(b, lens.map { "$it" }, lens.indexOf(prefs.getInt("skLen", 10))) { i -> prefs.edit().putInt("skLen", lens[i]).apply(); applySk() }
                Sheet.note(b, "Ziel (× Bewegung 0→A ab GKL 50)")
                val tg = listOf(0.618f, 0.786f, 1.0f, 1.618f)
                Sheet.chips(b, listOf("0,618", "0,786", "1,0", "1,618"), tg.indexOfFirst { Math.abs(it - prefs.getFloat("skTgt", 0.618f)) < 0.001f }) { i -> prefs.edit().putFloat("skTgt", tg[i]).apply(); applySk() }
                Sheet.toggle(b, "Nur geprüfte Sequenzen", "impulsiv + CVD in Trade-Richtung", prefs.getBoolean("skGood", true)) { prefs.edit().putBoolean("skGood", it).apply(); applySk() }
            }
            g("plan", "🧭 Trade-Plan an Zonen ★★☆+", "Einstieg, SL, BE und Ziel an der nächsten starken Zone", apply = { applyInd("plan", it) }) { b ->
                Sheet.note(b, "CRV (Ziel = Risiko × CRV)")
                val crvs = listOf(2f, 3f, 4f, 5f)
                Sheet.chips(b, listOf("1:2", "1:3", "1:4", "1:5"), crvs.indexOf(prefs.getFloat("crv", 3f))) { i -> prefs.edit().putFloat("crv", crvs[i]).apply(); chart.planCrv = crvs[i].toDouble(); chart.invalidate() }
                Sheet.toggle(b, "Teilgewinn TP1 (50 % raus)", "aus = ein volles Ziel, wie deine 3:1-Regel", prefs.getBoolean("tp1", false)) { prefs.edit().putBoolean("tp1", it).apply(); chart.planTp1 = it; chart.invalidate() }
            }
            t("aio", "AIO + Spot/Futures", "dein Indikator") { applyInd("aio", it) }
            t("lux", "LuxAlgo-Stil", "Order Blocks + Cluster") { applyInd("lux", it) }
            Sheet.section(p, "Signale")
            t("brk", "🚀 4h Ausbruch", "Einstieg, Stop, Teilgewinn und Ausstieg · nur Long, Regeln je Coin · auf 4h 2018–2026 geprüft: BTC 81 %, ETH 76 % Treffer, keine Garantie") { applySig() }
            t("btc15", "🎯 BTC 15m Signale", "nur BTC auf 15m · Long + Short · 2018–2026 geprüft: 81 % Treffer, keine Garantie") { applySig() }
            t("eth15", "🎯 ETH 15m Signale", "nur ETH auf 15m · nur Long · 2018–2026 geprüft: 80 % Treffer, keine Garantie") { applySig() }
            t("lor", "Lorentzian ML", "nach jdehorty – Kauf/Verkauf-Signale") { applyInd("lor", it) }
            Sheet.section(p, "Trend")
            t("ema", "EMA 20 / 50", null, true) { applyInd("ema", it) }
            t("vwap", "VWAP-Bänder ±1/2/3", "Hoss-Prinzip, Tages-Reset") { applyInd("vwap", it) }
            t("sma", "SMA 50 / 200", null) { applyInd("sma", it) }
            t("bb", "Bollinger-Bänder 20 / 2", null) { applyInd("bb", it) }
            Sheet.section(p, "Volumen & Schwung")
            t("vol", "Volumen", null, true) { applyInd("vol", it) }
            t("rsi", "RSI 14", null) { applyInd("rsi", it) }
            t("macd", "MACD 12 / 26 / 9", null) { applyInd("macd", it) }
            t("stoch", "Stochastik 14 / 3", null) { applyInd("stoch", it) }
            t("sf", "Spot gegen Futures (CVD)", "wer kauft gerade: Spot blau, Futures orange (Binance)") { applyInd("sf", it) }
            t("liqlive", "Liquidationen live", "echte Daten von OKX · rot = Longs, grün = Shorts") { applyInd("liqlive", it) }
        }
    }

    /** Chart-Design: wirkt sofort, gilt für alle Charts in DayOS. */
    private fun pickLook() {
        Sheet.open(this, "Chart-Design") { p, _ ->
            Sheet.section(p, "Farbwelt")
            Sheet.chips(p, listOf("Nacht", "OLED", "Neon", "Klassik", "Violett"), prefs.getInt("chTheme", 4)) { i -> prefs.edit().putInt("chTheme", i).apply(); chart.loadLook() }
            Sheet.section(p, "Darstellung")
            Sheet.chips(p, listOf("Kerzen", "Hohl", "Heikin-Ashi", "Fläche"), prefs.getInt("chStyle", 0)) { i -> prefs.edit().putInt("chStyle", i).apply(); chart.loadLook() }
            Sheet.section(p, "Anzeigen")
            fun t(k: String, n: String, sub: String?) = Sheet.toggle(p, n, sub, prefs.getBoolean(k, true)) { prefs.edit().putBoolean(k, it).apply(); chart.loadLook(); updSession() }
            t("chVolOp", "Kerzen nach Volumen durchsichtig", "blass = wenig Volumen, kräftig = sehr viel")
            t("chCd", "Countdown bis Kerzenschluss", "unter dem Preis rechts")
            t("chSess", "Aktuelle Sitzung oben anzeigen", "neben den Zeiteinheiten: Asien / London / New York / Wochenende, mit Restzeit")
            t("chSessBg", "Sitzungen im Chart einfärben", "bis 1h-Kerzen: Asien blau, London grün, NY orange, Überschneidung lila")
            t("chOhlc", "OHLC-Zeile oben", "Eröffnung, Hoch, Tief, Schluss der aktuellen Kerze")
            t("chWm", "Wasserzeichen", "Coin und Zeiteinheit groß im Hintergrund")
            t("chGrid", "Raster", null)
            Sheet.section(p, "Chart folgt dem Kurs")
            Sheet.note(p, "Der Chart läuft immer mit der Zeit nach rechts weiter. Zusätzlich: wer in die Vergangenheit gescrollt hat, springt nach dieser Zeit zurück zur aktuellen Kerze (Zoom und Preisskala bleiben).")
            val fs = listOf(0, 15, 30, 60, 180)
            Sheet.chips(p, listOf("Aus", "15 s", "30 s", "1 Min", "3 Min"), fs.indexOf(prefs.getInt("chFollow", 0))) { i -> prefs.edit().putInt("chFollow", fs[i]).apply(); chart.loadLook() }
            t("chSessLbl", "Sitzungsnamen im Chart", "kleine Beschriftung Asien / London / NY an den Farbfeldern")
            Sheet.section(p, "Bedienung")
            Sheet.note(p, "• Wischen und loslassen = Chart läuft weich nach\n• ⇥ unten rechts = zurück zur aktuellen Kerze\n• Zwei Finger = nur Zeit strecken/stauchen\n• Rechts an der Preisskala ziehen = Preis strecken · Doppeltipp dort = Auto\n• Lange drücken = Fadenkreuz mit OHLC\n• Zeichnen: Finger aufsetzen, mit Lupe hinziehen, loslassen")
        }
    }

    /** Pre-Trade-Check; übernimmt Einstieg/SL aus einer angetippten Long/Short-Position. */
    private fun openCheck() {
        val d = chart.selectedDrawing()
        if (d != null && (d.type == "long" || d.type == "short") && d.pts.size >= 2)
            TradeCheck.open(this, prefs, sel, d.pts[0].second, d.pts[1].second, d.type == "long")
        else TradeCheck.open(this, prefs, sel, null, null, null)
    }

    private fun applySk() = chart.setSk(prefs.getInt("skLen", 10), prefs.getFloat("skTgt", 0.618f).toDouble(), prefs.getBoolean("skGood", true))

    /** Heatmap verständlich einstellen: Voreinstellung, Farben, Feinjustierung – alles wirkt sofort. */
    private fun heatControls(box: LinearLayout) {
        Sheet.note(box, "Je heller ein Band leuchtet, desto mehr Positionen würden dort liquidiert. " +
            "Der Kurs läuft solche Bänder oft an – erreicht er sie, verschwinden sie. Rot/grün beschriftet = größte Short- bzw. Long-Liquidation. " +
            "Geschätzt aus dem Open Interest (Binance Futures).")
        val presets = listOf(Triple("Nur starke", 30, 10), Triple("Ausgewogen", 10, 11), Triple("Alles", 2, 14))
        val cur = presets.indexOfFirst { it.second == prefs.getInt("hmin", 15) && it.third == prefs.getInt("hgain", 15) }
        Sheet.chips(box, presets.map { it.first }, cur) { i ->
            prefs.edit().putInt("hmin", presets[i].second).putInt("hgain", presets[i].third).apply(); applyHeat()
        }
        val pals = listOf("CoinGlass", "Glut", "Blau", "Grün-Gelb").mapIndexed { i, n -> n to chart.heatStops(i).map { it or 0xFF000000.toInt() }.toIntArray() }
        val palRow = LinearLayout(this).apply { setPadding(0, dp(4), 0, dp(4)) }
        val palViews = ArrayList<LinearLayout>()
        fun markPal(sel: Int) = palViews.forEachIndexed { i, v -> v.background = Ui.bg(0x33000000, dpf(10f), if (i == sel) Ui.ACC else Ui.LINE, dp(2)) }
        pals.forEachIndexed { i, (n, cols) ->
            val v = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(6), dp(6), dp(6), dp(6))
                addView(Sheet.gradient(this@TradingActivity, cols), LinearLayout.LayoutParams(MATCH_PARENT, dp(10)))
                addView(label(12f, Ui.INK).apply { text = n; gravity = Gravity.CENTER; setPadding(0, dp(3), 0, 0) })
                setOnClickListener { prefs.edit().putInt("hpal", i).apply(); markPal(i); applyHeat() }
            }
            palViews.add(v)
            palRow.addView(v, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(5) })
        }
        markPal(prefs.getInt("hpal", 0))
        box.addView(palRow)
        Sheet.slider(box, "Sichtbar ab", prefs.getInt("hmin", 15), 50, { "$it %" }) { prefs.edit().putInt("hmin", it).apply(); applyHeat() }
        Sheet.slider(box, "Leuchtkraft", prefs.getInt("hgain", 15), 30, { String.format(java.util.Locale.GERMANY, "%.1f×", max(5, it) / 10f) }) {
            prefs.edit().putInt("hgain", max(5, it)).apply(); applyHeat()
        }
        Sheet.toggle(box, "Lila Hintergrund", "wie bei CoinGlass", prefs.getBoolean("hbg", true)) { prefs.edit().putBoolean("hbg", it).apply(); chart.heatBg = it }
        Sheet.toggle(box, "Profil + Summenkurve rechts", "offene Liquidität je Preis, rot = Shorts oben, grün = Longs unten", prefs.getBoolean("hside", true)) { prefs.edit().putBoolean("hside", it).apply(); chart.heatSide = it }
        Sheet.toggle(box, "Profil links anzeigen", "aus = rechts", prefs.getBoolean("hleft", true)) { prefs.edit().putBoolean("hleft", it).apply(); chart.heatLeft = it }
        Sheet.toggle(box, "Max. Liquidationen beschriften", "größte Short-Liq. über und Long-Liq. unter dem Kurs", prefs.getBoolean("hlbl", true)) { prefs.edit().putBoolean("hlbl", it).apply(); chart.heatLabels = it }
        Sheet.note(box, "Zeitraum (wie bei CoinGlass: welche Positionen zählen)")
        val wins = listOf(12, 24, 72, 168, 0)
        Sheet.chips(box, listOf("12 Std", "24 Std", "3 T", "7 T", "Alles"), wins.indexOf(prefs.getInt("hwin", 72))) { i ->
            prefs.edit().putInt("hwin", wins[i]).apply(); chart.heatWinH = wins[i]
        }
        Sheet.note(box, "Hebel im Modell")
        val levKeys = listOf("hl10" to "10x", "hl25" to "25x", "hl50" to "50x", "hl100" to "100x")
        val levRow = LinearLayout(this)
        for ((k, n) in levKeys) {
            val v = label(13f, Ui.INK).apply { text = n; gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8)) }
            fun st() { val on = prefs.getBoolean(k, true); v.setTextColor(if (on) Ui.BG else Ui.INK); v.background = Ui.bg(if (on) Ui.ACC else 0x33000000, dpf(10f), if (on) Ui.ACC else Ui.LINE, 2) }
            st()
            v.setOnClickListener { prefs.edit().putBoolean(k, !prefs.getBoolean(k, true)).apply(); st(); applyHeat() }
            levRow.addView(v, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(5) })
        }
        box.addView(levRow)
        box.addView(android.view.View(this), LinearLayout.LayoutParams(1, dp(8)))
    }

    private fun toggleTool(key: String) {
        val on = key.isNotEmpty() && chart.tool != key
        chart.tool = if (on) key else null
        for ((k, v) in toolBtns) styleChip(v, on && k == key)
        refreshFav()
        tplPop?.dismiss(); if (on && (key == "fib" || key == "ext")) tplPopup(key)
    }

    // ---------- Zeitrahmen-Ampel ----------

    private var ampelTv: TextView? = null
    private var ampelAt = 0L
    private var ampelKey = ""
    private var ampel: List<Pair<String, Int>> = emptyList()

    private fun loadAmpel() {
        if (!prefs.getBoolean("ampel", true)) { ampelTv?.visibility = android.view.View.GONE; return }
        val key = ex + sel
        if (key == ampelKey && System.currentTimeMillis() - ampelAt < 60_000) return
        ampelAt = System.currentTimeMillis(); ampelKey = key
        val e = ex; val s = sel
        io.execute {
            val out = ArrayList<Pair<String, Int>>()
            for (t in listOf("15m", "1h", "4h", "1T", "1W")) {
                val d = try {
                    val cs = Api.klinesEx(e, s, t, 120)
                    if (cs.size < 55) 0 else {
                        val c = cs.map { it.c }.toDoubleArray()
                        val e20 = Ind.ema(c, 20); val e50 = Ind.ema(c, 50); val n = c.size - 1
                        when {
                            e20[n] > e50[n] && c[n] > e50[n] -> 1
                            e20[n] < e50[n] && c[n] < e50[n] -> -1
                            else -> 0
                        }
                    }
                } catch (x: Exception) { 0 }
                out.add(t to d)
            }
            main.post { if (s == sel) { ampel = out; updAmpel() } }
        }
    }

    private fun updAmpel() {
        val tv = ampelTv ?: return
        if (!prefs.getBoolean("ampel", true) || ampel.isEmpty()) { tv.visibility = if (ampel.isEmpty() && prefs.getBoolean("ampel", true)) android.view.View.VISIBLE else android.view.View.GONE; if (ampel.isEmpty()) tv.text = "Trend …"; return }
        tv.visibility = android.view.View.VISIBLE
        val sb = android.text.SpannableStringBuilder()
        for ((t, d) in ampel) {
            val st = sb.length
            sb.append(t).append(if (d > 0) " ▲  " else if (d < 0) " ▼  " else " ■  ")
            sb.setSpan(android.text.style.ForegroundColorSpan(if (d > 0) Ui.UP else if (d < 0) Ui.DN else Ui.MUT), st, sb.length, 0)
        }
        val sum = ampel.sumOf { it.second }
        val f = when { sum >= 3 -> "Long-lastig"; sum <= -3 -> "Short-lastig"; else -> "gemischt" }
        val st = sb.length
        sb.append("→ ").append(f)
        sb.setSpan(android.text.style.ForegroundColorSpan(if (sum >= 3) Ui.UP else if (sum <= -3) Ui.DN else Ui.ACC), st, sb.length, 0)
        tv.text = sb
    }

    // ---------- Watchlist-Seitenleiste ----------

    private lateinit var watchBox: android.view.View
    private val sparks = HashMap<String, List<Double>>()
    private val fundings = HashMap<String, Double>()
    private var watchAt = 0L

    private fun toggleWatch() {
        val on = !prefs.getBoolean("watch", false)
        prefs.edit().putBoolean("watch", on).apply()
        watchBox.visibility = if (on) android.view.View.VISIBLE else android.view.View.GONE
        if (on) { watchAt = 0L; loadWatch() }
    }

    private fun loadWatch() {
        if (!prefs.getBoolean("watch", false) || System.currentTimeMillis() - watchAt < 300_000) return
        watchAt = System.currentTimeMillis()
        val cs = coins.toList()
        io.execute {
            for (c in cs) {
                try { sparks[c] = Api.klines(c, "1h", 24).map { it.c } } catch (e: Exception) { }
                try { Flow.funding(c)?.let { fundings[c] = it } } catch (e: Exception) { }
            }
            main.post { buildList() }
        }
    }

    // ---------- Alarme für Signale ----------

    private val notified = HashSet<String>()
    private var lastBigLiq = System.currentTimeMillis()

    private fun signal(kind: String, key: String, text: String) {
        val on = when (kind) { "sk" -> prefs.getBoolean("alSk", true); "zone" -> prefs.getBoolean("alZone", false); "liq" -> prefs.getBoolean("alLiq", false); else -> true }
        if (!on || !notified.add(key)) return
        Alarms.ring(this)
        Toast.makeText(this, "🔔 $sel: $text", Toast.LENGTH_LONG).show()
        Alarms.speak(this, "$sel. " + text.substringBefore(" · Einstieg"))
    }

    private fun checkBigLiq(l: List<Live.LiqEvent>) {
        val min = prefs.getInt("alLiqMin", 500) * 1000.0
        for (e in l) if (e.t > lastBigLiq && e.usd >= min) {
            lastBigLiq = e.t
            signal("liq", "liq${e.t}${e.price}", "große Liquidation ${Ui.vol(e.usd)} $ (${if (e.longLiq) "Longs" else "Shorts"}) bei ${Ui.price(e.price)}")
        }
    }

    // ---------- Replay (Kerze für Kerze üben) ----------

    private var replayOn = false
    private var replayAll: List<Candle> = emptyList()
    private var replayK = 0
    private var replayPlay = false
    private var replaySpeed = 1
    private var replayBar: LinearLayout? = null
    private var replayInfo: TextView? = null
    private val replayTick = object : Runnable {
        override fun run() {
            if (!replayOn || !replayPlay) return
            replayStep(1)
            if (replayK >= replayAll.size) { replayPlay = false; updReplay(); return }
            main.postDelayed(this, 1000L / replaySpeed)
        }
    }

    private fun startReplay() {
        if (chart.stale.isNotEmpty()) { Toast.makeText(this, "Kurse laden noch …", Toast.LENGTH_SHORT).show(); return }
        if (chart.candles.size < 100) { Toast.makeText(this, "Zu wenig Kerzen geladen", Toast.LENGTH_SHORT).show(); return }
        Sheet.open(this, "▶ Replay – Startpunkt", side = false, widthDp = 360) { p, d ->
            Sheet.note(p, "Der Chart wird zurückgesetzt und läuft dann Kerze für Kerze vorwärts – zum Üben ohne echtes Geld. Die Zukunft ist verdeckt.")
            val back = listOf(50, 150, 300, 600)
            Sheet.chips(p, back.map { "vor $it" }, -1) { i ->
                d.dismiss()
                replayAll = chart.candles.toList()
                replayK = (replayAll.size - back[i]).coerceAtLeast(30)
                replayOn = true; replayPlay = false
                chart.set(replayAll.subList(0, replayK), tf == "4h" || tf == "1T" || tf == "1W", true)
                replayBar?.visibility = android.view.View.VISIBLE
                updReplay()
            }
            Sheet.note(p, "Kerzen vor jetzt")
        }
    }

    private fun replayStep(d: Int) {
        replayK = (replayK + d).coerceIn(30, replayAll.size)
        if (d == 1) chart.merge(replayAll.subList(0, replayK).takeLast(2))
        else chart.set(replayAll.subList(0, replayK), tf == "4h" || tf == "1T" || tf == "1W", false)
        updReplay()
    }

    private fun updReplay() {
        replayInfo?.text = if (!replayOn) "" else {
            val left = replayAll.size - replayK
            "Replay · noch $left Kerzen · ${replaySpeed}× " + if (replayPlay) "▶" else "⏸"
        }
    }

    private fun stopReplay() {
        replayOn = false; replayPlay = false
        main.removeCallbacks(replayTick)
        replayBar?.visibility = android.view.View.GONE
        chart.clear(); needFull = true; loadedKey = ""; showCached(); refreshSoon()
    }

    private fun buildReplayBar(frame: android.widget.FrameLayout) {
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; visibility = android.view.View.GONE
            background = Ui.bg(Sheet.GLASS, dpf(12f), Ui.ACC); setPadding(dp(6), dp(4), dp(6), dp(4))
        }
        fun b(t: String, click: () -> Unit) = bar.addView(label(16f, Ui.INK, true).apply {
            text = t; gravity = Gravity.CENTER; setPadding(dp(10), dp(4), dp(10), dp(4)); setOnClickListener { click() }
        })
        b("⏮") { replayPlay = false; replayStep(-10) }
        b("◀") { replayPlay = false; replayStep(-1) }
        b("▶ ⏸") { replayPlay = !replayPlay; updReplay(); if (replayPlay) { main.removeCallbacks(replayTick); main.post(replayTick) } }
        b("▶|") { replayPlay = false; replayStep(1) }
        b("⏭") { replayPlay = false; replayStep(10) }
        b("1×/2×/5×") { replaySpeed = when (replaySpeed) { 1 -> 2; 2 -> 5; else -> 1 }; updReplay() }
        replayInfo = label(12f, Ui.ACC, true).apply { setPadding(dp(8), 0, dp(8), 0) }
        bar.addView(replayInfo)
        b("✕") { stopReplay() }
        replayBar = bar
        frame.addView(bar, android.widget.FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; setMargins(0, dp(40), 0, 0)
        })
    }

    // ---------- Backtest auf Knopfdruck (SK-Sequenzen) ----------

    private class Bt(val len: Int, val tgt: Double, val trades: Int, val wins: Int, val losses: Int, val sumR: Double, val maxDd: Double, val curve: List<Double>)

    private fun btRun(cs: List<Candle>, len: Int, tgt: Double): Bt {
        val r = Sk.compute(cs, len, 0.4, tgt, true)
        var acc = 0.0; var peak = 0.0; var dd = 0.0; var w = 0; var l = 0
        val curve = arrayListOf(0.0)
        for (t in r.trades) {
            if (t.result == 0) continue
            val risk = abs(t.entry - t.sl).coerceAtLeast(1e-12)
            val rr = when (t.result) { 1 -> abs(t.tp - t.entry) / risk; -1 -> -1.0; else -> {
                val ex = cs.getOrNull(t.iEnd)?.c ?: t.entry; (if (t.long) ex - t.entry else t.entry - ex) / risk } }
            if (t.result == 1) w++ else if (t.result == -1) l++
            acc += rr; curve.add(acc); peak = max(peak, acc); dd = max(dd, peak - acc)
        }
        return Bt(len, tgt, curve.size - 1, w, l, acc, dd, curve)
    }

    private fun openBacktest() {
        val cs = chart.candles.toList()
        if (cs.size < 200) { Toast.makeText(this, "Zu wenig Kerzen geladen", Toast.LENGTH_SHORT).show(); return }
        Toast.makeText(this, "Backtest läuft …", Toast.LENGTH_SHORT).show()
        val curLen = prefs.getInt("skLen", 10); val curTgt = prefs.getFloat("skTgt", 0.618f).toDouble()
        io.execute {
            val res = ArrayList<Bt>()
            for (len in listOf(5, 10, 15, 20)) for (tg in listOf(0.618, 0.786, 1.0, 1.618)) try { res.add(btRun(cs, len, tg)) } catch (e: Exception) { }
            main.post { if (!isFinishing) showBacktest(res, curLen, curTgt, cs.size) }
        }
    }

    private fun showBacktest(res: List<Bt>, curLen: Int, curTgt: Double, n: Int) {
        fun f(v: Double) = String.format(java.util.Locale.GERMANY, "%.3f", v).trimEnd('0').trimEnd(',')
        val cur = res.firstOrNull { it.len == curLen && abs(it.tgt - curTgt) < 1e-6 }
        Sheet.open(this, "🧪 Backtest · $sel $tf", widthDp = 440) { p, d ->
            Sheet.note(p, "SK-Sequenzen (nur geprüfte) auf den letzten $n Kerzen. CVD aus Kerzen geschätzt. Vergangene Ergebnisse sind keine Garantie.")
            if (cur != null) {
                Sheet.section(p, "Deine Einstellung · Swing $curLen · Ziel ${f(curTgt)}")
                val hit = if (cur.wins + cur.losses > 0) cur.wins * 100 / (cur.wins + cur.losses) else 0
                p.addView(label(16f, if (cur.sumR >= 0) Ui.UP else Ui.DN, true).apply {
                    text = "${cur.trades} Trades · $hit % Treffer · " + String.format(java.util.Locale.GERMANY, "%+.1f R · max. Rückgang %.1f R", cur.sumR, cur.maxDd)
                })
                if (cur.curve.size > 2) p.addView(LineView(this).apply { values = cur.curve; color = if (cur.sumR >= 0) Ui.UP else Ui.DN }, LinearLayout.LayoutParams(MATCH_PARENT, dp(120)))
            }
            Sheet.section(p, "Alle Varianten (beste oben) – antippen zum Übernehmen")
            for (b in res.sortedByDescending { it.sumR }) {
                val hit = if (b.wins + b.losses > 0) b.wins * 100 / (b.wins + b.losses) else 0
                val isCur = b.len == curLen && abs(b.tgt - curTgt) < 1e-6
                p.addView(label(14f, if (b.sumR >= 0) Ui.INK else Ui.MUT, isCur).apply {
                    text = (if (isCur) "▶ " else "") + "Swing ${b.len} · Ziel ${f(b.tgt)}   ${b.trades} Trades · $hit % · " + String.format(java.util.Locale.GERMANY, "%+.1f R", b.sumR)
                    setPadding(dp(10), dp(8), dp(10), dp(8)); background = Ui.bg(if (isCur) 0x33F7931A else 0x22000000, dpf(8f))
                    setOnClickListener {
                        prefs.edit().putInt("skLen", b.len).putFloat("skTgt", b.tgt.toFloat()).putBoolean("sk", true).apply()
                        applySk(); chart.showSk = true; d.dismiss()
                        Toast.makeText(this@TradingActivity, "✓ SK: Swing ${b.len}, Ziel ${f(b.tgt)} übernommen", Toast.LENGTH_SHORT).show()
                    }
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(4) })
            }
        }
    }

    // ---------- Chart-Vorlagen ----------

    private val tplKeys = listOf("ema", "vwap", "lor", "rsi", "vol", "zones", "lux", "aio", "sk", "plan", "brk", "btc15", "eth15", "liq", "liqlive", "sf", "anker", "liqlv", "welle", "chVolOp",
        "hpal", "hmin", "hgain", "hbg", "hside", "hlbl", "hwin", "hl10", "hl25", "hl50", "hl100", "skLen", "skTgt", "skGood", "crv", "tp1",
        "chTheme", "chStyle", "chCd", "chOhlc", "chWm", "chGrid", "chSessBg", "chSessLbl", "chFollow", "favs", "favBar", "showTools", "tf")

    private fun tplSnapshot(): org.json.JSONObject {
        val o = org.json.JSONObject()
        val all = prefs.all
        for (k in tplKeys) all[k]?.let { v -> o.put(k, org.json.JSONObject().put("t", when (v) { is Boolean -> "b"; is Int -> "i"; is Float -> "f"; is Long -> "l"; else -> "s" }).put("v", v)) }
        return o
    }

    private fun tplApply(o: org.json.JSONObject) {
        val e = prefs.edit()
        for (k in o.keys()) {
            val j = o.getJSONObject(k)
            when (j.getString("t")) {
                "b" -> e.putBoolean(k, j.getBoolean("v")); "i" -> e.putInt(k, j.getInt("v")); "f" -> e.putFloat(k, j.getDouble("v").toFloat())
                "l" -> e.putLong(k, j.getLong("v")); else -> e.putString(k, j.getString("v"))
            }
        }
        e.apply()
        recreate()
    }

    private fun preset(vararg on: String, extra: Map<String, Any> = emptyMap()): org.json.JSONObject {
        val o = org.json.JSONObject()
        for (k in listOf("ema", "vwap", "lor", "rsi", "vol", "zones", "lux", "aio", "sk", "plan", "brk", "btc15", "eth15", "liq", "liqlive", "sf", "anker", "liqlv", "welle", "bb", "sma", "macd", "stoch"))
            o.put(k, org.json.JSONObject().put("t", "b").put("v", k in on))
        for ((k, v) in extra) o.put(k, org.json.JSONObject().put("t", when (v) { is Boolean -> "b"; is Int -> "i"; else -> "s" }).put("v", v))
        return o
    }

    private fun pickTemplates() {
        Sheet.open(this, "🧩 Chart-Vorlagen") { p, d ->
            Sheet.note(p, "Eine Vorlage merkt sich Indikatoren, Heatmap, SK/Plan, Design, Favoriten und Zeiteinheit. Laden schaltet alles mit einem Tipp um.")
            Sheet.section(p, "Fertige Vorlagen")
            Sheet.button(p, "📐 SK-Setup  (SK, Zonen, Plan, EMA)") { d.dismiss(); tplApply(preset("sk", "zones", "plan", "ema", "vol", extra = mapOf("tf" to "15m"))) }
            Sheet.button(p, "⚓ Anker-Setup  (Anker, Wellenanker, Volumen)") { d.dismiss(); tplApply(preset("anker", "welle", "vol", extra = mapOf("tf" to "15m"))) }
            Sheet.button(p, "🔥 Heatmap-Scalp  (Liq-Heatmap, Liquidation Levels, Liquidationen)") { d.dismiss(); tplApply(preset("liq", "liqlive", "liqlv", "vol", extra = mapOf("tf" to "5m"))) }
            Sheet.button(p, "🧠 AIO-Analyse  (AIO, VWAP, RSI)") { d.dismiss(); tplApply(preset("aio", "vwap", "rsi", "ema", "vol", extra = mapOf("tf" to "1h"))) }
            Sheet.button(p, "✨ Sauber  (nur Kerzen + Volumen)") { d.dismiss(); tplApply(preset("vol")) }
            Sheet.section(p, "Eigene Vorlagen")
            val names = prefs.all.keys.filter { it.startsWith("tpl_") }.map { it.removePrefix("tpl_") }.sorted()
            if (names.isEmpty()) Sheet.note(p, "Noch keine eigenen Vorlagen.")
            for (n in names) {
                val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                row.addView(label(15f, Ui.INK, true).apply {
                    text = "▶  $n"; setPadding(dp(10), dp(10), dp(10), dp(10)); background = Ui.bg(0x33000000, dpf(10f), Ui.LINE)
                    setOnClickListener { d.dismiss(); try { tplApply(org.json.JSONObject(prefs.getString("tpl_$n", "{}") ?: "{}")) } catch (e: Exception) { } }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                row.addView(label(16f, Ui.DN, true).apply { text = "🗑"; setPadding(dp(12), dp(8), dp(8), dp(8)); setOnClickListener { prefs.edit().remove("tpl_$n").apply(); d.dismiss(); pickTemplates() } })
                p.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(5) })
            }
            Sheet.button(p, "💾 Aktuellen Chart als Vorlage speichern …", true) {
                val ed = EditText(this).apply { hint = "Name, z. B. Mein Morgen-Setup"; setTextColor(Ui.INK); setHintTextColor(Ui.MUT) }
                AlertDialog.Builder(this, R.style.DayDialog).setTitle("Vorlage speichern").setView(ed)
                    .setPositiveButton("Speichern") { _, _ ->
                        val n = ed.text.toString().trim().ifEmpty { "Vorlage ${names.size + 1}" }
                        prefs.edit().putString("tpl_$n", tplSnapshot().toString()).apply()
                        Toast.makeText(this, "✓ Vorlage „$n“ gespeichert", Toast.LENGTH_SHORT).show(); d.dismiss()
                    }.setNegativeButton("Abbrechen", null).show()
            }
        }
    }

    // ---------- Favoriten-Leiste (Schnellauswahl für Indikatoren und Werkzeuge) ----------

    private val indDefs = listOf(
        Triple("anker", "⚓ Anker", "VWAPs, EMAs, Zonen"), Triple("liqlv", "🎯 Level", "Liquidation Levels"), Triple("welle", "🌊 Welle", "Wellenanker"),
        Triple("ema", "EMA", "EMA 20 / 50"), Triple("vwap", "VWAP", "VWAP-Bänder"), Triple("lor", "ML", "Lorentzian ML"),
        Triple("rsi", "RSI", "RSI 14"), Triple("macd", "MACD", "MACD 12/26/9"), Triple("stoch", "Stoch", "Stochastik 14/3"),
        Triple("bb", "BB", "Bollinger 20/2"), Triple("sma", "SMA", "SMA 50 / 200"), Triple("vol", "Vol", "Volumen"),
        Triple("zones", "Zonen", "Zonen-Score"), Triple("lux", "Lux", "LuxAlgo-Stil"), Triple("aio", "AIO", "AIO + Wellenanker"),
        Triple("sk", "SK", "SK-Sequenzen GKL 50"), Triple("plan", "Plan", "Trade-Plan"), Triple("brk", "🚀 Ausbruch", "4h Ausbruch wie der Bot"), Triple("btc15", "🎯 BTC 15m", "BTC 15m Signale"), Triple("eth15", "🎯 ETH 15m", "ETH 15m Signale"), Triple("liq", "🔥 Heat", "Liq-Heatmap"),
        Triple("liqlive", "● Liq", "Liquidationen live"), Triple("sf", "S/F", "Spot gegen Futures")
    )
    private fun indDef(k: String) = k == "ema" || k == "vol"
    private lateinit var favRow: LinearLayout
    private lateinit var favBox: android.view.View

    /** Plan schaltet Zonen mit ein – und beim Ausschalten wieder aus, wenn der Plan sie eingeschaltet hat. */
    private fun planDep(on: Boolean) {
        if (on && !chart.zones) { chart.zones = true; prefs.edit().putBoolean("zones", true).putBoolean("zonesAuto", true).apply() }
        else if (!on && prefs.getBoolean("zonesAuto", false)) { chart.zones = false; prefs.edit().putBoolean("zones", false).putBoolean("zonesAuto", false).apply() }
    }

    /** Signal-Indikatoren für den aktuellen Coin und die Zeiteinheit; lädt für die 15m-Signale 90 Tage ältere Kerzen dazu. */
    private var sigKey = ""
    private fun applySig() {
        val on = Breakout.DEFS.filter { prefs.getBoolean(it.id, false) }; val ok = on.filter { it.coin.isEmpty() || it.coin == sel && it.tf == tf && ex != "CME" && ex != "TradFi" }
        chart.sigNote = (on - ok.toSet()).joinToString(" · ") { "${it.name}: nur für ${it.coin} auf ${it.tf}" }
        val key = "$ex:$sel"; if (sigKey != key || tf != "15m") { sigKey = ""; chart.sigPre = emptyList() }
        chart.sigs = ok.map { Breakout.def(it, sel) }; val c0 = chart.candles.firstOrNull()?.t ?: return
        if (ok.none { it.coin.isNotEmpty() } || sigKey == key || loadedKey != ex + sel + tf) return
        sigKey = key
        Bots.candles((if (ex == "Binance Futures") "Binance Futures:" else "Binance:") + sel, "15m", c0 - 90 * 86_400_000L, c0) { l ->
            if (sigKey == key) { if (l.isNullOrEmpty()) sigKey = "" else chart.sigPre = l }
        }
    }

    private fun applyInd(k: String, on: Boolean) {
        when (k) {
            "ema" -> chart.showEma = on; "vwap" -> chart.showVwap = on; "lor" -> chart.showLor = on
            "rsi" -> chart.showRsi = on; "vol" -> chart.showVol = on
            "macd" -> chart.showMacd = on; "stoch" -> chart.showStoch = on; "bb" -> chart.showBb = on; "sma" -> chart.showSma = on
            "zones" -> { chart.zones = on; prefs.edit().putBoolean("zonesAuto", false).apply() }; "lux" -> chart.showLux = on
            "aio" -> { chart.showAio = on; aioKey = ""; if (on) loadAio() }
            "sk" -> chart.showSk = on
            "brk", "btc15", "eth15" -> applySig()
            "plan" -> { chart.showPlan = on; planDep(on) }
            "liq" -> { chart.liqOn = on; if (on) { oiKey = ""; loadOi() } }
            "anker" -> { chart.showAnker = on; loadLvl() }; "welle" -> { chart.showWave = on; loadLvl() }
            "liqlv" -> { chart.showLiqLv = on; if (on) { oiKey = ""; loadOi() } }
            "liqlive" -> { chart.showLiqLive = on; liveLiq = 0L; loadLive() }
            "sf" -> { chart.showSf = on; sfAt = 0L; loadSf() }
        }
    }

    private fun favs(): List<String> = (prefs.getString("favs", null) ?: "anker,liq,liqlv,welle,ema,sk,fib,hline,long,short").split(",").filter { it.isNotBlank() }

    /** ★ Favoriten: ein Knopf, der eine aufklappbare Liste öffnet (kein seitliches Schieben mehr). */
    private fun refreshFav() {
        if (!::favRow.isInitialized) return
        favRow.removeAllViews()
        val fs = favItems()
        val onN = fs.count { it.third }
        lateinit var b: TextView
        b = label(13f, Ui.INK, true).apply {
            text = "★ Favoriten" + (if (onN > 0) " · $onN an" else "") + " ▾"; gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6)); background = Ui.bg(0x33000000, dpf(9f), Ui.LINE)
            setOnClickListener { favPopup(b) }
        }
        favRow.addView(b)
        favRow.addView(label(14f, Ui.MUT, true).apply { text = "✕"; setPadding(dp(8), dp(4), dp(8), dp(4)); setOnClickListener { toggleFav() } })
        favBox.visibility = if (prefs.getBoolean("favBar", true)) android.view.View.VISIBLE else android.view.View.GONE
    }

    /** (Schlüssel, Name mit Symbol, an?) aller Favoriten – Indikatoren und Werkzeuge. */
    private fun favItems(): List<Triple<String, String, Boolean>> = favs().mapNotNull { k ->
        val ind = indDefs.firstOrNull { it.first == k }
        val tl = toolDefs.firstOrNull { it.first == k && k.isNotEmpty() }
        if (ind == null && tl == null) null
        else Triple(k, if (ind != null) ind.second + "  " + ind.third else tl!!.second + "  " + tl.third, if (ind != null) prefs.getBoolean(k, indDef(k)) else chart.tool == k)
    }

    private fun favPopup(anchor: android.view.View) {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
        val pw = android.widget.PopupWindow(ScrollView(this).apply { addView(col) }, dp(260), WRAP_CONTENT, true)
        fun fill() {
            col.removeAllViews()
            for ((k, name, on) in favItems()) col.addView(label(14f, if (on) Ui.BG else Ui.INK, on).apply {
                text = (if (on) "✓ " else "    ") + name; maxLines = 1; setPadding(dp(10), dp(9), dp(10), dp(9))
                background = Ui.bg(if (on) Ui.ACC else 0x22000000, dpf(8f))
                setOnClickListener {
                    if (indDefs.any { it.first == k }) { val n = !prefs.getBoolean(k, indDef(k)); prefs.edit().putBoolean(k, n).apply(); applyInd(k, n); fill() }
                    else { pw.dismiss(); toggleTool(k) }
                    refreshFav()
                }
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(4) })
            col.addView(label(14f, Ui.MUT, true).apply { text = "⚙  Favoriten auswählen …"; setPadding(dp(10), dp(9), dp(10), dp(9)); setOnClickListener { pw.dismiss(); editFavs() } })
        }
        fill()
        pw.setBackgroundDrawable(Ui.bg(0xF2121922.toInt(), dpf(12f), Ui.LINE))
        pw.elevation = dpf(8f)
        val dm = resources.displayMetrics
        pw.showAsDropDown(anchor, 0, -dp(8), Gravity.START)
        pw.update(anchor, dp(260), minOf(dm.heightPixels / 2, dp(48) * (favItems().size + 1) + dp(16)))
    }

    /** Favoriten-Leiste schnell ein-/ausblenden (★ oben oder im Vollbild). */
    private fun toggleFav() {
        prefs.edit().putBoolean("favBar", !prefs.getBoolean("favBar", true)).apply()
        refreshFav()
    }

    private fun editFavs() {
        val cur = favs().toMutableSet()
        val d = Sheet.open(this, "Favoriten-Leiste") { p, _ ->
            Sheet.note(p, "Ausgewählte Indikatoren und Werkzeuge erscheinen unten im Chart als Schnellauswahl. Lange tippen auf ein Symbol zeigt den Namen.")
            Sheet.section(p, "Indikatoren (an/aus mit einem Tipp)")
            for ((k, _, n) in indDefs) Sheet.toggle(p, n, null, k in cur) { on -> if (on) cur.add(k) else cur.remove(k); saveFavs(cur) }
            Sheet.section(p, "Zeichenwerkzeuge")
            for ((k, s, n) in toolDefs) if (k.isNotEmpty()) Sheet.toggle(p, "$s   $n", null, k in cur) { on -> if (on) cur.add(k) else cur.remove(k); saveFavs(cur) }
        }
        d.setOnDismissListener { refreshFav() }
    }

    private fun saveFavs(cur: Set<String>) {
        val order = indDefs.map { it.first } + toolDefs.map { it.first }
        prefs.edit().putString("favs", order.filter { it in cur }.joinToString(",")).apply()
        refreshFav()
    }



    private fun confirmClear() {
        AlertDialog.Builder(this, R.style.DayDialog)
            .setTitle("Alle Zeichnungen und Alarme für $sel löschen?")
            .setPositiveButton("Löschen") { _, _ -> chart.clearDrawings() }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun loadDrawings() {
        chart.drawings = Drawing.listFromJson(prefs.getString("dr_$sel", null))
        chart.invalidate()
    }

    private fun saveDrawings() {
        prefs.edit().putString("dr_$sel", Drawing.listToJson(chart.drawings)).apply()
    }

    private var sessTv: TextView? = null
    /** Handy hochkant: Platz der Sitzungs-Anzeige in der Kurszeile. */
    private var sessBox: LinearLayout? = null
    private var portrait = false

    /** Marktphase (Asien/London/NY/Wochenende) oben in der Leiste neben den Zeiteinheiten. */
    private fun updSession() {
        val tv = sessTv ?: return
        if (!prefs.getBoolean("chSess", true)) { tv.visibility = android.view.View.GONE; return }
        TimeCheck.run()
        val (t, c) = Sessions.badge()
        tv.visibility = android.view.View.VISIBLE
        tv.text = t
        tv.background = Ui.bg((0x22 shl 24) or (c and 0xFFFFFF), dpf(8f), (0x99 shl 24) or (c and 0xFFFFFF))
    }

    private fun buildTf() {
        tfRow.removeAllViews()
        for (k in tfs.keys) {
            tfRow.addView(chip(k, k == tf) {
                tf = k; prefs.edit().putString("tf", k).apply()
                buildTf(); chart.clear(); needFull = true; showCached(); refreshSoon()
            }, (if (portrait) LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f) else LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)).apply { rightMargin = dp(if (narrow) 4 else 6) })
        }
        sessTv = label(if (narrow) 11f else 13f, Ui.INK).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(4), dp(10), dp(4)); maxLines = 1; setOnClickListener { SessionSheet.open(this@TradingActivity) } }
        val sb = sessBox
        if (sb != null) { sb.removeAllViews(); sb.addView(sessTv) }
        else {
            tfRow.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 1f))
            tfRow.addView(sessTv, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(8) })
        }
        updSession()
        updAmpel()
    }

    private fun buildList() {
        list.removeAllViews(); rows.clear()
        for (c in coins) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), dp(7), dp(10), dp(7))
                setOnClickListener { select(c) }
            }
            val l1 = LinearLayout(this)
            val n = label(15f, Ui.INK, true).apply { text = c }
            val p = label(15f, Ui.INK, true).apply { gravity = Gravity.END; text = "–" }
            l1.addView(n); l1.addView(p, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val l2 = LinearLayout(this)
            val v = label(11f, Ui.MUT).apply { text = "Vol –" }
            val ch = label(13f, Ui.MUT, true).apply { gravity = Gravity.END }
            l2.addView(v); l2.addView(ch, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            row.addView(l1); row.addView(l2)
            sparks[c]?.let { sp -> if (sp.size > 2) row.addView(LineView(this).apply { values = sp; color = if (sp.last() >= sp.first()) Ui.UP else Ui.DN },
                LinearLayout.LayoutParams(MATCH_PARENT, dp(34)).apply { topMargin = dp(3) }) }
            fundings[c]?.let { f -> row.addView(label(10f, if (f >= 0) Ui.MUT else Ui.UP).apply { text = String.format(java.util.Locale.GERMANY, "Funding %+.4f %%", f) }) }
            row.tag = c
            list.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(6) })
            rows[c] = arrayOf(p, ch, v)
        }
        markSel()
        for (c in coins) updRow(c, null)
    }

    private fun markSel() {
        for (i in 0 until list.childCount) {
            val r = list.getChildAt(i)
            r.background = Ui.bg(Ui.CARD, dpf(10f), if (r.tag == sel) Ui.ACC else Ui.CARD, dp(2))
        }
    }

    private fun select(c: String) {
        if (c !in coins) {
            coins = (coins + c).takeLast(20)
            prefs.edit().putString("coins", coins.joinToString(",")).apply()
            buildList()
        }
        if (c == sel) return
        sel = c; prefs.edit().putString("sel", c).apply()
        chart.tool = null; for ((_, v) in toolBtns) styleChip(v, false)
        markSel(); updMain(); chart.clear(); loadDrawings(); needFull = true; showCached(); refreshSoon()
    }

    private fun updRow(c: String, old: Tick?) {
        val t = ticks[c] ?: return
        val r = rows[c] ?: return
        r[0].text = Ui.price(t.p)
        r[1].text = Ui.pct(t.ch); r[1].setTextColor(if (t.ch >= 0) Ui.UP else Ui.DN)
        r[2].text = "Vol " + Ui.vol(t.v)
        if (old != null && old.p != t.p) {
            r[0].setTextColor(if (t.p > old.p) Ui.UP else Ui.DN)
            main.postDelayed({ r[0].setTextColor(Ui.INK) }, 700)
        }
    }

    private fun updMain() {
        symTv.text = if (Api.isCme(ex)) "$sel  ▾" else if (Api.isInstr(ex)) "${Api.instr(ex)?.get(sel) ?: sel}  ▾" else "$sel/USDT  ▾"
        chart.watermark = (if (Api.isInstr(ex)) (Api.instr(ex)?.get(sel) ?: sel) else "$sel/USDT") + " · " + tf
        updSession()
        val t = ticks[sel] ?: candleTick()
        if (t == null) { priceTv.text = "–"; chgTv.text = ""; statsTv.text = "Lade …"; return }
        val col = if (t.ch >= 0) Ui.UP else Ui.DN
        // Andere Börse: deren Kurs zeigen, nicht den von Binance
        priceTv.text = Ui.price((if (ex != "Binance" && chart.stale.isEmpty()) chart.candles.lastOrNull()?.c else null) ?: t.p); priceTv.setTextColor(col)
        chgTv.text = Ui.pct(t.ch); chgTv.setTextColor(col)
        statsTv.text = "24h Hoch ${Ui.price(t.h)}   Tief ${Ui.price(t.l)}   Vol ${Ui.vol(t.v)} $"
        chart.hi24 = t.h; chart.lo24 = t.l
    }

    /** Kopfzeile aus den Kerzen, wenn es keinen Binance-Ticker gibt (Kraken-only, CME). */
    private fun candleTick(): Tick? {
        val cs = chart.candles
        if (cs.size < 2) return null
        val last = cs.last()
        val since = last.t - 86_400_000L
        val day = cs.filter { it.t >= since }.ifEmpty { listOf(last) }
        val ref = day.first().o
        return Tick(last.c, if (ref > 0) (last.c - ref) / ref * 100 else 0.0, day.maxOf { it.h }, day.minOf { it.l }, day.sumOf { it.v })
    }

    private var barKey = ""
    private var barPx = 0.0
    /** Märkte ohne Binance-Spot-Kurs (CME, TradFi, nur auf anderer Börse): Alarme am Kurs des offenen Charts prüfen. */
    private fun barAlarm() {
        if (replayOn || chart.stale.isNotEmpty() || !Api.isInstr(ex) && ticks[sel] != null) return
        val px = chart.candles.lastOrNull()?.c ?: return; val k = ex + sel
        if (k == barKey) checkAlarms(sel, Tick(barPx, 0.0, 0.0, 0.0, 0.0), Tick(px, 0.0, 0.0, 0.0, 0.0))
        barKey = k; barPx = px
    }

    /** Alarme prüfen: Linie zwischen altem und neuem Preis gekreuzt → Ton + Meldung, Alarm gilt als ausgelöst (✓, in der Alarm-Liste wieder aktivierbar). */
    private fun checkAlarms(c: String, old: Tick?, now: Tick) {
        if (old == null) return
        val key = "dr_$c"
        val list = if (c == sel) chart.drawings else Drawing.listFromJson(prefs.getString(key, null))
        val hit = list.filter { d ->
            d.type == "alarm" && !d.off && !d.fired && d.pts.isNotEmpty() && run {
                val lvl = d.pts[0].second
                (old.p < lvl && now.p >= lvl) || (old.p > lvl && now.p <= lvl)
            }
        }
        if (hit.isEmpty()) return
        for (d in hit) d.fired = true
        prefs.edit().putString(key, Drawing.listToJson(list)).apply()
        if (c == sel) chart.invalidate()
        for (d in hit) {
            Toast.makeText(this, "⏰ $c hat ${Ui.price(d.pts[0].second)} erreicht", Toast.LENGTH_LONG).show()
            Alarms.speak(this, "Alarm: $c hat ${Ui.price(d.pts[0].second)} erreicht")
        }
        try {
            val tg = ToneGenerator(AudioManager.STREAM_ALARM, 100)
            tg.startTone(ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD, 2000)
            main.postDelayed({ tg.release() }, 2500)
        } catch (e: Exception) { }
        panel.background = Ui.bg(0xFF3A1F00.toInt(), dpf(12f))
        main.postDelayed({ panel.background = Ui.bg(Ui.CARD, dpf(12f)) }, 1500)
    }

    /** Coin-Auswahl: Favoriten mit Preis + Suche über alle USDT-Paare von Binance. */

    private fun openPicker() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(8), dp(14), dp(4)) }
        val search = EditText(this).apply {
            hint = "Coin suchen, z. B. PEPE"
            setTextColor(Ui.INK); setHintTextColor(Ui.MUT)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        box.addView(search)
        val listV = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(ScrollView(this).apply { addView(listV) }, LinearLayout.LayoutParams(MATCH_PARENT, dp(320)))
        val dlg = AlertDialog.Builder(this, R.style.DayDialog)
            .setTitle("Coin wählen")
            .setView(box)
            .setNegativeButton("Schließen", null)
            .create()

        fun row(c: String, fav: Boolean): LinearLayout = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(10), dp(6), dp(10))
            background = Ui.bg(if (c == sel) 0xFF2A1E0A.toInt() else Ui.CARD, dpf(8f))
            val t = ticks[c]
            addView(label(16f, if (fav) Ui.ACC else Ui.MUT, true).apply { text = if (fav) "★" else "☆"; setPadding(dp(4), 0, dp(10), 0) })
            addView(label(16f, Ui.INK, true).apply { text = c }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            if (t != null) {
                addView(label(15f, Ui.INK).apply { text = Ui.price(t.p); setPadding(0, 0, dp(12), 0) })
                addView(label(14f, if (t.ch >= 0) Ui.UP else Ui.DN, true).apply { text = Ui.pct(t.ch) })
            }
            setOnClickListener { dlg.dismiss(); select(c) }
            if (fav) setOnLongClickListener {
                if (coins.size > 1) {
                    coins = coins - c
                    prefs.edit().putString("coins", coins.joinToString(",")).apply()
                    buildList()
                    if (sel == c) select(coins[0])
                    Toast.makeText(this@TradingActivity, "$c aus Favoriten entfernt", Toast.LENGTH_SHORT).show()
                    dlg.dismiss(); openPicker()
                }
                true
            }
        }

        fun fill(q: String) {
            listV.removeAllViews()
            listV.addView(label(12f, Ui.MUT).apply { text = "Favoriten (lange drücken = entfernen)"; setPadding(0, dp(6), 0, dp(4)) })
            for (c in coins) if (q.isEmpty() || c.contains(q)) listV.addView(row(c, true), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(4) })
            if (q.isNotEmpty()) {
                listV.addView(label(12f, Ui.MUT).apply { text = "Alle Börsen (Börse antippen = dort öffnen)"; setPadding(0, dp(10), 0, dp(4)) })
                val hits = allSyms.entries.filter { it.key.startsWith(q) }.sortedBy { (if (it.key == q) "0" else "1") + it.key }.take(40)
                if (hits.isEmpty()) listV.addView(label(13f, Ui.MUT).apply { text = if (symLoading > 0) "Lade Listen der Börsen …" else "Nichts gefunden" })
                for ((c, exs) in hits) {
                    val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(8), dp(8), dp(8)); background = Ui.bg(Ui.CARD, dpf(8f)) }
                    r.addView(label(16f, Ui.INK, true).apply { text = "$c/USDT" })
                    val chips = LinearLayout(this).apply { setPadding(0, dp(4), 0, 0) }
                    for (e in Api.exchanges.filter { it in exs }) chips.addView(label(12f, if (e == ex) Ui.BG else Ui.INK, true).apply {
                        text = e; setPadding(dp(8), dp(5), dp(8), dp(5)); background = Ui.bg(if (e == ex) Ui.ACC else Ui.BG, dpf(8f), Ui.LINE)
                        setOnClickListener { dlg.dismiss(); openAt(e, c) }
                    }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(5) })
                    r.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) })
                    r.setOnClickListener { dlg.dismiss(); openAt(if (ex in exs) ex else Api.exchanges.first { it in exs }, c) }
                    listV.addView(r, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(4) })
                }
            }
        }
        fun norm(t: String) = t.uppercase().replace("/", "").replace("-", "").replace(" ", "").trim()
            .let { s -> listOf("USDT", "USDC", "USD").firstOrNull { s.length > it.length + 1 && s.endsWith(it) }?.let { s.removeSuffix(it) } ?: s }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun afterTextChanged(e: android.text.Editable?) { fill(norm(e.toString())) }
            override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
            override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}
        })
        fill("")
        dlg.show()

        // Coin-Listen aller Börsen parallel laden (einmal je App-Start)
        val todo = Api.exchanges.filter { !Api.isInstr(it) && it != "Kraken Futures" && it !in symDone }
        if (todo.isNotEmpty() && symLoading == 0) {
            val pool = java.util.concurrent.Executors.newFixedThreadPool(todo.size)
            symLoading = todo.size
            for (e in todo) pool.execute {
                val l = try { Api.symbols(e) } catch (x: Exception) { emptyList() }
                main.post {
                    symLoading--
                    if (l.isNotEmpty()) { symDone.add(e); for (c in l) allSyms.getOrPut(c) { HashSet() }.add(e) }
                    if (dlg.isShowing) fill(norm(search.text.toString()))
                }
            }
            pool.shutdown()
        }
    }

    private val allSyms = HashMap<String, MutableSet<String>>()
    private val symDone = HashSet<String>()
    private var symLoading = 0

    /** Coin auf einer bestimmten Börse öffnen (aus der Suche). */
    private fun openAt(e: String, c: String) {
        val was = ex
        ex = e; prefs.edit().putString("ex", ex).apply(); exBtn.text = Api.exLabel(ex) + " ▾"
        if (Api.isInstr(was)) sel = ""
        if (c == sel) { chart.clear(); needFull = true; loadedKey = ""; updMain(); showCached(); refreshSoon() } else select(c)
    }

    private fun editCoins() {
        val inp = EditText(this).apply {
            setText(coins.joinToString(", "))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            setTextColor(Ui.INK)
        }
        AlertDialog.Builder(this, R.style.DayDialog)
            .setTitle("Coins (gegen USDT, mit Komma)")
            .setView(inp)
            .setPositiveButton("Speichern") { _, _ ->
                val v = inp.text.toString().uppercase().split(Regex("[\\s,;]+"))
                    .map { it.replace(Regex("[^A-Z0-9]"), "").removeSuffix("USDT") }
                    .filter { it.isNotEmpty() }.distinct().take(12)
                if (v.isNotEmpty()) {
                    coins = v
                    prefs.edit().putString("coins", v.joinToString(",")).apply()
                    buildList()
                    if (sel !in coins) select(coins[0]) else refreshSoon()
                }
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun refreshSoon() {
        main.removeCallbacks(loop); main.postDelayed(loop, 150)
    }

    private fun parseTick(o: JSONObject) = Tick(
        o.getDouble("lastPrice"), o.getDouble("priceChangePercent"),
        o.getDouble("highPrice"), o.getDouble("lowPrice"), o.getDouble("quoteVolume")
    )

    private fun parseCandles(a: JSONArray): List<Candle> = (0 until a.length()).map {
        val k = a.getJSONArray(it)
        Candle(k.getLong(0), k.getDouble(1), k.getDouble(2), k.getDouble(3), k.getDouble(4), k.getDouble(7))
    }

    private var oiKey = ""
    private var oiTime = 0L
    private var aioKey = ""
    private var aioTime = 0L
    private var aioBusy = false
    private var domCache: Pair<Double, Double>? = null
    private var domTime = 0L

    private fun applyHeat() {
        val lev = booleanArrayOf(prefs.getBoolean("hl10", true), prefs.getBoolean("hl25", true), prefs.getBoolean("hl50", true), prefs.getBoolean("hl100", true))
        chart.heatWinH = prefs.getInt("hwin", 72)
        chart.heatLeft = prefs.getBoolean("hleft", true)
        chart.heatBg = prefs.getBoolean("hbg", true); chart.heatSide = prefs.getBoolean("hside", true); chart.heatLabels = prefs.getBoolean("hlbl", true)
        chart.setHeat(prefs.getInt("hpal", 0), prefs.getInt("hmin", 15) / 100f, prefs.getInt("hgain", 15) / 10f, lev)
    }

    /** Zusatzdaten für AIO laden und berechnen (bei Wechsel sofort, sonst jede Minute). */
    private fun loadAio() {
        if (!chart.showAio || aioBusy || chart.candles.size < 30) return
        val key = ex + sel + tf + chart.candles.size      // neue Kerze = neu rechnen
        if (key == aioKey && System.currentTimeMillis() - aioTime < 60_000) return
        aioBusy = true; aioKey = key; aioTime = System.currentTimeMillis()
        val s = sel; val t = tf; val iv = tfs[t] ?: "15m"
        val cs = chart.candles
        val needDom = System.currentTimeMillis() - domTime > 300_000
        io.execute {
            val spot = try { Flow.spot(s, iv, cs.size) } catch (e: Exception) { emptyList() }
            val fut = try { Flow.futures(s, iv, cs.size) } catch (e: Exception) { emptyList() }
            val oi = try { Api.openInterest(s, iv) } catch (e: Exception) { emptyList() }
            val fr = Flow.funding(s)
            val cb = Flow.coinbasePremium(s)
            val bfx = Flow.bitfinexLsChange(s)
            val dm = if (needDom) Flow.dominance() else null
            main.post {
                if (dm != null) { domCache = dm; domTime = System.currentTimeMillis() }
                val d = domCache
                io.execute {
                    val r = try { Aio.compute(cs, spot, fut, oi, fr, cb, bfx, d) } catch (e: Exception) { null }
                    main.post {
                        aioBusy = false
                        if (r != null && s == sel && t == tf && chart.candles.size == cs.size) chart.aio = r
                    }
                }
            }
        }
    }

    /** Open Interest für die Liq-Heatmap laden (bei Coin-/Zeitrahmen-Wechsel und alle 5 Minuten). */
    private fun loadOi() {
        val key = sel + tf
        if (!(chart.liqOn || chart.showLiqLv) || (key == oiKey && System.currentTimeMillis() - oiTime < 300_000)) return
        oiKey = key; oiTime = System.currentTimeMillis()
        val s = sel; val t = tf
        io.execute {
            val l = try { Api.openInterest(s, tfs[t]!!) } catch (e: Exception) { null }
            main.post {
                if (s != sel || t != tf) return@post
                if (l == null) { if (chart.liqOn) Toast.makeText(this, "Keine Futures-Daten für $s", Toast.LENGTH_SHORT).show() }
                else chart.setOi(l)
            }
        }
    }

    private var liveLiq = 0L
    private var liveBusy = false

    /** Liquidationen alle 15 s (nur wenn eingeschaltet). */
    private fun loadLive() {
        if (liveBusy || chart.candles.size < 2) return
        val now = System.currentTimeMillis()
        if (!chart.showLiqLive || now - liveLiq <= 15_000) return
        liveBusy = true; liveLiq = now
        val s = sel
        io.execute {
            val l = try { Live.okxLiquidations(s) } catch (e: Exception) { null }
            main.post {
                liveBusy = false
                if (s != sel) return@post
                if (l != null) {
                    checkBigLiq(l)
                    val t0 = chart.candles.firstOrNull()?.t ?: 0L
                    val seen = HashSet<String>()
                    chart.liqEvents = (chart.liqEvents + l).filter { it.t >= t0 && seen.add("${it.t}_${it.price}") }.takeLast(400)
                }
            }
        }
    }

    // ---------- Anker, Liquidation Levels, Wellenanker ----------

    private val ANKER = listOf("d" to "Tages-VWAP", "w" to "Wochen-VWAP", "m" to "Monats-VWAP", "ath" to "VWAP ab Allzeithoch", "atl" to "VWAP ab Allzeittief", "sw" to "VWAP ab letztem Swing-Hoch / -Tief", "open" to "Tages-Eröffnung",
        "e50" to "EMA 50", "e21" to "EMA 21 (bis 1h)", "tri" to "Dreiecke an Swing-Hochs / -Tiefs", "zones" to "Angebot- / Nachfrage-Zonen", "vec" to "Volumen-Kerzen einfärben", "eng" to "Engulfing-Kerzen", "cvd" to "CVD-Fenster (geschätzt)")
    private val WAVE = listOf("area" to "Geldfluss (grün / rot)", "dots" to "Punkte (Wellen kreuzen im Extrem)", "div" to "Divergenz-Linien", "strip" to "Trend-Streifen unten (EMA 50)")
    private fun applyLvl() {
        chart.akOpt = Levels.AkOpt(Levels.AK_KEYS.filter { prefs.getBoolean("ak_$it", it != "eng" && it != "cvd") }.toSet(), prefs.getInt("ak_c1", 0), prefs.getInt("ak_c2", 0))
        chart.llOn = Levels.LEV.map { it.id }.filter { prefs.getBoolean("ll_$it", true) }.toSet(); chart.llOld = prefs.getBoolean("ll_old", true)
        chart.wvOn = WAVE.map { it.first }.filter { prefs.getBoolean("wv_$it", true) }.toSet()
    }

    private val lvlIo = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var lvlKey = ""
    private val lvlAt = HashMap<String, Long>()
    /** Gröbere Kerzen für Anker (alle 5 min) und Richtung je Zeiteinheit für den Wellenanker (5m/15m jede Minute, sonst alle 5 min). */
    private fun loadLvl() {
        if (!chart.showAnker && !chart.showWave) return
        val key = "$ex:$sel:$tf"; val now = System.currentTimeMillis(); if (key != lvlKey) { lvlKey = key; lvlAt.clear() }
        val e = ex; val s = sel
        fun due(n: String, ms: Long) = (now - (lvlAt[n] ?: 0L) >= ms).also { if (it) lvlAt[n] = now }
        if (chart.showAnker && due("ank", 300_000)) lvlIo.execute {
            fun g(t: String, old: List<Candle>) = try { Api.klinesEx(e, s, t, 1000) } catch (x: Exception) { old }
            val o = chart.lvl; val r = Levels.Src(g("1h", o.h), g("1T", o.d), g("1W", o.w)); main.post { if (key == lvlKey) chart.lvl = r }
        }
        if (chart.showWave) for ((t, ms) in Levels.MTF) if (due("w$t", if (t == "5m" || t == "15m") 60_000 else 300_000)) lvlIo.execute {
            val v = try { val n = System.currentTimeMillis(); Levels.waveDir(Api.klinesEx(e, s, t, 300).filter { it.t + ms <= n }) } catch (x: Exception) { return@execute }
            main.post { if (key == lvlKey) chart.mtf = chart.mtf + (t to v) }
        }
    }

    /** ⓘ: Auswertung für den gewählten Markt. */
    private var infoB: TextView? = null
    private fun updInfo() {
        val m = Analysis.of(this, ex, sel); val ts = m?.getJSONArray("tfs"); val t = ts?.let { l -> (0 until l.length()).map { l.getJSONObject(it) }.let { x -> x.firstOrNull { it.getString("tf") == Analysis.tfOf(tf) } ?: x[0] } }
        val c = t?.let { Analysis.VERDICT.getValue(it.getString("verdict")).second }
        infoB?.apply { setTextColor(c ?: Ui.MUT); background = Ui.bg(Sheet.GLASS, dpf(15f), c ?: Ui.LINE) }
    }
    private fun openInfo() = Analysis.sheet(this, ex, sel, tf, { updInfo() }) { inds, t ->
        for (k in inds) if (indDefs.any { it.first == k }) { prefs.edit().putBoolean(k, true).apply(); applyInd(k, true) }
        if (t != tf && t in tfs) { tf = t; prefs.edit().putString("tf", t).apply(); buildTf(); chart.clear(); needFull = true; showCached(); refreshSoon() }
        refreshFav(); updInfo()
        if (inds.isNotEmpty()) Toast.makeText(this, "✓ Eingeschaltet: " + inds.mapNotNull { k -> indDefs.firstOrNull { it.first == k }?.second }.joinToString(", "), Toast.LENGTH_LONG).show()
    }

    /** Vorlagen neben dem Fib-/Ext-Knopf; der Chart bleibt dabei bedienbar. */
    private var tplPop: android.widget.PopupWindow? = null
    private fun tplPopup(key: String) {
        val v = toolBtns[key]?.takeIf { it.isShown } ?: chart; val cur = DrawTpl.def(this, key); val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(6), dp(6), dp(6), dp(6)) }
        val pw = android.widget.PopupWindow(col, dp(220), WRAP_CONTENT, false); pw.isOutsideTouchable = true; tplPop = pw
        col.addView(label(12f, Ui.MUT).apply { text = "Vorlage – oder gleich zeichnen"; setPadding(dp(10), dp(4), dp(10), dp(6)) })
        DrawTpl.list(this, key).forEachIndexed { i, x -> val on = if (cur == null) i == (if (key == "fib") 2 else 0) else x.same(cur)
            col.addView(label(14f, if (on) Ui.BG else Ui.INK, on).apply { text = x.name; maxLines = 1; setPadding(dp(10), dp(9), dp(10), dp(9)); background = Ui.bg(if (on) Ui.ACC else 0x22FFFFFF, dpf(8f)); setOnClickListener { DrawTpl.use(this@TradingActivity, key, x); pw.dismiss() } }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(4) }) }
        pw.setBackgroundDrawable(Ui.bg(0xF2121922.toInt(), dpf(12f), Ui.LINE)); pw.elevation = dpf(8f)
        val at = IntArray(2); v.getLocationInWindow(at); pw.showAtLocation(chart, Gravity.TOP or Gravity.START, if (v === chart) at[0] + dp(8) else at[0] + v.width + dp(6), at[1] + if (v === chart) dp(60) else 0)
    }

    private var sfAt = 0L
    private var sfKey = ""

    /** Spot- und Futures-Kerzen mit echtem Kaufvolumen (Binance) für die CVD-Leiste, alle 30 s. */
    private fun loadSf() {
        if (!chart.showSf) return
        val key = sel + tf
        if (key == sfKey && System.currentTimeMillis() - sfAt < 30_000) return
        sfAt = System.currentTimeMillis(); sfKey = key
        val s = sel; val iv = Api.tfs[tf] ?: "15m"
        io.execute {
            val sp = try { Flow.spot(s, iv, 1000) } catch (e: Exception) { emptyList() }
            val fu = try { Flow.futures(s, iv, 1000) } catch (e: Exception) { emptyList() }
            main.post { if (s == sel && key == sel + tf) chart.setSf(sp, fu) }
        }
    }

    // ---------- Demo-Trading (Kachel „Demo-Trading“): gleicher Chart plus Long/Short mit Spielgeld ----------

    private val demo by lazy { intent.getBooleanExtra("demo", false) }
    private var demoTv: TextView? = null
    private var demoPosTv: TextView? = null
    private var demoAt = 0L

    private fun buildDemoBar() {
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(5), 0, dp(2)) }
        demoTv = label(if (narrow) 12f else 14f, Ui.INK, true).apply { maxLines = 2; setPadding(dp(6), 0, dp(4), 0); setOnClickListener { Demo.account(this@TradingActivity) { updDemo() } } }
        bar.addView(demoTv, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        fun b(t: String, col: Int, click: () -> Unit) = label(if (narrow) 13f else 15f, if (col == 0) Ui.INK else Ui.BG, true).apply {
            text = t; gravity = Gravity.CENTER; maxLines = 1; setPadding(dp(if (narrow) 10 else 18), dp(9), dp(if (narrow) 10 else 18), dp(9))
            background = if (col == 0) Ui.bg(Ui.BG, dpf(10f), Ui.LINE) else Ui.bg(col, dpf(10f)); setOnClickListener { click() }
            bar.addView(this, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { leftMargin = dp(5) })
        }
        b("📊", 0) { startActivity(android.content.Intent(this, DemoStatsActivity::class.java)) }
        demoPosTv = b("Offen 0", 0) { Demo.positions(this, { demoPrice(it) }) { updDemo() } }
        b("▲ Long", Ui.UP) { demoOrder(true) }
        b("▼ Short", Ui.DN) { demoOrder(false) }
        panel.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        if (Demo.acc(this) == null) main.post { if (!isFinishing) Demo.account(this) { updDemo() } }
        updDemo()
    }

    /** Läuft gerade der passende Chart, dessen Kurs nehmen, sonst den zuletzt geprüften. */
    private fun demoPrice(p: DemoEngine.Pos): Double =
        if (!replayOn && p.coin == sel && p.ex == ex && loadedKey == ex + sel + tf) chart.candles.lastOrNull()?.c ?: p.last else p.last

    private fun demoOrder(long: Boolean) {
        if (replayOn) { Toast.makeText(this, "Erst Replay beenden – Demo läuft auf dem aktuellen Kurs", Toast.LENGTH_SHORT).show(); return }
        val px = chart.candles.lastOrNull()?.c
        if (px == null || loadedKey != ex + sel + tf || chart.stale.isNotEmpty()) { Toast.makeText(this, "Kurs lädt noch …", Toast.LENGTH_SHORT).show(); return }
        Demo.ticket(this, ex, sel, tf, long, px, chart.selectedDrawing()) { demoAt = 0L; updDemo() }
    }

    /** „+“ am Fadenkreuz → Demo-Order ab diesem Preis (Stop 1 % dahinter, Ziel 3R – im Ticket änderbar). */
    private fun demoAtPrice(long: Boolean, price: Double) {
        if (replayOn) { Toast.makeText(this, "Erst Replay beenden – Demo läuft auf dem aktuellen Kurs", Toast.LENGTH_SHORT).show(); return }
        val px = chart.candles.lastOrNull()?.c
        if (px == null || loadedKey != ex + sel + tf || chart.stale.isNotEmpty()) { Toast.makeText(this, "Kurs lädt noch …", Toast.LENGTH_SHORT).show(); return }
        val t = chart.candles.last().t; val sl = price * (if (long) 0.99 else 1.01)
        Demo.ticket(this, ex, sel, tf, long, px, Drawing(if (long) "long" else "short", mutableListOf(t to price, t to sl))) { demoAt = 0L; updDemo() }
    }

    private var closedAt = 0L
    private var closedKey = ""
    private var closedBoxes: List<ChartView.DemoBox> = emptyList()

    /** Abgeschlossene Demo-Trades dieses Coins als Boxen (aus dem Journal, höchstens alle 10 s neu gelesen). */
    private fun closedDemo(): List<ChartView.DemoBox> {
        val key = ex + sel
        if (key == closedKey && System.currentTimeMillis() - closedAt < 10_000) return closedBoxes
        closedKey = key; closedAt = System.currentTimeMillis()
        closedBoxes = try {
            Journal.load(this).filter { it.demo && it.coin == sel && it.status in listOf(1, -1, 2) && it.tEnd > 0 }.takeLast(30).map { e ->
                ChartView.DemoBox(e.long, true, e.entry, e.sl, e.tp, e.t, e.tEnd, e.exit, false,
                    (if (e.long) "▲ " else "▼ ") + Demo.money(e.pnl, true) + " · " + e.reason, if (e.status == 2) 0 else e.status)
            }
        } catch (x: Exception) { emptyList() }
        return closedBoxes
    }

    private fun updDemo() {
        val a = Demo.acc(this)
        chart.demoLines = emptyList()
        if (a == null) { demoTv?.text = "🎮 Konto anlegen"; chart.demoBoxes = emptyList(); return }
        val open = a.pos.filter { it.open }.sumOf { it.pnl(demoPrice(it)) }
        val mPct = if (a.bal > 0) a.used / a.bal * 100 else 0.0
        demoTv?.text = "🎮 ${Demo.money(a.bal + open)} ⚙" + (if (a.pos.any { it.open }) "\noffen ${Demo.money(open, true)}" else "") +
            (if (a.used > 0) (if (a.pos.any { it.open }) " · " else "\n") + "Margin ${Demo.money(a.used)} (${String.format(java.util.Locale.GERMANY, "%.1f", mPct)} %)" else "")
        demoTv?.setTextColor(if (a.pos.none { it.open }) Ui.INK else if (open >= 0) Ui.UP else Ui.DN)
        demoPosTv?.text = "Offen ${a.pos.size}"
        chart.demoBoxes = if (replayOn) emptyList() else closedDemo() + a.pos.filter { it.coin == sel && it.ex == ex }.map { p ->
            val pnl = p.pnl(demoPrice(p)) + p.realized; val r = if (p.risk > 0) pnl / p.risk else 0.0
            ChartView.DemoBox(p.long, p.open, p.entry, p.sl, p.tp, if (p.open) p.filledAt else p.since, 0L, 0.0, true,
                (if (p.long) "▲ LONG " else "▼ SHORT ") + "${p.lev.toInt()}x · " +
                    (if (p.open) Demo.money(pnl, true) + String.format(java.util.Locale.GERMANY, " · %+.2f R", r) else "Limit wartet " + Ui.price(p.entry)),
                if (!p.open) 0 else if (pnl >= 0) 1 else -1,
                p.id, p.mg.filter { it.on && !(it.kind == 2 && kotlin.math.abs(p.lvl(it.r) - p.tp) < p.rDist * 0.01) }.map { Triple(it.r, it.label(), it.done) }, p.rDist)
        }
    }

    private fun demoTick() {
        if (!demo && Demo.acc(this) == null) return
        updDemo()
        if (System.currentTimeMillis() - demoAt < 5000) return
        demoAt = System.currentTimeMillis()
        Demo.sync(this) { l ->
            if (isFinishing) return@sync
            for (t in l) Toast.makeText(this, "🎮 $t", Toast.LENGTH_LONG).show()
            updDemo()
        }
    }

    private fun refresh() {
        ensureStream()
        showCached(); loadBars(); loadTicks()
        demoTick()
        loadAmpel(); loadWatch(); loadSf()
        loadOi()
        loadAio()
        loadLive()
        loadLvl(); updInfo()
    }

    private fun updDot() = dot.setTextColor(if (tickOk && barsOk) Ui.UP else Ui.DN)

    /** Kerzen des offenen Charts: voller Verlauf nach einem Wechsel, sonst nur was fehlt (auch nach längerer Pause). */
    private fun loadBars() {
        val s = sel; val t = tf; val exNow = ex
        val key = exNow + s + t
        if (replayOn || key in loading) return
        val now = System.currentTimeMillis(); val last = chart.candles.lastOrNull()?.t ?: 0L
        val gap = now - dataAt > 60_000
        val need = if (gap) ChartCache.need(last, ChartCache.MS[t] ?: 900_000L, now) else 3
        val full = needFull || loadedKey != key || need > 250
        // Läuft der WebSocket, kommen neue Kerzen von dort – REST nur für den Verlauf und nach einer Pause
        if (!full && !gap && now - wsAt <= 5000) { barsOk = true; updDot(); return }
        loading.add(key)
        chartIo.execute {
            val cf = try { Api.klinesEx(exNow, s, t, if (full) ChartCache.MAX else need) } catch (e: Exception) { null }
            main.post {
                loading.remove(key)
                if (isFinishing || isDestroyed || s != sel || t != tf || exNow != ex) return@post
                barsOk = cf != null; updDot()
                if (cf == null || replayOn) return@post
                dataAt = System.currentTimeMillis()
                if (exNow != "Binance" && cf.isNotEmpty()) priceTv.text = Ui.price(cf.last().c)
                if (Api.isInstr(exNow) || ticks[s] == null) main.post { updMain() }
                if (full) {
                    val keep = chart.candles.isNotEmpty() && cf.isNotEmpty(); chart.stale = ""
                    chart.set(cf, longTf(t), !keep)
                    loadedKey = key; needFull = false; sigKey = ""; applySig(); saveCache()
                } else if (loadedKey == key) { chart.stale = ""; chart.merge(cf) }
                barAlarm()
            }
        }
    }

    private fun loadTicks() {
        if (busy) return
        busy = true
        val cs = coins + Alarms.coins(this)
        tickIo.execute {
            var ok = true
            val nt = HashMap<String, Tick>()
            try { for (o in Api.tickers(cs)) nt[o.getString("symbol").removeSuffix("USDT")] = parseTick(o) } catch (e: Exception) { ok = false }
            main.post {
                busy = false
                if (isFinishing || isDestroyed) return@post
                for ((c, tk) in nt) {
                    val old = ticks[c]; ticks[c] = tk
                    updRow(c, old); checkAlarms(c, old, tk)
                }
                updMain()
                tickOk = ok; updDot()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        KeepAlive.start(this)
        if (full) setFull(true) else Ui.immersive(this)
        if (dataAt > 0 && !replayOn && System.currentTimeMillis() - dataAt > 60_000) markStale()      // nach einer Pause: alte Kerzen zeigen, Fehlendes kommt gleich
        main.removeCallbacks(loop); main.post(loop)
        Updater.autoCheck(this)
    }

    override fun onPause() {
        super.onPause()
        saveCache()
        main.removeCallbacks(loop); tplPop?.dismiss()
        Stream.stop(); streamKey = ""
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) { if (full) setFull(true) else Ui.immersive(this) }
    }
}
