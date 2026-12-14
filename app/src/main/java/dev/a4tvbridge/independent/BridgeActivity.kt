package dev.a4tvbridge.independent

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class Panel {
    DASHBOARD, LIBRARY, APPS, FILES, SHELL, CARE, CLEAN, CHECK, RESTORE, BACKUP, SPACE, SEND,
    REMOTE, MIRROR, INFO, INSTALL, APPEARANCE, HOME, ADB_GUIDE, SCANNER,
    DISPLAY, ROUTINES, LOGCAT, USAGE, TWEAKS, KIDS_MODE, NET_DIAG,
    MEDIA_CAST, APK_EXTRACTOR, BOOT_MANAGER, THERMAL_FPS, WIFI_MANAGER, SECURITY_AUDIT, KEY_INSPECTOR, PHOTO_FRAME,
    USB_STORAGE, CODEC_HDR, NET_TRAFFIC, NOTIF_DND, CLOCK_NTP, PIP_ENABLER,
    TASK_MANAGER, CEC_WAKE, SCREEN_CALIBRATION, DNS_BENCHMARK, LAN_SERVERS, APP_MIGRATOR,
    CAPTION_STYLE, AUDIO_SYNC_EQ, TV_DOWNLOADER, JUNK_SWEEPER,
    ADOPTABLE_STORAGE, CRASH_DOCTOR, AUTO_UPDATE_GUARD, SUBTITLE_PLAYLIST_PUSHER,
    ACCESSIBILITY_MGR, VPN_MONITOR, DISPLAY_MODES, DOZE_WHITELIST,
    STORAGE_BENCHMARK, MULTI_WINDOW, SMART_HOME_WEBHOOKS,
    OTA_BLOCKER, HOSTS_DOH, MULTI_USER, ZRAM_OPTIMIZER, MEDIA_CACHE_OPT, NET_IFACE_CONFIG, PERMISSION_MATRIX
}

internal enum class NoticeTone { INFO, WORKING, SUCCESS, ERROR }

internal val releaseRoot = "https://github.com/RatherAsif04/A4-TV-Bridge"

class BridgeActivity : Activity() {
    internal val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    internal val preferences by lazy { getSharedPreferences("bridge", MODE_PRIVATE) }
    internal var connection: TvConnection? = null
        private set
    private var page = Panel.DASHBOARD
    internal fun isOnPanel(target: Panel): Boolean = page == target
    private val screens = ArrayDeque<Panel>()
    internal val folders = mutableListOf(TvPath.root)
    internal val folder get() = folders.last()
    private var polling: Job? = null
    private var heartbeatJob: Job? = null
    private var connectJob: Job? = null
    private var reconnectJob: Job? = null
    private var noticeJob: Job? = null
    internal var connectionPulseState: ConnectionPulseState = ConnectionPulseState()
        private set
    private var pulseChipUpdater: ((ConnectionPulseState) -> Unit)? = null
    private sealed interface QueuedInput {
        val tv: TvConnection
        data class Key(override val tv: TvConnection, val code: Int) : QueuedInput
        data class Action(override val tv: TvConnection, val work: TvConnection.() -> Unit) : QueuedInput
    }
    private val inputQueue = Channel<QueuedInput>(64)
    internal var activeOperation = false
    internal var scannerAfter: Panel = Panel.DASHBOARD
    internal var connectionStatus: ConnectionStatusState = ConnectionStatusState()
        private set
    internal var onConnectionStatusChanged: ((ConnectionStatusState) -> Unit)? = null
    internal lateinit var content: LinearLayout
        private set
    internal lateinit var screenBody: FrameLayout
        private set
    private lateinit var pullRefresh: PullToRefreshLayout

    // Preserved screen state across tab switches & rotations
    private var shellCommand = ""
    private var shellOutput = ""
    private val shellHistory = ArrayDeque<String>()
    internal var appsSearchQuery = ""
    internal var appsFilterTab = 0
    internal var appsCategoryFilter: AppCategory = AppCategory.ALL
    internal var remoteDraftText = ""
    internal var remoteSyncedText = ""
    internal var remoteSyncedHostKey = ""
    internal var importedBackupSnapshot: TvBackupSnapshot? = null
    internal var importedBackupName: String? = null
    @Volatile internal var connectedTvBtIdentity: TvBluetoothIdentity? = null
    internal var pendingBatchUninstall: PendingBatchUninstall? = null
    internal var undoUninstallJob: Job? = null
    private var undoToastBanner: LinearLayout? = null
    private var undoToastMessage: TextView? = null
    private var undoToastTimerBadge: TextView? = null
    private var undoToastActionBtn: TextView? = null

    // Preserved Screen Mirror fullscreen, rotation & PiP state
    internal var mirrorFullscreen = false
    internal var mirrorOverlayLayout = false
    internal var mirrorDarkBackdrop = false
    internal var mirrorTouchLocked = false
    internal var mirrorControlsVisible = true
    internal var mirrorToolbarsHidden = false
    internal var mirrorPaused: Boolean? = null
    internal var mirrorRemoteRotated = false
    internal var mirrorOrientationLockedByUser = false
    internal var mirrorInPip = false
    internal var mirrorSavedStayOn: String? = null
    internal var mirrorStayOnApplied = false
    internal var activeMirrorStreamStop: (() -> Unit)? = null

    private lateinit var notice: TextView
    private var backCallback: Any? = null

    // Bundled local Google Fonts with graceful fallback
    internal val uiRegularTypeface: Typeface by lazy {
        runCatching { ResourcesCompat.getFont(this, R.font.plus_jakarta_sans) }.getOrNull() ?: Typeface.SANS_SERIF
    }
    private val uiBoldTypeface: Typeface by lazy {
        Typeface.create(uiRegularTypeface, Typeface.BOLD)
    }
    internal val monoTypeface: Typeface by lazy {
        runCatching { ResourcesCompat.getFont(this, R.font.jetbrains_mono) }.getOrNull() ?: Typeface.MONOSPACE
    }

    internal var dark = false
        private set
    private var useDynamicAccent = false

