package com.dayplayer.dayos

/** Indikator „4h Ausbruch“ – dieselbe Rechnung wie der Bot (BotEngine.run) und wie brkCalc in web/index.html. Ohne Android-Klassen. */
object Breakout {
    class Res(val trades: List<BotEngine.Trade>, val open: BotEngine.Open?, val hi: Double, val vol: Double, val adx: Double)
    private val OPT = BotEngine.Opt(4.0, 3, true, true, .02, .05, 86_400_000L, listOf("break:55", "vol:1.5", "adx:20"), 3, "long", "atr", 2.0, null, .35)

    /** Signale kommen nur aus fertigen Kerzen; die laufende zählt für Einstieg (Eröffnung), Stop und Ziele. */
    fun calc(k: List<Candle>): Res? {
        val n = k.size; if (n < 60) return null
        val r = BotEngine.run(k, OPT); val j = n - 2
        val v = (j - 20 until j).sumOf { k[it].v } / 20
        return Res(r.trades, r.open, (n - 56 until n - 1).maxOf { k[it].h }, if (v > 0) k[j].v / v else 0.0, Ind.adx(k, 14)[j])
    }

    /** Hat die laufende Kerze Stop, Teilgewinn oder Ziel erreicht (dann neu rechnen)? */
    fun hit(o: BotEngine.Open?, k: Candle) = o != null && (k.l <= (if (o.pt > 0) o.e else o.sl) && k.t != o.pt || k.h >= o.tp || o.pt == 0L && k.h >= o.t1)
}
