package com.dayplayer.dayos

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import java.net.HttpURLConnection
import java.net.URL
import java.text.NumberFormat
import java.util.Locale

object Ui {
    val BG = Color.parseColor("#000000")
    val CARD = Color.parseColor("#0F141B")
    val LINE = Color.parseColor("#1A222D")
    val INK = Color.parseColor("#E8EEF4")
    val MUT = Color.parseColor("#7F8C9B")
    val UP = Color.parseColor("#16C784")
    val DN = Color.parseColor("#EA3943")
    var ACC = Color.parseColor("#F7931A")

    fun price(p: Double): String {
        val d = when {
            p >= 100 -> 2
            p >= 1 -> 4
            p >= 0.01 -> 5
            else -> 8
        }
        val nf = NumberFormat.getNumberInstance(Locale.GERMANY)
        nf.minimumFractionDigits = d
        nf.maximumFractionDigits = d
        return nf.format(p)
    }

    fun pct(c: Double): String = (if (c >= 0) "+" else "") + String.format(Locale.GERMANY, "%.2f %%", c)

    fun vol(v: Double): String = when {
        v >= 1e9 -> String.format(Locale.GERMANY, "%.2f Mrd", v / 1e9)
        v >= 1e6 -> String.format(Locale.GERMANY, "%.1f Mio", v / 1e6)
        else -> NumberFormat.getIntegerInstance(Locale.GERMANY).format(v)
    }

    /** Edle Karte: feiner vertikaler Verlauf + zarter Rand (dezent-elegant). */
    fun tile(radius: Float): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF18222F.toInt(), 0xFF0E1621.toInt())).apply {
            cornerRadius = radius; setStroke(2, 0xFF243247.toInt())
        }

    fun bg(color: Int, radius: Float, stroke: Int = 0, strokePx: Int = 3): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = radius
            if (stroke != 0) setStroke(strokePx, stroke)
        }

    fun immersive(a: Activity) {
        @Suppress("DEPRECATION")
        // Android-Statusleiste aus (DayOS hat eine eigene oben), Home/Zurück-Leiste bleibt sichtbar
        a.window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
        Sys.applyEvening(a)
    }
}

/** Inhalt mit der DayOS-Leiste (Uhrzeit, Akku, Temperatur) oben. */
fun Activity.withTopBar(content: View): View = android.widget.LinearLayout(this).apply {
    orientation = android.widget.LinearLayout.VERTICAL
    setBackgroundColor(Ui.BG)
    addView(TopBar(this@withTopBar))
    addView(content, android.widget.LinearLayout.LayoutParams(
        android.view.ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

object Net {
    fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000
        c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 11) DayOS")
        try {
            if (c.responseCode != 200) throw RuntimeException("HTTP " + c.responseCode)
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
