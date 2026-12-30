package com.kaaldhwani.antar

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log

/** Keeps the phone awake and the app alive while it downloads, sets up or writes a reply. Holds no logic itself. */
class WorkService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(ID, notification(this, text), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        if (arrived()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "antar:work").apply { acquire(MAX_AWAKE_MS) }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    companion object {
        private const val ID = 1
        private const val CHANNEL = "work"
        private const val MAX_AWAKE_MS = 24 * 60 * 60 * 1000L

        private var users = 0

        /**
         * Starts Android has not delivered yet. Stopping the service before it got its start crashes the app, so work
         * that ends at once leaves the stopping to [onStartCommand].
         */
        private var starting = 0
        private var text = ""

        /** Android let the service start. */
        private var up = false

        /** False when Android refused, so the app may be frozen or closed as soon as it is out of sight. */
        @Synchronized
        fun begin(context: Context, what: String): Boolean {
            users++
            text = what
            // Already up: in the background Android would refuse another start.
            if (users > 1 && up) {
                show(context, what)
                return true
            }
            up = try {
                context.startForegroundService(Intent(context, WorkService::class.java))
                starting++
                true
            } catch (e: IllegalStateException) {
                // Android refuses this from the background. The work goes on, only without the protection.
                Log.w("Antar", "no foreground service", e)
                false
            }
            return up
        }

        /** Counts a delivered start; true when all the work has already ended. */
        @Synchronized
        private fun arrived(): Boolean {
            starting = (starting - 1).coerceAtLeast(0)
            return users == 0 && starting == 0
        }

        @Synchronized
        fun update(context: Context, what: String) {
            if (users == 0 || what == text) return
            text = what
            show(context, what)
        }

        private fun show(context: Context, what: String) {
            context.getSystemService(NotificationManager::class.java).notify(ID, notification(context, what))
        }

        @Synchronized
        fun end(context: Context) {
            users = (users - 1).coerceAtLeast(0)
            if (users == 0 && starting == 0) context.stopService(Intent(context, WorkService::class.java))
        }

        private fun notification(context: Context, what: String): Notification {
            context.getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel(CHANNEL, "Work", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(
                context,
                0,
                Intent(context, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE
            )
            return Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_mark)
                .setContentTitle("Antar")
                .setContentText(what)
                .setContentIntent(open)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build()
        }
    }
}
