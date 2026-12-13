package com.dayplayer.dayos

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Wetter (Open-Meteo, ohne Schlüssel). */
object Wx {
    class Now(val temp: Double, val code: Int, val wind: Double, val tMin: Double, val tMax: Double, val rain: Int,
              val hours: List<String>, val hourTemp: List<Double>, val hourRain: List<Int>, val sunrise: String, val sunset: String,
              val tomorrowMin: Double, val tomorrowMax: Double, val tomorrowCode: Int)

    fun get(lat: Double, lon: Double): Now {
        val o = JSONObject(Net.get("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,weather_code,wind_speed_10m&hourly=temperature_2m,precipitation_probability" +
            "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset,weather_code" +
            "&timezone=Europe%2FBerlin&forecast_days=2"))
        val c = o.getJSONObject("current"); val h = o.getJSONObject("hourly"); val d = o.getJSONObject("daily")
        val ht = h.getJSONArray("time"); val tt = h.getJSONArray("temperature_2m"); val pp = h.getJSONArray("precipitation_probability")
        val nowKey = c.getString("time").substring(0, 13)
        var start = 0
        for (i in 0 until ht.length()) if (ht.getString(i).startsWith(nowKey)) { start = i; break }
        val hours = ArrayList<String>(); val temps = ArrayList<Double>(); val rains = ArrayList<Int>()
        for (i in start until min(ht.length(), start + 13)) {
            hours.add(ht.getString(i).substring(11, 13)); temps.add(tt.getDouble(i)); rains.add(if (pp.isNull(i)) 0 else pp.getInt(i))
        }
        return Now(c.getDouble("temperature_2m"), c.getInt("weather_code"), c.getDouble("wind_speed_10m"),
            d.getJSONArray("temperature_2m_min").getDouble(0), d.getJSONArray("temperature_2m_max").getDouble(0),
            d.getJSONArray("precipitation_probability_max").optInt(0, 0), hours, temps, rains,
            d.getJSONArray("sunrise").getString(0).takeLast(5), d.getJSONArray("sunset").getString(0).takeLast(5),
            d.getJSONArray("temperature_2m_min").getDouble(1), d.getJSONArray("temperature_2m_max").getDouble(1),
            d.getJSONArray("weather_code").getInt(1))
    }

    fun icon(code: Int) = when (code) {
        0 -> "☀️"; 1, 2 -> "🌤"; 3 -> "☁️"; 45, 48 -> "🌫"
        in 51..57 -> "🌦"; in 61..67, in 80..82 -> "🌧"; in 71..77, 85, 86 -> "❄️"; in 95..99 -> "⛈"
        else -> "🌡"
    }

    fun text(code: Int) = when (code) {
        0 -> "Klar"; 1 -> "Überwiegend klar"; 2 -> "Teils bewölkt"; 3 -> "Bedeckt"; 45, 48 -> "Nebel"
        in 51..57 -> "Nieselregen"; in 61..65 -> "Regen"; 66, 67 -> "Eisregen"; in 71..77 -> "Schnee"
        in 80..82 -> "Regenschauer"; 85, 86 -> "Schneeschauer"; in 95..99 -> "Gewitter"
        else -> "–"
    }

    /** Ort suchen (Open-Meteo Geocoding): Name, Breite, Länge. */
    fun search(name: String): List<Triple<String, Double, Double>> {
        val a = JSONObject(Net.get("https://geocoding-api.open-meteo.com/v1/search?count=8&language=de&name=" + URLEncoder.encode(name, "UTF-8")))
            .optJSONArray("results") ?: return emptyList()
        return (0 until a.length()).map {
            val r = a.getJSONObject(it)
            Triple(r.getString("name") + (r.optString("admin1").takeIf { s -> s.isNotEmpty() }?.let { s -> ", $s" } ?: ""),
                r.getDouble("latitude"), r.getDouble("longitude"))
        }
    }
}

/** Spritpreise (Tankerkönig, kostenloser Schlüssel nötig). */
object Fuel {
    class St(val name: String, val street: String, val dist: Double, val price: Double, val open: Boolean)
    val TYPES = listOf("e5" to "Super E5", "e10" to "Super E10", "diesel" to "Diesel")

    fun list(lat: Double, lon: Double, rad: Int, type: String, key: String): List<St> {
        val o = JSONObject(Net.get("https://creativecommons.tankerkoenig.de/json/list.php?lat=$lat&lng=$lon&rad=$rad&sort=price&type=$type&apikey=$key"))
        if (!o.optBoolean("ok")) throw RuntimeException(o.optString("message", "Fehler"))
        val a = o.getJSONArray("stations")
        return (0 until a.length()).mapNotNull {
            val s = a.getJSONObject(it)
            if (s.isNull("price")) null
            else St(s.optString("brand").ifEmpty { s.getString("name") }, s.optString("street") + " " + s.optString("houseNumber"),
                s.optDouble("dist", 0.0), s.getDouble("price"), s.optBoolean("isOpen", true))
        }
    }
}

/** Gespeicherter Ort (Standard: Essen). */
object Place {
    fun name(ctx: Context) = Sys.prefs(ctx).getString("locName", "Essen") ?: "Essen"
    fun lat(ctx: Context) = Sys.prefs(ctx).getFloat("lat", 51.4556f).toDouble()
    fun lon(ctx: Context) = Sys.prefs(ctx).getFloat("lon", 7.0116f).toDouble()
}

/** Einfache Linie mit Fläche (Temperaturverlauf, Kurs). */
class LineView(ctx: Context) : View(ctx) {
    var values: List<Double> = emptyList(); set(v) { field = v; invalidate() }
    var labels: List<String> = emptyList(); set(v) { field = v; invalidate() }
    var color = Ui.ACC
    var unit = ""
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(2.5f); strokeJoin = Paint.Join.ROUND }
    private val f = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(11f); color = Ui.MUT; textAlign = Paint.Align.CENTER }
    private val path = Path()

    override fun onDraw(c: Canvas) {
        if (values.size < 2) return
        val lb = if (labels.isNotEmpty()) context.dpf(16f) else 0f
        val top = context.dpf(16f)
        val w = width.toFloat(); val h = height - lb - top
        var lo = values.min(); var hi = values.max()
        if (hi - lo < 1e-9) { hi += 1; lo -= 1 }
        fun x(i: Int) = context.dpf(6f) + i * (w - context.dpf(12f)) / (values.size - 1)
        fun y(v: Double) = top + (h - ((v - lo) / (hi - lo) * h).toFloat())
        path.reset()
        values.forEachIndexed { i, v -> if (i == 0) path.moveTo(x(i), y(v)) else path.lineTo(x(i), y(v)) }
        val fill = Path(path); fill.lineTo(x(values.size - 1), top + h); fill.lineTo(x(0), top + h); fill.close()
        f.shader = LinearGradient(0f, top, 0f, top + h, (0x66 shl 24) or (color and 0xFFFFFF), 0, Shader.TileMode.CLAMP)
        c.drawPath(fill, f)
        p.color = color; c.drawPath(path, p)
        if (labels.isNotEmpty()) {
            val step = max(1, values.size / 7)
            for (i in values.indices step step) {
                c.drawText(labels.getOrElse(i) { "" }, x(i), height - context.dpf(3f), t)
                if (unit.isNotEmpty()) c.drawText(String.format(Locale.GERMANY, "%.0f$unit", values[i]), x(i), y(values[i]) - context.dpf(6f), t)
            }
        }
    }
}
