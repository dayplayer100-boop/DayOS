package com.dayplayer.dayos

import org.junit.Assert.*
import org.junit.Test

/** Sollwerte aus web/index.html (akCalc, llCalc, wvCalc, volA): Handy und PC müssen gleich rechnen. */
class LevelsTest {
    private fun gen(iv: Long, n: Int): List<Candle> {
        var x = 7L; fun r(): Double { x = x * 48271 % 2147483647; return x / 2147483647.0 }
        val e = 1766000000000L; val off = if (iv == Levels.WEEK) 345_600_000L else 0L; val t0 = off + (e - off) / iv * iv - (n - 1) * iv; var c = 50000.0
        return (0 until n).map { i -> val o = c; c = o * (1 + (r() - .5) * .012 + (if (r() < .06) (r() - .5) * .05 else 0.0)); Candle(t0 + i * iv, o, maxOf(o, c) * (1 + r() * .003), minOf(o, c) * (1 - r() * .003), c, 1e6 * (1 + r() * 4)) }
    }
    private fun sm(a: DoubleArray?) = a?.sumOf { if (it.isNaN()) 0.0 else it } ?: -1.0
    private fun eq(z: String, want: String, got: Double) = assertEquals(z.take(40), want.toDouble(), got, Math.abs(want.toDouble()) * 1e-9 + 1e-6)

    @Test fun gleichWieAmPc() {
        val src = Levels.Src(gen(3_600_000, 1000), gen(Levels.DAY, 1000), gen(Levels.WEEK, 300)); val opt = Levels.AkOpt(Levels.AK_KEYS.toSet(), 9, 200)
        val l = javaClass.getResource("/levels.txt")!!.readText().trim().lines(); assertTrue(l.size > 40)
        for (z in l) { val f = z.split("|"); val iv = f[1].toLong(); val n = f[2].toInt(); val k = gen(iv, n)
            when (f[0]) {
                "ak" -> { val r = Levels.anker(k, iv, if (f[3] == "1") src else Levels.Src(), opt)!!
                    listOf("d", "w", "m", "ath", "atl", "sh", "sl").forEachIndexed { i, q -> val w = f[4 + i]; val v = r.vw[q]; assertEquals("$q ${z.take(30)}", w == "-", v == null); if (v != null) { eq("$q $z", w.substringBefore('/'), sm(v.v)); assertEquals(w.substringAfter('/').toInt(), v.brk.indices.sumOf { if (v.brk[it]) it + 1 else 0 }) } }
                    listOf("e50", "e21", "c1", "c2").forEachIndexed { i, q -> val w = f[11 + i]; assertEquals(q, w == "-", r.ema[q] == null); if (w != "-") eq(z, w, sm(r.ema[q])) }
                    assertEquals(f[15], r.hi.joinToString(",")); assertEquals(f[16], r.lo.joinToString(","))
                    if (f[17] == "-") assertEquals(-1, r.openI) else { assertEquals(f[17].substringBefore('/').toInt(), r.openI); eq(z, f[17].substringAfter('/'), r.openP) }
                    val zn = f[18].split(",").filter { it.isNotEmpty() }; assertEquals(zn.size, r.zones.size)
                    zn.forEachIndexed { i, s -> val p = s.split("/"); assertEquals(p[0].toInt(), r.zones[i].i); eq(z, p[1], r.zones[i].a); eq(z, p[2], r.zones[i].b); assertEquals(p[3] == "true", r.zones[i].up) }
                    assertEquals(f[19], r.eng.joinToString(",") { "${it.first}/${it.second}" }); eq(z, f[20], sm(r.cvd))
                }
                "ll" -> { val m = f[3].toInt(); val oi = (0 until m).map { i -> (k[0].t + Math.floorDiv(i * n, 150).toLong() * iv) to 1e8 + Math.sin(i.toDouble() * i) * 1e6 }
                    val r = Levels.liq(k, oi, f[4].map { "$it" }.toSet())!!
                    assertEquals(z, f[5].toInt(), r.all.size); eq(z, f[6], r.all.sumOf { it.p }); eq(z, f[7], r.all.sumOf { it.e }.toDouble()); eq(z, f[8], r.all.sumOf { it.s }.toDouble()); eq(z, f[9], r.all.sumOf { it.a }); assertEquals(f[10], "${r.est}") }
                "wv" -> { val w = Levels.wave(k)!!; eq(z, f[3], sm(w.w1)); eq(z, f[4], sm(w.w2)); eq(z, f[5], sm(w.mf)); assertEquals(f[6].toInt(), w.up.count { it })
                    assertEquals(f[7], w.dots.joinToString(",") { "${it.i}/${if (it.up) 1 else -1}/${it.big}" }); assertEquals(f[8], w.div.joinToString(",") { "${it.a}/${it.b}/${if (it.up) 1 else -1}" })
                    assertEquals(f[9], "${Levels.waveDir(k)}"); assertEquals(f[10], "${Levels.waveDir(k.take(n - 7))}"); assertNull(Levels.waveDir(k.take(50))) }
                else -> assertEquals(z, f[3].toDouble(), Levels.volA(k, iv, k.last().t + iv * 3 / 10).sumOf { it.toDouble() }, 1e-3)
            }
        }
    }
}
