package org.shadowboard.app.match

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import org.shadowboard.app.MainActivity
import org.shadowboard.app.R

/** Keeps the process in the foreground while an online match or invitation is active. */
class MatchService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_LEAVE) {
            Match.leave()
            stopSelf()
            return START_NOT_STICKY
        }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Online match", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val leave = PendingIntent.getService(this, 1, Intent(this, MatchService::class.java).setAction(ACTION_LEAVE), PendingIntent.FLAG_IMMUTABLE)
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_shadowboard)
            .setContentTitle("Shadowboard")
            .setContentText("Online match active")
            .setContentIntent(open)
            .setOngoing(true)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .addAction(Notification.Action.Builder(null, "Leave match", leave).build())
            .build()
        startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        active = this
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (active === this) active = null
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "match"
        private const val ACTION_LEAVE = "org.shadowboard.app.LEAVE"

        @Volatile private var active: MatchService? = null

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, MatchService::class.java))
            } catch (_: Exception) {
            }
        }

        fun stop() {
            active?.let {
                it.stopForeground(STOP_FOREGROUND_REMOVE)
                it.stopSelf()
            }
        }
    }
}