    private fun dynamicAccentOr(fallback: Int): Int {
        if (!useDynamicAccent || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return fallback
        val resId = if (dark) android.R.color.system_accent1_200 else android.R.color.system_accent1_600
        return runCatching { getColor(resId) }.getOrDefault(fallback)
    }

    private fun dynamicAccentStrongOr(fallback: Int): Int {
        if (!useDynamicAccent || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return fallback
        val resId = if (dark) android.R.color.system_accent1_500 else android.R.color.system_accent1_600
        return runCatching { getColor(resId) }.getOrDefault(fallback)
    }

    internal val ink get() = if (dark) 0xFFF8FAFC.toInt() else 0xFF0F172A.toInt()
    internal val muted get() = if (dark) 0xFF94A3B8.toInt() else 0xFF475569.toInt()
    internal val dim get() = 0xFF64748B.toInt()
    internal val accent get() = dynamicAccentOr(if (dark) 0xFF38BDF8.toInt() else 0xFF00587B.toInt())
    internal val accentBright get() = dynamicAccentOr(if (dark) 0xFF38BDF8.toInt() else 0xFF0284C7.toInt())
    internal val accentStrong get() = dynamicAccentStrongOr(if (dark) 0xFF0077A8.toInt() else 0xFF00587B.toInt())
    internal val accentPill get() = dynamicAccentStrongOr(0xFF00587B.toInt())
    internal val field get() = if (dark) 0xFF0D1219.toInt() else 0xFFFFFFFF.toInt()
    internal val surface get() = if (dark) 0xFF05070A.toInt() else 0xFFF1F5F9.toInt()
    internal val surfaceElevated get() = if (dark) 0xFF131D2B.toInt() else 0xFFF8FAFC.toInt()
    internal val surfaceSubtle get() = if (dark) 0xFF0A0F16.toInt() else surface
    internal val edge get() = if (dark) 0xFF1E293B.toInt() else 0xFFCBD5E1.toInt()
    internal val tint get() = if (dark) 0xFF091D2C.toInt() else 0xFFE0F2FE.toInt()
    internal val onAccent get() = Color.WHITE
    internal val green get() = if (dark) 0xFF34D399.toInt() else 0xFF059669.toInt()
    internal val successInk get() = if (dark) 0xFF6EE7B7.toInt() else green
    internal val greenBg get() = if (dark) 0xFF062118.toInt() else 0xFFECFDF5.toInt()
    internal val greenStroke get() = 0xFF10B981.toInt()
    internal val purple get() = if (dark) 0xFFA78BFA.toInt() else 0xFF6D28D9.toInt()
    internal val orange get() = if (dark) 0xFFF59E0B.toInt() else 0xFFD97706.toInt()
    internal val warningBg get() = if (dark) 0xFF261A08.toInt() else 0xFFFFFBEB.toInt()
    internal val rose get() = 0xFFF43F5E.toInt()
    internal val dangerBg get() = if (dark) 0xFF281018.toInt() else 0xFFFFF1F2.toInt()
    internal val dangerInk get() = if (dark) 0xFFFB7185.toInt() else 0xFFE11D48.toInt()
    internal val ripple get() = if (dark) 0x3338BDF8 else 0x2200587B
    internal val corner get() = 18
    internal val dialogTheme get() = if (dark) R.style.BridgeDialogDark else R.style.BridgeDialogLight
    private var onDocuments: ((List<Uri>) -> Unit)? = null
    private var pendingSave: File? = null
    private var onSpeechResult: ((String) -> Unit)? = null
    private var speechTarget = VoiceInputTarget.TYPE_TEXT
    internal var availableUpdate: AppUpdateInfo? = null
    internal var pendingUpdateApk: File? = null
    internal var updateCheckJob: Job? = null
    internal var activeUpdateDialog: android.app.Dialog? = null
    internal var isActivityForeground = false
    internal var askedNotificationPermission = false
    internal var pendingRecordStartSettings: ScreenRecordSettings? = null
    private var recordBannerListener: ((ScreenRecordSnapshot) -> Unit)? = null
    private var sleepBannerListener: ((SleepTimerSnapshot) -> Unit)? = null
    internal var activeRecordUiListener: ((ScreenRecordSnapshot) -> Unit)? = null
    internal var pendingRemoteStartMode: RemoteStageMode = RemoteStageMode.DPAD
    internal var activeSwitchToAirMouse: (() -> Unit)? = null
    internal var activeAirMouseTeardown: (() -> Unit)? = null
    internal var pendingSharedUrl: String? = null
    internal var pendingLaunchPackage: String? = null
    internal var lastInterceptedVolumeKeyCode: Int? = null
    private var onBtPermissionResult: ((Boolean) -> Unit)? = null
    private var onBtScanPermissionResult: ((Boolean) -> Unit)? = null
    internal fun hardwareVolumeKeysEnabled(): Boolean = preferences.getBoolean("hw_volume_keys", true)
    internal var updateFetcher: suspend () -> AppUpdateInfo? = {
        withContext(Dispatchers.IO) { fetchLatestAppReleaseCached(this@BridgeActivity) }
    }
    internal var releaseVersionFetcher: (ReleaseApp) -> String? = { release ->
        fetchOfficialReleaseLatestVersion(this, release)
    }
    internal var connectionHapticHandler: (ConnectionHapticEvent) -> Unit = { event ->
        ConnectionHaptics.trigger(this, event)
    }

    internal fun triggerConnectionHaptic(event: ConnectionHapticEvent) {
        connectionHapticHandler(event)
    }

    private val connectionServiceListener = object : TvConnectionServiceListener {
        override fun onServicePulseUpdate(state: ConnectionPulseState) {
            runOnUiThread {
                if (isFinishing || isDestroyed || connection == null) return@runOnUiThread
                connectionPulseState = state
                pulseChipUpdater?.invoke(state)
            }
        }

        override fun onServiceReconnected(tv: TvConnection) {
            runOnUiThread {
                if (isFinishing || isDestroyed || connection !== tv) return@runOnUiThread
                reconnectJob?.cancel()
                reconnectJob = null
                connectionPulseState = ConnectionPulseState(LinkHealth.HEALTHY, latencyMs = null)
                pulseChipUpdater?.invoke(connectionPulseState)
                triggerConnectionHaptic(ConnectionHapticEvent.ESTABLISHED)
                report("Reconnected to ${tvTitle() ?: tv.model}.", NoticeTone.SUCCESS)
                if (page in setOf(Panel.DASHBOARD, Panel.MIRROR, Panel.INFO)) draw()
            }
        }

        override fun onServiceDisconnected(reason: String?) {
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (connection != null) {
                    disconnect()
                    if (!reason.isNullOrBlank()) {
                        report(reason, NoticeTone.ERROR)
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        TvAppIconLoader.warmLabelCache(this)
        TvConnection.configureIdentity(filesDir)
        TvConnectionSessionEvents.addListener(connectionServiceListener)
        ActiveTvConnectionHolder.current()?.let { existing ->
            connection = existing
            connectionPulseState = ConnectionPulseState(LinkHealth.HEALTHY, latencyMs = null)
        }
        @Suppress("DEPRECATION")
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            window.statusBarColor = Color.TRANSPARENT
            window.navigationBarColor = Color.TRANSPARENT
        }
        registerPredictiveBack()
        draw()
        connection?.let { ensureConnectionNotificationStarted(it) }
        handleLaunchIntents(intent)
        scope.launch {
            var pending: QueuedInput? = null
            while (true) {
                val first = pending ?: inputQueue.receiveCatching().getOrNull() ?: break
                pending = null
                val tv = first.tv
                if (connection !== tv) continue
                try {
                    when (first) {
                        is QueuedInput.Key -> {
                            val batch = mutableListOf(first.code)
                            while (batch.size < 8) {
                                val next = inputQueue.tryReceive().getOrNull() ?: break
                                if (next is QueuedInput.Key && next.tv === tv) {
                                    batch += next.code
                                } else {
                                    pending = next
                                    break
                                }
                            }
                            withContext(Dispatchers.IO) { tv.keys(batch) }
                        }
                        is QueuedInput.Action -> {
                            val work = first.work
                            withContext(Dispatchers.IO) { tv.work() }
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    if (connection === tv && isConnectionLostError(error)) {
                        handleConnectionLost(tv)
                    } else {
                        report(error.message?.take(180) ?: "Command failed.", NoticeTone.ERROR)
                    }
                }
            }
        }
    }

    private fun registerPredictiveBack() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val cb = OnBackInvokedCallback {
                if (!handleBackNavigation()) {
                    finish()
                }
            }
            backCallback = cb
            runCatching {
                onBackInvokedDispatcher.registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT,
                    cb
                )
            }
        }
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        draw()
    }

    @Suppress("DEPRECATION")
    override fun onPictureInPictureModeChanged(
        isInPictureInPictureMode: Boolean,
        newConfig: android.content.res.Configuration
    ) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        mirrorInPip = isInPictureInPictureMode
        if (page == Panel.MIRROR) {
            draw()
        }
    }

    internal fun setImmersiveSystemBars(immersive: Boolean) {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (immersive) {
            controller.systemBarsBehavior =
                androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    internal fun enterMirrorFullscreen(overlayMode: Boolean = mirrorOverlayLayout, landscape: Boolean = true) {
        mirrorFullscreen = true
        mirrorOverlayLayout = overlayMode
        mirrorToolbarsHidden = false
        if (landscape) {
            mirrorOrientationLockedByUser = true
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
        draw()
    }

    internal fun exitMirrorFullscreen(restoreOrientation: Boolean = true) {
        val wasFullscreen = mirrorFullscreen
        mirrorFullscreen = false
        mirrorToolbarsHidden = false
        mirrorControlsVisible = true
        setImmersiveSystemBars(false)
        if (restoreOrientation && mirrorOrientationLockedByUser) {
            requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            mirrorOrientationLockedByUser = false
        }
        if (wasFullscreen && page == Panel.MIRROR) {
            draw()
        }
    }

    internal fun rotateMirrorScreen(syncRemoteRotation: Boolean) {
        val currentlyLandscape =
            resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE ||
                requestedOrientation == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE ||
                requestedOrientation == android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        val nextLandscape = !currentlyLandscape
        mirrorOrientationLockedByUser = true
        requestedOrientation = if (nextLandscape) {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        } else {
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        }
        if (nextLandscape && page == Panel.MIRROR && !mirrorFullscreen) {
            mirrorFullscreen = true
        }
        if (syncRemoteRotation) {
            mirrorRemoteRotated = !mirrorRemoteRotated
            val targetRot = if (mirrorRemoteRotated) 1 else 0
            sendInput {
                command(
                    "settings put system accelerometer_rotation 0 2>/dev/null || true; " +
                        "settings put system user_rotation $targetRot 2>/dev/null || true"
                )
            }
            report(
                "Rotated local (${if (nextLandscape) "Landscape" else "Portrait"}) & TV (${if (mirrorRemoteRotated) "90°" else "0°"}).",
                NoticeTone.INFO
            )
        } else {
            report(
                "Rotated screen to ${if (nextLandscape) "Landscape" else "Portrait"}.",
                NoticeTone.INFO
            )
        }
        if (page == Panel.MIRROR) {
            draw()
        }
    }

    internal fun enterMirrorPictureInPicture(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            report("Picture-in-Picture requires Android 8.0 or newer.", NoticeTone.INFO)
            return false
        }
        if (!packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
            report("Picture-in-Picture is not supported on this device.", NoticeTone.INFO)
            return false
        }
        return runCatching {
            val params = android.app.PictureInPictureParams.Builder()
                .setAspectRatio(android.util.Rational(16, 9))
                .build()
            enterPictureInPictureMode(params)
        }.onFailure {
            report("Could not enter Picture-in-Picture mode.", NoticeTone.INFO)
        }.getOrDefault(false)
    }

    internal fun isMirrorPanelActive(): Boolean = page == Panel.MIRROR

    internal fun bindFullscreenMirrorRoot(root: View, contentHost: LinearLayout, noticeView: TextView) {
        content = contentHost
        notice = noticeView
        setContentView(root)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        setImmersiveSystemBars(true)
        ViewCompat.requestApplyInsets(root)
    }

    override fun onStop() {
        super.onStop()
        activeMirrorStreamStop?.invoke()
        activeMirrorStreamStop = null
        polling?.cancel()
        polling = null
        heartbeatJob?.cancel()
        heartbeatJob = null
    }

    override fun onStart() {
        super.onStart()
        if (BluetoothHidController.isSupported() &&
            BluetoothHidController.hasConnectPermission(this) &&
            BluetoothHidController.isDualModeEnabled(this)
        ) {
            BluetoothHidController.ensureInitialized(this, autoConnectSaved = false)
        }
        connection?.let { tv ->
            TvConnectionService.showConnected(this, tvTitle() ?: tv.model, tv.address.toString())
        }
        startConnectionHeartbeat()
        val stagedApk = pendingUpdateApk
        if (!BuildConfig.IS_PLAY_BUILD && stagedApk != null && stagedApk.isFile &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls())
        ) {
            launchApkInstaller(stagedApk)
            if (page in setOf(Panel.DASHBOARD, Panel.MIRROR, Panel.INFO)) draw()
            return
        }
        if (page in setOf(Panel.DASHBOARD, Panel.MIRROR, Panel.INFO)) draw()
        if (onDocuments == null && pendingSave == null) {
            checkAppUpdateOnStartup()
        }
    }

    private fun startConnectionHeartbeat() {
        heartbeatJob?.cancel()
        val tv = connection ?: return
        heartbeatJob = scope.launch {
            var consecutiveFailures = 0
            var firstTick = true
            while (connection === tv) {
                delay(if (firstTick) 1_200L else 12_000L)
                val isFirst = firstTick
                firstTick = false
                if (connection !== tv) break
                if (reconnectJob?.isActive == true) continue
                if (!isFirst && (System.currentTimeMillis() - tv.lastActivityMs) < 8_000L) {
                    consecutiveFailures = 0
                    continue
                }

                // Runs over the dedicated warm persistent ADB shell channel without blocking
                // or waiting on background telemetry or screen capture commands.
                val rttMs = try {
                    withContext(Dispatchers.IO) { tv.keepAlivePing() }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    null
                }
                if (connection !== tv) break

                if (rttMs != null) {
                    consecutiveFailures = 0
                    val next = ConnectionPulseState(
                        health = classifyLinkHealth(rttMs, reachable = true),
                        latencyMs = rttMs
                    )
                    connectionPulseState = next
                    pulseChipUpdater?.invoke(next)
                } else {
                    consecutiveFailures++
                    val stale = ConnectionPulseState(LinkHealth.STALE, latencyMs = null)
                    connectionPulseState = stale
                    pulseChipUpdater?.invoke(stale)
                    if (consecutiveFailures >= 2) {
                        consecutiveFailures = 0
                        handleConnectionLost(tv)
                    }
                }
            }
        }
    }

    private fun ensureConnectionNotificationStarted(tv: TvConnection) {
        val label = tvTitle() ?: tv.model
        TvConnectionService.showConnected(this, label, tv.address.toString())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !askedNotificationPermission) {
            val granted = checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
            if (!granted) {
                askedNotificationPermission = true
                runCatching {
                    requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), CONN_NOTIF_PERMISSION)
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        isActivityForeground = true
        ScreenRecordSession.attachActivity(this)
        if (BluetoothHidController.isDualModeEnabled(this) && BluetoothHidController.hasConnectPermission(this)) {
            BluetoothHidController.ensureInitialized(
                this,
                autoConnectSaved = !BluetoothHidController.isInPairingWindow()
            )
        }
    }

    override fun onPause() {
        isActivityForeground = false
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        ScreenRecordSession.deliverPendingRecordingIfReady(this)
        handleLaunchIntents(intent)
    }

    internal fun handleLaunchIntents(incoming: Intent?) {
        if (incoming == null) return
        if (incoming.action == Intent.ACTION_SEND) {
            handleIncomingShareIntent(incoming)
            return
        }
        val requestedPkg = incoming.getStringExtra(EXTRA_LAUNCH_TV_PACKAGE)
        if (!requestedPkg.isNullOrBlank()) {
            incoming.removeExtra(EXTRA_LAUNCH_TV_PACKAGE)
            val safePkg = runCatching { packageId(requestedPkg) }.getOrNull()
            if (safePkg != null) {
                if (connection != null) {
                    tvTask({ openApp(safePkg) }) {
                        report("Opened ${displayName(safePkg)} on TV.", NoticeTone.SUCCESS)
                    }
                    show(Panel.REMOTE)
                } else {
                    pendingLaunchPackage = safePkg
                    val saved = TvDirectory(this).saved().firstOrNull()
                    if (saved != null) {
                        report("Connecting to ${saved.model} to launch ${displayName(safePkg)}…", NoticeTone.WORKING)
                        connect(saved.address, after = Panel.REMOTE)
                    } else {
                        openScanner(after = Panel.REMOTE)
                    }
                }
                return
            }
        }
        val requestedPanel = incoming.getStringExtra(EXTRA_OPEN_PANEL)
        if (!requestedPanel.isNullOrBlank()) {
            incoming.removeExtra(EXTRA_OPEN_PANEL)
            val target = runCatching { Panel.valueOf(requestedPanel) }.getOrNull() ?: return
            if (connection != null) {
                show(target)
            } else {
                val saved = TvDirectory(this).saved().firstOrNull()
                if (saved != null) {
                    report("Connecting to ${saved.model}…", NoticeTone.WORKING)
                    connect(saved.address, after = target)
                } else {
                    openScanner(after = target)
                }
            }
        }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        val code = event.keyCode
        if ((code == android.view.KeyEvent.KEYCODE_VOLUME_UP || code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) &&
            page in setOf(Panel.REMOTE, Panel.MIRROR) &&
            (connection != null || BluetoothHidController.isReadyForFastInput(this)) &&
            hardwareVolumeKeysEnabled()
        ) {
            if (event.action == android.view.KeyEvent.ACTION_DOWN) {
                val tvKeyCode = if (code == android.view.KeyEvent.KEYCODE_VOLUME_UP) 24 else 25
                lastInterceptedVolumeKeyCode = tvKeyCode
                sendKey(tvKeyCode)
                runCatching {
                    window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    internal fun requestBluetoothHidPermissions(onResult: (Boolean) -> Unit) {
        val perms = BluetoothHidController.requiredRuntimePermissions()
        if (perms.isEmpty() || (
                BluetoothHidController.hasConnectPermission(this) &&
                BluetoothHidController.hasAdvertisePermission(this) &&
                BluetoothHidController.hasScanPermission(this)
            )
        ) {
            onResult(true)
            return
        }
        onBtPermissionResult = onResult
        runCatching {
            requestPermissions(perms, BT_HID_PERMISSION)
        }.onFailure {
            onBtPermissionResult = null
            onResult(false)
        }
    }

    internal fun requestBluetoothScanPermissions(onResult: (Boolean) -> Unit) {
        val perms = BluetoothHidController.requiredScanPermissions()
        if (perms.isEmpty() || (BluetoothHidController.hasScanPermission(this) && BluetoothHidController.hasConnectPermission(this))) {
            onResult(true)
            return
        }
        onBtScanPermissionResult = onResult
        runCatching {
            requestPermissions(perms, BT_SCAN_PERMISSION)
        }.onFailure {
            onBtScanPermissionResult = null
            onResult(false)
        }
    }

    @Suppress("DEPRECATION")
    internal fun requestBluetoothDiscoverable(durationSeconds: Int = 120) {
        BluetoothHidController.enterPairingWindow((durationSeconds + 30) * 1_000L)
        TvConnectionService.keepBluetoothHidAlive(
            this,
            "Bluetooth HID Discoverable",
            "Select this phone on your Windows PC, Mac, TV or Phone to pair"
        )
        val intent = Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE).apply {
            putExtra(android.bluetooth.BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, durationSeconds)
        }
        runCatching {
            startActivityForResult(intent, BT_DISCOVERABLE)
        }.onFailure {
            report("Could not make this phone discoverable over Bluetooth.", NoticeTone.ERROR)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == NOTIF_PERMISSION) {
            val pending = pendingRecordStartSettings ?: return
            pendingRecordStartSettings = null
            val tv = connection ?: return
            ScreenRecordSession.start(this, tv, pending)
        } else if (requestCode == CONN_NOTIF_PERMISSION) {
            val tv = connection ?: return
            TvConnectionService.showConnected(this, tvTitle() ?: tv.model, tv.address.toString())
        } else if (requestCode == BT_HID_PERMISSION) {
            val cb = onBtPermissionResult
            onBtPermissionResult = null
            val granted = BluetoothHidController.hasConnectPermission(this)
            if (granted) {
                BluetoothHidController.ensureInitialized(this, autoConnectSaved = true)
            }
            cb?.invoke(granted)
        } else if (requestCode == BT_SCAN_PERMISSION) {
            val cb = onBtScanPermissionResult
            onBtScanPermissionResult = null
            val granted = BluetoothHidController.hasScanPermission(this) && BluetoothHidController.hasConnectPermission(this)
            if (granted) {
                BluetoothHidController.ensureInitialized(this, autoConnectSaved = false)
            }
            cb?.invoke(granted)
        }
    }

    override fun onDestroy() {
        TvConnectionSessionEvents.removeListener(connectionServiceListener)
        recordBannerListener?.let(ScreenRecordSession::removeListener)
        recordBannerListener = null
        sleepBannerListener?.let(SleepTimerSession::removeListener)
        sleepBannerListener = null
        activeRecordUiListener?.let(ScreenRecordSession::removeListener)
        activeRecordUiListener = null
        activeSwitchToAirMouse = null
        activeAirMouseTeardown?.invoke()
        activeAirMouseTeardown = null
        ScreenRecordSession.detachActivity(this)
        if (isFinishing) {
            ScreenRecordSession.cancelForDisconnect(this)
            ActiveLocalCastHolder.stop()
            TvConnectionService.stop(this)
            ActiveTvConnectionHolder.set(null)
            TvRemoteWidgetProvider.refreshAll(this)
            connection?.close()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            (backCallback as? OnBackInvokedCallback)?.let { cb ->
                runCatching { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(cb) }
            }
        }
        undoUninstallJob?.cancel()
        undoUninstallJob = null
        pendingBatchUninstall = null
        reconnectJob?.cancel()
        reconnectJob = null
        scope.cancel()
        pendingSave?.delete()
        super.onDestroy()
    }

    internal fun handleBackNavigation(): Boolean {
        if (page == Panel.MIRROR && mirrorFullscreen) {
            exitMirrorFullscreen(restoreOrientation = true)
            return true
        }
        if (page == Panel.FILES && folders.size > 1) {
            folders.removeAt(folders.lastIndex)
            draw()
            return true
        }
        if (screens.isNotEmpty()) {
            page = screens.removeLast()
            draw()
            return true
        }
        if (page != Panel.DASHBOARD) {
            show(Panel.DASHBOARD)
            return true
        }
        return false
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if (!handleBackNavigation()) {
            super.onBackPressed()
        }
    }

    private fun activePrimaryPanels(): Set<Panel> = primaryPanels

    internal fun show(next: Panel, rememberPage: Boolean = true) {
        if (page == Panel.MIRROR && next != Panel.MIRROR) {
            mirrorFullscreen = false
            mirrorToolbarsHidden = false
            mirrorControlsVisible = true
            mirrorPaused = null
            setImmersiveSystemBars(false)
            if (mirrorOrientationLockedByUser) {
                requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                mirrorOrientationLockedByUser = false
            }
        }
        val primaries = activePrimaryPanels()
        if (next != page && rememberPage) {
            if (next in primaries && page in primaries) screens.clear()
            if (next != Panel.DASHBOARD) screens.addLast(page)
            else screens.clear()
        }
        page = next
        draw()
        if (next == Panel.REMOTE && connection != null && !BluetoothHidController.isReadyForFastInput(this)) {
            report(
                "Connect Bluetooth for ultra-fast Remote (~10ms) · Tap to setup",
                NoticeTone.INFO,
                onClick = {
                    report("")
                    showBluetoothHidSheet()
                }
            )
        }
    }

    internal fun refreshDashboardIfVisible() {
        if (page == Panel.DASHBOARD) draw()
    }

    internal fun openScanner(after: Panel = Panel.DASHBOARD) {
        scannerAfter = after
        if (connectionStatus.phase == ConnectionPhase.CONNECTED || connectionStatus.phase == ConnectionPhase.ERROR) {
            updateConnectionStatus(ConnectionStatusState(ConnectionPhase.IDLE))
        }
        show(Panel.SCANNER)
    }

    internal fun updateConnectionStatus(state: ConnectionStatusState) {
        connectionStatus = state
        onConnectionStatusChanged?.invoke(state)
    }

    internal fun cancelActiveConnection() {
        connectJob?.cancel()
        connectJob = null
        activeOperation = false
        report("")
        updateConnectionStatus(ConnectionStatusState(ConnectionPhase.IDLE))
    }

    internal fun refresh() = draw()

    internal fun enablePullToRefresh(action: () -> Unit) {
        if (::pullRefresh.isInitialized) {
            pullRefresh.onRefresh = action
        }
    }

    private fun draw() {
        polling?.cancel()
        polling = null
        pulseChipUpdater = null
        recordBannerListener?.let(ScreenRecordSession::removeListener)
        recordBannerListener = null
        sleepBannerListener?.let(SleepTimerSession::removeListener)
        sleepBannerListener = null
        activeRecordUiListener?.let(ScreenRecordSession::removeListener)
        activeRecordUiListener = null
        activeSwitchToAirMouse = null
        activeAirMouseTeardown?.invoke()
        activeAirMouseTeardown = null
        activeMirrorStreamStop?.invoke()
        activeMirrorStreamStop = null
        val choice = appearanceChoice()
        dark = choice.usesDark(systemUsesDark())
        useDynamicAccent = dynamicColorEnabled()

        if (page == Panel.MIRROR && connection != null && (mirrorFullscreen || mirrorInPip)) {
            renderFullscreenMirror()
            return
        }
        setImmersiveSystemBars(false)

        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(surface))
        val root = FrameLayout(this).apply { setBackgroundColor(surface) }
        val isWide = resources.configuration.screenWidthDp >= 680
        val shell = column().apply { setBackgroundColor(surface) }
        val shellParams = FrameLayout.LayoutParams(
            if (isWide) px(640) else MATCH,
            MATCH,
            Gravity.CENTER_HORIZONTAL
        )
        root.addView(shell, shellParams)

        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            val sides = px(if (resources.configuration.screenWidthDp < 360) 14 else 18)
            view.setPadding(bars.left + sides, bars.top + px(12), bars.right + sides, maxOf(bars.bottom, keyboard.bottom))
            insets
        }
        setContentView(root)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }
        ViewCompat.requestApplyInsets(root)

        val header = row()
        fun addHeaderAction(icon: Mark, label: String, action: () -> Unit) {
            header.addView(Glyph(this, icon, accent, 24).apply {
                contentDescription = label
                background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 24))
                isClickable = true
                isFocusable = true
                setOnClickListener { action() }
            }, LinearLayout.LayoutParams(px(48), px(48)))
        }
        val settingsPage = page in setOf(Panel.APPEARANCE, Panel.ADB_GUIDE)
        val scannerPage = page == Panel.SCANNER
        val welcome = connection == null && page == Panel.DASHBOARD
        when {
            settingsPage -> header.addView(backButton(getString(R.string.action_back)))
            scannerPage -> {
                header.addView(backButton("Find & Connect TV"))
                header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                val lan = tvLocalLink()
                val lanReady = lan != null
                val pillFill = if (lanReady) greenBg else warningBg
                val pillStroke = if (lanReady) greenStroke else orange
                val pillText = if (lanReady) (if (lan.ethernet) "Ethernet" else "Wi-Fi Ready") else "Check Wi-Fi"
                val pillInk = if (lanReady) successInk else orange
                val lanChip = row().apply {
                    background = card(pillFill, 20, outlined = false).apply { setStroke(px(1), pillStroke) }
                    setPadding(px(10), px(6), px(11), px(6))
                    addView(View(this@BridgeActivity).apply { background = rounded(pillStroke, 8) },
                        LinearLayout.LayoutParams(px(7), px(7)).apply { marginEnd = px(6) })
                    addView(text(pillText, 12, pillInk, bold = true).apply {
                        isSingleLine = true
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }
                header.addView(lanChip)
            }
            welcome -> {
                fun topLink(label: String, action: () -> Unit) = textButton(label, action = action).apply {
                    textSize = 14f
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                header.addView(topLink("Feedback") { openLink("$releaseRoot/issues") },
                    LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = px(12) })
                header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                addHeaderAction(Mark.INFO, "About A4 TV Bridge", ::openAbout)
                addHeaderAction(Mark.SETTINGS, "App Settings") { show(Panel.APPEARANCE) }
            }
            page in activePrimaryPanels() -> {
                val screenW = resources.configuration.screenWidthDp
                val fontScale = resources.configuration.fontScale
                val tinyHeader = screenW < 355 || (screenW < 385 && fontScale > 1.15f)
                val ultraCompactHeader = screenW < 385
                val narrowHeader = screenW < 435
                val compactPulse = screenW < 450
                val markSize = px(if (tinyHeader) 26 else if (ultraCompactHeader) 28 else if (narrowHeader) 30 else 36)
                header.addView(ImageView(this).apply {
                    setImageResource(appLogoRes())
                    contentDescription = getString(R.string.app_name)
                }, LinearLayout.LayoutParams(markSize, markSize).apply { marginEnd = px(if (narrowHeader) 6 else 10) })
                val brandCol = column().apply {
                    addView(text(getString(R.string.app_name), if (ultraCompactHeader) 14 else if (narrowHeader) 15 else 18, bold = true).apply {
                        isSingleLine = true
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    val subLabel = if (isLiteMode()) "v${BuildConfig.VERSION_NAME} · Lite" else "v${BuildConfig.VERSION_NAME}"
                    addView(text(subLabel, 11, muted).apply {
                        typeface = monoTypeface
                        setPadding(0, px(1), 0, 0)
                        isSingleLine = true
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }
                header.addView(brandCol, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = px(4) })
                if (connection != null) {
                    val pulseHolder = createConnectionPulseChip(
                        narrowHeader = compactPulse,
                        initial = connectionPulseState,
                        ultraCompact = tinyHeader
                    ) { showMultiTvSwitcherSheet() }
                    pulseChipUpdater = pulseHolder.update
                    header.addView(pulseHolder.root, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = px(2) })
                }
                val actionW = px(if (tinyHeader) 34 else if (narrowHeader) 36 else 44)
                fun addPrimaryHeaderAction(icon: Mark, label: String, action: () -> Unit) {
                    header.addView(Glyph(this, icon, accent, if (narrowHeader) 20 else 24).apply {
                        contentDescription = label
                        background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 22))
                        isClickable = true
                        isFocusable = true
                        setOnClickListener { action() }
                    }, LinearLayout.LayoutParams(actionW, px(48)))
                }
                addPrimaryHeaderAction(Mark.SEARCH, "Search tools, TV apps & macros") { showGlobalSearchSheet() }
                addPrimaryHeaderAction(Mark.INFO, "About A4 TV Bridge", ::openAbout)
                addPrimaryHeaderAction(Mark.SETTINGS, "App Settings") { show(Panel.APPEARANCE) }
            }
            else -> {
                val label = if (page in setOf(
                    Panel.FILES, Panel.REMOTE, Panel.INSTALL, Panel.SEND, Panel.BACKUP,
                    Panel.DISPLAY, Panel.ROUTINES, Panel.LOGCAT, Panel.USAGE, Panel.TWEAKS,
                    Panel.KIDS_MODE, Panel.NET_DIAG, Panel.MEDIA_CAST, Panel.APK_EXTRACTOR,
                    Panel.BOOT_MANAGER, Panel.THERMAL_FPS, Panel.WIFI_MANAGER,
                    Panel.SECURITY_AUDIT, Panel.KEY_INSPECTOR, Panel.PHOTO_FRAME,
                    Panel.USB_STORAGE, Panel.CODEC_HDR, Panel.NET_TRAFFIC,
                    Panel.NOTIF_DND, Panel.CLOCK_NTP, Panel.PIP_ENABLER,
                    Panel.TASK_MANAGER, Panel.CEC_WAKE, Panel.SCREEN_CALIBRATION,
                    Panel.DNS_BENCHMARK, Panel.LAN_SERVERS, Panel.APP_MIGRATOR,
                    Panel.CAPTION_STYLE, Panel.AUDIO_SYNC_EQ, Panel.TV_DOWNLOADER, Panel.JUNK_SWEEPER,
                    Panel.ADOPTABLE_STORAGE, Panel.CRASH_DOCTOR, Panel.AUTO_UPDATE_GUARD, Panel.SUBTITLE_PLAYLIST_PUSHER,
                    Panel.ACCESSIBILITY_MGR, Panel.VPN_MONITOR, Panel.DISPLAY_MODES, Panel.DOZE_WHITELIST,
                    Panel.STORAGE_BENCHMARK, Panel.MULTI_WINDOW, Panel.SMART_HOME_WEBHOOKS,
                    Panel.OTA_BLOCKER, Panel.HOSTS_DOH, Panel.MULTI_USER, Panel.ZRAM_OPTIMIZER,
                    Panel.MEDIA_CACHE_OPT, Panel.NET_IFACE_CONFIG, Panel.PERMISSION_MATRIX
                )) {
                    getString(R.string.action_back)
                } else {
                    "My TV"
                }
                header.addView(backButton(label))
                header.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                val headerTitle = tvTitle()
                    ?: if (page == Panel.REMOTE && BluetoothHidController.isReadyForFastInput(this)) {
                        BluetoothHidController.currentStatus(this).hostName?.takeIf { it.isNotBlank() } ?: "Bluetooth Device"
                    } else null
                if (page != Panel.INFO) headerTitle?.let { title ->
                    header.addView(text(title, 13, bold = true).apply {
                        background = card(tint, 30, false)
                        setPadding(px(12), px(6), px(12), px(6))
                        isSingleLine = true
                        maxWidth = px((resources.configuration.screenWidthDp * 0.42f).toInt().coerceIn(110, 220))
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }
            }
        }
        shell.addView(header, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(10) })
        notice = text(if (activeOperation) getString(R.string.status_working) else "", 13, ink, bold = true).apply {
            background = card(tint, 14, outlined = true)
            setPadding(px(14), px(11), px(14), px(11))
            isClickable = true
            setOnClickListener { if (!activeOperation) report("") }
        }
        notice.visibility = if (activeOperation) View.VISIBLE else View.GONE
        shell.addView(notice, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(10) })
        val (recordBanner, renderRecordBanner) = createScreenRecordBanner()
        shell.addView(recordBanner, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(10) })
        recordBannerListener = renderRecordBanner
        ScreenRecordSession.addListener(renderRecordBanner)
        val (sleepBanner, renderSleepBanner) = createSleepTimerBanner()
        shell.addView(sleepBanner, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(10) })
        sleepBannerListener = renderSleepBanner
        SleepTimerSession.addListener(renderSleepBanner)
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
        }
        content = column().apply { setPadding(0, px(6), 0, px(18)) }
        scroll.addView(content)
        pullRefresh = PullToRefreshLayout(this) { scroll }.apply {
            addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        screenBody = pullRefresh
        shell.addView(screenBody, LinearLayout.LayoutParams(MATCH, 0, 1f))
        val toastBanner = createUndoToastBanner()
        shell.addView(toastBanner, LinearLayout.LayoutParams(MATCH, WRAP).apply {
            topMargin = px(6)
            bottomMargin = px(10)
        })
        syncUndoToastBanner()
        if (connection != null && page in activePrimaryPanels()) {
            shell.addView(dock(page, ::controls), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(14) })
        }
        val btRemoteReady = page == Panel.REMOTE && BluetoothHidController.isReadyForFastInput(this)
        if (page !in setOf(Panel.DASHBOARD, Panel.APPEARANCE, Panel.ADB_GUIDE, Panel.SCANNER, Panel.SMART_HOME_WEBHOOKS) && connection == null && !btRemoteReady) {
            pageHeader("Connect a TV", "Authorize a TV connection to use this tool.")
            addButton("Connect", emphasis = true) { connectionPicker() }
            return
        }
        when (page) {
            Panel.DASHBOARD -> dashboard()
            Panel.LIBRARY -> apps()
            Panel.APPS -> apps()
            Panel.FILES -> fileManager()
            Panel.SHELL -> terminal()
            Panel.CARE -> care()
            Panel.CLEAN -> cleanup()
            Panel.CHECK -> checkTv()
            Panel.RESTORE -> restoreApps()
            Panel.BACKUP -> backupRestorePage()
            Panel.SPACE -> freeSpace()
            Panel.SEND -> sendPage()
            Panel.REMOTE -> remote()
            Panel.MIRROR -> mirror()
            Panel.INFO -> deviceInfo()
            Panel.INSTALL -> installPage()
            Panel.APPEARANCE -> appearancePage()
            Panel.HOME -> homeScreenPage()
            Panel.ADB_GUIDE -> adbGuidePage()
            Panel.SCANNER -> tvScannerPage()
            Panel.DISPLAY -> displayScreensaverPage()
            Panel.ROUTINES -> routinesPage()
            Panel.LOGCAT -> logcatPage()
            Panel.USAGE -> appUsagePage()
            Panel.TWEAKS -> performanceTweaksPage()
            Panel.KIDS_MODE -> kidsModePage()
            Panel.NET_DIAG -> networkDiagnosticsPage()
            Panel.MEDIA_CAST -> localMediaCasterPage()
            Panel.APK_EXTRACTOR -> apkExtractorPage()
            Panel.BOOT_MANAGER -> bootManagerPage()
            Panel.THERMAL_FPS -> thermalFpsPage()
            Panel.WIFI_MANAGER -> wifiManagerPage()
            Panel.SECURITY_AUDIT -> securityAuditPage()
            Panel.KEY_INSPECTOR -> keycodeSnifferPage()
            Panel.PHOTO_FRAME -> photoFrameSyncPage()
            Panel.USB_STORAGE -> usbStoragePage()
            Panel.CODEC_HDR -> codecHdrPage()
            Panel.NET_TRAFFIC -> netTrafficPage()
            Panel.NOTIF_DND -> notificationDndPage()
            Panel.CLOCK_NTP -> clockNtpSyncPage()
            Panel.PIP_ENABLER -> pipEnablerPage()
            Panel.TASK_MANAGER -> taskManagerPage()
            Panel.CEC_WAKE -> cecWakeInspectorPage()
            Panel.SCREEN_CALIBRATION -> screenCalibrationPage()
            Panel.DNS_BENCHMARK -> dnsBenchmarkPage()
            Panel.LAN_SERVERS -> lanMediaServerPage()
            Panel.APP_MIGRATOR -> appProfileMigratorPage()
            Panel.CAPTION_STYLE -> captionStylePage()
            Panel.AUDIO_SYNC_EQ -> audioSyncAndEqPage()
            Panel.TV_DOWNLOADER -> directTvDownloaderPage()
            Panel.JUNK_SWEEPER -> junkSweeperPage()
            Panel.ADOPTABLE_STORAGE -> adoptableStoragePage()
            Panel.CRASH_DOCTOR -> crashDoctorPage()
            Panel.AUTO_UPDATE_GUARD -> autoUpdateBlockerPage()
            Panel.SUBTITLE_PLAYLIST_PUSHER -> subtitlePlaylistPusherPage()
            Panel.ACCESSIBILITY_MGR -> accessibilityManagerPage()
            Panel.VPN_MONITOR -> vpnMonitorPage()
            Panel.DISPLAY_MODES -> displayModeSwitcherPage()
            Panel.DOZE_WHITELIST -> dozeWhitelistPage()
            Panel.STORAGE_BENCHMARK -> storageSpeedBenchmarkPage()
            Panel.MULTI_WINDOW -> multiWindowPage()
            Panel.SMART_HOME_WEBHOOKS -> smartHomeWebhooksPage()
            Panel.OTA_BLOCKER -> otaUpdateBlockerPage()
            Panel.HOSTS_DOH -> hostsAndDohPage()
            Panel.MULTI_USER -> multiUserProfilePage()
            Panel.ZRAM_OPTIMIZER -> zramOptimizerPage()
            Panel.MEDIA_CACHE_OPT -> mediaCacheOptimizerPage()
            Panel.NET_IFACE_CONFIG -> networkInterfaceConfigPage()
            Panel.PERMISSION_MATRIX -> permissionMatrixPage()
        }
    }

