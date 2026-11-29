package dev.a4tvbridge.independent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

internal object ScreenRecordNotifications {
    const val CHANNEL_ACTIVE = "screen_record_active"
    const val CHANNEL_SAVED = "screen_record_saved"
    const val NOTIF_ACTIVE_ID = 4101
    const val NOTIF_SAVED_ID = 4102
    private const val BRAND_ACCENT_COLOR = 0xFF0077A8.toInt()

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ACTIVE) == null) {
            val active = NotificationChannel(
                CHANNEL_ACTIVE,
                context.getString(R.string.screen_record_notif_channel_active),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows while A4 TV Bridge is recording your TV screen."
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
            }
            manager.createNotificationChannel(active)
        }
        if (manager.getNotificationChannel(CHANNEL_SAVED) == null) {
            val saved = NotificationChannel(
                CHANNEL_SAVED,
                context.getString(R.string.screen_record_notif_channel_saved),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifies when a TV screen recording finishes saving."
                setShowBadge(true)
            }
            manager.createNotificationChannel(saved)
        }
    }

    fun buildActiveNotification(
        context: Context,
        detailText: String,
        startedAtMs: Long,
        saving: Boolean
    ): Notification {
        ensureChannels(context)
        val openIntent = Intent(context, BridgeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            410,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(context, CHANNEL_ACTIVE)
            .setSmallIcon(R.drawable.ic_stat_screen_record)
            .setColor(BRAND_ACCENT_COLOR)
            .setContentTitle(context.getString(R.string.screen_record_notif_active_title))
            .setContentText(detailText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        if (saving) {
            builder.setProgress(0, 0, true)
        } else {
            builder.setWhen(startedAtMs)
            builder.setShowWhen(true)
            builder.setUsesChronometer(true)
            val stopIntent = Intent(context, ScreenRecordService::class.java).apply {
                action = ScreenRecordService.ACTION_STOP_REQUEST
            }
            val stopPending = PendingIntent.getService(
                context,
                411,
                stopIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(
                0,
                context.getString(R.string.screen_record_stop),
                stopPending
            )
        }
        return builder.build()
    }

    fun showSavedNotification(
        context: Context,
        detailText: String,
        mediaUri: Uri? = null
    ) {
        ensureChannels(context)
        val tapIntent = if (mediaUri != null) {
            Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(mediaUri, "video/mp4")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(context, BridgeActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }
        val pending = PendingIntent.getActivity(
            context,
            412,
            tapIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_SAVED)
            .setSmallIcon(R.drawable.ic_stat_screen_record)
            .setColor(BRAND_ACCENT_COLOR)
            .setContentTitle(context.getString(R.string.screen_record_notif_saved_title))
            .setContentText(detailText)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setContentIntent(pending)
            .build()
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.notify(NOTIF_SAVED_ID, notification)
        }
    }

    fun cancelActive(context: Context) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_ACTIVE_ID)
        }
    }
}

class ScreenRecordService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START, ACTION_UPDATE -> {
                val detail = intent.getStringExtra(EXTRA_DETAIL)
                    ?: getString(R.string.screen_record_notif_recording)
                val startedAt = intent.getLongExtra(EXTRA_STARTED_AT, System.currentTimeMillis())
                val saving = intent.getBooleanExtra(EXTRA_SAVING, false)
                val notification = ScreenRecordNotifications.buildActiveNotification(
                    context = this,
                    detailText = detail,
                    startedAtMs = startedAt,
                    saving = saving
                )
                runCatching {
                    val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    } else {
                        0
                    }
                    ServiceCompat.startForeground(
                        this,
                        ScreenRecordNotifications.NOTIF_ACTIVE_ID,
                        notification,
                        fgsType
                    )
                }.onFailure {
                    runCatching {
                        getSystemService(NotificationManager::class.java)
                            ?.notify(ScreenRecordNotifications.NOTIF_ACTIVE_ID, notification)
                    }
                }
            }
            ACTION_STOP_REQUEST -> {
                ScreenRecordSession.requestStopFromNotification()
            }
            ACTION_DISMISS -> {
                runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
                ScreenRecordNotifications.cancelActive(this)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "dev.a4tvbridge.independent.ACTION_SCREEN_RECORD_START"
        const val ACTION_UPDATE = "dev.a4tvbridge.independent.ACTION_SCREEN_RECORD_UPDATE"
        const val ACTION_STOP_REQUEST = "dev.a4tvbridge.independent.ACTION_SCREEN_RECORD_STOP"
        const val ACTION_DISMISS = "dev.a4tvbridge.independent.ACTION_SCREEN_RECORD_DISMISS"
        private const val EXTRA_DETAIL = "detail"
        private const val EXTRA_STARTED_AT = "started_at"
        private const val EXTRA_SAVING = "saving"

        fun showActive(context: Context, detail: String, startedAtMs: Long, saving: Boolean = false) {
            val intent = Intent(context, ScreenRecordService::class.java).apply {
                action = if (saving) ACTION_UPDATE else ACTION_START
                putExtra(EXTRA_DETAIL, detail)
                putExtra(EXTRA_STARTED_AT, startedAtMs)
                putExtra(EXTRA_SAVING, saving)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure {
                // Fallback to posting notification directly if foreground service start is restricted
                val notification = ScreenRecordNotifications.buildActiveNotification(
                    context = context,
                    detailText = detail,
                    startedAtMs = startedAtMs,
                    saving = saving
                )
                runCatching {
                    context.getSystemService(NotificationManager::class.java)
                        ?.notify(ScreenRecordNotifications.NOTIF_ACTIVE_ID, notification)
                }
            }
        }

        fun dismiss(context: Context) {
            runCatching {
                val intent = Intent(context, ScreenRecordService::class.java).apply {
                    action = ACTION_DISMISS
                }
                context.startService(intent)
            }
            ScreenRecordNotifications.cancelActive(context)
        }
    }
}
