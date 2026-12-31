package com.dayplayer.dayos

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.BatteryManager
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import java.io.File
import java.util.Calendar
import java.util.Locale

/** Geräte-Werte (Akku, Temperatur, Helligkeit) und der Abendmodus. */
object Sys {
    data class Power(val level: Int, val plugged: Boolean, val temp: Double)

    fun power(ctx: Context): Power? {
        val st = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        val lvl = st.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val sc = st.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val plugged = st.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val t = st.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE) / 10.0
        return Power(if (lvl >= 0) lvl * 100 / sc else -1, plugged, t)
    }

    /** Höchste CPU/SoC-Temperatur aus /sys/class/thermal (null, wenn das System es nicht erlaubt). */
    fun cpuTemp(): Double? {
        var best: Double? = null
        try {
            val dirs = File("/sys/class/thermal").listFiles() ?: return null
            for (d in dirs) {
                if (!d.name.startsWith("thermal_zone")) continue
                val type = try { File(d, "type").readText().trim().lowercase() } catch (e: Exception) { continue }
                if (!(type.contains("cpu") || type.contains("soc") || type.contains("ap") || type.contains("board"))) continue
                val raw = try { File(d, "temp").readText().trim().toDouble() } catch (e: Exception) { continue }
                val c = if (raw > 1000) raw / 1000 else raw
                if (c in 5.0..120.0 && (best == null || c > best)) best = c
            }
        } catch (e: Exception) { return null }
        return best
    }

    /** Nachtmodus des Startbildschirms gerade aktiv (dann kein Bildschirmschoner). */
    @Volatile var nightNow = false

    // ---------- Akku-Schutz ----------

    /** Tablet zu warm? (Akku ab Grenze, CPU ab Grenze + 15 °C) */
    fun hot(ctx: Context): Boolean {
        val p = prefs(ctx)
        if (!p.getBoolean("heatGuard", true)) return false
        val lim = p.getInt("heatLimit", 45)
        val bt = power(ctx)?.temp
        val c = cpuTemp()
        return (bt != null && bt >= lim) || (c != null && c >= lim + 15)
    }

    /** Aktualisierungs-Takt der Charts; bei Hitze automatisch langsamer. */
    fun refreshMs(ctx: Context): Long {
        var ms = ctx.getSharedPreferences("trading", Context.MODE_PRIVATE).getInt("refreshMs", 3000).toLong()
        if (hot(ctx)) ms = maxOf(ms, 10_000L)
        return ms
    }

    // ---------- Helligkeit (0–255) ----------

    fun canWrite(ctx: Context) = Settings.System.canWrite(ctx)

    fun brightness(ctx: Context): Int =
        try { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS) } catch (e: Exception) { 128 }

    fun setBrightness(a: Activity, v: Int) {
        val b = v.coerceIn(1, 255)
        if (canWrite(a)) {
            try {
                Settings.System.putInt(a.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
                Settings.System.putInt(a.contentResolver, Settings.System.SCREEN_BRIGHTNESS, b)
                return
            } catch (e: Exception) { }
        }
        val lp = a.window.attributes
        lp.screenBrightness = b / 255f
        a.window.attributes = lp
    }

    // ---------- Bildschirm drehen ----------

    /** 0 = automatisch drehen, 1 = fest Hochformat, 2 = fest Querformat */
    fun rotMode(ctx: Context): Int {
        val cr = ctx.contentResolver
        val auto = try { Settings.System.getInt(cr, Settings.System.ACCELEROMETER_ROTATION) == 1 } catch (e: Exception) { true }
        if (auto) return 0
        val r = try { Settings.System.getInt(cr, Settings.System.USER_ROTATION) } catch (e: Exception) { 0 }
        val quarter = r == android.view.Surface.ROTATION_90 || r == android.view.Surface.ROTATION_270
        return if (naturalPortrait(ctx) != quarter) 1 else 2
    }

    /** Angezeigter Drehmodus (ohne Systemrecht: der in DayOS gemerkte). */
    fun rotModeShown(ctx: Context): Int = if (canWrite(ctx)) rotMode(ctx) else prefs(ctx).getInt("rotMode", 0)

    /** Hält das Gerät in Grundstellung (Drehung 0) hochkant? */
    private fun naturalPortrait(ctx: Context): Boolean {
        @Suppress("DEPRECATION")
        val rot = (ctx.getSystemService(Context.WINDOW_SERVICE) as android.view.WindowManager).defaultDisplay.rotation
        val portrait = ctx.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
        val quarter = rot == android.view.Surface.ROTATION_90 || rot == android.view.Surface.ROTATION_270
        return portrait != quarter
    }

    /** Drehmodus setzen (systemweit, braucht WRITE_SETTINGS). Ohne Recht: nur DayOS selbst festhalten. */
    fun setRotMode(a: Activity, mode: Int) {
        prefs(a).edit().putInt("rotMode", mode).apply()
        if (canWrite(a)) {
            try {
                val cr = a.contentResolver
                if (mode == 0) {
                    Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, 1)
                } else {
                    val wantPortrait = mode == 1
                    Settings.System.putInt(cr, Settings.System.ACCELEROMETER_ROTATION, 0)
                    Settings.System.putInt(cr, Settings.System.USER_ROTATION,
                        if (wantPortrait == naturalPortrait(a)) android.view.Surface.ROTATION_0 else android.view.Surface.ROTATION_90)
                }
                a.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                return
            } catch (e: Exception) { }
        }
        a.requestedOrientation = when (mode) {
            1 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            2 -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    // ---------- Abendmodus ----------

    fun prefs(ctx: Context) = ctx.getSharedPreferences("home", Context.MODE_PRIVATE)

    /** Abend aktiv: von Hand eingeschaltet oder per Zeit (Standard 19–22 Uhr). */
    fun eveningActive(ctx: Context): Boolean {
        val p = prefs(ctx)
        if (p.getBoolean("eveOn", false)) return true
        if (!p.getBoolean("eveAuto", false)) return false
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val from = p.getInt("eveFrom", 19); val to = p.getInt("eveTo", 22)
        return if (from > to) (h >= from || h < to) else (h in from until to)
    }

    // ---------- Nacht (gedimmt) ----------

    /** Bis wann der Nachtmodus durch Antippen ausgesetzt ist. */
    @Volatile var nightWakeUntil = 0L
    @Volatile var nightTestUntil = 0L

    /** 0 = gedimmt (alles bleibt sichtbar), 1 = schwarzer Bildschirm mit Uhr. */
    fun nightMode(ctx: Context) = prefs(ctx).getInt("nightMode", 0)

    /** Liegt jetzt im Nacht-Zeitfenster (und ist eingeschaltet)? */
    fun nightWindow(ctx: Context): Boolean {
        val p = prefs(ctx)
        if (System.currentTimeMillis() < nightTestUntil) return true
        if (!p.getBoolean("night", ctx.resources.getBoolean(R.bool.is_tablet))) return false
        if (System.currentTimeMillis() < nightWakeUntil) return false
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val from = p.getInt("nightFrom", 22); val to = p.getInt("nightTo", 6)
        return if (from > to) (h >= from || h < to) else (h in from until to)
    }

    fun nightDimActive(ctx: Context) = nightWindow(ctx) && nightMode(ctx) == 0

    /** Warmer Farbfilter über DayOS + (wenn erlaubt) Android-Nachtlicht für alle Apps; nachts zusätzlich leicht abdunkeln. */
    fun applyEvening(a: Activity, refresh: Boolean = false) {
        applyNightDim(a)
        applyEveningTint(a, refresh)
    }

    /** Nachts (Art „gedimmt“): dunkler Schleier + geringere Helligkeit, Inhalt bleibt gut sichtbar. */
    fun applyNightDim(a: Activity) {
        val on = nightDimActive(a)
        val root = a.window.decorView as ViewGroup
        var shade = root.findViewWithTag<View>("nightShade")
        val p = prefs(a)
        val alpha = (p.getInt("nightShade", 25) * 255 / 100).coerceIn(0, 200)
        if (on) {
            if (shade == null) {
                shade = View(a).apply { tag = "nightShade"; isClickable = false; isFocusable = false }
                root.addView(shade, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }
            shade.setBackgroundColor(alpha shl 24)
            val b = p.getInt("nightBright", 20).coerceIn(3, 100) / 100f
            if (a.window.attributes.screenBrightness != b) a.window.attributes = a.window.attributes.apply { screenBrightness = b }
            root.setTag(R.id.dayos_dimmed, true)
        } else {
            if (shade != null) root.removeView(shade)
            if (root.getTag(R.id.dayos_dimmed) == true) {
                root.setTag(R.id.dayos_dimmed, false)
                a.window.attributes = a.window.attributes.apply { screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
            }
        }
    }

    private fun applyEveningTint(a: Activity, refresh: Boolean) {
        val on = eveningActive(a)
        val root = a.window.decorView as ViewGroup
        var tint = root.findViewWithTag<View>("eveTint")
        val alpha = (prefs(a).getInt("eveTint", 20) * 255 / 100).coerceIn(0, 200)
        if (refresh && tint != null) tint.setBackgroundColor((alpha shl 24) or 0xFF7A00)
        if (on && tint == null) {
            tint = View(a).apply {
                tag = "eveTint"
                setBackgroundColor((alpha shl 24) or 0xFF7A00)
                isClickable = false; isFocusable = false
            }
            root.addView(tint, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        } else if (!on && tint != null) {
            root.removeView(tint)
        }
        if (a.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED) {
            try {
                Settings.Secure.putInt(a.contentResolver, "night_display_activated", if (on) 1 else 0)
            } catch (e: Exception) { }
        }
    }

    /** Wechsel Tag ↔ Abend: Helligkeit merken bzw. wiederherstellen. Nur der Startbildschirm ruft das auf. */
    fun syncEveningBrightness(a: Activity) {
        val p = prefs(a)
        val on = eveningActive(a)
        val was = p.getBoolean("eveApplied", false)
        if (on == was) return
        if (on) {
            p.edit().putInt("dayBright", brightness(a)).putBoolean("eveApplied", true).apply()
            setBrightness(a, p.getInt("eveBright", 110))
        } else {
            p.edit().putBoolean("eveApplied", false).apply()
            setBrightness(a, p.getInt("dayBright", 160))
        }
    }
}

/** Leiste oben in allen DayOS-Ansichten: Uhrzeit, Akku, Temperaturen. Aktualisiert sich selbst alle 15 s. */
class TopBar(ctx: Context) : LinearLayout(ctx) {
    private val h = Handler(Looper.getMainLooper())
    private val info: TextView
    private val tick = object : Runnable {
        override fun run() { refresh(); h.postDelayed(this, 15_000) }
    }

    init {
        gravity = Gravity.CENTER_VERTICAL
        setPadding(ctx.dp(8), ctx.dp(2), ctx.dp(4), ctx.dp(2))
        addView(TextClock(ctx).apply {
            format24Hour = "HH:mm"; format12Hour = "HH:mm"
            textSize = 16f; setTextColor(Ui.INK); typeface = Typeface.DEFAULT_BOLD
        })
        addView(TextClock(ctx).apply {
            format24Hour = "  EE d. MMM"; format12Hour = "  EE d. MMM"
            textSize = 13f; setTextColor(Ui.MUT)
        })
        info = TextView(ctx).apply { textSize = 13f; maxLines = 1; setTextColor(Ui.MUT); setPadding(ctx.dp(14), 0, 0, 0) }
        addView(info, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    }

    /** Zusätzliche Bedienelemente rechts (z. B. Helligkeit, Abendmodus, Einstellungen). */
    fun addRight(v: View, width: Int = LayoutParams.WRAP_CONTENT) {
        addView(v, LayoutParams(width, LayoutParams.WRAP_CONTENT).apply { leftMargin = context.dp(6) })
    }

    fun refresh() {
        val p = Sys.power(context)
        val parts = ArrayList<String>()
        if (p != null) {
            if (p.level >= 0) parts.add((if (p.plugged) "⚡ " else "🔋 ") + p.level + " %")
            if (p.temp > -50) parts.add(String.format(Locale.GERMANY, "Akku %.1f °C", p.temp))
        }
        Sys.cpuTemp()?.let { parts.add(String.format(Locale.GERMANY, "Chip %.0f °C", it)) }
        if (Sys.eveningActive(context)) parts.add("🌆 Abend")
        info.text = parts.joinToString("  ·  ")
        val t = p?.temp ?: 0.0
        info.setTextColor(when { t >= 50 -> Ui.DN; t >= 42 -> Ui.ACC; else -> Ui.MUT })
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow(); h.removeCallbacks(tick); h.post(tick)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow(); h.removeCallbacks(tick)
    }
}

/** Preis-Alarme auch auf dem Startbildschirm prüfen (nicht nur im Chart). */
object Alarms {
    /** Krypto-Coins mit mindestens einem aktiven Alarm, auch außerhalb der Favoriten. */
    fun coins(ctx: Context): List<String> {
        val p = ctx.getSharedPreferences("trading", Context.MODE_PRIVATE)
        return p.all.filter { (k, v) -> k.startsWith("dr_") && v is String && v.contains("\"alarm\"") }.keys.map { it.removePrefix("dr_") }
            .filter { c -> c !in Api.cme && c !in Api.tradfi && Drawing.listFromJson(p.getString("dr_$c", null)).any { it.type == "alarm" && !it.off && !it.fired } }.sorted()
    }

    /** Preise prüfen; gekreuzte Alarme auslösen (Ton + Meldung), sie gelten dann als ausgelöst wie im Chart. Gibt die Meldungen zurück. */
    fun check(ctx: Context, prices: Map<String, Double>): List<String> {
        val p = ctx.getSharedPreferences("trading", Context.MODE_PRIVATE)
        val out = ArrayList<String>()
        for ((c, now) in prices) {
            val last = p.getString("last_$c", null)?.toDoubleOrNull()
            p.edit().putString("last_$c", now.toString()).apply()
            if (last == null) continue
            val list = Drawing.listFromJson(p.getString("dr_$c", null))
            val hit = list.filter { d ->
                d.type == "alarm" && !d.off && !d.fired && d.pts.isNotEmpty() && run {
                    val lvl = d.pts[0].second
                    (last < lvl && now >= lvl) || (last > lvl && now <= lvl)
                }
            }
            if (hit.isEmpty()) continue
            for (d in hit) d.fired = true
            p.edit().putString("dr_$c", Drawing.listToJson(list)).apply()
            for (d in hit) out.add("⏰ $c hat ${Ui.price(d.pts[0].second)} erreicht")
        }
        if (out.isNotEmpty()) { ring(ctx); for (m in out) speak(ctx, m.replace("⏰", "Alarm:")) }
        return out
    }

    private val TONES = intArrayOf(android.media.ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD,
        android.media.ToneGenerator.TONE_CDMA_HIGH_L, android.media.ToneGenerator.TONE_SUP_RADIO_ACK,
        android.media.ToneGenerator.TONE_CDMA_ABBR_ALERT)
    val TONE_NAMES = listOf("Alarm", "Hoch", "Kurz", "Sanft")

    /** Alarmton (Art + Lautstärke aus den Einstellungen) und Vibration. */
    fun ring(ctx: Context) {
        val h = Sys.prefs(ctx)
        if (h.getBoolean("alarmSound", true)) try {
            val tg = android.media.ToneGenerator(android.media.AudioManager.STREAM_ALARM, h.getInt("alarmVol", 90).coerceIn(10, 100))
            tg.startTone(TONES[h.getInt("alarmTone", 0).coerceIn(0, TONES.size - 1)], 2000)
            Handler(Looper.getMainLooper()).postDelayed({ tg.release() }, 2500)
        } catch (e: Exception) { }
        if (h.getBoolean("alarmVib", true)) try {
            @Suppress("DEPRECATION")
            (ctx.getSystemService(Context.VIBRATOR_SERVICE) as? android.os.Vibrator)?.vibrate(longArrayOf(0, 400, 200, 400), -1)
        } catch (e: Exception) { }
    }

    private var tts: android.speech.tts.TextToSpeech? = null
    private var ttsReady = false

    /** Sprachansage (deutsch), wenn in den Einstellungen an. Emojis und Sonderzeichen werden weggelassen. */
    fun speak(ctx: Context, text: String) {
        if (!Sys.prefs(ctx).getBoolean("alarmVoice", true)) return
        val clean = text.replace(Regex("[^\\p{L}\\p{N} ,.:%+\\-/]"), " ").replace(Regex("\\s+"), " ").trim()
        if (clean.isEmpty()) return
        try {
            val t = tts
            if (t != null && ttsReady) { t.speak(clean, android.speech.tts.TextToSpeech.QUEUE_ADD, null, "dayos" + clean.hashCode()); return }
            if (t == null) {
                var created: android.speech.tts.TextToSpeech? = null
                created = android.speech.tts.TextToSpeech(ctx.applicationContext) { st ->
                    if (st == android.speech.tts.TextToSpeech.SUCCESS) {
                        created?.language = java.util.Locale.GERMAN
                        created?.setSpeechRate(1.0f)
                        ttsReady = true
                        created?.speak(clean, android.speech.tts.TextToSpeech.QUEUE_ADD, null, "dayos")
                    }
                }
                tts = created
            }
        } catch (e: Exception) { }
    }

    /** Alle aktiven Alarme: (Coin, Preis). */
    fun all(ctx: Context): List<Pair<String, Double>> {
        val p = ctx.getSharedPreferences("trading", Context.MODE_PRIVATE)
        val out = ArrayList<Pair<String, Double>>()
        for ((k, v) in p.all) {
            if (!k.startsWith("dr_") || v !is String || !v.contains("\"alarm\"")) continue
            for (d in Drawing.listFromJson(v)) if (d.type == "alarm" && d.pts.isNotEmpty()) out.add(k.removePrefix("dr_") to d.pts[0].second)
        }
        return out.sortedBy { it.first }
    }

    fun remove(ctx: Context, coin: String, price: Double) {
        val p = ctx.getSharedPreferences("trading", Context.MODE_PRIVATE)
        val l = Drawing.listFromJson(p.getString("dr_$coin", null))
        l.removeAll { it.type == "alarm" && it.pts.isNotEmpty() && it.pts[0].second == price }
        p.edit().putString("dr_$coin", Drawing.listToJson(l)).apply()
    }
}
