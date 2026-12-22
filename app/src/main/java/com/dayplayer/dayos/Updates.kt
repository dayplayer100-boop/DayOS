package com.dayplayer.dayos

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import org.json.JSONArray

/** Update-Fenster: installierte und neueste Version, Installieren-Knopf und was sich je Version geändert hat. */
object Updates {
    class Rel(val n: Long, val date: String, val text: String)

    /** Versionen vor der automatischen Beschreibung. */
    private val OLD = mapOf(
        69L to "Demo-Trades per Sprache über Google Drive",
        68L to "Sync: Demo-Konto und Journal zwischen PC und Handy, Zeichnungen verlustfrei",
        67L to "Fixieren, verschiebbare Dialoge, Alarm-Liste, Trades nachtragen, Kachel-Raster, runde Uhr",
        66L to "Indikator-Auswahl, eigene Indikatoren, Orderbuch je Börse, Watchlists, Startseite")

    /** Commit-Nachricht → Text fürs Fenster: ohne PR-Nummer und technische Fußzeilen. */
    fun clean(s: String): String = s.replace("\r", "").lines()
        .filterNot { it.startsWith("Co-authored-by:", true) || it.startsWith("Claude-Session:", true) || it.startsWith("Generated with", true) }
        .joinToString("\n") { it.replace(Regex("\\s*\\(#\\d+\\)\\s*$"), "").replace(Regex("^\\s*[-*]\\s+"), "• ") }
        .replace(Regex("\n{2,}"), "\n").trim()

    private fun load(): List<Rel> {
        val a = JSONArray(Net.get("https://api.github.com/repos/dayplayer100-boop/DayOS/releases?per_page=12"))
        return (0 until a.length()).mapNotNull { i ->
            val o = a.getJSONObject(i); val n = o.getString("tag_name").substringAfter("v1.").toLongOrNull() ?: return@mapNotNull null
            val t = if (o.isNull("body")) "" else clean(o.getString("body"))
            val d = o.optString("published_at").take(10).split("-")
            Rel(n, if (d.size == 3) "${d[2]}.${d[1]}.${d[0]}" else "", t.ifEmpty { OLD[n] ?: "" })
        }.sortedByDescending { it.n }
    }

    fun open(a: Activity) {
        val cur = Updater.currentCode(a) - 1000
        Sheet.open(a, "⬆ Updates", side = false, widthDp = 420, solid = true) { p, d ->
            fun tv(s: Float, c: Int, t: String, bold: Boolean = false) = TextView(a).apply { textSize = s; setTextColor(c); text = t; if (bold) typeface = Typeface.DEFAULT_BOLD }
            val st = tv(18f, Ui.INK, "", true); val sub = tv(14f, Ui.MUT, "").apply { setPadding(0, a.dp(2), 0, a.dp(4)) }
            val err = tv(14f, Ui.DN, "")
            val bar = ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100; progressTintList = ColorStateList.valueOf(Ui.UP) }
            p.addView(st); p.addView(sub); p.addView(bar, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)); p.addView(err)
            val go = Sheet.button(p, "", true) {
                // Ab Android 13 nur mit Erlaubnis: Meldung, falls man während des Ladens die App wechselt
                if (Build.VERSION.SDK_INT >= 33 && a.checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED)
                    a.requestPermissions(arrayOf("android.permission.POST_NOTIFICATIONS"), 43)
                Updater.start(a)
            }
            Sheet.button(p, "⟳ Nach Updates suchen") { Updater.check(a) }
            val web = Sheet.button(p, "Im Browser laden") {
                try { a.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.BASE + a.getString(R.string.apk_name)))) } catch (e: Exception) { }
            }
            val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            p.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            fun note(t: String) { list.removeAllViews(); list.addView(tv(14f, Ui.MUT, t).apply { setPadding(0, a.dp(12), 0, 0) }) }
            fun show(v: View, on: Boolean) { v.visibility = if (on) View.VISIBLE else View.GONE }
            note("Lade, was neu ist …")

            fun draw() {
                val s = Updater.state; val new = Updater.isNew(a); val l = Updater.latest - 1000
                st.text = when {
                    s == Updater.S.LOAD -> "Lade Update … ${Updater.pct} %"; s == Updater.S.INSTALL -> "Installation wird vorbereitet …"
                    Updater.checking -> "Suche …"; new && s == Updater.S.READY -> "⬆ Version 1.$l ist geladen"; new -> "⬆ Neue Version 1.$l"
                    Updater.latest > 0 -> "✓ Du hast die neueste Version"; else -> "Neueste Version unbekannt"
                }
                st.setTextColor(if (s == Updater.S.LOAD || s == Updater.S.INSTALL) Ui.ACC else if (new) Ui.DN else if (Updater.latest > 0) Ui.UP else Ui.INK)
                sub.text = "Installiert: 1.$cur" + if (Updater.latest > 0) "   ·   Neueste: 1.$l" else ""
                bar.progress = Updater.pct; show(bar, s == Updater.S.LOAD)
                err.text = Updater.error; show(err, Updater.error.isNotEmpty()); show(web, new && Updater.error.isNotEmpty())
                go.text = if (s == Updater.S.READY) "Jetzt installieren" else "Laden und installieren"
                show(go, new && (s == Updater.S.IDLE || s == Updater.S.READY))
            }
            lateinit var w: () -> Unit
            w = { if (a.isDestroyed || !d.isShowing) Updater.watchers.remove(w) else draw() }
            draw(); Updater.watchers.add(w)
            d.setOnDismissListener { Updater.watchers.remove(w) }
            p.post { Updater.check(a) }

            Thread {
                val r = try { load() } catch (e: Exception) { null }
                a.runOnUiThread {
                    if (a.isDestroyed) return@runOnUiThread
                    if (r == null) { note("Änderungen gerade nicht abrufbar."); return@runOnUiThread }
                    list.removeAllViews()
                    for (x in r.filter { it.text.isNotEmpty() || it.n >= cur }) {
                        val c = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; background = Ui.bg(0x33000000, a.dpf(12f), if (x.n > cur) Ui.DN else if (x.n == cur) Ui.UP else Ui.LINE); setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(10)) }
                        c.addView(tv(15f, if (x.n > cur) Ui.DN else if (x.n == cur) Ui.UP else Ui.INK, "1.${x.n} · ${x.date}" + when { x.n > cur -> "   NEU"; x.n == cur -> "   ✓ installiert"; else -> "" }, true))
                        c.addView(tv(14f, Ui.INK, x.text.ifEmpty { "Ohne Beschreibung" }).apply { setPadding(0, a.dp(4), 0, 0) })
                        list.addView(c, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = a.dp(8) })
                    }
                }
            }.start()
        }
    }
}
