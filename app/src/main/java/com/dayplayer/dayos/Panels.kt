package com.dayplayer.dayos

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.util.concurrent.Executors

/** Kleiner Knopf im DayOS-Stil. */
fun Context.chipView(text: String, on: Boolean = false, click: () -> Unit): TextView = TextView(this).apply {
    this.text = text; textSize = 14f; gravity = Gravity.CENTER
    setTextColor(if (on) Ui.BG else Ui.INK)
    if (on) typeface = Typeface.DEFAULT_BOLD
    setPadding(dp(11), dp(6), dp(11), dp(6))
    background = Ui.bg(if (on) Ui.ACC else Ui.BG, dpf(8f), if (on) Ui.ACC else Ui.LINE)
    setOnClickListener { click() }
}

fun chipLp(c: Context) = LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { rightMargin = c.dp(6) }

/** Chart als Baustein für die geteilte Ansicht: eigener Coin, eigener Zeitrahmen, Liq-Heatmap. */
class ChartPanel(private val act: Activity, private val key: String) : LinearLayout(act) {
    private val prefs = act.getSharedPreferences("trading", Context.MODE_PRIVATE)
    private val h = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor()
    private val chart = ChartView(act)
    private val bar = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL }
    private val priceTv = TextView(act).apply { textSize = 15f; typeface = Typeface.DEFAULT_BOLD; setPadding(act.dp(8), 0, 0, 0) }
    private var coin = prefs.getString("${key}_coin", "BTC") ?: "BTC"
    private var tf = prefs.getString("${key}_tf", "15m") ?: "15m"
    private var loadedKey = ""
    private var oiKey = ""
    private var oiTime = 0L
    private var busy = false

    private val loop = object : Runnable {
        override fun run() { refresh(); h.postDelayed(this, 5000) }
    }

    init {
        orientation = VERTICAL
        background = Ui.bg(Ui.CARD, act.dpf(10f))
        setPadding(act.dp(6), act.dp(4), act.dp(6), act.dp(4))
        chart.compact = true
        chart.showEma = prefs.getBoolean("ema", true)
        chart.liqOn = prefs.getBoolean("${key}_liq", true)
        chart.drawings = Drawing.listFromJson(prefs.getString("dr_$coin", null))
        addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(bar) })
        addView(chart, LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = act.dp(4) })
        buildBar()
    }

    private fun buildBar() {
        bar.removeAllViews()
        bar.addView(act.chipView("$coin ▾", true) { pickCoin() }, chipLp(act))
        bar.addView(act.chipView("$tf ▾") { pickTf() }, chipLp(act))
        bar.addView(act.chipView("🔥", chart.liqOn) {
            chart.liqOn = !chart.liqOn
            prefs.edit().putBoolean("${key}_liq", chart.liqOn).apply()
            oiKey = ""; buildBar(); refresh()
        }, chipLp(act))
        bar.addView(priceTv)
    }

    private fun favorites(): List<String> =
        prefs.getString("coins", null)?.split(",")?.filter { it.isNotBlank() } ?: listOf("BTC", "ETH", "SOL", "XRP", "BNB", "DOGE")

    private fun pickCoin() {
        val fav = favorites()
        AlertDialog.Builder(act, R.style.DayDialog)
            .setTitle("Coin")
            .setItems((fav + "Anderer Coin …").toTypedArray()) { _, i ->
                if (i < fav.size) setCoin(fav[i]) else {
                    val inp = EditText(act).apply {
                        hint = "z. B. PEPE"; setTextColor(Ui.INK)
                        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                    }
                    AlertDialog.Builder(act, R.style.DayDialog)
                        .setTitle("Coin (gegen USDT)").setView(inp)
                        .setPositiveButton("OK") { _, _ ->
                            val c = inp.text.toString().uppercase().replace(Regex("[^A-Z0-9]"), "").removeSuffix("USDT")
                            if (c.isNotEmpty()) setCoin(c)
                        }
                        .setNegativeButton("Abbrechen", null).show()
                }
            }.show()
    }

    private fun pickTf() {
        val keys = Api.tfs.keys.toList()
        AlertDialog.Builder(act, R.style.DayDialog)
            .setTitle("Zeitrahmen")
            .setItems(keys.toTypedArray()) { _, i ->
                tf = keys[i]; prefs.edit().putString("${key}_tf", tf).apply()
                chart.clear(); loadedKey = ""; oiKey = ""; buildBar(); refresh()
            }.show()
    }

    private fun setCoin(c: String) {
        coin = c; prefs.edit().putString("${key}_coin", c).apply()
        chart.clear(); chart.drawings = Drawing.listFromJson(prefs.getString("dr_$c", null))
        loadedKey = ""; oiKey = ""; buildBar(); refresh()
    }

    private fun refresh() {
        if (busy) return
        busy = true
        val c = coin; val t = tf; val k = c + t
        val full = loadedKey != k
        val needOi = chart.liqOn && (oiKey != k || System.currentTimeMillis() - oiTime > 300_000)
        val need = ChartCache.need(chart.candles.lastOrNull()?.t ?: 0L, ChartCache.MS[t] ?: 900_000L, System.currentTimeMillis())
        io.execute {
            val cs = try { Api.klines(c, Api.tfs[t]!!, if (full) 500 else need) } catch (e: Exception) { null }
            val tick = try { JSONObject(Net.get("https://api.binance.com/api/v3/ticker/24hr?symbol=${c}USDT")) } catch (e: Exception) { null }
            val oi = if (needOi) (try { Api.openInterest(c, Api.tfs[t]!!) } catch (e: Exception) { emptyList() }) else null
            h.post {
                busy = false
                if (c != coin || t != tf) return@post
                if (cs != null) {
                    if (full) { chart.set(cs, t == "4h" || t == "1T" || t == "1W", true); loadedKey = k } else chart.merge(cs)
                }
                if (oi != null) { chart.setOi(oi); oiKey = k; oiTime = System.currentTimeMillis() }
                if (tick != null) {
                    val p = tick.getDouble("lastPrice"); val ch = tick.getDouble("priceChangePercent")
                    priceTv.text = "${Ui.price(p)}  ${Ui.pct(ch)}"
                    priceTv.setTextColor(if (ch >= 0) Ui.UP else Ui.DN)
                }
            }
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); h.removeCallbacks(loop); h.post(loop) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); h.removeCallbacks(loop) }
}

