package com.dayplayer.dayos

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SkBotTest {
    private val s = """{"ok":true,"v":1,"t":5,"quelle":"BingX Futures","kerze":"15m","coins":[
        {"coin":"BTC","kurs":910,"seq":[{"nr":1,"auf":true,"ph":3,"name":"BC1","von":879.25,"bis":812.37,"stop":678.5,"ziel":[1095.86,1194.28]},
        {"nr":2,"auf":false,"ph":1,"name":"Korr2","von":980,"bis":1013,"stop":1079.5,"ziel":null}]},{"coin":"ETH","kurs":3,"seq":[]}],
        "log":[{"t":1,"typ":"box","coin":"BTC","text":"alt"},{"t":3,"typ":"ziel","coin":"ETH","text":"neu"}]}"""

    @Test fun liest() {
        val d = SkBot.parse(s); val a = d.coins[0].seq
        assertEquals(listOf("BTC", "ETH"), d.coins.map { it.coin }); assertEquals(1095.86, a[0].ziel!!.first, 1e-9); assertNull(a[1].ziel)
        assertEquals("neu", d.log[0].text)
    }
    @Test fun abstand() {
        val (l, k) = SkBot.parse(s).coins[0].seq
        assertEquals((910 - 879.25) / 910 * 100, l.dist(910.0), 1e-9); assertEquals(0.0, l.dist(850.0), 0.0); assertEquals(-1.0, l.dist(800.0), 0.0)
        assertEquals(70.0 / 910 * 100, k.dist(910.0), 1e-9); assertEquals(0.0, k.dist(1000.0), 0.0); assertEquals(-1.0, k.dist(1020.0), 0.0)
    }
    @Test fun fehlerVerstaendlich() {
        assertTrue(assertThrows(RuntimeException::class.java) { SkBot.parse("<html>") }.message!!.contains("Jeder"))
        assertTrue(assertThrows(RuntimeException::class.java) { SkBot.parse("""{"ok":false}""") }.message!!.contains("Schlüssel"))
    }
    @Test fun telegramKnopf() {
        assertEquals("BTC", SkBot.coinAus("dayos://sk/BTC")); assertEquals("1INCH", SkBot.coinAus("dayos://sk/1INCH/"))
        for (u in listOf("dayos://sk/", "dayos://sk/btc", "dayos://x/BTC", "dayos://sk/BTC');alert(1)", "https://sk/BTC")) assertNull(SkBot.coinAus(u))
    }
    /** Handy und PC zeigen dieselbe Ansicht: nach Änderungen docs/sk_ansicht.py ausführen. */
    @Test fun ansichtGleich() {
        fun find(p: String) = listOf(File(p), File("../$p")).first { it.exists() }.readText()
        fun block(s: String, ende: String) = s.substringAfter("// SK-ANSICHT-ANFANG").substringBefore(ende)
        assertEquals(block(find("web/index.html"), "// SK-ANSICHT-ENDE"), block(find("app/src/main/assets/sk.html"), "document.addEventListener(\"click\""))
    }
    @Test fun link() {
        assertTrue(SkBot.okLink("https://script.google.com/macros/s/AbC_1-2/exec?k=a1b2")); assertFalse(SkBot.okLink("https://script.google.com/macros/s/AbC/exec")); assertFalse(SkBot.okLink("http://x.de/exec?k=1"))
    }
}
