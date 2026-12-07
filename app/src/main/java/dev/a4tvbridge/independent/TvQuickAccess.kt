package dev.a4tvbridge.independent

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RemoteViews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

internal const val EXTRA_OPEN_PANEL = "dev.a4tvbridge.independent.EXTRA_OPEN_PANEL"
internal const val EXTRA_LAUNCH_TV_PACKAGE = "dev.a4tvbridge.independent.EXTRA_LAUNCH_TV_PACKAGE"

internal fun buildOpenPanelIntent(context: Context, panel: Panel): Intent =
    Intent(context, BridgeActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        putExtra(EXTRA_OPEN_PANEL, panel.name)
    }

internal fun buildOpenRemoteIntent(context: Context): Intent =
    buildOpenPanelIntent(context, Panel.REMOTE)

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

internal data class QuickBarWidgetLayoutState(
    val showHeader: Boolean,
    val showExtraNavRow: Boolean
)

internal fun computeQuickBarVisibility(widthDp: Int, heightDp: Int): QuickBarWidgetLayoutState {
    if (heightDp <= 0) {
        return QuickBarWidgetLayoutState(showHeader = true, showExtraNavRow = false)
    }
    return QuickBarWidgetLayoutState(
        showHeader = heightDp >= 95,
        showExtraNavRow = heightDp >= 155
    )
}

internal data class FullRemoteWidgetLayoutState(
    val showHeader: Boolean,
    val showChannels: Boolean,
    val showMediaRow: Boolean,
    val showToolsRow: Boolean
)

internal fun computeFullRemoteVisibility(widthDp: Int, heightDp: Int): FullRemoteWidgetLayoutState {
    if (widthDp <= 0 && heightDp <= 0) {
        return FullRemoteWidgetLayoutState(
            showHeader = true,
            showChannels = true,
            showMediaRow = true,
            showToolsRow = false
        )
    }
    val w = if (widthDp > 0) widthDp else 260
    val h = if (heightDp > 0) heightDp else 260
    return FullRemoteWidgetLayoutState(
        showHeader = h >= 205,
        showChannels = w >= 235,
        showMediaRow = h >= 230,
        showToolsRow = h >= 310
    )
}

internal data class MiniDpadWidgetLayoutState(
    val showHeader: Boolean,
    val showExtraMediaRow: Boolean
)

internal fun computeMiniDpadVisibility(widthDp: Int, heightDp: Int): MiniDpadWidgetLayoutState {
    if (heightDp <= 0) {
        return MiniDpadWidgetLayoutState(showHeader = true, showExtraMediaRow = false)
    }
    return MiniDpadWidgetLayoutState(
        showHeader = heightDp >= 145,
        showExtraMediaRow = heightDp >= 220
    )
}

internal data class MediaToolsWidgetLayoutState(
    val showHeader: Boolean,
    val showSeekButtons: Boolean,
    val showToolsRow: Boolean
)

internal fun computeMediaToolsVisibility(widthDp: Int, heightDp: Int): MediaToolsWidgetLayoutState {
    val w = if (widthDp > 0) widthDp else 260
    val h = if (heightDp > 0) heightDp else 140
    return MediaToolsWidgetLayoutState(
        showHeader = h >= 95,
        showSeekButtons = w >= 210,
        showToolsRow = h >= 125
    )
}

internal data class HomeWidgetSpec(
    val title: String,
    val sizeBadge: String,
    val summary: String,
    val icon: Mark,
    val providerClass: Class<out AppWidgetProvider>
)

internal fun availableHomeWidgets(): List<HomeWidgetSpec> = listOf(
    HomeWidgetSpec(
        title = "A4 TV Full Remote",
        sizeBadge = "4×4 · Resizable",
        summary = "Full 3×3 D-Pad, OK, Back, Home, Menu, Voice Assist, Volume, Channels, Media, HDMI & expandable TV shortcuts.",
        icon = Mark.REMOTE,
        providerClass = TvFullRemoteWidgetProvider::class.java
    ),
    HomeWidgetSpec(
        title = "A4 TV Quick Bar",
        sizeBadge = "4×2 · Resizable",
        summary = "Power, Mute & Volume strip. Shrink to a 1-row pill or stretch tall to reveal Back, Home, Play/Pause & OK.",
        icon = Mark.POWER,
        providerClass = TvRemoteWidgetProvider::class.java
    ),
    HomeWidgetSpec(
        title = "A4 TV Mini D-Pad",
        sizeBadge = "3×3 · Resizable",
        summary = "Compact 3×3 directional pad with OK, Back, Home, Power & Volume. Stretch tall to reveal Mute, Play/Pause & Menu.",
        icon = Mark.TV,
        providerClass = TvDpadWidgetProvider::class.java
    ),
    HomeWidgetSpec(
        title = "A4 TV Media & Tools",
        sizeBadge = "4×2 · Resizable",
        summary = "Playback, Volume & 1-tap shortcuts to Remote, Screen Mirror, Apps & Clean Up TV. Adapts to width & height.",
        icon = Mark.CAST,
        providerClass = TvMediaActionsWidgetProvider::class.java
    )
)

