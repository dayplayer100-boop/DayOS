package com.dayplayer.dayos

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import org.json.JSONArray
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Gemeinsame Datenquelle für Bildschirmschoner und Morgen-Ansicht (mit Zwischenspeicher). */
object Feed {
    val ticks = HashMap<String, Pair<Double, Double>>()      // Coin → (Preis, 24h %)
    var spark: List<Double> = emptyList(); var sparkLbl: List<String> = emptyList(); var sparkCoin = ""
    var wx: Wx.Now? = null
    var fuel: List<Fuel.St>? = null; var fuelErr: String? = null
    var fng: Market.Fng? = null
    var candles: List<Candle> = emptyList(); var candleKey = ""
    private val at = HashMap<String, Long>()
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var busy = false

    private fun stale(k: String, ms: Long) = System.currentTimeMillis() - (at[k] ?: 0L) > ms
    private fun mark(k: String) { at[k] = System.currentTimeMillis() }

    fun favs(ctx: Context): List<String> =
        ctx.getSharedPreferences("trading", Context.MODE_PRIVATE).getString("coins", null)?.split(",")?.filter { it.isNotBlank() }
            ?: listOf("BTC", "ETH", "SOL", "XRP", "BNB", "DOGE")

    fun refresh(ctx: Context, need: Set<String>, done: () -> Unit) {
        if (busy) return
        busy = true
        val app = ctx.applicationContext
        val hp = Sys.prefs(app)
        val (coin, tf) = lastChart(app)
        io.execute {
            try {
                if (stale("ticks", 10_000)) try {
                    val cs = (favs(app) + coin).distinct()
                    val sym = cs.joinToString(",", "[", "]") { "\"${it}USDT\"" }
                    val a = JSONArray(Net.get("https://api.binance.com/api/v3/ticker/24hr?symbols=" + URLEncoder.encode(sym, "UTF-8")))
                    for (i in 0 until a.length()) {
                        val o = a.getJSONObject(i)
                        ticks[o.getString("symbol").removeSuffix("USDT")] = o.getDouble("lastPrice") to o.getDouble("priceChangePercent")
                    }
                    mark("ticks")
                } catch (e: Exception) { }
                if ((need.contains("btc") || need.contains("morning")) && (stale("spark", 300_000) || sparkCoin != coin)) try {
                    val k = Api.klines(coin, "1h", 25)
                    spark = k.map { it.c }; sparkLbl = k.map { SimpleDateFormat("HH", Locale.GERMANY).format(Date(it.t)) }; sparkCoin = coin
                    mark("spark")
                } catch (e: Exception) { }
                if ((need.contains("weather") || need.contains("morning") || need.contains("clock")) && stale("wx", 900_000)) try {
                    wx = Wx.get(Place.lat(app), Place.lon(app)); mark("wx")
                } catch (e: Exception) { }
                if (need.contains("morning") && stale("fuel", 900_000)) {
                    val key = hp.getString("fuelKey", "") ?: ""
                    if (key.isBlank()) { fuel = null; fuelErr = "key" } else try {
                        fuel = Fuel.list(Place.lat(app), Place.lon(app), hp.getInt("fuelRad", 5), hp.getString("fuelType", "e5") ?: "e5", key.trim())
                        fuelErr = null; mark("fuel")
                    } catch (e: Exception) { fuelErr = e.message ?: "Fehler" }
                }
                if ((need.contains("market") || need.contains("morning")) && stale("fng", 1_800_000)) try { fng = Market.fng(); mark("fng") } catch (e: Exception) { }
                val ck = coin + tf
                if (need.contains("chart") && (stale("candles", 30_000) || candleKey != ck)) try {
                    candles = Api.klinesEx("Binance", coin, tf, 200); candleKey = ck; mark("candles")
                } catch (e: Exception) { }
            } finally {
                main.post { busy = false; done() }
            }
        }
    }

    fun invalidateFuel() { at.remove("fuel") }