    internal fun connectDialog(
        pair: Boolean,
        hostHint: String? = null,
        pairHint: Int? = null,
        portHint: Int? = null,
        after: Panel = Panel.DASHBOARD
    ) {
        fun styledField(label: String, initial: String, inputTypeFlags: Int): Pair<LinearLayout, EditText> {
            val box = column().apply {
                addView(text(label.uppercase(), 10, dim, bold = true).apply {
                    letterSpacing = 0.08f
                    setPadding(px(2), 0, 0, px(5))
                })
            }
            val edit = input(label).apply {
                inputType = inputTypeFlags
                setSingleLine()
                setText(initial)
                typeface = monoTypeface
                background = inputBackground(surfaceElevated, 14)
                setPadding(px(14), px(12), px(14), px(12))
            }
            box.addView(edit, LinearLayout.LayoutParams(MATCH, WRAP))
            return box to edit
        }

        showSheet(if (pair) "Pair with a TV" else "Connect to a TV") { popup, frame ->
            val body = column()
            val (hostBox, host) = styledField(
                "TV IP address",
                hostHint ?: preferences.getString("host", "").orEmpty(),
                android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
            )
            val (portBox, port) = styledField(
                if (pair) "Wireless debugging port" else "Debugging port",
                portHint?.toString() ?: if (pair) "" else "5555",
                android.text.InputType.TYPE_CLASS_NUMBER
            )
            body.addView(hostBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(10) })
            body.addView(portBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(10) })

