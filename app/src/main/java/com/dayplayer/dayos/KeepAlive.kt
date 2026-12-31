package com.dayplayer.dayos

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

/**
 * Hält DayOS im Hintergrund am Leben (dezente Dauer-Benachrichtigung),
 * damit Android die App beim Verlassen nicht beendet. Tippen öffnet DayOS wieder dort, wo man war.
 */
class KeepAlive : Service() {
    override fun onBind(i: Intent?): IBinder? = null

    override fun onDestroy() { me = null; super.onDestroy() }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = note()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
        me = this
        if (!on(this) && text == null && !Bots.pending(this)) stopSelf()          // nur zum Rechnen gestartet und schon fertig
        return START_STICKY
    }

    private fun note(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "DayOS im Hintergrund", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        val open = packageManager.getLaunchIntentForPackage(packageName)?.apply { addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED) }
        val pi = PendingIntent.getActivity(this, 7, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val t = text
        return Notification.Builder(this, CH).setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(if (t != null) "DayOS rechnet" else "DayOS läuft").setContentText(t ?: "Tippen zum Öffnen").setContentIntent(pi).setOngoing(true).setOnlyAlertOnce(true)
            .apply { if (t != null) setProgress(100, pct, false) }.build()
    }

    companion object {
        private const val CH = "keepalive"
        @Volatile private var me: KeepAlive? = null
        @Volatile private var text: String? = null
        @Volatile private var pct = 0
        private fun on(c: Context) = c.getSharedPreferences("home", Context.MODE_PRIVATE).getBoolean("keepAlive", true)

        /** Stand der Bots („3 von 12 Bots · 45 %“), null = fertig. Ist „Im Hintergrund offen halten“ aus, läuft der Dienst nur, solange gerechnet wird. */
        fun work(c: Context, t: String?, p: Int) {
            val first = text == null; text = t; pct = p; val s = me
            if (s == null) { if (t != null && first) go(c) } else if (t == null && !on(c)) s.stopSelf()
            else try { s.getSystemService(NotificationManager::class.java).notify(1, s.note()) } catch (e: Exception) { }
        }
        /** Ausgeschaltet: sofort beenden, außer es wird gerade gerechnet – dann danach. */
        fun stop(c: Context) { if (text == null) c.stopService(Intent(c, KeepAlive::class.java)) }
        fun start(c: Context) { if (on(c)) go(c) }
        private fun go(c: Context) {
            try { c.startForegroundService(Intent(c, KeepAlive::class.java)) } catch (e: Exception) { }
        }
    }
}
