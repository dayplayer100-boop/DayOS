package com.dayplayer.dayos

import android.app.Activity
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Updates aus GitHub: github.com/dayplayer100-boop/DayOS → Releases → DayOS.apk + version.txt */
object Updater {
    private const val BASE = "https://github.com/dayplayer100-boop/DayOS/releases/latest/download/"

    @Suppress("DEPRECATION")
    fun currentCode(ctx: Context): Long {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()
    }

    fun currentName(ctx: Context): String = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "?"

    /** Neueste Versionsnummer bei GitHub (null = nicht erreichbar). */
    fun latestCode(): Long? = try { Net.get(BASE + "version.txt").trim().toLong() } catch (e: Exception) { null }

    /** APK herunterladen, Fortschritt 0–100. Folgt Weiterleitungen von GitHub. */
    fun download(ctx: Context, progress: (Int) -> Unit): File {
        var url = URL(BASE + "DayOS.apk")
        var c: HttpURLConnection
        var hops = 0
        while (true) {
            c = url.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 15000; c.readTimeout = 30000
            val code = c.responseCode
            if (code in 300..399 && hops < 5) {
                url = URL(url, c.getHeaderField("Location")); c.disconnect(); hops++; continue
            }
            if (code != 200) throw RuntimeException("HTTP $code")
            break
        }
        val total = c.contentLength.toLong()
        val f = File(ctx.cacheDir, "update.apk")
        c.inputStream.use { inp ->
            f.outputStream().use { out ->
                val buf = ByteArray(32 * 1024)
                var done = 0L
                while (true) {
                    val n = inp.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    if (total > 0) progress((done * 100 / total).toInt())
                }
            }
        }
        c.disconnect()
        return f
    }

    /** Installation starten; Android fragt einmal „Installieren?“. */
    fun install(a: Activity, f: File) {
        val pi = a.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(a.packageName)
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("dayos", 0, f.length()).use { out ->
                f.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val p = PendingIntent.getBroadcast(a, id, Intent(a, UpdateReceiver::class.java), flags)
            s.commit(p.intentSender)
        }
    }
}

class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, -999)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val conf = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                conf?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (conf != null) c.startActivity(conf)
            }
            PackageInstaller.STATUS_SUCCESS -> Toast.makeText(c, "DayOS aktualisiert ✓", Toast.LENGTH_LONG).show()
            else -> Toast.makeText(c, "Update fehlgeschlagen: " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "?"), Toast.LENGTH_LONG).show()
        }
    }
}

/** Fängt Abstürze ab und speichert sie, damit sie beim nächsten Start angezeigt werden. */
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Ui.ACC = getSharedPreferences("home", MODE_PRIVATE).getInt("accent", Ui.ACC)
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                val stamp = SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.GERMANY).format(Date())
                File(filesDir, "crash.txt").writeText("DayOS ${Updater.currentName(this)} – $stamp\n$sw")
            } catch (x: Exception) { }
            prev?.uncaughtException(t, e)
        }
    }
}
