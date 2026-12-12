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
        root.addView(head)
        buildCoins()

        val showZones = prefs.getBoolean("zones", false)
        for (r in 0 until 2) {
            val row = LinearLayout(this)
            for (c in 0 until 2) {
                val i = r * 2 + c
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = Ui.bg(Ui.CARD, dpf(10f))
                    setPadding(dp(6), dp(4), dp(6), dp(4))
                }
                val tag = label(13f, Ui.INK, true).apply {
                    setOnClickListener { openFull(tfs[i].first) }
                }
                tags.add(tag)
                cell.addView(tag)
                val ch = ChartView(this).apply { compact = true; zones = showZones }
                charts.add(ch)
                cell.addView(ch, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
                row.addView(cell, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            root.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        setContentView(withTopBar(root))
        setCoin(coin)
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
        val full = loaded.copyOf()
        io.execute {
            val res = arrayOfNulls<List<Candle>>(4)
            for (i in 0 until 4) try {
                val lim = if (full[i]) 3 else 300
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
