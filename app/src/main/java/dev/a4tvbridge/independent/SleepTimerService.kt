package dev.a4tvbridge.independent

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
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

internal object SleepTimerNotifications {
    const val CHANNEL_ACTIVE = "sleep_timer_active"
    const val CHANNEL_DONE = "sleep_timer_done"
    const val NOTIF_ACTIVE_ID = 4201
    const val NOTIF_DONE_ID = 4202
    private const val BRAND_ACCENT_COLOR = 0xFF0077A8.toInt()

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ACTIVE) == null) {
            val active = NotificationChannel(
                CHANNEL_ACTIVE,
                context.getString(R.string.sleep_timer_channel_active),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows the live countdown for an active TV sleep timer."
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            manager.createNotificationChannel(active)
        }
        if (manager.getNotificationChannel(CHANNEL_DONE) == null) {
            val done = NotificationChannel(
                CHANNEL_DONE,
                context.getString(R.string.sleep_timer_channel_done),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifies when the TV sleep timer finishes."
                setShowBadge(true)
            }
            manager.createNotificationChannel(done)
        }
    }

    fun buildActiveNotification(context: Context, state: SleepTimerSnapshot): Notification {
        ensureChannels(context)
        val openIntent = Intent(context, BridgeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            420,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val extendIntent = Intent(context, SleepTimerService::class.java).apply {
            action = SleepTimerService.ACTION_EXTEND_15
        }
        val extendPending = PendingIntent.getService(
            context,
            421,
            extendIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val cancelIntent = Intent(context, SleepTimerService::class.java).apply {
            action = SleepTimerService.ACTION_CANCEL
        }
        val cancelPending = PendingIntent.getService(
            context,
            422,
            cancelIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val detail = "${state.action.label} on ${state.tvName} in ${formatSleepCountdown(state.remainingSeconds)}"
        return NotificationCompat.Builder(context, CHANNEL_ACTIVE)
            .setSmallIcon(R.drawable.ic_qs_tv_remote)
            .setColor(BRAND_ACCENT_COLOR)
            .setContentTitle(context.getString(R.string.sleep_timer_title))
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, context.getString(R.string.sleep_timer_extend_15), extendPending)
            .addAction(0, context.getString(R.string.sleep_timer_cancel), cancelPending)
            .build()
    }

    fun showDoneNotification(context: Context, detailText: String) {
        ensureChannels(context)
        val openIntent = Intent(context, BridgeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            423,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_qs_tv_remote)
            .setColor(BRAND_ACCENT_COLOR)
            .setContentTitle(context.getString(R.string.sleep_timer_title))
            .setContentText(detailText)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(pending)
            .build()
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.notify(NOTIF_DONE_ID, notification)
        }
    }

    fun cancelActive(context: Context) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ACTIVE_ID)
        }
    }
}

class SleepTimerService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_UPDATE -> {
                val state = SleepTimerSession.snapshot
                if (!state.active) {
                    stopAndClear()
                    return START_NOT_STICKY
                }
                val notification = SleepTimerNotifications.buildActiveNotification(this, state)
                runCatching {
                    val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    } else {
                        0
                    }
                    ServiceCompat.startForeground(
                        this,
                        SleepTimerNotifications.NOTIF_ACTIVE_ID,
                        notification,
                        fgsType
                    )
                }.onFailure {
                    runCatching {
                        getSystemService(NotificationManager::class.java)
                            ?.notify(SleepTimerNotifications.NOTIF_ACTIVE_ID, notification)
                    }
                }
            }
            ACTION_EXTEND_15 -> {
                SleepTimerSession.extendMinutes(15)
            }
            ACTION_CANCEL -> {
                SleepTimerSession.cancel(this)
                stopAndClear()
            }
            ACTION_DISMISS -> {
                stopAndClear()
            }
        }
        return START_NOT_STICKY
    }

    private fun stopAndClear() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        SleepTimerNotifications.cancelActive(this)
        stopSelf()
    }

    override fun onDestroy() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    companion object {
        const val ACTION_UPDATE = "dev.a4tvbridge.independent.ACTION_SLEEP_TIMER_UPDATE"
        const val ACTION_EXTEND_15 = "dev.a4tvbridge.independent.ACTION_SLEEP_TIMER_EXTEND_15"
        const val ACTION_CANCEL = "dev.a4tvbridge.independent.ACTION_SLEEP_TIMER_CANCEL"
        const val ACTION_DISMISS = "dev.a4tvbridge.independent.ACTION_SLEEP_TIMER_DISMISS"

        internal fun showActive(context: Context, state: SleepTimerSnapshot) {
            val intent = Intent(context, SleepTimerService::class.java).apply {
                action = ACTION_UPDATE
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure {
                val notification = SleepTimerNotifications.buildActiveNotification(context, state)
                runCatching {
                    context.getSystemService(NotificationManager::class.java)
                        ?.notify(SleepTimerNotifications.NOTIF_ACTIVE_ID, notification)
                }
            }
        }

        internal fun dismiss(context: Context) {
            runCatching {
                val intent = Intent(context, SleepTimerService::class.java).apply {
                    action = ACTION_DISMISS
                }
                context.startService(intent)
            }
            SleepTimerNotifications.cancelActive(context)
        }
    }
}
