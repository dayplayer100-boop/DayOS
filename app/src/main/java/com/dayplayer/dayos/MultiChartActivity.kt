package com.dayplayer.dayos

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import java.util.concurrent.Executors

/** 2×2 Charts: ein Coin in vier Zeitrahmen, mit Trend-Übersicht. */
class MultiChartActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val tfs = listOf("15m" to "15m", "1h" to "1h", "4h" to "4h", "1T" to "1d")
    private val charts = ArrayList<ChartView>()
    private val tags = ArrayList<TextView>()
    private val loaded = BooleanArray(4)
    private var coin = "BTC"
    private var coins = listOf("BTC", "ETH", "SOL", "XRP", "BNB", "DOGE")
    private var busy = false
    private lateinit var fazit: TextView
    private lateinit var coinRow: LinearLayout
    // Anordnung: Raster (0 2×2 · 1 nebeneinander · 2 untereinander · 3 groß + 3) und Reihenfolge der Zellen
    private val cells = ArrayList<LinearLayout>()
    private lateinit var gridBox: LinearLayout
    private lateinit var gridBtn: TextView
    private var mode = 0
    private var order = intArrayOf(0, 1, 2, 3)
    private val modeIcons = arrayOf("▦ 2×2", "▥ 1×4", "▤ 4×1", "◧ 1+3")

    private val loop = object : Runnable {
        override fun run() { refresh(); main.postDelayed(this, 10_000) }
    }

    private fun label(size: Float, color: Int = Ui.INK, bold: Boolean = false) = TextView(this).apply {
        textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val prefs = getSharedPreferences("trading", MODE_PRIVATE)
        prefs.getString("coins", null)?.split(",")?.filter { it.isNotBlank() }?.let { if (it.isNotEmpty()) coins = it }
        coin = prefs.getString("sel", coins[0]) ?: coins[0]

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Ui.BG); setPadding(dp(6), dp(4), dp(6), dp(6))
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(label(20f, Ui.MUT).apply { text = "⌂"; setPadding(dp(4), 0, dp(12), 0); setOnClickListener { finish() } })
        coinRow = LinearLayout(this)
        head.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(coinRow) },
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        fazit = label(14f, Ui.MUT, true).apply { setPadding(dp(10), 0, dp(4), 0) }
        head.addView(fazit)
        mode = prefs.getInt("mcGrid", 0).coerceIn(0, 3)
        prefs.getString("mcOrder", null)?.split(",")?.mapNotNull { it.toIntOrNull() }
            ?.takeIf { it.sorted() == listOf(0, 1, 2, 3) }?.let { order = it.toIntArray() }
        gridBtn = label(14f, Ui.INK, true).apply {
            text = modeIcons[mode]; setPadding(dp(10), dp(5), dp(10), dp(5))
            background = Ui.bg(Ui.BG, dpf(8f), Ui.LINE)
            setOnClickListener {
                mode = (mode + 1) % 4; text = modeIcons[mode]
                prefs.edit().putInt("mcGrid", mode).apply(); arrange()
            }
        }
        head.addView(gridBtn)
        root.addView(head)
        buildCoins()

        val showZones = prefs.getBoolean("zones", true)
        for (i in 0 until 4) {
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.bg(Ui.CARD, dpf(10f))
                setPadding(dp(6), dp(4), dp(6), dp(4))
            }
            val tag = label(13f, Ui.INK, true).apply {
                setOnClickListener { openFull(tfs[i].first) }
                // lange drücken + auf eine andere Zelle ziehen = Plätze tauschen
                setOnLongClickListener { cell.startDragAndDrop(null, android.view.View.DragShadowBuilder(cell), i, 0); true }
            }
            cell.setOnDragListener { v, e ->
                val src = e.localState as? Int ?: return@setOnDragListener false
                when (e.action) {
                    android.view.DragEvent.ACTION_DRAG_ENTERED -> v.alpha = 0.5f
                    android.view.DragEvent.ACTION_DRAG_EXITED, android.view.DragEvent.ACTION_DRAG_ENDED -> v.alpha = 1f
                    android.view.DragEvent.ACTION_DROP -> {
                        v.alpha = 1f
                        if (src != i) {
                            val a = order.indexOf(src); val b = order.indexOf(i)
                            order[a] = i; order[b] = src
                            prefs.edit().putString("mcOrder", order.joinToString(",")).apply(); arrange()
                        }
                    }
                }
                true
            }
            tags.add(tag)
            cell.addView(tag)
            val ch = ChartView(this).apply { compact = true; zones = showZones }
            charts.add(ch)
            cell.addView(ch, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            cells.add(cell)
        }
        gridBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(gridBox, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        arrange()
        setContentView(withTopBar(root))
        setCoin(coin)
    }

    /** Zellen nach Raster-Modus und Reihenfolge einsetzen. */
    private fun arrange() {
        for (c in cells) (c.parent as? android.view.ViewGroup)?.removeView(c)
        gridBox.removeAllViews()
        fun lp(w: Float, horiz: Boolean) = (if (horiz) LinearLayout.LayoutParams(0, MATCH_PARENT, w) else LinearLayout.LayoutParams(MATCH_PARENT, 0, w))
            .apply { setMargins(dp(3), dp(3), dp(3), dp(3)) }
        fun box(vertical: Boolean) = LinearLayout(this).apply { orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL }
        val c = order.map { cells[it] }
        when (mode) {
            1 -> { val r = box(false); c.forEach { r.addView(it, lp(1f, true)) }; gridBox.addView(r, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f)) }
            2 -> c.forEach { gridBox.addView(it, lp(1f, false)) }
            3 -> {
                val r = box(false); r.addView(c[0], lp(2f, true))
                val col = box(true); for (k in 1..3) col.addView(c[k], lp(1f, false))
                r.addView(col, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
                gridBox.addView(r, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            }
            else -> for (rr in 0 until 2) {
                val r = box(false); for (k in 0 until 2) r.addView(c[rr * 2 + k], lp(1f, true))
                gridBox.addView(r, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
            }
        }
    }

    private fun buildCoins() {
        coinRow.removeAllViews()
        for (c in coins) {
            val on = c == coin
            coinRow.addView(label(14f, if (on) Ui.BG else Ui.INK, on).apply {
                text = c; gravity = Gravity.CENTER
                setPadding(dp(12), dp(5), dp(12), dp(5))
                background = Ui.bg(if (on) Ui.ACC else Ui.BG, dpf(8f), if (on) Ui.ACC else Ui.LINE)
                setOnClickListener { setCoin(c) }
            }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = dp(6) })
        }
    }

    private fun setCoin(c: String) {
        coin = c
        buildCoins()
        val dr = Drawing.listFromJson(getSharedPreferences("trading", MODE_PRIVATE).getString("dr_$c", null))
        for (i in 0 until 4) {
            loaded[i] = false
            charts[i].clear()
            charts[i].drawings = dr
            tags[i].text = "$c · ${tfs[i].first}"
        }
        fazit.text = ""
        main.removeCallbacks(loop); main.post(loop)
    }

    private fun openFull(tf: String) {
        getSharedPreferences("trading", MODE_PRIVATE).edit().putString("sel", coin).putString("tf", tf).apply()
        startActivity(Intent(this, TradingActivity::class.java))
    }

    /** Trend je Zeitrahmen: Schlusskurs über/unter EMA 50 und EMA 20 über/unter EMA 50. */
    private fun trend(cs: List<Candle>): Int {
        if (cs.size < 60) return 0
        fun ema(p: Int): Double { val k = 2.0 / (p + 1); var e = cs[0].c; for (x in cs) e = x.c * k + e * (1 - k); return e }
        val e20 = ema(20); val e50 = ema(50); val c = cs.last().c
        return when {
            c > e50 && e20 > e50 -> 1
            c < e50 && e20 < e50 -> -1
            else -> 0
        }
    }

    private fun refresh() {
        if (busy) return
        busy = true
        val c = coin
        val full = loaded.copyOf(); val now = System.currentTimeMillis()
        val need = IntArray(4) { ChartCache.need(charts[it].candles.lastOrNull()?.t ?: 0L, ChartCache.MS[tfs[it].first] ?: 900_000L, now) }
        io.execute {
            val res = arrayOfNulls<List<Candle>>(4)
            for (i in 0 until 4) try {
                val lim = if (full[i]) need[i] else 300
                val a = JSONArray(Net.get("https://api.binance.com/api/v3/klines?symbol=${c}USDT&interval=${tfs[i].second}&limit=$lim"))
                res[i] = (0 until a.length()).map {
                    val k = a.getJSONArray(it)
                    Candle(k.getLong(0), k.getDouble(1), k.getDouble(2), k.getDouble(3), k.getDouble(4), k.getDouble(7))
                }
            } catch (e: Exception) { }
            main.post {
                busy = false
                if (isFinishing || c != coin) return@post
                var up = 0; var dn = 0
                for (i in 0 until 4) {
                    val r = res[i]
                    if (r != null) {
                        if (!loaded[i]) { charts[i].set(r, i >= 2, true); loaded[i] = true } else charts[i].merge(r)
                    }
                    val t = trend(charts[i].candles)
                    if (t > 0) up++ else if (t < 0) dn++
                    val arrow = when (t) { 1 -> "  ▲ über EMA 50"; -1 -> "  ▼ unter EMA 50"; else -> "  ◆ seitwärts" }
                    tags[i].text = "$c · ${tfs[i].first}$arrow"
                    tags[i].setTextColor(when (t) { 1 -> Ui.UP; -1 -> Ui.DN; else -> Ui.MUT })
                }
                fazit.text = "Trend: $up▲  $dn▼  von 4"
                fazit.setTextColor(if (up >= 3) Ui.UP else if (dn >= 3) Ui.DN else Ui.MUT)
            }
        }
    }

    override fun onResume() {
        super.onResume(); Ui.immersive(this)
        main.removeCallbacks(loop); main.post(loop)
    }

    override fun onPause() { super.onPause(); main.removeCallbacks(loop) }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus); if (hasFocus) Ui.immersive(this)
    }
}
