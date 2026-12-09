package dev.a4tvbridge.independent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal enum class ConnectionNotifState {
    CONNECTED,
    RECONNECTING
}

internal object TvConnectionNotifications {
    const val CHANNEL_STATUS = "tv_connection_status"
    const val NOTIF_STATUS_ID = 4001
    private const val BRAND_ACCENT_COLOR = 0xFF0077A8.toInt()

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_STATUS) == null) {
            val channel = NotificationChannel(
                CHANNEL_STATUS,
                context.getString(R.string.conn_notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps your Android TV ADB connection alive and shows live connection status."
                setShowBadge(false)
                enableVibration(false)
                setSound(null, null)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            manager.createNotificationChannel(channel)
        }
    }

    fun buildStatusNotification(
        context: Context,
        tvName: String,
        address: String,
        state: ConnectionNotifState
    ): Notification {
        ensureChannel(context)

        val openIntent = Intent(context, BridgeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            context,
            401,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val remoteIntent = Intent(context, BridgeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_PANEL, Panel.REMOTE.name)
        }
        val remotePending = PendingIntent.getActivity(
            context,
            402,
            remoteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val disconnectIntent = Intent(context, TvConnectionService::class.java).apply {
            action = TvConnectionService.ACTION_DISCONNECT
        }
        val disconnectPending = PendingIntent.getService(
            context,
            403,
            disconnectIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val safeName = tvName.ifBlank { "Android TV" }
        val title = when (state) {
            ConnectionNotifState.CONNECTED -> context.getString(R.string.conn_notif_connected_title)
            ConnectionNotifState.RECONNECTING -> context.getString(R.string.conn_notif_reconnecting_title)
        }
        val detail = when (state) {
            ConnectionNotifState.CONNECTED -> if (address.isNotBlank()) "$safeName · $address" else safeName
            ConnectionNotifState.RECONNECTING -> "$safeName · Restoring link on local network"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_qs_tv_remote)
            .setColor(BRAND_ACCENT_COLOR)
            .setContentTitle(title)
            .setContentText(detail)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        if (state == ConnectionNotifState.RECONNECTING) {
            builder.setProgress(0, 0, true)
        } else {
            builder.addAction(0, context.getString(R.string.conn_notif_action_remote), remotePending)
        }
        builder.addAction(0, context.getString(R.string.conn_notif_action_disconnect), disconnectPending)
        return builder.build()
    }

    fun buildBluetoothHidNotification(
        context: Context,
        title: String,
        detail: String
    ): Notification {
        ensureChannel(context)

        val openIntent = Intent(context, BridgeActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_PANEL, Panel.REMOTE.name)
        }
        val openPending = PendingIntent.getActivity(
            context,
            404,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(context, TvConnectionService::class.java).apply {
            action = TvConnectionService.ACTION_BT_HID_STOP
        }
        val stopPending = PendingIntent.getService(
            context,
            405,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_qs_tv_remote)
            .setColor(BRAND_ACCENT_COLOR)
            .setContentTitle(title.ifBlank { "Bluetooth HID Remote Active" })
            .setContentText(detail.ifBlank { "Ready for TV, Windows PC, Mac & Phone input" })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPending)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, context.getString(R.string.conn_notif_action_remote), openPending)
            .addAction(0, context.getString(R.string.conn_notif_action_disconnect), stopPending)
            .build()
    }

    fun cancel(context: Context) {
        runCatching {
            context.getSystemService(NotificationManager::class.java)?.cancel(NOTIF_STATUS_ID)
        }
    }
}

internal interface TvConnectionServiceListener {
    fun onServicePulseUpdate(state: ConnectionPulseState)
    fun onServiceReconnected(tv: TvConnection)
    fun onServiceDisconnected(reason: String?)
}

internal object TvConnectionSessionEvents {
    private val listeners = CopyOnWriteArrayList<TvConnectionServiceListener>()

    fun addListener(listener: TvConnectionServiceListener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: TvConnectionServiceListener) {
        listeners.remove(listener)
    }

    fun emitPulse(state: ConnectionPulseState) {
        listeners.forEach { it.onServicePulseUpdate(state) }
    }

    fun emitReconnected(tv: TvConnection) {
        listeners.forEach { it.onServiceReconnected(tv) }
    }

    fun emitDisconnected(reason: String?) {
        listeners.forEach { it.onServiceDisconnected(reason) }
    }
}