/** Webseite als Baustein: CoinGlass-Heatmap, Hyperliquid, YouTube, TradingView oder eigene Adresse. */
@SuppressLint("SetJavaScriptEnabled")
class WebPanel(private val act: Activity, private val key: String) : LinearLayout(act) {
    private val prefs = act.getSharedPreferences("split", Context.MODE_PRIVATE)
    private val web = WebView(act)

    private val marks = listOf(
        "CoinGlass Heatmap" to "https://www.coinglass.com/pro/futures/LiquidationHeatMap",
        "Hyperliquid Liq-Map" to "https://www.coinglass.com/hyperliquid-liquidation-map",
        "YouTube" to "https://m.youtube.com",
        "TradingView" to "https://www.tradingview.com/chart/",
        "Fear & Greed" to "https://alternative.me/crypto/fear-and-greed-index/"
    )

    init {
        orientation = VERTICAL
        background = Ui.bg(Ui.CARD, act.dpf(10f))
        setPadding(act.dp(6), act.dp(4), act.dp(6), act.dp(4))
        val bar = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(act.chipView("←") { if (web.canGoBack()) web.goBack() }, chipLp(act))
        bar.addView(act.chipView("⟳") { web.reload() }, chipLp(act))
        for ((name, url) in marks) bar.addView(act.chipView(name) { open(url) }, chipLp(act))
        bar.addView(act.chipView("Adresse …") { askUrl() }, chipLp(act))
        addView(HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false; addView(bar) })

        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        web.settings.mediaPlaybackRequiresUserGesture = false
        web.settings.cacheMode = WebSettings.LOAD_DEFAULT
        web.settings.useWideViewPort = true
        web.settings.loadWithOverviewMode = true
        web.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, url: String) { prefs.edit().putString("${key}_url", url).apply() }
        }
        web.setBackgroundColor(Ui.BG)
        addView(web, LayoutParams(MATCH_PARENT, 0, 1f).apply { topMargin = act.dp(4) })
        open(prefs.getString("${key}_url", marks[0].second) ?: marks[0].second)
    }

    private fun open(url: String) { web.loadUrl(url) }

    private fun askUrl() {
        val inp = EditText(act).apply {
            hint = "z. B. coinglass.com"; setTextColor(Ui.INK)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        AlertDialog.Builder(act, R.style.DayDialog)
            .setTitle("Adresse").setView(inp)
            .setPositiveButton("Öffnen") { _, _ ->
                var u = inp.text.toString().trim()
                if (u.isNotEmpty()) { if (!u.startsWith("http")) u = "https://$u"; open(u) }
            }
            .setNegativeButton("Abbrechen", null).show()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        web.stopLoading(); web.destroy()
    }
}
