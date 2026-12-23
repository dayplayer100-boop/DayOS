package com.dayplayer.dayos

import java.util.Locale

/** Signal-Indikatoren – dieselbe Rechnung wie der Bot (BotEngine.run) und wie BRKS/brkCalc in web/index.html. Ohne Android-Klassen. */
object Breakout {
    /** coin/tf leer = überall zeichnen; sonst nur dort geprüft und nur dort gezeichnet. n = Länge der Linie in Kerzen. */
    class Def(val id: String, val name: String, val coin: String, val tf: String, val n: Int, val opt: BotEngine.Opt)
    class Res(val trades: List<BotEngine.Trade>, val open: BotEngine.Open?, val hi: Double, val wait: String, val days: Int)
    private fun opt(crv: Double, side: String, slX: Double, vararg s: String) = BotEngine.Opt(crv, 3, true, true, .02, .05, 86_400_000L, s.toList(), 3, side, "atr", slX, null, .35)
    val DEFS = listOf(
        Def("brk", "🚀 Ausbruch", "", "", 55, opt(6.0, "long", 3.0, "break:55", "cvd:100", "vol:1.5")),
        Def("btc15", "🎯 BTC 15m", "BTC", "15m", 300, opt(4.0, "both", 8.0, "engulf", "trend:400", "adx:40")),
        Def("eth15", "🎯 ETH 15m", "ETH", "15m", 300, opt(6.0, "long", 4.0, "break:300", "cvd:100")))

    /** ETH hat beim 4h Ausbruch eigene Regeln, alle anderen Coins die von BTC. */
    val ETH4 = Def("brk", "🚀 Ausbruch", "", "", 55, opt(4.0, "long", 2.0, "break:55", "vol:1.5", "adx:20"))
    fun def(d: Def, coin: String) = if (d.id == "brk" && coin == "ETH") ETH4 else d

    /** Signale kommen nur aus fertigen Kerzen; die laufende zählt für Einstieg (Eröffnung), Stop und Ziele. */
    fun calc(k: List<Candle>, d: Def, price: (Double) -> String): Res? {
        val n = k.size; if (n < (if (d.coin.isEmpty()) 60 else 500)) return null
        val r = BotEngine.run(k, d.opt); val j = n - 2; fun yn(b: Boolean) = if (b) "✓" else "✗"
        var hi = (n - 1 - d.n until n - 1).maxOf { k[it].h }
        fun cvd() = BotSig.calc(k, listOf("cvd:100"), 3, 86_400_000L, null).ok[j] == 1
        val wait = when (d.id) {
            "btc15" -> { hi = Ind.ema(DoubleArray(n) { k[it].c }, 400)[j]; val a = Ind.adx(k, 14)[j]; val up = k[j].c > hi
                String.format(Locale.GERMANY, "wartet auf %s-Umkehrkerze · ADX %.0f/40 %s", if (up) "Long" else "Short", a, yn(a >= 40)) }
            "eth15" -> "Long über ${price(hi)} · Käufer stärker ${yn(cvd())}"
            else -> { val m = (j - 20 until j).sumOf { k[it].v } / 20; val v = if (m > 0) k[j].v / m else 0.0; val a = Ind.adx(k, 14)[j]
                String.format(Locale.GERMANY, "Long über %s · Vol %.1f/1,5 %s · ", price(hi), v, yn(v >= 1.5)) + (if (d === ETH4) String.format(Locale.GERMANY, "ADX %.0f/20 %s", a, yn(a >= 20)) else "Käufer stärker ${yn(cvd())}") }
        }
        return Res(r.trades, r.open, hi, wait, ((k[n - 1].t - k[0].t) / 86_400_000L).toInt())
    }

    /** Hat die laufende Kerze Stop, Teilgewinn oder Ziel erreicht (dann neu rechnen)? */
    fun hit(o: BotEngine.Open?, k: Candle): Boolean {
        if (o == null) return false; val l = o.long; val s = if (o.pt > 0) o.e else o.sl
        return (if (l) k.l <= s else k.h >= s) && k.t != o.pt || (if (l) k.h >= o.tp else k.l <= o.tp) || o.pt == 0L && (if (l) k.h >= o.t1 else k.l <= o.t1)
    }
}