            val (pairPortBox, pairingPort) = styledField(
                "Pairing port",
                pairHint?.toString().orEmpty(),
                android.text.InputType.TYPE_CLASS_NUMBER
            )
            val (pairCodeBox, pairingCode) = styledField(
                "Six-digit pairing code",
                "",
                android.text.InputType.TYPE_CLASS_NUMBER
            )
            if (pair) {
                body.addView(pairPortBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(10) })
                body.addView(pairCodeBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(10) })
            }

            val helper = if (pair) {
                "On your TV, open Wireless debugging. Enter the main port to connect, plus the separate port and 6-digit code from Pair device."
            } else {
                "Most Android TV and Fire TV devices use port 5555. Press Allow on your TV when prompted."
            }
            val tipCard = text(helper, 12, muted).apply {
                background = card(tint, 14, outlined = false).apply {
                    setStroke(px(1), if (dark) accentBright else edge)
                }
                setLineSpacing(px(3).toFloat(), 1f)
                setPadding(px(13), px(10), px(13), px(10))
            }
            body.addView(tipCard, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(14) })
            attachSheetBody(frame, body)

            val btnRow = row()
            btnRow.addView(button(getString(R.string.action_cancel)) { popup.dismiss() }, LinearLayout.LayoutParams(0, WRAP, 1f))
            btnRow.addView(button(if (pair) "Pair & Connect" else "Connect", emphasis = true) {
                val inputPort = port.text.toString().trim()
                val fallback = inputPort.toIntOrNull()
                if ((pair || inputPort.isNotEmpty()) && fallback !in 1..65535) {
                    port.error = "Enter the debugging port shown on the TV."
                    return@button
                }
                val address = TvAddress.parse(host.text.toString(), fallback ?: 5555)
                if (address == null) {
                    host.error = "Enter the TV’s IP address."
                    return@button
                }
                val code = pairingCode.text.toString().trim()
                val temporaryPort = pairingPort.text.toString().toIntOrNull()
                if (pair && (temporaryPort !in 1..65535 || temporaryPort == address.port)) {
                    pairingPort.error = "Enter the separate port shown with the six-digit code."
                    return@button
                }
                if (pair && !code.matches(Regex("[0-9]{6}"))) {
                    pairingCode.error = "Enter the six-digit code displayed on the TV."
                    return@button
                }
                popup.dismiss()
                connect(address, if (pair) temporaryPort else null, code, after)
            }, LinearLayout.LayoutParams(0, WRAP, 1.35f).apply { marginStart = px(10) })
            frame.addView(btnRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = px(4) })
        }
    }

    internal fun connect(address: TvAddress, pairingPort: Int? = null, code: String = "", after: Panel = Panel.DASHBOARD) {
        if (activeOperation) return report("A connection or TV command is already in progress.", NoticeTone.INFO)
        activeOperation = true
        val targetLabel = address.toString()
        updateConnectionStatus(
            ConnectionStatusState(
                phase = ConnectionPhase.CONNECTING,
                targetLabel = targetLabel,
                detail = if (pairingPort == null) "Opening ADB session with $address…" else "Pairing with $address…",
                targetAddress = address
            )
        )
        if (page != Panel.SCANNER) {
            report(
                if (pairingPort == null) "Connecting to $address… Press Allow if the TV shows a debugging prompt."
                else "Pairing with the TV…",
                NoticeTone.WORKING
            )
        }
        connectJob?.cancel()
        connectJob = scope.launch {
            val approvalPrompt = launch {
                delay(1200)
                if (connectionStatus.phase == ConnectionPhase.CONNECTING) {
                    updateConnectionStatus(
                        ConnectionStatusState(
                            phase = ConnectionPhase.AWAITING_APPROVAL,
                            targetLabel = targetLabel,
                            detail = "Select 'Always allow' and press OK on your TV",
                            targetAddress = address
                        )
                    )
                }
            }
            val connected = try {
                withContext(Dispatchers.IO) {
                    if (pairingPort != null) {
                        try {
                            TvConnection.pair(address, pairingPort, code)
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (problem: Exception) {
                            throw java.io.IOException("Pairing failed. Open a new code on the TV and confirm both ports.", problem)
                        }
                    }
                    try {
                        TvConnection.connect(address)
                    } catch (connErr: java.net.ConnectException) {
                        if (pairingPort == null) {
                            val healed = discoverDynamicAdbPortForHost(this@BridgeActivity, address.host, address.port)
                            val newPort = healed.recoveredPort
                            if (newPort != null && newPort != address.port) {
                                TvConnection.connect(TvAddress(address.host, newPort))
                            } else {
                                throw connErr
                            }
                        } else {
                            throw connErr
                        }
                    }
                }
            } catch (cancel: CancellationException) {
                approvalPrompt.cancel()
                activeOperation = false
                throw cancel
            } catch (error: Exception) {
                approvalPrompt.cancel()
                activeOperation = false
                val explanation = when (error) {
                    is java.net.UnknownHostException -> "The TV address could not be found. Check the address shown by the TV."
                    is java.net.ConnectException, is java.net.NoRouteToHostException ->
                        "Could not reach $address. Check the TV’s IP address, debugging port, and Wi-Fi or Ethernet connection."
                    is java.net.SocketTimeoutException ->
                        "The TV did not finish debugging authorization. Try again and press Allow on the TV."
                    else -> error.message?.take(220) ?: "The TV could not authorize the connection."
                }
                updateConnectionStatus(
                    ConnectionStatusState(
                        phase = ConnectionPhase.ERROR,
                        targetLabel = targetLabel,
                        detail = explanation,
                        targetAddress = address
                    )
                )
                if (page != Panel.SCANNER) report(explanation, NoticeTone.ERROR)
                return@launch
            } finally {
                approvalPrompt.cancel()
            }
            activeOperation = false
            connectJob = null
            if (connected.address.port != address.port) {
                report("Auto-healed Wireless ADB port (${address.port} → ${connected.address.port}).", NoticeTone.SUCCESS)
            } else {
                report("")
            }
            val previous = connection
            connection = connected
            ActiveTvConnectionHolder.set(connected)
            TvRemoteWidgetProvider.refreshAll(this@BridgeActivity)
            if (previous?.serial != connected.serial) {
                shellCommand = ""
                shellOutput = ""
                shellHistory.clear()
                appsSearchQuery = ""
                appsCategoryFilter = AppCategory.ALL
                remoteDraftText = ""
                remoteSyncedText = ""
            }
            if (previous != null) scope.launch(Dispatchers.IO) { previous.close() }
            TvDirectory(this@BridgeActivity).remember(connected)
            rememberDynamicAdbPort(connected.address.host, connected.address.port)
            captureMacInBackground(connected)
            updateConnectionStatus(
                ConnectionStatusState(
                    phase = ConnectionPhase.CONNECTED,
                    targetLabel = connected.model,
                    detail = "${connected.address} · Connected",
                    targetAddress = connected.address
                )
            )
            triggerConnectionHaptic(ConnectionHapticEvent.ESTABLISHED)
            folders.clear()
            folders.add(TvPath.root)
            screens.clear()
            connectionPulseState = ConnectionPulseState(LinkHealth.HEALTHY, latencyMs = null)
            ensureConnectionNotificationStarted(connected)
            scope.launch(Dispatchers.IO) { connected.warmUpFastChannels() }
            show(after, rememberPage = false)
            startConnectionHeartbeat()
            val queuedUrl = pendingSharedUrl
            if (!queuedUrl.isNullOrBlank()) {
                pendingSharedUrl = null
                openLinkOnTvSheet(queuedUrl)
            }
            val queuedPkg = pendingLaunchPackage
            if (!queuedPkg.isNullOrBlank()) {
                pendingLaunchPackage = null
                tvTask({ openApp(queuedPkg) }) {
                    report("Opened ${displayName(queuedPkg)} on TV.", NoticeTone.SUCCESS)
                }
            } else {
                val startupCfg = loadStartupAutoLaunchConfig(connected.serial)
                if (startupCfg.isActive && startupCfg.runOnEveryConnect) {
                    scope.launch(Dispatchers.IO) {
                        runCatching { connected.executeStartupAutoLaunch(startupCfg) }
                    }
                }
            }
        }
    }

    internal fun disconnect() {
        reconnectJob?.cancel()
        reconnectJob = null
        ScreenRecordSession.cancelForDisconnect(this)
        ActiveLocalCastHolder.stop()
        undoUninstallJob?.cancel()
        undoUninstallJob = null
        pendingBatchUninstall = null
        polling?.cancel()
        polling = null
        heartbeatJob?.cancel()
        heartbeatJob = null
        pulseChipUpdater = null
        connectionPulseState = ConnectionPulseState()
        val previous = connection
        connection = null
        ActiveTvConnectionHolder.set(null)
        TvConnectionService.stop(this)
        TvRemoteWidgetProvider.refreshAll(this)
        shellCommand = ""
        shellOutput = ""
        shellHistory.clear()
        appsSearchQuery = ""
        appsCategoryFilter = AppCategory.ALL
        remoteDraftText = ""
        remoteSyncedText = ""
        if (previous != null) {
            triggerConnectionHaptic(ConnectionHapticEvent.LOST)
            scope.launch(Dispatchers.IO) { runCatching { previous.close() } }
        }
        if (connectionStatus.phase == ConnectionPhase.CONNECTED) {
            updateConnectionStatus(ConnectionStatusState(ConnectionPhase.IDLE))
        }
        folders.clear()
        folders.add(TvPath.root)
        screens.clear()
        report("")
        show(Panel.DASHBOARD, rememberPage = false)
    }

    internal fun handleConnectionLost(tv: TvConnection) {
        if (connection !== tv) return
        if (reconnectJob?.isActive == true) return
        val label = tvTitle() ?: tv.model
        val stale = ConnectionPulseState(LinkHealth.STALE, latencyMs = null)
        connectionPulseState = stale
        pulseChipUpdater?.invoke(stale)
        report("Connection hiccup — reconnecting to $label…", NoticeTone.WORKING)
        TvConnectionService.showReconnecting(this, label, tv.address.toString())

        if (TvConnectionService.isRunning) {
            TvConnectionService.requestReconnect(this)
            return
        }

        reconnectJob = scope.launch {
            val delaysMs = longArrayOf(500L, 2_000L, 4_000L, 6_000L)
            for (waitMs in delaysMs) {
                if (connection !== tv) return@launch
                val restored = try {
                    withContext(Dispatchers.IO) { tv.reconnectTransport(this@BridgeActivity) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    false
                }
                if (connection !== tv) return@launch
                if (restored) {
                    reconnectJob = null
                    connectionPulseState = ConnectionPulseState(LinkHealth.HEALTHY, latencyMs = null)
                    pulseChipUpdater?.invoke(connectionPulseState)
                    TvConnectionService.showConnected(this@BridgeActivity, tvTitle() ?: tv.model, tv.address.toString())
                    TvDirectory(this@BridgeActivity).remember(tv)
                    rememberDynamicAdbPort(tv.address.host, tv.address.port)
                    triggerConnectionHaptic(ConnectionHapticEvent.ESTABLISHED)
                    report("Reconnected to $label.", NoticeTone.SUCCESS)
                    return@launch
                }
                delay(waitMs)
            }
            reconnectJob = null
            if (connection === tv) {
                disconnect()
                report("Connection to $label was lost.", NoticeTone.ERROR)
            }
        }
    }

    internal fun replaceConnection(connected: TvConnection?) {
        polling?.cancel()
        polling = null
        reconnectJob?.cancel()
        reconnectJob = null
        val previous = connection
        connection = connected
        ActiveTvConnectionHolder.set(connected)
        TvRemoteWidgetProvider.refreshAll(this)
        if (previous != null && previous !== connected) {
            scope.launch(Dispatchers.IO) { runCatching { previous.close() } }
        }
        when {
            connected != null && previous !== connected -> {
                TvDirectory(this).remember(connected)
                captureMacInBackground(connected)
                ensureConnectionNotificationStarted(connected)
                startConnectionHeartbeat()
                triggerConnectionHaptic(ConnectionHapticEvent.ESTABLISHED)
            }
            connected == null && previous != null -> {
                TvConnectionService.stop(this)
                triggerConnectionHaptic(ConnectionHapticEvent.LOST)
            }
        }
    }

    internal fun addCollapsibleToolbox(
        host: LinearLayout,
        title: String,
        subtitle: String,
        icon: Mark,
        columns: Int = 1,
        vararg items: Tile
    ) {
        val wrapper = outlinedCard(field, radius = 18, stroke = 1).apply {
            setPadding(0, 0, 0, 0)
        }
        val body = column().apply {
            visibility = View.GONE
            setPadding(px(12), 0, px(12), px(12))
        }
        tiles(body, columns, *items)

        val chevron = text("▾", 16, accent, bold = true)
        val countPill = text("${items.size} tools", 11, accent, bold = true).apply {
            background = card(tint, 9, outlined = false)
            setPadding(px(9), px(4), px(9), px(4))
        }
        val header = row().apply {
            background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 18))
            minimumHeight = px(62)
            setPadding(px(14), px(11), px(14), px(11))
            isClickable = true
            isFocusable = true
            contentDescription = "$title — ${items.size} tools"

            val iconBox = FrameLayout(this@BridgeActivity).apply {
                background = card(if (dark) surfaceElevated else tint, 11, outlined = false).apply {
                    setStroke(px(1), edge)
                }
                addView(Glyph(this@BridgeActivity, icon, accent, 18),
                    FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
            }
            addView(iconBox, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(12) })

            val copy = column().apply {
                addView(text(title, 15, bold = true))
                addView(text(subtitle, 12, muted).apply {
                    setPadding(0, px(2), 0, 0)
                })
            }
            addView(copy, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = px(8) })
            addView(countPill, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = px(8) })
            addView(chevron)

            setOnClickListener {
                val expanding = body.visibility != View.VISIBLE
                body.visibility = if (expanding) View.VISIBLE else View.GONE
                chevron.text = if (expanding) "▴" else "▾"
            }
        }
        wrapper.addView(header, LinearLayout.LayoutParams(MATCH, WRAP))
        wrapper.addView(body, LinearLayout.LayoutParams(MATCH, WRAP))
        host.addView(wrapper, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = px(4); bottomMargin = px(10) })
    }

    internal fun controls() {
        showSheet("Control and capture") { popup, area ->
            fun open(action: () -> Unit) {
                popup.dismiss()
                if (connection == null) connectionPicker() else action()
            }
            val recSettings = loadScreenRecordSettings()
            val recSnap = ScreenRecordSession.snapshot
            val recDetail = when (recSnap.phase) {
                ScreenRecordPhase.RECORDING -> "Recording · ${formatDurationMmSs(recSnap.elapsedSeconds)}"
                ScreenRecordPhase.SAVING -> "Saving…"
                ScreenRecordPhase.IDLE -> if (recSettings.oneTapStart) {
                    "1-tap · ${recSettings.resolution.label} · ${recSettings.bitrateMbps}M"
                } else {
                    "${recSettings.resolution.label} · ${recSettings.bitrateMbps} Mbps"
                }
            }
            val sleepSnap = SleepTimerSession.snapshot
            val sleepDetail = if (sleepSnap.active) {
                "Active · ${formatSleepCountdown(sleepSnap.remainingSeconds)}"
            } else {
                "15m / 30m / 60m"
            }
            val body = column()
            tiles(body, 2,
                Tile("Remote", Mark.REMOTE, selected = !recSnap.active) { open { show(Panel.REMOTE) } },
                Tile("Screen Mirror", Mark.MIRROR) { open { show(Panel.MIRROR) } },
                Tile("Screenshot", Mark.CAMERA) { open(::saveScreenshot) },
                Tile(
                    title = "Screen Record",
                    icon = Mark.VIDEO,
                    detail = recDetail,
                    selected = recSnap.active,
                    longClick = { open(::openScreenRecordSettings) }
                ) { open(::handleScreenRecordTap) },
                Tile("Power Menu", Mark.POWER, "Sleep, Restart & Off") { open(::showPowerMenuSheet) },
                Tile("Sleep Timer", Mark.TIMER, sleepDetail, selected = sleepSnap.active) { open(::showSleepTimerSheet) },
                Tile("HDMI Input", Mark.HDMI, "Switch TV port") { open { showHdmiInputSwitcherSheet() } },
                Tile("BT & Audio", Mark.HEADPHONES, "Headphones & Late-Night") { open(::showBluetoothAudioSheet) }
            )
            if (!isLiteMode()) {
                addCollapsibleToolbox(
                    body,
                    "More remote & capture modes",
                    "Family remote, touchpad, gamepad, channels, QR scan & intercom",
                    Mark.REMOTE,
                    columns = 2,
                    Tile("Family Remote", Mark.REMOTE, "Big-button guest mode") { open { showSimpleFamilyRemoteSheet { code -> sendKey(code) } } },
                    Tile("Air Mouse", Mark.REMOTE, "Gyroscope laser pointer") { open(::showAirMouseSheet) },
                    Tile("Touchpad", Mark.REMOTE, "Cursor & 2-finger scroll") { open(::showVirtualMouseSheet) },
                    Tile("Gamepad", Mark.GAMEPAD, "A/B/X/Y & triggers") { open(::showVirtualGamepadSheet) },
                    Tile("Channels 0–9", Mark.TV, "IPTV & tuner keypad") { open(::showChannelZapperSheet) },
                    Tile("Open Link", Mark.LINK, "YouTube / URL") { open { openLinkOnTvSheet() } },
                    Tile("Scan TV Screen", Mark.CAMERA, "QR & activation codes") { open(::showTvScreenActivationSheet) },
                    Tile("TV Intercom", Mark.TV, "Clock HUD & banner") { open(::showTvHudAndIntercomSheet) },
                    Tile("Switch TV", Mark.TV, "Multi-TV & Sleep All") { showMultiTvSwitcherSheet() }
                )
            }
            attachSheetBody(area, body)
        }
    }

    private fun captureMacInBackground(tv: TvConnection) {
        connectedTvBtIdentity = null
        scope.launch(Dispatchers.IO) {
            val mac = runCatching { tv.readMacAddress() }.getOrNull()
            if (mac != null) {
                TvDirectory(this@BridgeActivity).saveMac(tv.address, mac)
                TvRemoteWidgetProvider.refreshAll(this@BridgeActivity)
            }
            val btInfo = runCatching { tv.readBluetoothIdentity() }.getOrNull()
            if (btInfo != null) {
                connectedTvBtIdentity = btInfo
            }
            // Seamlessly auto-connect Bluetooth HID if paired with this TV and Dual Mode is enabled
            if (BluetoothHidController.isDualModeEnabled(this@BridgeActivity) &&
                BluetoothHidController.hasConnectPermission(this@BridgeActivity) &&
                !BluetoothHidController.isReadyForFastInput(this@BridgeActivity)
            ) {
                val hosts = BluetoothHidController.pairedHosts(this@BridgeActivity)
                val target = findMatchingPairedTvHost(
                    hosts = hosts,
                    tvBtAddress = btInfo?.address,
                    tvBtName = btInfo?.name ?: tv.model,
                    savedHostAddress = BluetoothHidController.savedHostAddress(this@BridgeActivity)
                )
                if (target != null) {
                    if (btInfo != null && !btInfo.enabled) {
                        runCatching { tv.ensureBluetoothEnabledAndOpenPairing(openAccessoryScreen = false) }
                    }
                    BluetoothHidController.connectByAddress(this@BridgeActivity, target.address)
                }
            }
        }
    }

    internal enum class VoiceInputTarget {
        TYPE_TEXT,
        TV_SEARCH,
        TV_ASSISTANT
    }

    @Suppress("DEPRECATION")
    internal fun startVoiceToTv(searchMode: Boolean = false, onRecognized: ((String) -> Unit)? = null) {
        launchPhoneMicForTv(
            target = if (searchMode) VoiceInputTarget.TV_SEARCH else VoiceInputTarget.TYPE_TEXT,
            prompt = if (searchMode) "Speak to search on TV" else "Speak to type on TV",
            onRecognized = onRecognized
        )
    }

    /**
     * Triggers the TV's active Voice Assistant (Google Assistant, Gemini, Alexa, etc.) right away
     * and immediately opens the phone's microphone so the spoken command is executed on the TV.
     */
    internal fun startAssistantWithPhoneMic(onRecognized: ((String) -> Unit)? = null) {
        val btReady = BluetoothHidController.isReadyForFastInput(this)
        if (connection == null && !btReady) return report("Connect a TV or Bluetooth device first.", NoticeTone.ERROR)
        if (connection != null) {
            sendInput { triggerTvAssistant() }
        } else {
            sendKey(219)
        }
        launchPhoneMicForTv(
            target = VoiceInputTarget.TV_ASSISTANT,
            prompt = if (connection != null) "Speak to TV Assistant (Google, Gemini, Alexa…)" else "Speak to type & submit via Bluetooth",
            onRecognized = onRecognized
        )
    }

    @Suppress("DEPRECATION")
    private fun launchPhoneMicForTv(
        target: VoiceInputTarget,
        prompt: String,
        onRecognized: ((String) -> Unit)? = null
    ) {
        val btReady = BluetoothHidController.isReadyForFastInput(this)
        if (connection == null && !btReady) return report("Connect a TV or Bluetooth device first.", NoticeTone.ERROR)
        val intent = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, prompt)
        }
        onSpeechResult = onRecognized
        speechTarget = target
        try {
            startActivityForResult(intent, SPEECH)
        } catch (_: android.content.ActivityNotFoundException) {
            onSpeechResult = null
            speechTarget = VoiceInputTarget.TYPE_TEXT
            report("No speech recognizer app is installed on this phone.", NoticeTone.ERROR)
        }
    }

    internal fun tvTitle(): String? {
        val tv = connection ?: return null
        return TvDirectory(this).displayNameFor(tv.address, tv.model)
    }

    internal fun renameConnectedTv() {
        val tv = connection ?: return
        ask("Rename TV", tvTitle().orEmpty()) { entered ->
            val trimmed = entered.trim().take(48)
            val directory = TvDirectory(this)
            if (trimmed.isEmpty()) {
                directory.clearCustomName(tv.address, fallbackModel = tv.model)
                report("TV name reset to ${tv.model}.", NoticeTone.SUCCESS)
            } else {
                directory.setCustomName(tv.address, trimmed)
                report("Renamed TV to $trimmed.", NoticeTone.SUCCESS)
            }
            TvRemoteWidgetProvider.refreshAll(this)
            TvConnectionService.showConnected(this, tvTitle() ?: tv.model, tv.address.toString())
            refresh()
        }
    }

    private fun terminal() {
        pageHeader("ADB Shell / Terminal", "Run non-interactive commands as the TV’s shell user")

        // Quick Command Chips
        val presets = listOf(
            "User Apps" to "pm list packages -3",
            "TV Model" to "getprop ro.product.model",
            "Storage" to "df -h /data",
            "IP Info" to "ip -4 addr show",
            "Android Ver" to "getprop ro.build.version.release"
        )
        content.addView(sectionLabel("Quick commands"),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(8) })
        val presetStrip = row()
        val inputArea = outlinedCard(field, radius = corner, stroke = 1)
        val command = input("e.g. pm list packages -3").apply {
            setText(shellCommand)
            typeface = monoTypeface
            textSize = 14f
            gravity = Gravity.TOP or Gravity.START
            minimumHeight = px(64)
            background = null
            setPadding(0, px(6), 0, 0)
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { shellCommand = s.toString() }
                override fun afterTextChanged(s: android.text.Editable?) = Unit
            })
        }
        presets.forEachIndexed { idx, (label, cmd) ->
            val chip = text(label, 12, accent, bold = true).apply {
                background = RippleDrawable(ColorStateList.valueOf(ripple), card(tint, 14, outlined = false).apply {
                    setStroke(px(1), if (dark) accentBright else edge)
                }, null)
                minHeight = px(48)
                minimumHeight = px(48)
                gravity = Gravity.CENTER
                setPadding(px(14), 0, px(14), 0)
                isClickable = true
                isFocusable = true
                contentDescription = "Insert $label command"
                setOnClickListener {
                    shellCommand = cmd
                    command.setText(cmd)
                    command.setSelection(cmd.length)
                }
            }
            presetStrip.addView(chip, LinearLayout.LayoutParams(WRAP, WRAP).apply {
                if (idx > 0) marginStart = px(8)
            })
        }
        content.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(presetStrip)
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(12) })

        val label = text("COMMAND", 10, dim, bold = true).apply { letterSpacing = .08f }
        inputArea.addView(label)
        inputArea.addView(command, LinearLayout.LayoutParams(MATCH, WRAP))
        content.addView(inputArea, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(12) })

        val historyHost = column()
        fun renderHistory() {
            historyHost.removeAllViews()
            if (shellHistory.isEmpty()) return
            historyHost.addView(sectionLabel("Recent commands"),
                LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = px(4); bottomMargin = px(6) })
            val strip = row()
            shellHistory.forEachIndexed { idx, past ->
                val chip = text(past, 11, muted, bold = false).apply {
                    typeface = monoTypeface
                    background = RippleDrawable(ColorStateList.valueOf(ripple), card(surfaceElevated, 12, outlined = true), null)
                    minHeight = px(48)
                    minimumHeight = px(48)
                    gravity = Gravity.CENTER
                    maxWidth = px(220)
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(px(12), 0, px(12), 0)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        shellCommand = past
                        command.setText(past)
                        command.setSelection(past.length)
                    }
                }
                strip.addView(chip, LinearLayout.LayoutParams(WRAP, WRAP).apply {
                    if (idx > 0) marginStart = px(8)
                })
            }
            historyHost.addView(HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                addView(strip)
            }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(10) })
        }

        val output = text(shellOutput, 13).apply {
            background = card(surfaceSubtle, radius = corner, outlined = true)
            typeface = monoTypeface
            setLineSpacing(px(3).toFloat(), 1f)
            setTextIsSelectable(true)
            setPadding(px(15), px(14), px(15), px(14))
            visibility = if (shellOutput.isEmpty()) View.GONE else View.VISIBLE
        }
        content.addView(button("Run command", emphasis = true) {
            val entered = command.text.toString().trim()
            if (entered.isEmpty()) return@button report("Enter a command.", NoticeTone.ERROR)
            shellHistory.remove(entered)
            shellHistory.addFirst(entered)
            while (shellHistory.size > 6) shellHistory.removeLast()
            renderHistory()
            tvTask({ command(entered) }) { result ->
                shellOutput = "${result.text.ifBlank { "(no output)" }}\n\nExit code ${result.status}"
                output.text = shellOutput
                output.visibility = View.VISIBLE
            }
        }, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(10) })

        renderHistory()
        content.addView(historyHost, LinearLayout.LayoutParams(MATCH, WRAP))

        val links = row()
        links.addView(button("Copy output") {
            val clipboard = getSystemService(android.content.ClipboardManager::class.java)
            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("TV shell output", output.text))
            report("Output copied.", NoticeTone.SUCCESS)
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        links.addView(button("Clear output") {
            shellOutput = ""
            output.text = ""
            output.visibility = View.GONE
        }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginStart = px(10) })
        content.addView(links, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(10) })
        content.addView(output, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(10) })

        if (!isLiteMode()) {
            addCollapsibleToolbox(
                content,
                "Developer, Logcat & ADB Diagnostics",
                "Logcat crash filter, hidden TV settings, ADB auto-heal & health report",
                Mark.BUG,
                columns = 1,
                Tile("Logcat Inspector", Mark.BUG, "Filter live TV crashes, warnings & app logs by package") {
                    show(Panel.LOGCAT)
                },
                Tile("Hidden TV System Menus & Native Settings", Mark.SETTINGS, "Open hidden Android TV settings panels blocked by stock launchers") {
                    showHiddenTvMenusSheet()
                },
                Tile("Wireless ADB Auto-Heal & Port 5555 Lock", Mark.WIFI, "Auto-recover rotated Android 11–14+ ports & persist fixed port 5555") {
                    showAdbAutoHealSheet()
                },
                Tile("TV Diagnostic Health Report Exporter", Mark.DOCUMENT, "Export a privacy-scrubbed single-page Markdown/Text TV health dossier") {
                    showDiagnosticReportExporterSheet()
                }
            )
        }
    }

    internal fun sendInput(action: TvConnection.() -> Unit) {
        val tv = connection ?: return report("Connect a TV first.", NoticeTone.ERROR)
        inputQueue.trySend(QueuedInput.Action(tv, action))
    }

    internal fun sendKey(code: Int) {
        if (BluetoothHidController.trySendAndroidKeyCode(this, code)) return
        val tv = connection ?: return report("Connect a TV first.", NoticeTone.ERROR)
        inputQueue.trySend(QueuedInput.Key(tv, code))
    }

    internal fun launchSheetTask(block: suspend () -> Unit): Job = scope.launch { block() }

    internal fun <T> tvTask(work: TvConnection.() -> T, done: (T) -> Unit) {
        val tv = connection ?: return report("Connect a TV first.", NoticeTone.ERROR)
        backgroundTask(
            work = { tv.work() },
            onError = { error ->
                if (connection === tv && isConnectionLostError(error)) {
                    handleConnectionLost(tv)
                } else {
                    report(error.message?.take(260) ?: "The operation failed.", NoticeTone.ERROR)
                }
            }
        ) { answer ->
            if (connection === tv) done(answer)
        }
    }

    internal fun <T> backgroundTask(
        work: suspend () -> T,
        onError: (Exception) -> Unit = { report(it.message?.take(260) ?: "The operation failed.", NoticeTone.ERROR) },
        done: (T) -> Unit
    ) {
        if (activeOperation) return report("Wait for the current operation.", NoticeTone.INFO)
        activeOperation = true
        report(getString(R.string.status_working), NoticeTone.WORKING)
        scope.launch {
            val answer = try {
                withContext(Dispatchers.IO) { work() }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                onError(error)
                return@launch
            } finally {
                activeOperation = false
            }
            report("")
            done(answer)
        }
    }

    internal fun watch(intervalMs: Long = 1000L, loop: suspend () -> Unit) {
        polling?.cancel()
        val outside = content
        val activeTv = connection
        polling = scope.launch {
            while (content === outside && connection === activeTv && activeTv != null) {
                try {
                    if (!activeOperation) loop()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (error: Exception) {
                    if (content === outside && connection === activeTv) {
                        if (isConnectionLostError(error)) {
                            handleConnectionLost(activeTv)
                            break
                        }
                        report(error.message?.take(150) ?: "The TV could not be read.", NoticeTone.ERROR)
                    }
                }
                delay(intervalMs)
            }
        }
    }

    @Suppress("DEPRECATION")
    internal fun chooseVisualOrDocument(
        mime: String,
        preferPhotoPicker: Boolean = true,
        multiple: Boolean = false,
        callback: (List<Uri>) -> Unit
    ) {
        if (preferPhotoPicker && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onDocuments = callback
            val pickIntent = Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).apply {
                type = mime
                if (multiple) {
                    putExtra(android.provider.MediaStore.EXTRA_PICK_IMAGES_MAX, 25)
                }
            }
            val started = runCatching { startActivityForResult(pickIntent, PICK) }.isSuccess
            if (started) return
            onDocuments = null
        }
        chooseDocuments(mime, multiple, callback)
    }

    @Suppress("DEPRECATION")
    internal fun chooseDocuments(mime: String, multiple: Boolean, callback: (List<Uri>) -> Unit) {
        onDocuments = callback
        fun picker(action: String) = Intent(action).addCategory(Intent.CATEGORY_OPENABLE)
            .setType(mime).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
        try {
            startActivityForResult(picker(Intent.ACTION_OPEN_DOCUMENT), PICK)
        } catch (_: android.content.ActivityNotFoundException) {
            try {
                startActivityForResult(picker(Intent.ACTION_GET_CONTENT), PICK)
            } catch (_: android.content.ActivityNotFoundException) {
                onDocuments = null
                report("This Android device has no file picker.", NoticeTone.ERROR)
            }
        }
    }

    @Suppress("DEPRECATION")
    internal fun saveDocument(file: File, name: String, mime: String) {
        pendingSave?.delete()
        pendingSave = file
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime).putExtra(Intent.EXTRA_TITLE, name), SAVE)
        } catch (_: android.content.ActivityNotFoundException) {
            pendingSave = null
            file.delete()
            report("There is no document picker on this device.", NoticeTone.ERROR)
        }
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == BT_DISCOVERABLE) {
            if (resultCode != RESULT_CANCELED) {
                BluetoothHidController.enterPairingWindow(150_000L)
                BluetoothHidController.ensureInitialized(this, autoConnectSaved = false)
                report("Phone is discoverable with HID Keyboard & Mouse active — add this phone from Bluetooth settings on your Windows PC, Mac, TV, or Phone.", NoticeTone.SUCCESS)
            } else {
                BluetoothHidController.exitPairingWindow()
                TvConnectionService.stopBluetoothHidKeepAlive(this, disconnectBt = false)
            }
            return
        }
        if (requestCode == PICK) {
            val callback = onDocuments
            onDocuments = null
            if (resultCode != RESULT_OK || data == null) return
            val clips = data.clipData
            val documents = if (clips != null) (0 until clips.itemCount).map { clips.getItemAt(it).uri }
                else listOfNotNull(data.data)
            if (documents.isNotEmpty()) callback?.invoke(documents.distinct())
        } else if (requestCode == SAVE) {
            val file = pendingSave ?: return
            pendingSave = null
            val target = data?.data
            if (resultCode != RESULT_OK || target == null) {
                file.delete()
                return
            }
            backgroundTask({
                try {
                    val stream = contentResolver.openOutputStream(target, "w") ?: error("Could not open the selected file.")
                    stream.use { output -> file.inputStream().use { it.copyTo(output) } }
                } finally {
                    file.delete()
                }
            }) { report("Saved.", NoticeTone.SUCCESS) }
        } else if (requestCode == SPEECH) {
            val callback = onSpeechResult
            val target = speechTarget
            onSpeechResult = null
            speechTarget = VoiceInputTarget.TYPE_TEXT
            if (resultCode != RESULT_OK || data == null) return
            val spoken = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()?.trim().orEmpty()
            if (spoken.isEmpty()) return
            callback?.invoke(spoken)
            if (connection == null && BluetoothHidController.isReadyForFastInput(this)) {
                when (target) {
                    VoiceInputTarget.TV_ASSISTANT -> {
                        val typed = BluetoothHidController.trySendAsciiText(this, spoken)
                        if (typed) {
                            sendKey(66)
                            report("Sent \"$spoken\" via Bluetooth.", NoticeTone.SUCCESS)
                        } else {
                            report("Voice text contained non-ASCII characters unsupported by Bluetooth keyboard.", NoticeTone.INFO)
                        }
                    }
                    VoiceInputTarget.TV_SEARCH -> {
                        sendKey(84)
                        scope.launch(Dispatchers.IO) {
                            kotlinx.coroutines.delay(350L)
                            val typed = BluetoothHidController.trySendAsciiText(this@BridgeActivity, spoken)
                            if (typed) {
                                kotlinx.coroutines.delay(120L)
                                BluetoothHidController.trySendAndroidKeyCode(this@BridgeActivity, 66)
                            }
                            withContext(Dispatchers.Main) {
                                report(
                                    if (typed) "Searched \"$spoken\" via Bluetooth."
                                    else "Search text contained non-ASCII characters unsupported by Bluetooth keyboard.",
                                    if (typed) NoticeTone.SUCCESS else NoticeTone.INFO
                                )
                            }
                        }
                    }
                    VoiceInputTarget.TYPE_TEXT -> {
                        val typed = BluetoothHidController.trySendAsciiText(this, spoken)
                        report(
                            if (typed) "Typed \"$spoken\" via Bluetooth."
                            else "Voice text contained non-ASCII characters unsupported by Bluetooth keyboard.",
                            if (typed) NoticeTone.SUCCESS else NoticeTone.INFO
                        )
                    }
                }
                return
            }
            when (target) {
                VoiceInputTarget.TV_ASSISTANT -> {
                    tvTask({
                        submitTvAssistantQuery(spoken)
                    }) {
                        report("Sent \"$spoken\" to TV Assistant.", NoticeTone.SUCCESS)
                    }
                }
                VoiceInputTarget.TV_SEARCH -> {
                    tvTask({
                        key(84) // KEYCODE_SEARCH
                        Thread.sleep(450)
                        pasteClipboardText(spoken)
                        Thread.sleep(150)
                        key(66) // KEYCODE_ENTER
                    }) {
                        report("Searched \"$spoken\" on TV.", NoticeTone.SUCCESS)
                    }
                }
                VoiceInputTarget.TYPE_TEXT -> {
                    tvTask({ pasteClipboardText(spoken) }) {
                        report("Typed \"$spoken\" on TV.", NoticeTone.SUCCESS)
                    }
                }
            }
        }
    }

    private fun inferNoticeTone(message: String): NoticeTone {
        val low = message.lowercase()
        return when {
            low.endsWith("…") || "working" in low || "connecting" in low || "checking" in low || "pairing" in low -> NoticeTone.WORKING
            "failed" in low || "could not" in low || "refused" in low || "rejected" in low ||
                "invalid" in low || "error" in low || "no file picker" in low || "enter a" in low ||
                "connect a tv" in low || "did not" in low -> NoticeTone.ERROR
            "saved" in low || "restored" in low || "installed" in low || "updated" in low ||
                "copied" in low || "turned off" in low || "turned on" in low || "sent" in low ||
                "up to date" in low || "opened" in low || "cleared" in low || "cleaned" in low ||
                "uploaded" in low || "uninstalled" in low || "renamed" in low || "switched" in low ||
                "exported" in low -> NoticeTone.SUCCESS
            else -> NoticeTone.INFO
        }
    }

    internal fun report(message: String, tone: NoticeTone? = null, onClick: (() -> Unit)? = null) {
        noticeJob?.cancel()
        noticeJob = null
        if (message.isBlank()) {
            notice.text = ""
            notice.visibility = View.GONE
            notice.setOnClickListener { if (!activeOperation) report("") }
            return
        }
        val resolved = tone ?: inferNoticeTone(message)
        val bgFill: Int
        val strokeColor: Int
        val textColor: Int
        val prefix: String
        when (resolved) {
            NoticeTone.SUCCESS -> {
                bgFill = greenBg; strokeColor = greenStroke; textColor = successInk; prefix = "✓  "
            }
            NoticeTone.ERROR -> {
                bgFill = dangerBg; strokeColor = rose; textColor = dangerInk; prefix = "!  "
            }
            NoticeTone.WORKING -> {
                bgFill = tint; strokeColor = if (dark) accentBright else edge; textColor = ink; prefix = "●  "
            }
            NoticeTone.INFO -> {
                bgFill = tint; strokeColor = if (dark) accentBright else edge; textColor = ink; prefix = ""
            }
        }
        notice.text = "$prefix$message"
        notice.setTextColor(textColor)
        notice.background = card(bgFill, 14, outlined = false).apply {
            setStroke(px(1), strokeColor)
        }
        notice.setOnClickListener {
            if (onClick != null) {
                onClick()
            } else if (!activeOperation) {
                report("")
            }
        }
        notice.visibility = View.VISIBLE
        if (resolved != NoticeTone.WORKING) {
            noticeJob = scope.launch {
                delay(if (onClick != null) 6000 else 4500)
                if (!activeOperation) {
                    notice.visibility = View.GONE
                }
            }
        }
    }

    private fun createUndoToastBanner(): LinearLayout {
        val compactWidth = resources.configuration.screenWidthDp < 360
        val timerBadge = text("6s", 11, orange, bold = true).apply {
            typeface = monoTypeface
            background = card(warningBg, 10, outlined = false).apply {
                setStroke(px(1), orange)
            }
            gravity = Gravity.CENTER
            setPadding(px(8), px(4), px(8), px(4))
        }
        val msgView = text("", if (compactWidth) 12 else 13, ink, bold = true).apply {
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setLineSpacing(px(2).toFloat(), 1f)
        }
        val undoBtn = text("Undo", if (compactWidth) 12 else 13, Color.WHITE, bold = true).apply {
            background = interactiveBackground(
                card(accentStrong, 12, outlined = false).apply {
                    setStroke(px(1), if (dark) accent else accentBright)
                },
                focusFill = accentStrong,
                radius = 12
            )
            minHeight = px(48)
            minimumHeight = px(48)
            gravity = Gravity.CENTER
            setPadding(px(14), 0, px(14), 0)
            isClickable = true
            isFocusable = true
            contentDescription = "Undo batch uninstall"
            setOnClickListener { undoPendingBatchUninstall() }
        }
        val banner = row().apply {
            val toastFill = if (dark) surfaceElevated else field
            background = card(toastFill, 16, outlined = false).apply {
                setStroke(px(1), orange)
            }
            elevation = px(6).toFloat()
            minimumHeight = px(56)
            setPadding(px(12), px(6), px(10), px(6))
            visibility = View.GONE
            contentDescription = "Batch uninstall undo toast"
            addView(timerBadge, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = px(10) })
            addView(msgView, LinearLayout.LayoutParams(0, WRAP, 1f).apply { marginEnd = px(10) })
            addView(undoBtn, LinearLayout.LayoutParams(WRAP, WRAP))
        }
        undoToastBanner = banner
        undoToastMessage = msgView
        undoToastTimerBadge = timerBadge
        undoToastActionBtn = undoBtn
        return banner
    }

    internal fun syncUndoToastBanner() {
        val banner = undoToastBanner ?: return
        val pending = pendingBatchUninstall
        if (pending == null || pending.apps.isEmpty()) {
            banner.visibility = View.GONE
            return
        }
        val count = pending.apps.size
        val previewNames = pending.apps.take(2).joinToString(", ") { displayName(it.id) } +
            if (count > 2) " +${count - 2} more" else ""
        val sec = pending.remainingSeconds.coerceAtLeast(1)
        undoToastTimerBadge?.text = "${sec}s"
        undoToastMessage?.text = "Uninstalling $count app(s): $previewNames"
        undoToastActionBtn?.text = "Undo (${sec}s)"
        banner.visibility = View.VISIBLE
    }

    internal fun openLink(link: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) }
            .onFailure { report("This device could not open the link.", NoticeTone.ERROR) }
    }

    internal fun confirm(title: String, description: String, action: () -> Unit) {
        showSheet(title, closeIcon = false) { popup, frame ->
            val body = column()
            val noteBox = text(description, 14, muted).apply {
                background = card(surfaceElevated, 16, outlined = true)
                setLineSpacing(px(3).toFloat(), 1f)
                setPadding(px(14), px(13), px(14), px(13))
            }
            body.addView(noteBox, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(12) })
            attachSheetBody(frame, body)
            val btnRow = row()
            btnRow.addView(button(getString(R.string.action_cancel)) { popup.dismiss() }, LinearLayout.LayoutParams(0, WRAP, 1f))
            btnRow.addView(button(getString(R.string.action_confirm), emphasis = true) {
                popup.dismiss()
                action()
            }, LinearLayout.LayoutParams(0, WRAP, 1.25f).apply { marginStart = px(10) })
            frame.addView(btnRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = px(4) })
        }
    }

    internal fun ask(title: String, initial: String = "", action: (String) -> Unit) {
        showSheet(title, closeIcon = false) { popup, frame ->
            val body = column()
            val value = input(title).apply {
                setSingleLine()
                setText(initial)
                setSelection(text.length)
                background = inputBackground(surfaceElevated, 14)
                setPadding(px(14), px(13), px(14), px(13))
            }
            body.addView(value, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(12) })
            attachSheetBody(frame, body)
            val btnRow = row()
            btnRow.addView(button(getString(R.string.action_cancel)) { popup.dismiss() }, LinearLayout.LayoutParams(0, WRAP, 1f))
            btnRow.addView(button(getString(R.string.action_apply), emphasis = true) {
                popup.dismiss()
                action(value.text.toString())
            }, LinearLayout.LayoutParams(0, WRAP, 1.25f).apply { marginStart = px(10) })
            frame.addView(btnRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = px(4) })
        }
    }

    internal fun heading(value: String, size: Int = 24) {
        content.addView(text(value, size, bold = true).apply { setPadding(0, px(9), 0, px(14)) })
    }
    internal fun paragraph(value: String) { content.addView(text(value, 15, muted).apply {
        setLineSpacing(px(3).toFloat(), 1f)
        setPadding(0, px(2), 0, px(12))
    }) }
    internal fun statusCard(value: String): TextView = text(value, 15).apply {
        background = card(radius = corner)
        setPadding(px(15), px(15), px(15), px(15))
        content.addView(this, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(8) })
    }
    internal fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    internal fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
    internal fun text(value: String, size: Int, color: Int = ink, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        includeFontPadding = false
        typeface = if (bold) uiBoldTypeface else uiRegularTypeface
        if (dark && size >= 22) letterSpacing = 0.01f
    }
    internal fun inputBackground(fill: Int = surfaceElevated, radius: Int = 14) =
        android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), card(fill, radius, outlined = false).apply {
                setStroke(px(2), accent)
            })
            addState(intArrayOf(), card(fill, radius, outlined = true))
        }

    internal fun input(label: String, themed: Boolean = false) =
        EditText(if (themed) android.view.ContextThemeWrapper(this, dialogTheme) else this).apply {
            hint = label
            typeface = uiRegularTypeface
            setHintTextColor(muted)
            setTextColor(ink)
            backgroundTintList = null
            background = inputBackground(surfaceElevated, 14)
        }
    private fun backButton(label: String) = textButton(label, getString(R.string.action_back)) { handleBackNavigation() }.apply {
        labelIcon(this, Mark.BACK)
        isSingleLine = true
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    internal fun textButton(label: String, description: String = label, action: () -> Unit) =
        button(label, description, action = action).apply {
            setTextColor(accent)
            background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 12))
            textSize = 15f
            setPadding(px(6), px(4), px(6), px(4))
        }

    internal fun button(label: String, description: String = label, emphasis: Boolean = false, action: () -> Unit) = Button(this).apply {
        val narrowScreen = resources.configuration.screenWidthDp < 360
        text = label
        contentDescription = description
        isAllCaps = false
        textSize = if (narrowScreen) 13.5f else 14.5f
        gravity = Gravity.CENTER
        maxLines = 3
        ellipsize = android.text.TextUtils.TruncateAt.END
        setLineSpacing(px(2).toFloat(), 1f)
        typeface = uiBoldTypeface
        stateListAnimator = null
        minHeight = px(48)
        minimumHeight = px(48)
        minWidth = 0
        minimumWidth = 0
        setTextColor(if (emphasis) onAccent else ink)
        val surfaceBg = if (emphasis) {
            card(accentStrong, 15, outlined = false).apply {
                if (dark) setStroke(px(1), accent)
            }
        } else {
            card(if (dark) surfaceElevated else field, 15, outlined = true)
        }
        background = interactiveBackground(surfaceBg, focusFill = if (emphasis) accentStrong else tint, radius = 15)
        val hPad = px(if (narrowScreen) 8 else 10)
        setPadding(hPad, px(10), hPad, px(10))
        setOnClickListener { action() }
    }
    internal fun addButton(label: String, emphasis: Boolean = false, action: () -> Unit) {
        content.addView(button(label, emphasis = emphasis, action = action),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(8) })
    }
    internal fun actions(vararg buttons: Pair<String, () -> Unit>) {
        val screenW = resources.configuration.screenWidthDp
        val fontScale = resources.configuration.fontScale
        val needsStacked = screenW < 360 || fontScale > 1.15f || (buttons.size > 2 && screenW < 440) || buttons.any { it.first.length > 18 }
        if (needsStacked) {
            val host = column()
            adaptiveGrid(
                parent = host,
                views = buttons.map { (name, action) -> button(name, action = action) },
                compactCols = 1,
                wideCols = if (buttons.size > 2) 2 else buttons.size,
                gapDp = 8,
                rowGapDp = 8,
                compactThresholdDp = 380
            )
            content.addView(host, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(8) })
        } else {
            val line = row()
            buttons.forEachIndexed { i, (name, action) ->
                line.addView(button(name, action = action), LinearLayout.LayoutParams(0, WRAP, 1f).apply {
                    if (i > 0) marginStart = px(8)
                })
            }
            content.addView(line, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = px(8) })
        }
    }
    internal fun px(dp: Int) = (dp * resources.displayMetrics.density).toInt()
    internal fun rounded(color: Int, corner: Int) = android.graphics.drawable.GradientDrawable().apply {
        setColor(color)
        cornerRadius = px(corner).toFloat()
    }

    companion object {
        internal const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        internal const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        private val primaryPanels = setOf(Panel.DASHBOARD, Panel.APPS, Panel.SHELL, Panel.CARE)
        private const val PICK = 501
        private const val SAVE = 502
        internal const val NOTIF_PERMISSION = 503
        private const val SPEECH = 504
        private const val CONN_NOTIF_PERMISSION = 505
        internal const val BT_HID_PERMISSION = 506
        private const val BT_DISCOVERABLE = 507
        internal const val BT_SCAN_PERMISSION = 508
    }
}

internal fun percent(number: Int?) = number?.let { "$it%" } ?: "—"