    /** Zuletzt geöffneter Chart (Coin + Zeiteinheit) – zeigt der Bildschirmschoner. */
    fun lastChart(ctx: Context): Pair<String, String> {
        val tp = ctx.getSharedPreferences("trading", Context.MODE_PRIVATE)
        val coin = tp.getString("sel", null)?.takeIf { it.isNotBlank() } ?: "BTC"
        val tf = tp.getString("tf", null)?.takeIf { it.isNotBlank() } ?: "1h"
        return coin to tf
    }
}

/** Szenen für Bildschirmschoner und Morgen-Ansicht. */
object Scenes {
    val ALL = linkedMapOf(
        "clock" to "🕐  Uhr groß", "btc" to "₿  Kurs groß + 24h", "coins" to "📋  Favoriten-Kurse",
        "chart" to "📈  Chart", "weather" to "🌤  Wetter", "morning" to "☕  Morgen-Übersicht", "market" to "🧭  Angst & Gier"
    )
    val DEFAULT = listOf("chart")

    /** Vom Bildschirmschoner gesetzt: Schriftgröße und Textfarbe (Morgen-Ansicht: 1,0 / weiß). */
    var scale = 1f
    var ink = Ui.INK
    var clockStyle = 0

    private fun tv(c: Context, size: Float, col: Int, bold: Boolean = false, t: String = "") = TextView(c).apply {
        textSize = size * scale; setTextColor(if (col == Ui.INK) ink else col); text = t; gravity = Gravity.CENTER
        if (bold) typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = false
    }

