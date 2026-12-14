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

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "DayOS im Hintergrund", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        val open = packageManager.getLaunchIntentForPackage(packageName)?.apply { addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED) }
        val pi = PendingIntent.getActivity(this, 7, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(this, CH).setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("DayOS läuft").setContentText("Tippen zum Öffnen").setContentIntent(pi).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(1, n)
        return START_STICKY
    }

    companion object {
        private const val CH = "keepalive"
        fun start(c: Context) {
            if (!c.getSharedPreferences("home", Context.MODE_PRIVATE).getBoolean("keepAlive", true)) return
            try { c.startForegroundService(Intent(c, KeepAlive::class.java)) } catch (e: Exception) { }
        }
    }
}