internal fun BridgeActivity.showHomeWidgetsSheet() {
    val appWidgetManager = AppWidgetManager.getInstance(this)
    val canPin = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
        runCatching { appWidgetManager?.isRequestPinAppWidgetSupported == true }.getOrDefault(false)

    showSheet("Home Screen Widgets", icon = Mark.APPS) { popup, frame ->
        val body = column()
        body.addView(
            text(
                "Add multiple resizable TV widgets to your phone home screen. Drag any widget's edges to resize—buttons expand or collapse automatically, and keys route over Bluetooth Fast (~10ms) when connected.",
                13,
                muted
            ).apply {
                setLineSpacing(px(2).toFloat(), 1f)
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) }
        )

        for (spec in availableHomeWidgets()) {
            val cardBox = outlinedCard(field, radius = 16, stroke = 1)
            val topRow = row()
            val iconBox = FrameLayout(this).apply {
                background = card(tint, 11, outlined = false).apply { setStroke(px(1), accent) }
                addView(
                    Glyph(this@showHomeWidgetsSheet, spec.icon, accent, 18),
                    FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER)
                )
            }
            topRow.addView(iconBox, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
            val copy = column().apply {
                val headLine = row().apply {
                    addView(text(spec.title, 15, ink, bold = true))
                    addView(text(spec.sizeBadge, 10, accent, bold = true).apply {
                        background = card(tint, 8, outlined = false).apply { setStroke(px(1), accent) }
                        setPadding(px(7), px(2), px(7), px(2))
                    }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
                        marginStart = px(8)
                    })
                }
                addView(headLine)
                addView(text(spec.summary, 12, muted).apply {
                    setPadding(0, px(4), 0, 0)
                    setLineSpacing(px(2).toFloat(), 1f)
                })
            }
            topRow.addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            cardBox.addView(topRow)

            val addBtn = button(if (canPin) "Add to Home Screen" else "How to Add Widget", emphasis = true) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && canPin && appWidgetManager != null) {
                    val provider = ComponentName(this@showHomeWidgetsSheet, spec.providerClass)
                    val ok = runCatching { appWidgetManager.requestPinAppWidget(provider, null, null) }.getOrDefault(false)
                    if (ok) {
                        popup.dismiss()
                        report("Requested \"${spec.title}\" widget on your home screen.", NoticeTone.SUCCESS)
                    } else {
                        report("Long-press your phone home screen → Widgets → A4 TV Bridge → ${spec.title}.", NoticeTone.INFO)
                    }
                } else {
                    report("Long-press your phone home screen → Widgets → A4 TV Bridge → ${spec.title}.", NoticeTone.INFO)
                }
            }
            cardBox.addView(addBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                topMargin = px(10)
            })
            body.addView(cardBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(10)
            })
        }

        body.addView(
            text(
                "Tip: You can place multiple widgets across different home screen pages and resize each one independently.",
                11,
                muted
            ).apply {
                setPadding(px(4), px(2), px(4), px(4))
            }
        )
        attachSheetBody(frame, body)
        frame.addView(button("Done") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(8)
        })
    }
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