    private fun col(c: Context) = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }

    private fun card(c: Context) = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.bg(0x22FFFFFF, c.dpf(18f), 0x22FFFFFF, 1)
        setPadding(c.dp(18), c.dp(14), c.dp(18), c.dp(14))
    }

    fun greeting(): String {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        return when (h) { in 4..10 -> "Guten Morgen"; in 11..16 -> "Guten Tag"; in 17..21 -> "Guten Abend"; else -> "Gute Nacht" }
    }

    fun dateText(): String = SimpleDateFormat("EEEE, d. MMMM", Locale.GERMANY).format(Date())

    fun clockView(c: Context, size: Float, sec: Boolean = false) = TextClock(c).apply {
        val f = if (sec) "HH:mm:ss" else "HH:mm"
        format24Hour = f; format12Hour = f; textSize = size * scale; setTextColor(ink); gravity = Gravity.CENTER
        typeface = when (clockStyle) {
            1 -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            2 -> Typeface.create("sans-serif", Typeface.BOLD)
            3 -> Typeface.MONOSPACE
            else -> Typeface.create("sans-serif-thin", Typeface.NORMAL)
        }
        includeFontPadding = false
    }

    fun build(c: Context, id: String): View = when (id) {
        "clock" -> col(c).apply {
            addView(clockView(c, if (c.resources.configuration.smallestScreenWidthDp < 600) 88f else 150f, Sys.prefs(c).getBoolean("saverSec", false)))
            val sp = Sys.prefs(c)
            if (sp.getBoolean("saverClockDate", true)) addView(tv(c, 26f, Ui.MUT, false, dateText()).apply { setPadding(0, c.dp(8), 0, c.dp(14)) })
            val line = ArrayList<String>()
            val sc = sp.getString("saverCoin", "BTC") ?: "BTC"
            if (sp.getBoolean("saverClockBtc", true)) Feed.ticks[sc]?.let { line.add("$sc " + Ui.price(it.first) + "  " + Ui.pct(it.second)) }
            if (sp.getBoolean("saverClockWx", true)) Feed.wx?.let { line.add(Wx.icon(it.code) + " " + String.format(Locale.GERMANY, "%.0f °C", it.temp)) }
            if (line.isNotEmpty()) addView(tv(c, 22f, Ui.ACC, false, line.joinToString("     ")))
        }
        "btc" -> col(c).apply {
            val coin = Feed.sparkCoin.ifEmpty { Sys.prefs(c).getString("saverCoin", "BTC") ?: "BTC" }
            val t = Feed.ticks[coin]
            addView(tv(c, 26f, Ui.MUT, false, "$coin / USDT"))
            addView(tv(c, if (c.resources.configuration.smallestScreenWidthDp < 600) 56f else 110f, if ((t?.second ?: 0.0) >= 0) Ui.UP else Ui.DN, true, t?.let { Ui.price(it.first) } ?: "…"))
            addView(tv(c, 30f, if ((t?.second ?: 0.0) >= 0) Ui.UP else Ui.DN, false, t?.let { Ui.pct(it.second) + "  in 24 h" } ?: ""))
            if (Feed.spark.size > 2 && Sys.prefs(c).getBoolean("saverSpark", true)) addView(LineView(c).apply {
                values = Feed.spark; labels = Feed.sparkLbl
                color = if (Feed.spark.last() >= Feed.spark.first()) Ui.UP else Ui.DN
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(170)).apply { topMargin = c.dp(18); leftMargin = c.dp(60); rightMargin = c.dp(60) })
        }
        "coins" -> col(c).apply {
            addView(tv(c, 24f, Ui.MUT, false, "Favoriten").apply { setPadding(0, 0, 0, c.dp(12)) })
            val grid = LinearLayout(c)
            val favs = Feed.favs(c).take(Sys.prefs(c).getInt("saverCoinsN", 8))
            for (half in favs.chunked((favs.size + 1) / 2)) {
                val colL = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
                for (coin in half) {
                    val t = Feed.ticks[coin]
                    val r = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(c.dp(16), c.dp(8), c.dp(16), c.dp(8)) }
                    r.addView(tv(c, 26f, Ui.INK, true, coin).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(c.dp(110), ViewGroup.LayoutParams.WRAP_CONTENT))
                    r.addView(tv(c, 26f, Ui.INK, false, t?.let { Ui.price(it.first) } ?: "…").apply { gravity = Gravity.END }, LinearLayout.LayoutParams(c.dp(170), ViewGroup.LayoutParams.WRAP_CONTENT))
                    r.addView(tv(c, 20f, if ((t?.second ?: 0.0) >= 0) Ui.UP else Ui.DN, false, t?.let { Ui.pct(it.second) } ?: "").apply { gravity = Gravity.END },
                        LinearLayout.LayoutParams(c.dp(120), ViewGroup.LayoutParams.WRAP_CONTENT))
                    colL.addView(r)
                }
                grid.addView(colL)
            }
            addView(grid)
        }
        "chart" -> FrameLayout(c).apply {
            val (coin, ctf) = Feed.lastChart(c)
            val tp = c.getSharedPreferences("trading", Context.MODE_PRIVATE)
            val ch = ChartView(c).apply {
                compact = true; showEma = Sys.prefs(c).getBoolean("saverChartEma", true); showVol = true
                // Zonen-Score und SK-Sequenzen immer mit anzeigen (Einstellungen wie im Chart)
                zones = true; skCompact = true
                setSk(tp.getInt("skLen", 10), tp.getFloat("skTgt", 0.618f).toDouble(), tp.getBoolean("skGood", true))
                showSk = true
            }
            if (Feed.candles.size > 2) ch.set(Feed.candles, ctf == "1T", true)
            addView(ch, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT).apply { setMargins(c.dp(20), c.dp(70), c.dp(20), c.dp(20)) })
            val t = Feed.ticks[coin]
            addView(tv(c, 34f, Ui.INK, true, "$coin · $ctf  " + (t?.let { Ui.price(it.first) + "   " + Ui.pct(it.second) } ?: "")).apply {
                setTextColor(if ((t?.second ?: 0.0) >= 0) Ui.UP else Ui.DN); setPadding(c.dp(24), c.dp(16), 0, 0)
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        "weather" -> weatherView(c, true, Sys.prefs(c).getBoolean("saverWxHourly", true))
        "market" -> col(c).apply {
            val f = Feed.fng
            addView(tv(c, 26f, Ui.MUT, false, "Angst & Gier-Index"))
            if (f == null) addView(tv(c, 30f, Ui.MUT, false, "Lade …")) else {
                addView(GaugeView(c).apply { value = f.value; label = f.label }, LinearLayout.LayoutParams(c.dp(380), c.dp(230)))
                addView(SparkView(c).apply { values = f.history }, LinearLayout.LayoutParams(c.dp(600), c.dp(110)).apply { topMargin = c.dp(10) })
                addView(tv(c, 16f, Ui.MUT, false, "letzte 30 Tage"))
            }
        }
        "morning" -> morningView(c, false)
        else -> View(c)
    }

    fun weatherView(c: Context, big: Boolean, hourly: Boolean = true): View {
        val w = Feed.wx
        val box = col(c)
        box.addView(tv(c, if (big) 24f else 16f, Ui.MUT, false, "Wetter · " + Place.name(c)))
        if (w == null) { box.addView(tv(c, 26f, Ui.MUT, false, "Lade …")); return box }
        val top = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(tv(c, if (big) 96f else 52f, Ui.INK, false, Wx.icon(w.code)))
        val r = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(18), 0, 0, 0) }
        r.addView(tv(c, if (big) 84f else 44f, Ui.INK, false, String.format(Locale.GERMANY, "%.0f°", w.temp)).apply { gravity = Gravity.START })
        r.addView(tv(c, if (big) 22f else 15f, Ui.MUT, false, Wx.text(w.code) + String.format(Locale.GERMANY, " · %.0f° / %.0f°", w.tMin, w.tMax)).apply { gravity = Gravity.START })
        top.addView(r)
        box.addView(top)
        box.addView(tv(c, if (big) 20f else 14f, Ui.MUT, false,
            String.format(Locale.GERMANY, "☔ %d %%   💨 %.0f km/h   🌅 %s   🌇 %s", w.rain, w.wind, w.sunrise, w.sunset)).apply { setPadding(0, c.dp(8), 0, 0) })
        if (hourly) box.addView(LineView(c).apply { values = w.hourTemp; labels = w.hours.map { "$it h" }; unit = "°"; color = 0xFFFFB020.toInt() },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, c.dp(if (big) 150 else 110)).apply { topMargin = c.dp(10); if (big) { leftMargin = c.dp(60); rightMargin = c.dp(60) } })
        box.addView(tv(c, if (big) 20f else 14f, Ui.MUT, false,
            "Morgen " + Wx.icon(w.tomorrowCode) + " " + Wx.text(w.tomorrowCode) + String.format(Locale.GERMANY, " · %.0f° / %.0f°", w.tomorrowMin, w.tomorrowMax)))
        return box
    }

    fun fuelView(c: Context): View {
        val box = card(c)
        val hp = Sys.prefs(c)
        val type = Fuel.TYPES.firstOrNull { it.first == hp.getString("fuelType", "e5") }?.second ?: "Super E5"
        box.addView(tv(c, 16f, Ui.MUT, false, "⛽  $type · ${Place.name(c)} · ${hp.getInt("fuelRad", 5)} km").apply { gravity = Gravity.START })
        val l = Feed.fuel
        when {
            Feed.fuelErr == "key" -> box.addView(tv(c, 14f, Ui.MUT, false,
                "Für Spritpreise einmal kostenlos einen Tankerkönig-Schlüssel holen (creativecommons.tankerkoenig.de) und unter ⚙ › Morgen & Wetter eintragen.").apply { gravity = Gravity.START; setPadding(0, c.dp(6), 0, 0) })
            Feed.fuelErr != null -> box.addView(tv(c, 14f, Ui.DN, false, "✗ " + Feed.fuelErr).apply { gravity = Gravity.START })
            l == null -> box.addView(tv(c, 14f, Ui.MUT, false, "Lade …"))
            l.isEmpty() -> box.addView(tv(c, 14f, Ui.MUT, false, "Keine Tankstelle im Umkreis"))
            else -> for ((i, s) in l.take(5).withIndex()) {
                val r = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, c.dp(5), 0, c.dp(5)) }
                r.addView(tv(c, 20f, if (i == 0) Ui.UP else Ui.INK, true, String.format(Locale.GERMANY, "%.3f €", s.price)).apply { gravity = Gravity.START },
                    LinearLayout.LayoutParams(c.dp(110), ViewGroup.LayoutParams.WRAP_CONTENT))
                val t = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
                t.addView(tv(c, 15f, Ui.INK, false, s.name + if (!s.open) "  (zu)" else "").apply { gravity = Gravity.START })
                t.addView(tv(c, 12f, Ui.MUT, false, s.street.trim() + String.format(Locale.GERMANY, " · %.1f km", s.dist)).apply { gravity = Gravity.START })
                r.addView(t)
                box.addView(r)
            }
        }
        return box
    }

    fun morningView(c: Context, scroll: Boolean): View {
        val pad = if (c.resources.configuration.smallestScreenWidthDp < 600) 12 else 24
        val root = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(c.dp(pad), c.dp(16), c.dp(pad), c.dp(16)) }
        val head = LinearLayout(c).apply { gravity = Gravity.CENTER_VERTICAL }
        val hl = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        hl.addView(tv(c, 30f, Ui.INK, true, greeting() + "!").apply { gravity = Gravity.START })
        hl.addView(tv(c, 17f, Ui.MUT, false, dateText()).apply { gravity = Gravity.START })
        head.addView(hl, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.addView(clockView(c, if (c.resources.configuration.smallestScreenWidthDp < 600) 40f else 64f))
        root.addView(head)
        val narrow = c.resources.configuration.smallestScreenWidthDp < 600
        val row = LinearLayout(c).apply { setPadding(0, c.dp(14), 0, 0); orientation = if (narrow) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        val left = card(c); left.addView(weatherView(c, false))
        row.addView(left, if (narrow) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = c.dp(12) }
            else LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.1f).apply { rightMargin = c.dp(12) })
        val right = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        right.addView(fuelView(c))
        val kc = card(c)
        kc.addView(tv(c, 16f, Ui.MUT, false, "₿  Krypto" + (Feed.fng?.let { "  ·  Angst & Gier ${it.value} – ${it.label}" } ?: "")).apply { gravity = Gravity.START })
        for (coin in Feed.favs(c).take(3)) {
            val t = Feed.ticks[coin] ?: continue
            val r = LinearLayout(c).apply { setPadding(0, c.dp(4), 0, c.dp(4)) }
            r.addView(tv(c, 18f, Ui.INK, true, coin).apply { gravity = Gravity.START }, LinearLayout.LayoutParams(c.dp(70), ViewGroup.LayoutParams.WRAP_CONTENT))
            r.addView(tv(c, 18f, Ui.INK, false, Ui.price(t.first)).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(tv(c, 16f, if (t.second >= 0) Ui.UP else Ui.DN, false, Ui.pct(t.second)).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(c.dp(100), ViewGroup.LayoutParams.WRAP_CONTENT))
            kc.addView(r)
        }
        right.addView(kc, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = c.dp(12) })
        row.addView(right, if (narrow) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            else LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(row)
        if (!scroll) return root
        return android.widget.ScrollView(c).apply { addView(root) }
    }
}