class TvConnectionService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var keepAliveJob: Job? = null
    private var reconnectJob: Job? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile
    private var currentTvName: String = "Android TV"
    @Volatile
    private var currentAddress: String = ""
    @Volatile
    private var currentNotifState: ConnectionNotifState = ConnectionNotifState.CONNECTED

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START, ACTION_UPDATE -> {
                val tv = ActiveTvConnectionHolder.current()
                val tvName = intent.getStringExtra(EXTRA_TV_NAME)
                    ?.takeIf { it.isNotBlank() }
                    ?: tv?.model
                    ?: currentTvName
                val address = intent.getStringExtra(EXTRA_TV_ADDRESS)
                    ?.takeIf { it.isNotBlank() }
                    ?: tv?.address?.toString()
                    ?: currentAddress
                val stateName = intent.getStringExtra(EXTRA_STATE)
                val state = runCatching {
                    if (stateName != null) ConnectionNotifState.valueOf(stateName)
                    else ConnectionNotifState.CONNECTED
                }.getOrDefault(ConnectionNotifState.CONNECTED)

                currentTvName = tvName
                currentAddress = address
                currentNotifState = state

                if (tv == null) {
                    stopAndClear(notifyListeners = false, reason = null)
                    return START_NOT_STICKY
                }

                isRunning = true
                postForegroundNotification(tvName, address, state)
                acquireWifiLockIfNeeded()
                registerNetworkCallbackIfNeeded()
                ensureKeepAliveLoop()
            }
            ACTION_RECONNECT_NOW -> {
                val tv = ActiveTvConnectionHolder.current()
                if (tv != null) {
                    triggerReconnect(tv)
                } else {
                    stopAndClear(notifyListeners = false, reason = null)
                }
            }
            ACTION_DISCONNECT -> {
                val active = ActiveTvConnectionHolder.current()
                ActiveTvConnectionHolder.set(null)
                if (active != null) {
                    serviceScope.launch { runCatching { active.close() } }
                }
                TvRemoteWidgetProvider.refreshAll(this)
                stopAndClear(notifyListeners = true, reason = null)
            }
            ACTION_BT_HID_START -> {
                // Keep foreground priority alive for BluetoothHidDevice on Android 12–15 / OxygenOS
                // when no Wi-Fi ADB TV session is already holding this service.
                if (ActiveTvConnectionHolder.current() != null) {
                    return START_NOT_STICKY
                }
                val btTitle = intent.getStringExtra(EXTRA_TV_NAME)?.takeIf { it.isNotBlank() }
                    ?: "Bluetooth HID Remote Ready"
                val btDetail = intent.getStringExtra(EXTRA_TV_ADDRESS)?.takeIf { it.isNotBlank() }
                    ?: "Keeping Keyboard & Mouse profile active for pairing"
                isRunning = true
                btHidKeepAliveActive = true
                val notif = TvConnectionNotifications.buildBluetoothHidNotification(this, btTitle, btDetail)
                postRawForegroundNotification(notif)
            }
            ACTION_BT_HID_STOP -> {
                btHidKeepAliveActive = false
                if (intent.getBooleanExtra(EXTRA_DISCONNECT_BT, true)) {
                    BluetoothHidController.disconnectHost()
                }
                if (ActiveTvConnectionHolder.current() == null) {
                    stopAndClear(notifyListeners = false, reason = null)
                }
            }
            ACTION_STOP -> {
                btHidKeepAliveActive = false
                stopAndClear(notifyListeners = false, reason = null)
            }
        }
        return START_NOT_STICKY
    }

    private fun postRawForegroundNotification(notification: Notification) {
        runCatching {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                TvConnectionNotifications.NOTIF_STATUS_ID,
                notification,
                fgsType
            )
        }.onFailure {
            runCatching {
                getSystemService(NotificationManager::class.java)
                    ?.notify(TvConnectionNotifications.NOTIF_STATUS_ID, notification)
            }
        }
    }

    private fun postForegroundNotification(tvName: String, address: String, state: ConnectionNotifState) {
        val notification = TvConnectionNotifications.buildStatusNotification(
            context = this,
            tvName = tvName,
            address = address,
            state = state
        )
        runCatching {
            val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            ServiceCompat.startForeground(
                this,
                TvConnectionNotifications.NOTIF_STATUS_ID,
                notification,
                fgsType
            )
        }.onFailure {
            runCatching {
                getSystemService(NotificationManager::class.java)
                    ?.notify(TvConnectionNotifications.NOTIF_STATUS_ID, notification)
            }
        }
    }

    private fun acquireWifiLockIfNeeded() {
        if (wifiLock?.isHeld == true) return
        runCatching {
            val wifiManager = applicationContext.getSystemService(WifiManager::class.java) ?: return
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            val lock = wifiManager.createWifiLock(mode, "a4tvbridge:adb-keepalive").apply {
                setReferenceCounted(false)
                acquire()
            }
            wifiLock = lock
        }
    }

    private fun releaseWifiLock() {
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun registerNetworkCallbackIfNeeded() {
        if (networkCallback != null) return
        runCatching {
            val cm = getSystemService(ConnectivityManager::class.java) ?: return
            val request = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
                .build()
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val tv = ActiveTvConnectionHolder.current() ?: return
                    if (currentNotifState == ConnectionNotifState.RECONNECTING) {
                        triggerReconnect(tv)
                    }
                }
            }
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        networkCallback = null
        runCatching {
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
        }
    }

    private fun ensureKeepAliveLoop() {
        if (keepAliveJob?.isActive == true) return
        keepAliveJob = serviceScope.launch {
            var consecutiveMisses = 0
            while (true) {
                delay(KEEP_ALIVE_INTERVAL_MS)
                val tv = ActiveTvConnectionHolder.current() ?: break
                if (reconnectJob?.isActive == true) continue

                // Skip redundant keep-alive ping if a real ADB command just succeeded recently
                val idleMs = System.currentTimeMillis() - tv.lastActivityMs
                if (idleMs < IDLE_PING_SKIP_MS) {
                    consecutiveMisses = 0
                    continue
                }

                val rtt = runCatching { tv.keepAlivePing() }.getOrNull()
                if (ActiveTvConnectionHolder.current() !== tv) break

                if (rtt != null) {
                    consecutiveMisses = 0
                    val pulse = ConnectionPulseState(
                        health = classifyLinkHealth(rtt, reachable = true),
                        latencyMs = rtt
                    )
                    TvConnectionSessionEvents.emitPulse(pulse)
                    if (currentNotifState != ConnectionNotifState.CONNECTED) {
                        currentNotifState = ConnectionNotifState.CONNECTED
                        currentAddress = tv.address.toString()
                        postForegroundNotification(currentTvName, currentAddress, ConnectionNotifState.CONNECTED)
                    }
                } else {
                    consecutiveMisses++
                    if (consecutiveMisses >= 2) {
                        consecutiveMisses = 0
                        triggerReconnect(tv)
                    }
                }
            }
        }
    }

    private fun triggerReconnect(tv: TvConnection) {
        if (reconnectJob?.isActive == true) return
        reconnectJob = serviceScope.launch {
            try {
                if (ActiveTvConnectionHolder.current() !== tv) return@launch
                currentNotifState = ConnectionNotifState.RECONNECTING
                postForegroundNotification(currentTvName, currentAddress, ConnectionNotifState.RECONNECTING)
                TvConnectionSessionEvents.emitPulse(ConnectionPulseState(LinkHealth.STALE, latencyMs = null))

                val delaysMs = longArrayOf(500L, 2_000L, 4_000L, 6_000L, 8_000L)
                for (waitMs in delaysMs) {
                    if (ActiveTvConnectionHolder.current() !== tv) return@launch
                    val restored = runCatching { tv.reconnectTransport(applicationContext) }.getOrDefault(false)
                    if (ActiveTvConnectionHolder.current() !== tv) return@launch
                    if (restored) {
                        currentNotifState = ConnectionNotifState.CONNECTED
                        currentAddress = tv.address.toString()
                        postForegroundNotification(currentTvName, currentAddress, ConnectionNotifState.CONNECTED)
                        TvConnectionSessionEvents.emitPulse(ConnectionPulseState(LinkHealth.HEALTHY, latencyMs = null))
                        TvConnectionSessionEvents.emitReconnected(tv)
                        TvDirectory(applicationContext).remember(tv)
                        applicationContext.rememberDynamicAdbPort(tv.address.host, tv.address.port)
                        return@launch
                    }
                    delay(waitMs)
                }

                // Sustained failure after all auto-reconnect attempts — disconnect cleanly
                if (ActiveTvConnectionHolder.current() === tv) {
                    ActiveTvConnectionHolder.set(null)
                    runCatching { tv.close() }
                    TvRemoteWidgetProvider.refreshAll(this@TvConnectionService)
                    stopAndClear(notifyListeners = true, reason = "Connection to $currentTvName was lost.")
                }
            } catch (cancel: CancellationException) {
                throw cancel
            }
        }
    }

    private fun stopAndClear(notifyListeners: Boolean, reason: String?) {
        isRunning = false
        keepAliveJob?.cancel()
        keepAliveJob = null
        reconnectJob?.cancel()
        reconnectJob = null
        releaseWifiLock()
        unregisterNetworkCallback()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        TvConnectionNotifications.cancel(this)
        if (notifyListeners) {
            TvConnectionSessionEvents.emitDisconnected(reason)
        }
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val active = ActiveTvConnectionHolder.current()
        ActiveTvConnectionHolder.set(null)
        if (active != null) {
            serviceScope.launch { runCatching { active.close() } }
        }
        TvRemoteWidgetProvider.refreshAll(this)
        stopAndClear(notifyListeners = false, reason = null)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        isRunning = false
        keepAliveJob?.cancel()
        reconnectJob?.cancel()
        releaseWifiLock()
        unregisterNetworkCallback()
        serviceScope.cancel()
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    companion object {
        @Volatile
        internal var isRunning: Boolean = false
            private set
        @Volatile
        internal var btHidKeepAliveActive: Boolean = false
            private set
        const val ACTION_START = "dev.a4tvbridge.independent.ACTION_TV_CONN_START"
        const val ACTION_UPDATE = "dev.a4tvbridge.independent.ACTION_TV_CONN_UPDATE"
        const val ACTION_RECONNECT_NOW = "dev.a4tvbridge.independent.ACTION_TV_CONN_RECONNECT"
        const val ACTION_DISCONNECT = "dev.a4tvbridge.independent.ACTION_TV_CONN_DISCONNECT"
        const val ACTION_BT_HID_START = "dev.a4tvbridge.independent.ACTION_BT_HID_KEEPALIVE_START"
        const val ACTION_BT_HID_STOP = "dev.a4tvbridge.independent.ACTION_BT_HID_KEEPALIVE_STOP"
        const val ACTION_STOP = "dev.a4tvbridge.independent.ACTION_TV_CONN_STOP"
        private const val EXTRA_TV_NAME = "tv_name"
        private const val EXTRA_TV_ADDRESS = "tv_address"
        private const val EXTRA_STATE = "state"
        private const val EXTRA_DISCONNECT_BT = "disconnect_bt"
        private const val KEEP_ALIVE_INTERVAL_MS = 18_000L
        private const val IDLE_PING_SKIP_MS = 12_000L

        internal fun showConnected(context: Context, tvName: String, address: String) {
            btHidKeepAliveActive = false
            dispatchState(context, tvName, address, ConnectionNotifState.CONNECTED, ACTION_START)
        }

        internal fun showReconnecting(context: Context, tvName: String, address: String) {
            dispatchState(context, tvName, address, ConnectionNotifState.RECONNECTING, ACTION_UPDATE)
        }

        internal fun keepBluetoothHidAlive(context: Context, title: String, detail: String) {
            if (ActiveTvConnectionHolder.current() != null) return
            val intent = Intent(context, TvConnectionService::class.java).apply {
                action = ACTION_BT_HID_START
                putExtra(EXTRA_TV_NAME, title)
                putExtra(EXTRA_TV_ADDRESS, detail)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { runCatching { context.startService(intent) } }
        }

        internal fun stopBluetoothHidKeepAlive(context: Context, disconnectBt: Boolean = false) {
            if (!btHidKeepAliveActive) return
            btHidKeepAliveActive = false
            if (ActiveTvConnectionHolder.current() != null) return
            runCatching {
                val intent = Intent(context, TvConnectionService::class.java).apply {
                    action = ACTION_BT_HID_STOP
                    putExtra(EXTRA_DISCONNECT_BT, disconnectBt)
                }
                context.startService(intent)
            }
        }

        internal fun requestReconnect(context: Context) {
            val intent = Intent(context, TvConnectionService::class.java).apply {
                action = ACTION_RECONNECT_NOW
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { runCatching { context.startService(intent) } }
        }

        internal fun stop(context: Context) {
            btHidKeepAliveActive = false
            runCatching {
                val intent = Intent(context, TvConnectionService::class.java).apply {
                    action = ACTION_STOP
                }
                context.startService(intent)
            }
            TvConnectionNotifications.cancel(context)
        }

        private fun dispatchState(
            context: Context,
            tvName: String,
            address: String,
            state: ConnectionNotifState,
            actionName: String
        ) {
            val intent = Intent(context, TvConnectionService::class.java).apply {
                action = actionName
                putExtra(EXTRA_TV_NAME, tvName)
                putExtra(EXTRA_TV_ADDRESS, address)
                putExtra(EXTRA_STATE, state.name)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }.onFailure {
                val notification = TvConnectionNotifications.buildStatusNotification(
                    context = context,
                    tvName = tvName,
                    address = address,
                    state = state
                )
                runCatching {
                    context.getSystemService(NotificationManager::class.java)
                        ?.notify(TvConnectionNotifications.NOTIF_STATUS_ID, notification)
                }
            }
        }
    }
}
