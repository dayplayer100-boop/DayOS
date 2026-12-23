package com.dayplayer.dayos

import android.app.Activity
import android.widget.LinearLayout

/** Fenster „Börsenzeiten“: alle Sitzungen, US-Börse und Ergebnis der Zeitprüfung. */
object SessionSheet {
    fun open(a: Activity) {
        Sheet.open(a, "🌍 Börsenzeiten", side = false, widthDp = 420) { p, d ->
            val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            p.addView(box)
            fun fill() {
                box.removeAllViews()
                for ((n, t) in Sessions.overview()) { Sheet.section(box, n); Sheet.note(box, t) }
                Sheet.section(box, "Zeitprüfung"); Sheet.note(box, TimeCheck.result())
                Sheet.note(box, "Alle Zeiten in deutscher Zeit. NY-Session = Devisen/Krypto ab 8:00 New York, US-Börse = Aktien ab 9:30 New York.")
            }
            fill()
            TimeCheck.run(true) { a.runOnUiThread { if (d.isShowing) fill() } }
        }
    }
}
