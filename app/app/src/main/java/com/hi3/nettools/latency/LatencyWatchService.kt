package com.hi3.nettools.latency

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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.hi3.nettools.MainActivity
import com.hi3.nettools.R

/**
 * Keeps the process alive, with an ongoing notification, while [LatencyWatch] runs
 * a long latency monitor so it continues with the screen off. The pinging itself
 * lives in the engine; this service only holds the foreground lifetime. It uses the
 * specialUse foreground type (no fixed daily cap, unlike dataSync) because a run can
 * legitimately span many hours of authorized monitoring.
 */
class LatencyWatchService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stop()
            return START_NOT_STICKY
        }
        val hosts = intent?.getIntExtra(EXTRA_HOSTS, 0) ?: 0
        startForegroundNotice(hosts)
        // Not sticky: if the OS kills the process, do not silently resurrect a monitor
        // the user cannot see; they restart it from the screen.
        return START_NOT_STICKY
    }

    private fun startForegroundNotice(hosts: Int) {
        val mgr = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            mgr.createNotificationChannel(NotificationChannel(
                CHANNEL, "Latency Watch", NotificationManager.IMPORTANCE_LOW))
        }
        val tap = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val hostText = if (hosts == 1) "1 host" else "$hosts hosts"
        val note: Notification = NotificationCompat.Builder(this, CHANNEL)
            .setContentTitle("Hi3-NetTools: Latency Watch active")
            .setContentText("Monitoring $hostText over time. Tap to open.")
            .setSmallIcon(R.drawable.ic_brand_mark)
            .setOngoing(true)
            .setContentIntent(tap)
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTE_ID, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTE_ID, note)
        }
    }

    private fun stop() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N)
            stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    companion object {
        private const val CHANNEL = "latency_watch"
        private const val NOTE_ID = 43
        private const val EXTRA_HOSTS = "hosts"
        const val ACTION_STOP = "com.hi3.nettools.latency.STOP"

        fun start(context: Context, hosts: Int) {
            ContextCompat.startForegroundService(
                context, Intent(context, LatencyWatchService::class.java).putExtra(EXTRA_HOSTS, hosts))
        }

        fun stop(context: Context) {
            context.startService(
                Intent(context, LatencyWatchService::class.java).setAction(ACTION_STOP))
        }
    }
}