/** Bildschirmschoner-Inhalt: wechselt Szenen nach Einstellung. Auch als verkleinerte Vorschau nutzbar. */
class SaverView(ctx: Context, private val preview: Boolean = false) : FrameLayout(ctx) {
    private val main = Handler(Looper.getMainLooper())
    private val stage = FrameLayout(ctx)
    private val corner = Scenes.clockView(ctx, 34f).apply { setTextColor(Ui.MUT) }
    private var idx = -1
    private var running = false
    private val p = Sys.prefs(ctx)

    init {
        addView(stage, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(corner, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { setMargins(0, ctx.dp(16), ctx.dp(24), 0) })
        applyLook()
    }

    fun scenes(): List<String> = (p.getString("saverScenes", null)?.split(",")?.filter { Scenes.ALL.containsKey(it) } ?: Scenes.DEFAULT)
        .ifEmpty { listOf("clock") }

    fun applyLook() {
        background = when (p.getInt("saverBg", 0)) {
            1 -> GradientDrawable().apply { setColor(0xFF0B1220.toInt()) }
            2 -> GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF141E33.toInt(), 0xFF000000.toInt()))
            3 -> GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf((0x55 shl 24) or (Ui.ACC and 0xFFFFFF), 0xFF000000.toInt()))
            else -> GradientDrawable().apply { setColor(Color.BLACK) }
        }
    }

    private val next = object : Runnable {
        override fun run() {
            if (!running) return
            val l = scenes()
            idx = (idx + 1) % l.size
            Feed.refresh(context, l.toSet()) { if (running) show(l[idx], true) }
            show(l[idx], true)
            val dur = p.getInt("saverDur", 30).coerceAtLeast(5) * 1000L
            if (l.size > 1) main.postDelayed(this, dur)
            else main.postDelayed(refresh, 30_000)
        }
    }
    private val refresh = object : Runnable {
        override fun run() {
            if (!running) return
            val l = scenes(); if (l.size != 1) return
            Feed.refresh(context, l.toSet()) { if (running) show(l[0], false) }
            main.postDelayed(this, 30_000)
        }
    }
    private val drift = object : Runnable {
        override fun run() {
            if (!running) return
            if (p.getBoolean("saverMove", true)) {
                val r = java.util.Random(); val d = resources.displayMetrics.density
                stage.animate().translationX((r.nextInt(25) - 12) * d).translationY((r.nextInt(17) - 8) * d).setDuration(4000).start()
            }
            main.postDelayed(this, 60_000)
        }
    }

    private var shown = ""
    private fun show(id: String, anim: Boolean) {
        Scenes.scale = p.getInt("saverScale", 100) / 100f
        Scenes.ink = when (p.getInt("saverInk", 0)) { 1 -> Ui.ACC; 2 -> 0xFF9AA8B6.toInt(); 3 -> 0xFFFFD8A8.toInt(); else -> Ui.INK }
        Scenes.clockStyle = p.getInt("saverClockStyle", 0)
        val v = try { Scenes.build(context, id) } catch (e: Exception) { View(context) }
        val animate = anim && id != shown
        shown = id
        corner.visibility = if (p.getBoolean("saverCorner", true) && id != "clock" && id != "morning") View.VISIBLE else View.GONE
        stage.removeAllViews()
        stage.addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.CENTER))
        if (!animate) return
        when (p.getInt("saverAnim", 0)) {
            0 -> { v.alpha = 0f; v.animate().alpha(1f).setDuration(900).start() }
            1 -> { v.translationX = width.toFloat(); v.animate().translationX(0f).setDuration(700).start() }
            2 -> { v.scaleX = 0.92f; v.scaleY = 0.92f; v.alpha = 0f; v.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(800).start() }
        }
    }

    fun start() {
        if (running) return
        running = true; idx = -1
        main.post(next); main.postDelayed(drift, 60_000)
    }

    fun stop() {
        running = false
        main.removeCallbacks(next); main.removeCallbacks(refresh); main.removeCallbacks(drift)
    }

    /** Nach Änderungen in den Einstellungen neu aufbauen (Vorschau). */
    fun restart() { stop(); applyLook(); start() }

    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); stop() }

    @Suppress("unused") private val isPreview get() = preview
}