abstract class BaseTvWidgetProvider : AppWidgetProvider() {
    protected abstract fun buildViewsForSize(
        context: Context,
        widthDp: Int,
        heightDp: Int,
        transientStatus: String? = null
    ): RemoteViews

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (widgetId in appWidgetIds) {
            val options = runCatching { appWidgetManager.getAppWidgetOptions(widgetId) }.getOrNull()
            val widthDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
            val heightDp = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
            appWidgetManager.updateAppWidget(widgetId, buildViewsForSize(context, widthDp, heightDp))
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        super.onAppWidgetOptionsChanged(context, appWidgetManager, appWidgetId, newOptions)
        val widthDp = newOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0)
        val heightDp = newOptions.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
        appWidgetManager.updateAppWidget(appWidgetId, buildViewsForSize(context, widthDp, heightDp))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == TvRemoteWidgetProvider.ACTION_WIDGET_KEY) {
            val code = intent.getIntExtra(TvRemoteWidgetProvider.EXTRA_KEY_CODE, -1)
            if (code !in 1..300) return
            val pendingResult = goAsync()
            widgetScope.launch {
                try {
                    val outcome = sendWidgetKeyCommand(context.applicationContext, code)
                    val statusLabel = widgetKeyStatusLabel(code, outcome)
                    TvRemoteWidgetProvider.refreshAll(context.applicationContext, transientStatus = statusLabel)
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }

    protected enum class WidgetKeyOutcome { SENT_BT, SENT_WIFI, WOKE_LAN, UNREACHABLE }

    companion object {
        private val widgetScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        internal fun widgetHeaderCopy(
            context: Context,
            fallbackTitleRes: Int,
            transientStatus: String? = null
        ): Pair<String, String> {
            val active = ActiveTvConnectionHolder.current()
            val saved = TvDirectory(context).saved().firstOrNull()
            val prefs = context.getSharedPreferences("bridge", Context.MODE_PRIVATE)
            val btReady = BluetoothHidController.isReadyForFastInput(context)
            val btHostName = if (btReady) BluetoothHidController.currentStatus(context).hostName?.takeIf { it.isNotBlank() } else null

            val tvTitle = when {
                active != null -> prefs.getString("tv-model-${active.address}", null)?.takeIf { it.isNotBlank() } ?: active.model
                btReady && btHostName != null -> btHostName
                saved != null -> saved.model
                else -> context.getString(fallbackTitleRes)
            }
            val statusLine = transientStatus ?: when {
                btReady && active != null -> "BT + Wi-Fi · Fast"
                btReady -> "Bluetooth Fast · ${btHostName ?: "TV"}"
                active != null -> "Connected · ${active.address.host}"
                saved != null -> if (saved.mac != null) "Saved · ${saved.address.host} · WoL" else "Saved · ${saved.address.host}"
                else -> context.getString(R.string.widget_remote_tap_open)
            }
            return tvTitle to statusLine
        }

        internal fun panelPendingIntent(context: Context, panel: Panel): PendingIntent =
            PendingIntent.getActivity(
                context,
                440 + panel.ordinal,
                buildOpenPanelIntent(context, panel),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

        internal fun keyPendingIntent(context: Context, keyCode: Int): PendingIntent {
            val intent = Intent(context, TvRemoteWidgetProvider::class.java).apply {
                action = TvRemoteWidgetProvider.ACTION_WIDGET_KEY
                putExtra(TvRemoteWidgetProvider.EXTRA_KEY_CODE, keyCode)
            }
            return PendingIntent.getBroadcast(
                context,
                500 + keyCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun widgetKeyStatusLabel(code: Int, outcome: WidgetKeyOutcome): String = when (outcome) {
            WidgetKeyOutcome.SENT_BT, WidgetKeyOutcome.SENT_WIFI -> {
                val base = when (code) {
                    26 -> "Sent Power"
                    164 -> "Toggled Mute"
                    24 -> "Volume Up"
                    25 -> "Volume Down"
                    166 -> "Channel Up"
                    167 -> "Channel Down"
                    19 -> "Up"
                    20 -> "Down"
                    21 -> "Left"
                    22 -> "Right"
                    23, 66 -> "OK"
                    4 -> "Back"
                    3 -> "Home"
                    82 -> "Menu"
                    219, 231 -> "Voice Assistant"
                    85 -> "Play / Pause"
                    89 -> "Rewind"
                    90 -> "Forward"
                    178 -> "HDMI Input"
                    else -> "Command sent"
                }
                if (outcome == WidgetKeyOutcome.SENT_BT) "$base · BT" else base
            }
            WidgetKeyOutcome.WOKE_LAN -> "Sent Wake-on-LAN"
            WidgetKeyOutcome.UNREACHABLE -> "Tap Remote to connect TV"
        }

        private fun sendWidgetKeyCommand(context: Context, keyCode: Int): WidgetKeyOutcome {
            if (BluetoothHidController.trySendAndroidKeyCode(context, keyCode)) {
                return WidgetKeyOutcome.SENT_BT
            }
            val active = ActiveTvConnectionHolder.current()
            if (active != null) {
                if (runCatching { active.key(keyCode) }.isSuccess) {
                    return WidgetKeyOutcome.SENT_WIFI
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
            if (adbSent) return WidgetKeyOutcome.SENT_WIFI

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

class TvRemoteWidgetProvider : BaseTvWidgetProvider() {
    override fun buildViewsForSize(
        context: Context,
        widthDp: Int,
        heightDp: Int,
        transientStatus: String?
    ): RemoteViews = buildRemoteViews(context, transientStatus, widthDp, heightDp)

    companion object {
        const val ACTION_WIDGET_KEY = "dev.a4tvbridge.independent.ACTION_WIDGET_KEY"
        const val EXTRA_KEY_CODE = "key_code"

        internal fun buildRemoteViews(
            context: Context,
            transientStatus: String? = null,
            widthDp: Int = 0,
            heightDp: Int = 0
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_tv_remote)
            val (tvTitle, statusLine) = widgetHeaderCopy(context, R.string.widget_remote_title, transientStatus)
            views.setTextViewText(R.id.widget_tv_name, tvTitle)
            views.setTextViewText(R.id.widget_tv_status, statusLine)

            val layoutState = computeQuickBarVisibility(widthDp, heightDp)
            views.setViewVisibility(R.id.widget_header, if (layoutState.showHeader) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_extra_nav_row, if (layoutState.showExtraNavRow) View.VISIBLE else View.GONE)

            val openPending = panelPendingIntent(context, Panel.REMOTE)
            views.setOnClickPendingIntent(R.id.widget_header, openPending)
            views.setOnClickPendingIntent(R.id.widget_btn_open, openPending)

            views.setOnClickPendingIntent(R.id.widget_btn_power, keyPendingIntent(context, 26))
            views.setOnClickPendingIntent(R.id.widget_btn_mute, keyPendingIntent(context, 164))
            views.setOnClickPendingIntent(R.id.widget_btn_vol_down, keyPendingIntent(context, 25))
            views.setOnClickPendingIntent(R.id.widget_btn_vol_up, keyPendingIntent(context, 24))

            views.setOnClickPendingIntent(R.id.widget_btn_back, keyPendingIntent(context, 4))
            views.setOnClickPendingIntent(R.id.widget_btn_home, keyPendingIntent(context, 3))
            views.setOnClickPendingIntent(R.id.widget_btn_play_pause, keyPendingIntent(context, 85))
            views.setOnClickPendingIntent(R.id.widget_btn_ok, keyPendingIntent(context, 23))
            return views
        }

        fun refreshAll(context: Context, transientStatus: String? = null) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context) ?: return
                val providers: List<Pair<Class<out AppWidgetProvider>, (Int, Int) -> RemoteViews>> = listOf(
                    TvRemoteWidgetProvider::class.java to { w, h -> buildRemoteViews(context, transientStatus, w, h) },
                    TvFullRemoteWidgetProvider::class.java to { w, h ->
                        TvFullRemoteWidgetProvider.buildRemoteViews(context, transientStatus, w, h)
                    },
                    TvDpadWidgetProvider::class.java to { w, h ->
                        TvDpadWidgetProvider.buildRemoteViews(context, transientStatus, w, h)
                    },
                    TvMediaActionsWidgetProvider::class.java to { w, h ->
                        TvMediaActionsWidgetProvider.buildRemoteViews(context, transientStatus, w, h)
                    }
                )
                for ((providerClass, builder) in providers) {
                    val ids = manager.getAppWidgetIds(ComponentName(context, providerClass))
                    if (ids.isEmpty()) continue
                    for (id in ids) {
                        val options = runCatching { manager.getAppWidgetOptions(id) }.getOrNull()
                        val w = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
                        val h = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0) ?: 0
                        manager.updateAppWidget(id, builder(w, h))
                    }
                }
            }
        }
    }
}

class TvFullRemoteWidgetProvider : BaseTvWidgetProvider() {
    override fun buildViewsForSize(
        context: Context,
        widthDp: Int,
        heightDp: Int,
        transientStatus: String?
    ): RemoteViews = buildRemoteViews(context, transientStatus, widthDp, heightDp)

    companion object {
        internal fun buildRemoteViews(
            context: Context,
            transientStatus: String? = null,
            widthDp: Int = 0,
            heightDp: Int = 0
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_tv_full_remote)
            val (tvTitle, statusLine) = widgetHeaderCopy(context, R.string.widget_full_remote_title, transientStatus)
            views.setTextViewText(R.id.widget_tv_name, tvTitle)
            views.setTextViewText(R.id.widget_tv_status, statusLine)

            val layoutState = computeFullRemoteVisibility(widthDp, heightDp)
            views.setViewVisibility(R.id.widget_header, if (layoutState.showHeader) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_btn_ch_down, if (layoutState.showChannels) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_btn_ch_up, if (layoutState.showChannels) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_media_row, if (layoutState.showMediaRow) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_tools_row, if (layoutState.showToolsRow) View.VISIBLE else View.GONE)

            val openRemote = panelPendingIntent(context, Panel.REMOTE)
            views.setOnClickPendingIntent(R.id.widget_header, openRemote)
            views.setOnClickPendingIntent(R.id.widget_btn_open, openRemote)
            views.setOnClickPendingIntent(R.id.widget_btn_power, keyPendingIntent(context, 26))

            // 3x3 D-Pad & Navigation cluster
            views.setOnClickPendingIntent(R.id.widget_btn_back, keyPendingIntent(context, 4))
            views.setOnClickPendingIntent(R.id.widget_btn_up, keyPendingIntent(context, 19))
            views.setOnClickPendingIntent(R.id.widget_btn_assist, keyPendingIntent(context, 219))
            views.setOnClickPendingIntent(R.id.widget_btn_left, keyPendingIntent(context, 21))
            views.setOnClickPendingIntent(R.id.widget_btn_ok, keyPendingIntent(context, 23))
            views.setOnClickPendingIntent(R.id.widget_btn_right, keyPendingIntent(context, 22))
            views.setOnClickPendingIntent(R.id.widget_btn_home, keyPendingIntent(context, 3))
            views.setOnClickPendingIntent(R.id.widget_btn_down, keyPendingIntent(context, 20))
            views.setOnClickPendingIntent(R.id.widget_btn_menu, keyPendingIntent(context, 82))

            // Volume & Channels
            views.setOnClickPendingIntent(R.id.widget_btn_vol_down, keyPendingIntent(context, 25))
            views.setOnClickPendingIntent(R.id.widget_btn_mute, keyPendingIntent(context, 164))
            views.setOnClickPendingIntent(R.id.widget_btn_vol_up, keyPendingIntent(context, 24))
            views.setOnClickPendingIntent(R.id.widget_btn_ch_down, keyPendingIntent(context, 167))
            views.setOnClickPendingIntent(R.id.widget_btn_ch_up, keyPendingIntent(context, 166))

            // Media & HDMI
            views.setOnClickPendingIntent(R.id.widget_btn_rewind, keyPendingIntent(context, 89))
            views.setOnClickPendingIntent(R.id.widget_btn_play_pause, keyPendingIntent(context, 85))
            views.setOnClickPendingIntent(R.id.widget_btn_forward, keyPendingIntent(context, 90))
            views.setOnClickPendingIntent(R.id.widget_btn_input, keyPendingIntent(context, 178))

            // Expandable Quick Tools
            views.setOnClickPendingIntent(R.id.widget_btn_mirror, panelPendingIntent(context, Panel.MIRROR))
            views.setOnClickPendingIntent(R.id.widget_btn_apps, panelPendingIntent(context, Panel.APPS))
            views.setOnClickPendingIntent(R.id.widget_btn_clean, panelPendingIntent(context, Panel.CLEAN))
            return views
        }
    }
}

class TvDpadWidgetProvider : BaseTvWidgetProvider() {
    override fun buildViewsForSize(
        context: Context,
        widthDp: Int,
        heightDp: Int,
        transientStatus: String?
    ): RemoteViews = buildRemoteViews(context, transientStatus, widthDp, heightDp)

    companion object {
        internal fun buildRemoteViews(
            context: Context,
            transientStatus: String? = null,
            widthDp: Int = 0,
            heightDp: Int = 0
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_tv_dpad)
            val (tvTitle, _) = widgetHeaderCopy(context, R.string.widget_dpad_title, transientStatus)
            views.setTextViewText(R.id.widget_tv_name, tvTitle)

            val layoutState = computeMiniDpadVisibility(widthDp, heightDp)
            views.setViewVisibility(R.id.widget_header, if (layoutState.showHeader) View.VISIBLE else View.GONE)
            views.setViewVisibility(
                R.id.widget_dpad_extra_row,
                if (layoutState.showExtraMediaRow) View.VISIBLE else View.GONE
            )

            views.setOnClickPendingIntent(R.id.widget_header, panelPendingIntent(context, Panel.REMOTE))
            views.setOnClickPendingIntent(R.id.widget_btn_power, keyPendingIntent(context, 26))

            // 3x3 Compact Directional Pad
            views.setOnClickPendingIntent(R.id.widget_btn_back, keyPendingIntent(context, 4))
            views.setOnClickPendingIntent(R.id.widget_btn_up, keyPendingIntent(context, 19))
            views.setOnClickPendingIntent(R.id.widget_btn_home, keyPendingIntent(context, 3))
            views.setOnClickPendingIntent(R.id.widget_btn_left, keyPendingIntent(context, 21))
            views.setOnClickPendingIntent(R.id.widget_btn_ok, keyPendingIntent(context, 23))
            views.setOnClickPendingIntent(R.id.widget_btn_right, keyPendingIntent(context, 22))
            views.setOnClickPendingIntent(R.id.widget_btn_vol_down, keyPendingIntent(context, 25))
            views.setOnClickPendingIntent(R.id.widget_btn_down, keyPendingIntent(context, 20))
            views.setOnClickPendingIntent(R.id.widget_btn_vol_up, keyPendingIntent(context, 24))

            // Expandable Extra Row
            views.setOnClickPendingIntent(R.id.widget_btn_mute, keyPendingIntent(context, 164))
            views.setOnClickPendingIntent(R.id.widget_btn_play_pause, keyPendingIntent(context, 85))
            views.setOnClickPendingIntent(R.id.widget_btn_menu, keyPendingIntent(context, 82))
            return views
        }
    }
}

class TvMediaActionsWidgetProvider : BaseTvWidgetProvider() {
    override fun buildViewsForSize(
        context: Context,
        widthDp: Int,
        heightDp: Int,
        transientStatus: String?
    ): RemoteViews = buildRemoteViews(context, transientStatus, widthDp, heightDp)

    companion object {
        internal fun buildRemoteViews(
            context: Context,
            transientStatus: String? = null,
            widthDp: Int = 0,
            heightDp: Int = 0
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_tv_media_actions)
            val (tvTitle, statusLine) = widgetHeaderCopy(context, R.string.widget_media_title, transientStatus)
            views.setTextViewText(R.id.widget_tv_name, tvTitle)
            views.setTextViewText(R.id.widget_tv_status, statusLine)

            val layoutState = computeMediaToolsVisibility(widthDp, heightDp)
            views.setViewVisibility(R.id.widget_header, if (layoutState.showHeader) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_btn_rewind, if (layoutState.showSeekButtons) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_btn_forward, if (layoutState.showSeekButtons) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_tools_row, if (layoutState.showToolsRow) View.VISIBLE else View.GONE)

            views.setOnClickPendingIntent(R.id.widget_header, panelPendingIntent(context, Panel.REMOTE))
            views.setOnClickPendingIntent(R.id.widget_btn_power, keyPendingIntent(context, 26))

            // Playback & Volume
            views.setOnClickPendingIntent(R.id.widget_btn_rewind, keyPendingIntent(context, 89))
            views.setOnClickPendingIntent(R.id.widget_btn_play_pause, keyPendingIntent(context, 85))
            views.setOnClickPendingIntent(R.id.widget_btn_forward, keyPendingIntent(context, 90))
            views.setOnClickPendingIntent(R.id.widget_btn_mute, keyPendingIntent(context, 164))
            views.setOnClickPendingIntent(R.id.widget_btn_vol_down, keyPendingIntent(context, 25))
            views.setOnClickPendingIntent(R.id.widget_btn_vol_up, keyPendingIntent(context, 24))

            // 1-Tap TV Tools
            views.setOnClickPendingIntent(R.id.widget_btn_open, panelPendingIntent(context, Panel.REMOTE))
            views.setOnClickPendingIntent(R.id.widget_btn_mirror, panelPendingIntent(context, Panel.MIRROR))
            views.setOnClickPendingIntent(R.id.widget_btn_apps, panelPendingIntent(context, Panel.APPS))
            views.setOnClickPendingIntent(R.id.widget_btn_clean, panelPendingIntent(context, Panel.CLEAN))
            return views
        }
    }
}
