package com.dayplayer.dayos

import android.app.Activity
import android.app.AlertDialog
import android.content.SharedPreferences
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import java.util.Locale
import kotlin.math.abs

/**
 * Pre-Trade-Check: Checkliste (eigene Regeln, bearbeitbar) + Positionsrechner für die 3:1-Regel.
 * Kein Order-Knopf – nur Rechnen und Prüfen.
 */
object TradeCheck {
    val DEF_RULES = listOf(
        "Übergeordnete Richtung (4h / 1T) passt",
        "Coin hat mind. 50 % korrigiert (Fib 0,5)",
        "Einstieg an Zone / GKL 50 – als Limit-Order",
        "Stop-Loss steht, Risiko im Rahmen",
        "CRV mind. 3:1 – volles Ziel, kein Runner",
        "Kein Wiedereinstieg direkt nach einem Stop",
        "Kein FOMO, keine Langeweile – Setup ist klar",
        "Order gesetzt → danach weg vom Chart"
    )

    private fun num(s: String) = s.replace(',', '.').trim().toDoubleOrNull()
    private fun f(v: Double, d: Int = 2) = String.format(Locale.GERMANY, "%,.${d}f", v)

    fun open(a: Activity, prefs: SharedPreferences, coin: String, entry0: Double?, sl0: Double?, long0: Boolean?) {
        Sheet.open(a, "Pre-Trade-Check · $coin", widthDp = 420) { p, dlg ->
            // ---------- Positionsrechner ----------
            Sheet.section(p, "Positionsrechner")
            val res = TextView(a).apply { textSize = 15f; setTextColor(Ui.INK); setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8)); background = Ui.bg(0x33000000, a.dpf(12f)) }
            fun field(label: String, value: String, hint: String): EditText {
                val row = LinearLayout(a).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0, a.dp(2), 0, a.dp(2)) }
                row.addView(TextView(a).apply { text = label; textSize = 14f; setTextColor(Ui.MUT) }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val e = EditText(a).apply {
                    setText(value); this.hint = hint; textSize = 16f; setTextColor(Ui.INK); setHintTextColor(Ui.LINE)
                    inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                    gravity = Gravity.END; setSelectAllOnFocus(true)
                    background = Ui.bg(0x33000000, a.dpf(8f), Ui.LINE, 1)
                    setPadding(a.dp(10), a.dp(6), a.dp(10), a.dp(6))
                }
                row.addView(e, LinearLayout.LayoutParams(a.dp(150), ViewGroup.LayoutParams.WRAP_CONTENT))
                p.addView(row)
                return e
            }
            val acc = field("Konto ($)", prefs.getString("pcAcc", "500") ?: "500", "500")
            val risk = field("Max. Verlust je Trade ($)", prefs.getString("pcRisk", "6") ?: "6", "6")
            val lev = field("Max. Hebel", prefs.getString("pcLev", "10") ?: "10", "10")
            val ent = field("Einstieg", entry0?.let { plain(it) } ?: "", "Preis")
            val sl = field("Stop-Loss", sl0?.let { plain(it) } ?: "", "Preis")
            val crv = field("CRV (1:X)", prefs.getString("pcCrv", "3") ?: "3", "3")
            p.addView(res, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dp(6) })

            fun calc() {
                prefs.edit().putString("pcAcc", acc.text.toString()).putString("pcRisk", risk.text.toString())
                    .putString("pcLev", lev.text.toString()).putString("pcCrv", crv.text.toString()).apply()
                val A = num(acc.text.toString()); val R = num(risk.text.toString()); val L = num(lev.text.toString()) ?: 10.0
                val E = num(ent.text.toString()); val S = num(sl.text.toString()); val X = num(crv.text.toString()) ?: 3.0
                if (R == null || E == null || S == null || E <= 0 || abs(E - S) <= 0) {
                    res.text = "Einstieg und Stop-Loss eintragen (oder vorher eine Long/Short-Position im Chart antippen)."
                    res.setTextColor(Ui.MUT); return
                }
                val long = E > S
                val dist = abs(E - S) / E                      // Abstand zum SL in %
                val pos = R / dist                              // Positionsgröße in $
                val qty = pos / E
                val margin = pos / L
                val tp = if (long) E + (E - S) * X else E - (S - E) * X
                val gain = R * X
                val needLev = if (A != null && A > 0) pos / A else Double.NaN
                val sb = StringBuilder()
                sb.append(if (long) "LONG" else "SHORT").append("  ·  SL-Abstand ").append(f(dist * 100)).append(" %\n")
                sb.append("Positionsgröße  ").append(f(pos)).append(" $  (").append(f(qty, 4)).append(" ").append(coin).append(")\n")
                sb.append("Margin bei ").append(f(L, 0)).append("x  ").append(f(margin)).append(" $\n")
                sb.append("Ziel (1:").append(f(X, 1)).append(")  ").append(Ui.price(tp)).append("  ·  Gewinn +").append(f(gain)).append(" $\n")
                sb.append("Verlust bei SL  −").append(f(R)).append(" $")
                if (A != null && A > 0) sb.append("  (").append(f(R / A * 100, 1)).append(" % vom Konto)")
                val warn = ArrayList<String>()
                if (A != null && margin > A) warn.add("⚠ Margin größer als das Konto – Risiko oder SL anpassen")
                if (!needLev.isNaN() && needLev > L) warn.add("⚠ braucht ${f(needLev, 1)}x Hebel – mehr als dein Maximum")
                if (X < 3) warn.add("⚠ CRV unter 3:1")
                if (A != null && R / A > 0.02) warn.add("⚠ mehr als 2 % vom Konto riskiert")
                if (warn.isNotEmpty()) sb.append("\n\n").append(warn.joinToString("\n"))
                res.text = sb.toString()
                res.setTextColor(if (warn.isEmpty()) Ui.INK else Ui.ACC)
            }
            val w = object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = calc()
            }
            for (e in listOf(acc, risk, lev, ent, sl, crv)) e.addTextChangedListener(w)
            calc()

            // ---------- Checkliste ----------
            Sheet.section(p, "Checkliste vor dem Trade")
            val rules = (prefs.getString("rules", null)?.split("\n")?.filter { it.isNotBlank() }) ?: DEF_RULES
            val status = TextView(a).apply { textSize = 15f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER; setPadding(a.dp(8), a.dp(10), a.dp(8), a.dp(10)) }
            val boxes = ArrayList<CheckBox>()
            fun upd() {
                val open = boxes.count { !it.isChecked }
                if (open == 0) { status.text = "✓ Alles erfüllt – Trade ist nach deinen Regeln erlaubt"; status.setTextColor(Ui.BG); status.background = Ui.bg(Ui.UP, a.dpf(12f)) }
                else { status.text = "Noch $open offen – kein Trade"; status.setTextColor(Ui.INK); status.background = Ui.bg(0x44EF4444, a.dpf(12f), Ui.DN, 2) }
            }
            for (r in rules) {
                val cb = CheckBox(a).apply {
                    text = r; textSize = 15f; setTextColor(Ui.INK)
                    buttonTintList = android.content.res.ColorStateList.valueOf(Ui.ACC)
                    setPadding(a.dp(4), a.dp(6), a.dp(4), a.dp(6))
                    setOnCheckedChangeListener { _, _ -> upd() }
                }
                boxes.add(cb); p.addView(cb)
            }
            p.addView(status, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = a.dp(8) })
            upd()
            Sheet.button(p, "📒 Ins Journal eintragen", true) {
                val E = num(ent.text.toString()); val S = num(sl.text.toString()); val X = num(crv.text.toString()) ?: 3.0
                if (E == null || S == null || E == S) { android.widget.Toast.makeText(a, "Erst Einstieg und Stop-Loss eintragen", android.widget.Toast.LENGTH_SHORT).show(); return@button }
                val long = E > S
                val tp = if (long) E + (E - S) * X else E - (S - E) * X
                Journal.add(a, Journal.E(System.currentTimeMillis(), System.currentTimeMillis(), coin, long, E, S, tp,
                    num(risk.text.toString()) ?: 0.0, boxes.all { it.isChecked }, 0, mutableSetOf(), ""))
                android.widget.Toast.makeText(a, "✓ Im Journal gespeichert" + if (boxes.all { it.isChecked }) "" else " (Checkliste nicht vollständig)", android.widget.Toast.LENGTH_LONG).show()
            }
            Sheet.button(p, "✎ Regeln bearbeiten") {
                val ed = EditText(a).apply {
                    setText(rules.joinToString("\n")); setTextColor(Ui.INK); textSize = 15f; minLines = 6
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
                }
                AlertDialog.Builder(a, R.style.DayDialog).setTitle("Eine Regel pro Zeile").setView(ed)
                    .setPositiveButton("Speichern") { _, _ ->
                        prefs.edit().putString("rules", ed.text.toString()).apply()
                        dlg.dismiss(); open(a, prefs, coin, num(ent.text.toString()), num(sl.text.toString()), long0)
                    }
                    .setNeutralButton("Standard") { _, _ -> prefs.edit().remove("rules").apply(); dlg.dismiss(); open(a, prefs, coin, num(ent.text.toString()), num(sl.text.toString()), long0) }
                    .setNegativeButton("Abbrechen", null).show()
            }
            p.addView(android.view.View(a), LinearLayout.LayoutParams(1, a.dp(10)))
        }
    }

    private fun plain(v: Double) = String.format(Locale.GERMANY, if (v >= 100) "%.2f" else "%.6f", v).trimEnd('0').trimEnd(',')
}