/** Vollbild-Bildschirmschoner; Antippen beendet ihn. */
class ScreensaverActivity : Activity() {
    private lateinit var saver: SaverView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
        saver = SaverView(this)
        setContentView(saver)
        val br = Sys.prefs(this).getInt("saverBright", 0)
        if (br > 0) window.attributes = window.attributes.apply { screenBrightness = br / 100f }
        App.saverOpen = true
    }

    override fun onResume() {
        super.onResume()
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        saver.start()
        Sys.applyNightDim(this)
    }

    override fun onPause() { super.onPause(); saver.stop() }

    override fun onDestroy() { App.saverOpen = false; App.touched(); super.onDestroy() }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) finish()
        return true
    }
}

/** Morgen-Ansicht: Wetter, Sprit, Krypto auf einen Blick. */
class MorningActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var holder: FrameLayout
    private val loop = object : Runnable {
        override fun run() {
            Feed.refresh(this@MorningActivity, setOf("morning")) { rebuild() }
            main.postDelayed(this, 120_000)
        }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        holder = FrameLayout(this)
        setContentView(withTopBar(holder))
        rebuild()
    }

    private fun rebuild() {
        if (isFinishing) return
        Scenes.scale = 1f; Scenes.ink = Ui.INK; Scenes.clockStyle = 0
        holder.removeAllViews()
        holder.addView(Scenes.morningView(this, true))
    }

    override fun onResume() { super.onResume(); Ui.immersive(this); main.post(loop) }
    override fun onPause() { super.onPause(); main.removeCallbacks(loop) }
}
