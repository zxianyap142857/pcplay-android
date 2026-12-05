package io.github.zxianyap142857.pcplay.ui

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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import io.github.zxianyap142857.pcplay.MainActivity
import io.github.zxianyap142857.pcplay.R
import io.github.zxianyap142857.pcplay.importer.ImportProgress
import io.github.zxianyap142857.pcplay.util.AppLog

/**
 * Keeps PCPlay alive while a game is being copied or unpacked.
 *
 * Without it, Android (and especially phone makers' battery savers) pauses or
 * stops the app when the screen turns off or the user switches apps, and the
 * copy stalls halfway. A foreground service with a visible notification and a
 * CPU wake lock is the supported way to finish long file work.
 * It does no work itself; [ImportRunner] does the copying.
 */
class ImportService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = build(this, intent?.getStringExtra(EXTRA_LABEL) ?: "Preparing…",
            intent?.getIntExtra(EXTRA_PERCENT, -1) ?: -1)
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, notification,
                if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        } catch (e: RuntimeException) {
            // Android refused a foreground service (rare). The copy still runs
            // while PCPlay is on screen.
            AppLog.w("Import keep-alive refused", e)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            // Android requires startForeground() after startForegroundService(),
            // even when the import already ended, so stop only after it.
            stopSelfNow()
            return START_NOT_STICKY
        }
        if (wakeLock == null) {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PCPlay:import").apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_LIMIT_MS)
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    private fun stopSelfNow() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    companion object {
        private const val CHANNEL_ID = "imports"
        private const val NOTIFICATION_ID = 41
        private const val ACTION_STOP = "stop"
        private const val EXTRA_LABEL = "label"
        private const val EXTRA_PERCENT = "percent"
        private const val WAKE_LOCK_LIMIT_MS = 4L * 60 * 60 * 1000 // safety limit: 4 hours

        @Volatile private var running = false
        @Volatile private var lastPercent = -2

        fun start(context: Context) {
            running = true
            lastPercent = -2
            send(context, Intent(context, ImportService::class.java), foreground = true)
        }

        /** Refreshes the notification when the percentage changes. */
        fun update(context: Context, p: ImportProgress) {
            if (!running) return
            val percent = p.fraction?.let { (it * 100).toInt() } ?: -1
            if (percent == lastPercent) return
            lastPercent = percent
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            runCatching { nm.notify(NOTIFICATION_ID, build(context, p.label, percent)) }
        }

        fun stop(context: Context) {
            if (!running) return
            running = false
            send(context, Intent(context, ImportService::class.java).setAction(ACTION_STOP), foreground = true)
        }

        private fun send(context: Context, intent: Intent, foreground: Boolean) {
            try {
                if (foreground) ContextCompat.startForegroundService(context, intent) else context.startService(intent)
            } catch (e: RuntimeException) {
                AppLog.w("Import keep-alive not started", e)
            }
        }

        private fun build(context: Context, label: String, percent: Int): Notification {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm != null && Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "Adding games", NotificationManager.IMPORTANCE_LOW),
                )
            }
            val open = PendingIntent.getActivity(
                context, 0,
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setContentTitle("Adding a game to PCPlay")
                .setContentText(if (percent >= 0) "$label · $percent%" else label)
                .setProgress(100, percent.coerceAtLeast(0), percent < 0)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(open)
                .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
                .build()
        }
    }
}
