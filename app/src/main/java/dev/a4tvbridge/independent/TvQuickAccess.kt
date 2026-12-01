package dev.a4tvbridge.independent

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal const val EXTRA_OPEN_PANEL = "dev.a4tvbridge.independent.EXTRA_OPEN_PANEL"
internal const val EXTRA_LAUNCH_TV_PACKAGE = "dev.a4tvbridge.independent.EXTRA_LAUNCH_TV_PACKAGE"

internal fun buildOpenRemoteIntent(context: Context): Intent =
    Intent(context, BridgeActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_OPEN_PANEL, Panel.REMOTE.name)
    }

internal fun buildLaunchTvAppIntent(context: Context, packageName: String): Intent =
    Intent(context, BridgeActivity::class.java).apply {
        action = Intent.ACTION_VIEW
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_LAUNCH_TV_PACKAGE, packageName)
    }

internal fun BridgeActivity.pinTvAppToHomeScreen(packageName: String) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
        report("Pinned home screen shortcuts require Android 8.0 or newer.", NoticeTone.INFO)
        return
    }
    val manager = getSystemService(android.content.pm.ShortcutManager::class.java)
    if (manager == null || !manager.isRequestPinShortcutSupported) {
        report("Your phone launcher does not support pinned shortcuts.", NoticeTone.INFO)
        return
    }
    val label = displayName(packageName)
    val info = android.content.pm.ShortcutInfo.Builder(this, "tv-app-$packageName")
        .setShortLabel(label.take(24))
        .setLongLabel("Open $label on TV")
        .setIcon(android.graphics.drawable.Icon.createWithResource(this, R.mipmap.ic_launcher))
        .setIntent(buildLaunchTvAppIntent(this, packageName))
        .build()
    val ok = runCatching { manager.requestPinShortcut(info, null) }.getOrDefault(false)
    report(
        if (ok) "Requested \"$label\" shortcut on your phone home screen."
        else "Could not request home screen shortcut.",
        if (ok) NoticeTone.SUCCESS else NoticeTone.ERROR
    )
}

class TvQuickTileService : TileService() {
    override fun onStartListening() {
        super.onStartListening()
        val tile = qsTile ?: return
        val active = ActiveTvConnectionHolder.current()
        val saved = TvDirectory(this).saved().firstOrNull()
        val tvName = active?.model ?: saved?.model
        tile.label = getString(R.string.qs_tile_tv_remote)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                active != null -> "$tvName · Connected"
                saved != null -> saved.model
                else -> "Tap to connect"
            }
        }
        tile.state = if (active != null) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        super.onClick()
        val intent = buildOpenRemoteIntent(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pending = PendingIntent.getActivity(
                this,
                430,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pending)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }
}

class TvRemoteWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (widgetId in appWidgetIds) {
            appWidgetManager.updateAppWidget(widgetId, buildRemoteViews(context))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_WIDGET_KEY) {
            val code = intent.getIntExtra(EXTRA_KEY_CODE, -1)
            if (code !in 1..300) return
            val pendingResult = goAsync()
            widgetScope.launch {
                try {
                    val outcome = sendWidgetKeyCommand(context.applicationContext, code)
                    val statusLabel = when (outcome) {
                        WidgetKeyOutcome.SENT -> when (code) {
                            26 -> "Sent Power"
                            164 -> "Toggled Mute"
                            24 -> "Volume Up"
                            25 -> "Volume Down"
                            else -> "Command sent"
                        }
                        WidgetKeyOutcome.WOKE_LAN -> "Sent Wake-on-LAN"
                        WidgetKeyOutcome.UNREACHABLE -> "Tap Remote to connect TV"
                    }
                    refreshAll(context.applicationContext, transientStatus = statusLabel)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    private enum class WidgetKeyOutcome { SENT, WOKE_LAN, UNREACHABLE }

    companion object {
        const val ACTION_WIDGET_KEY = "dev.a4tvbridge.independent.ACTION_WIDGET_KEY"
        const val EXTRA_KEY_CODE = "key_code"
        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        internal fun buildRemoteViews(context: Context, transientStatus: String? = null): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_tv_remote)
            val active = ActiveTvConnectionHolder.current()
            val saved = TvDirectory(context).saved().firstOrNull()
            val prefs = context.getSharedPreferences("bridge", Context.MODE_PRIVATE)
            val tvTitle = when {
                active != null -> prefs.getString("tv-model-${active.address}", null)?.takeIf { it.isNotBlank() } ?: active.model
                saved != null -> saved.model
                else -> context.getString(R.string.widget_remote_title)
            }
            val statusLine = transientStatus ?: when {
                active != null -> "Connected · ${active.address.host}"
                saved != null -> if (saved.mac != null) "Saved · ${saved.address.host} · WoL" else "Saved · ${saved.address.host}"
                else -> context.getString(R.string.widget_remote_tap_open)
            }
            views.setTextViewText(R.id.widget_tv_name, tvTitle)
            views.setTextViewText(R.id.widget_tv_status, statusLine)

            val openPending = PendingIntent.getActivity(
                context,
                440,
                buildOpenRemoteIntent(context),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_header, openPending)
            views.setOnClickPendingIntent(R.id.widget_btn_open, openPending)

            fun keyPending(reqCode: Int, keyCode: Int): PendingIntent {
                val i = Intent(context, TvRemoteWidgetProvider::class.java).apply {
                    action = ACTION_WIDGET_KEY
                    putExtra(EXTRA_KEY_CODE, keyCode)
                }
                return PendingIntent.getBroadcast(
                    context,
                    reqCode,
                    i,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            }
            views.setOnClickPendingIntent(R.id.widget_btn_power, keyPending(441, 26))
            views.setOnClickPendingIntent(R.id.widget_btn_mute, keyPending(442, 164))
            views.setOnClickPendingIntent(R.id.widget_btn_vol_down, keyPending(443, 25))
            views.setOnClickPendingIntent(R.id.widget_btn_vol_up, keyPending(444, 24))
            return views
        }

        fun refreshAll(context: Context, transientStatus: String? = null) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context) ?: return
                val ids = manager.getAppWidgetIds(ComponentName(context, TvRemoteWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val views = buildRemoteViews(context, transientStatus)
                for (id in ids) manager.updateAppWidget(id, views)
            }
        }

        private fun sendWidgetKeyCommand(context: Context, keyCode: Int): WidgetKeyOutcome {
            val active = ActiveTvConnectionHolder.current()
            if (active != null) {
                if (runCatching { active.key(keyCode) }.isSuccess) {
                    return WidgetKeyOutcome.SENT
                }
            }
            val saved = TvDirectory(context).saved().firstOrNull() ?: return WidgetKeyOutcome.UNREACHABLE
            val adbSent = runCatching {
                TvConnection.configureIdentity(context.filesDir)
                TvConnection.connect(saved.address).use { transient ->
                    transient.key(keyCode)
                }
                true
            }.getOrDefault(false)
            if (adbSent) return WidgetKeyOutcome.SENT

            if (keyCode == 26 && !saved.mac.isNullOrBlank()) {
                val wolSent = runCatching {
                    sendWakeOnLan(context, saved.mac, saved.address.host)
                    true
                }.getOrDefault(false)
                if (wolSent) return WidgetKeyOutcome.WOKE_LAN
            }
            return WidgetKeyOutcome.UNREACHABLE
        }
    }
}
