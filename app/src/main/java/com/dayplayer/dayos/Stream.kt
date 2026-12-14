package com.dayplayer.dayos

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Echtzeit-Kerzen über den öffentlichen Binance-WebSocket (kostenlos, ohne Schlüssel).
 * Spot: stream.binance.com · TradFi-/Krypto-Perps: fstream.binance.com. Bei Abbruch neu verbinden.
 */
object Stream {
    private val client = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build()
    private var ws: WebSocket? = null
    @Volatile private var gen = 0

    private fun iv(tf: String) = when (tf) { "1T" -> "1d"; "1W" -> "1w"; else -> tf }

    fun start(futures: Boolean, coin: String, tf: String, onCandle: (Candle) -> Unit) {
        stop()
        val g = ++gen
        val host = if (futures) "wss://fstream.binance.com/ws/" else "wss://stream.binance.com:9443/ws/"
        val url = host + coin.lowercase() + "usdt@kline_" + iv(tf)
        fun connect() {
            if (g != gen) return
            ws = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (g != gen) { webSocket.close(1000, null); return }
                    try {
                        val k = JSONObject(text).getJSONObject("k")
                        onCandle(Candle(k.getLong("t"), k.getString("o").toDouble(), k.getString("h").toDouble(),
                            k.getString("l").toDouble(), k.getString("c").toDouble(), k.getString("q").toDouble()))
                    } catch (e: Exception) { }
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (g == gen) android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ connect() }, 3000)
                }
            })
        }
        connect()
    }

    fun stop() { gen++; ws?.close(1000, null); ws = null }
}
