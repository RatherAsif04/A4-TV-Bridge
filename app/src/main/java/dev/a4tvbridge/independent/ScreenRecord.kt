package dev.a4tvbridge.independent

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import java.io.File
import java.lang.ref.WeakReference
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class ScreenRecordMode(val label: String, val shortLabel: String) {
    SAVE_TO_PHONE("Save to Phone", "Phone"),
    SAVE_ON_TV("Keep on TV", "TV Storage");

    companion object {
        fun read(raw: String?): ScreenRecordMode =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: SAVE_TO_PHONE
    }
}

internal enum class ScreenRecordResolution(
    val label: String,
    val subtitle: String,
    val sizeArg: String?
) {
    DEFAULT("Default", "TV native resolution", null),
    P1080("1080p", "1920 × 1080", "1920x1080"),
    P720("720p", "1280 × 720", "1280x720"),
    P480("480p", "854 × 480", "854x480");

    companion object {
        fun read(raw: String?): ScreenRecordResolution =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: DEFAULT
    }
}

internal val SCREEN_RECORD_TIME_LIMITS = listOf(180, 60, 30, 15, 10)
internal const val SCREEN_RECORD_MIN_BITRATE_MBPS = 2
internal const val SCREEN_RECORD_MAX_BITRATE_MBPS = 20

internal fun formatTimeLimitLabel(seconds: Int): String = when (seconds) {
    180 -> "3 min (Max · Stop anytime)"
    60 -> "60 seconds"
    else -> "$seconds seconds"
}

internal fun formatTimeLimitShort(seconds: Int): String = when (seconds) {
    180 -> "3m"
    else -> "${seconds}s"
}

internal fun formatDurationMmSs(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    val mins = safe / 60
    val secs = safe % 60
    return String.format(Locale.US, "%02d:%02d", mins, secs)
}

internal data class ScreenRecordSettings(
    val oneTapStart: Boolean = false,
    val mode: ScreenRecordMode = ScreenRecordMode.SAVE_TO_PHONE,
    val resolution: ScreenRecordResolution = ScreenRecordResolution.DEFAULT,
    val bitrateMbps: Int = 8,
    val timeLimitSeconds: Int = 180
) {
    fun normalized(): ScreenRecordSettings = copy(
        bitrateMbps = bitrateMbps.coerceIn(SCREEN_RECORD_MIN_BITRATE_MBPS, SCREEN_RECORD_MAX_BITRATE_MBPS),
        timeLimitSeconds = timeLimitSeconds.coerceIn(5, 180)
    )

    fun summaryLine(): String = "${resolution.label} · $bitrateMbps Mbps · ${mode.shortLabel}"

    companion object {
        private const val KEY_ONE_TAP = "rec_one_tap"
        private const val KEY_MODE = "rec_mode"
        private const val KEY_RES = "rec_resolution"
        private const val KEY_BITRATE = "rec_bitrate_mbps"
        private const val KEY_LIMIT = "rec_time_limit_sec"

        fun load(prefs: SharedPreferences): ScreenRecordSettings = ScreenRecordSettings(
            oneTapStart = prefs.getBoolean(KEY_ONE_TAP, false),
            mode = ScreenRecordMode.read(prefs.getString(KEY_MODE, null)),
            resolution = ScreenRecordResolution.read(prefs.getString(KEY_RES, null)),
            bitrateMbps = prefs.getInt(KEY_BITRATE, 8),
            timeLimitSeconds = prefs.getInt(KEY_LIMIT, 180)
        ).normalized()

        fun save(prefs: SharedPreferences, settings: ScreenRecordSettings) {
            val clean = settings.normalized()
            prefs.edit()
                .putBoolean(KEY_ONE_TAP, clean.oneTapStart)
                .putString(KEY_MODE, clean.mode.name)
                .putString(KEY_RES, clean.resolution.name)
                .putInt(KEY_BITRATE, clean.bitrateMbps)
                .putInt(KEY_LIMIT, clean.timeLimitSeconds)
                .apply()
        }
    }
}

internal fun buildScreenRecordCommand(remotePath: String, settings: ScreenRecordSettings): String {
    val clean = settings.normalized()
    val parts = mutableListOf("screenrecord")
    clean.resolution.sizeArg?.let {
        parts += "--size"
        parts += it
    }
    parts += "--bit-rate"
    parts += (clean.bitrateMbps * 1_000_000).toString()
    parts += "--time-limit"
    parts += clean.timeLimitSeconds.toString()
    parts += shellText(remotePath)
    return parts.joinToString(" ")
}

internal enum class ScreenRecordPhase { IDLE, RECORDING, SAVING }

internal data class ScreenRecordSnapshot(
    val phase: ScreenRecordPhase = ScreenRecordPhase.IDLE,
    val elapsedSeconds: Int = 0,
    val settings: ScreenRecordSettings = ScreenRecordSettings(),
    val statusDetail: String = ""
) {
    val active: Boolean get() = phase != ScreenRecordPhase.IDLE
}

internal object ScreenRecordSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var appContext: Context? = null
    private var activityRef: WeakReference<BridgeActivity>? = null
    private var monitorJob: Job? = null
    private var activeTv: TvConnection? = null
    private var activePid: Int = -1
    private var activeRemotePath: String = ""
    private var activeErrorPath: String = ""
    private var activeDisplayName: String = ""
    private var activeStartedAtWallMs: Long = 0L
    private var activeStartedAtMonoMs: Long = 0L
    private var stopRequested = false
    private var pendingForegroundDelivery: Pair<File, String>? = null

    var snapshot: ScreenRecordSnapshot = ScreenRecordSnapshot()
        private set

    private val listeners = mutableSetOf<(ScreenRecordSnapshot) -> Unit>()

    fun attachActivity(activity: BridgeActivity) {
        appContext = activity.applicationContext
        activityRef = WeakReference(activity)
        deliverPendingRecordingIfReady(activity)
    }

    fun detachActivity(activity: BridgeActivity) {
        if (activityRef?.get() === activity) {
            activityRef = null
        }
    }

    fun addListener(listener: (ScreenRecordSnapshot) -> Unit) {
        listeners += listener
        listener(snapshot)
    }

    fun removeListener(listener: (ScreenRecordSnapshot) -> Unit) {
        listeners -= listener
    }

    private fun publish(next: ScreenRecordSnapshot) {
        snapshot = next
        listeners.toList().forEach { it(next) }
    }

    fun deliverPendingRecordingIfReady(activity: BridgeActivity) {
        val pending = pendingForegroundDelivery ?: return
        if (!activity.isActivityForeground) return
        val (file, name) = pending
        pendingForegroundDelivery = null
        if (file.isFile && file.length() > 0L) {
            activity.saveDocument(file, name, "video/mp4")
        } else {
            file.delete()
        }
    }

    fun start(activity: BridgeActivity, tv: TvConnection, settings: ScreenRecordSettings) {
        if (snapshot.active) {
            requestStop()
            return
        }
        val clean = settings.normalized()
        appContext = activity.applicationContext
        activityRef = WeakReference(activity)
        activeTv = tv
        stopRequested = false

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val displayName = "A4_TV_$stamp.mp4"
        val errPath = "/data/local/tmp/a4-rec-err-${UUID.randomUUID()}.log"

        publish(
            ScreenRecordSnapshot(
                phase = ScreenRecordPhase.RECORDING,
                elapsedSeconds = 0,
                settings = clean,
                statusDetail = "Starting TV screenrecord…"
            )
        )

        monitorJob?.cancel()
        monitorJob = scope.launch {
            val ctx = appContext ?: return@launch
            try {
                val remotePath = withContext(Dispatchers.IO) {
                    if (clean.mode == ScreenRecordMode.SAVE_ON_TV) {
                        val dest = tv.transferDestination("Movies")
                        "$dest/$displayName"
                    } else {
                        "/data/local/tmp/a4-record-${UUID.randomUUID()}.mp4"
                    }
                }
                activeRemotePath = remotePath
                activeErrorPath = errPath
                activeDisplayName = displayName

                var pid = withContext(Dispatchers.IO) {
                    tv.startScreenRecordProcess(buildScreenRecordCommand(remotePath, clean), remotePath, errPath)
                }
                activePid = pid
                delay(450)

                val aliveFirst = withContext(Dispatchers.IO) { tv.isRemoteProcessAlive(pid) }
                if (!aliveFirst) {
                    val fileSize = withContext(Dispatchers.IO) { tv.remoteFileSize(remotePath) }
                    val hadCustomVideo = clean.resolution != ScreenRecordResolution.DEFAULT || clean.bitrateMbps != 4
                    if (fileSize < 1024L && hadCustomVideo) {
                        val fallback = clean.copy(resolution = ScreenRecordResolution.DEFAULT, bitrateMbps = 4)
                        pid = withContext(Dispatchers.IO) {
                            tv.startScreenRecordProcess(buildScreenRecordCommand(remotePath, fallback), remotePath, errPath)
                        }
                        activePid = pid
                        delay(450)
                    }
                    val aliveRetry = withContext(Dispatchers.IO) { tv.isRemoteProcessAlive(pid) }
                    if (!aliveRetry && withContext(Dispatchers.IO) { tv.remoteFileSize(remotePath) } < 1024L) {
                        val err = withContext(Dispatchers.IO) { tv.readRemoteErrorLog(errPath) }
                        withContext(Dispatchers.IO) { tv.cleanupRemotePaths(remotePath, errPath) }
                        throw java.io.IOException(
                            err.ifBlank { "This TV could not start screenrecord with the selected settings." }
                        )
                    }
                }

                activeStartedAtWallMs = System.currentTimeMillis()
                activeStartedAtMonoMs = SystemClock.elapsedRealtime()
                val notifDetail = "${ctx.getString(R.string.screen_record_notif_recording)} · ${clean.resolution.label} · ${clean.bitrateMbps} Mbps"
                ScreenRecordService.showActive(ctx, notifDetail, activeStartedAtWallMs, saving = false)
                activityRef?.get()?.report("Screen recording started. Tap Stop anytime.", NoticeTone.INFO)

                // Poll TV process while updating elapsed timer
                while (!stopRequested) {
                    val elapsed = ((SystemClock.elapsedRealtime() - activeStartedAtMonoMs) / 1000L).toInt().coerceAtLeast(0)
                    publish(
                        ScreenRecordSnapshot(
                            phase = ScreenRecordPhase.RECORDING,
                            elapsedSeconds = elapsed,
                            settings = clean,
                            statusDetail = "${formatDurationMmSs(elapsed)} · ${clean.summaryLine()}"
                        )
                    )
                    delay(1000)
                    if (stopRequested) break
                    val stillRunning = withContext(Dispatchers.IO) {
                        runCatching { tv.isRemoteProcessAlive(activePid) }.getOrDefault(false)
                    }
                    if (!stillRunning) break
                }

                finalizeRecording(ctx, tv, clean)
            } catch (cancel: CancellationException) {
                ScreenRecordService.dismiss(ctx)
                resetState()
                throw cancel
            } catch (error: Exception) {
                ScreenRecordService.dismiss(ctx)
                val msg = error.message?.take(220) ?: "Screen recording failed."
                resetState()
                val activity = activityRef?.get()
                if (activity != null && isConnectionLostError(error)) {
                    activity.handleConnectionLost(tv)
                } else {
                    activity?.report(msg, NoticeTone.ERROR)
                }
            }
        }
    }

    fun requestStop() {
        if (snapshot.phase != ScreenRecordPhase.RECORDING) return
        stopRequested = true
    }

    fun requestStopFromNotification() {
        if (snapshot.phase != ScreenRecordPhase.RECORDING) {
            appContext?.let(ScreenRecordService::dismiss)
            return
        }
        stopRequested = true
    }

    private suspend fun finalizeRecording(ctx: Context, tv: TvConnection, settings: ScreenRecordSettings) {
        val elapsed = ((SystemClock.elapsedRealtime() - activeStartedAtMonoMs) / 1000L).toInt().coerceAtLeast(1)
        publish(
            ScreenRecordSnapshot(
                phase = ScreenRecordPhase.SAVING,
                elapsedSeconds = elapsed,
                settings = settings,
                statusDetail = ctx.getString(R.string.screen_record_notif_saving)
            )
        )
        ScreenRecordService.showActive(
            ctx,
            ctx.getString(R.string.screen_record_notif_saving),
            activeStartedAtWallMs,
            saving = true
        )

        val pid = activePid
        val remotePath = activeRemotePath
        val errPath = activeErrorPath
        val displayName = activeDisplayName

        withContext(Dispatchers.IO) {
            if (tv.isRemoteProcessAlive(pid)) {
                tv.stopScreenRecordProcess(pid)
                var waitedMs = 0
                while (waitedMs < 4500 && tv.isRemoteProcessAlive(pid)) {
                    delay(200)
                    waitedMs += 200
                }
            }
            // Brief settle pause so MP4 moov atom finishes flushing to disk
            delay(250)
        }

        if (settings.mode == ScreenRecordMode.SAVE_ON_TV) {
            val size = withContext(Dispatchers.IO) {
                val bytes = tv.remoteFileSize(remotePath)
                tv.cleanupRemotePaths(errPath)
                if (bytes > 0L) tv.scanMediaFile(remotePath)
                bytes
            }
            ScreenRecordService.dismiss(ctx)
            resetState()
            if (size <= 0L) {
                activityRef?.get()?.report("The TV did not produce a recording file.", NoticeTone.ERROR)
                return
            }
            val msg = "Saved on TV · /sdcard/Movies/A4TVBridge/$displayName (${formatBytes(size)})"
            ScreenRecordNotifications.showSavedNotification(ctx, msg)
            activityRef?.get()?.report(msg, NoticeTone.SUCCESS)
            return
        }

        val localFile = File.createTempFile("a4-record-", ".mp4", ctx.cacheDir)
        try {
            withContext(Dispatchers.IO) {
                try {
                    tv.pullRemoteRecording(remotePath, localFile)
                } finally {
                    tv.cleanupRemotePaths(remotePath, errPath)
                }
            }
        } catch (error: Exception) {
            localFile.delete()
            ScreenRecordService.dismiss(ctx)
            resetState()
            activityRef?.get()?.report(error.message?.take(220) ?: "Could not pull recording from TV.", NoticeTone.ERROR)
            return
        }

        val currentActivity = activityRef?.get()
        if (currentActivity != null && currentActivity.isActivityForeground && !currentActivity.isFinishing) {
            ScreenRecordService.dismiss(ctx)
            resetState()
            currentActivity.saveDocument(localFile, displayName, "video/mp4")
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val savedUri = withContext(Dispatchers.IO) { saveToPhoneMovies(ctx, localFile, displayName) }
            localFile.delete()
            ScreenRecordService.dismiss(ctx)
            resetState()
            if (savedUri != null) {
                ScreenRecordNotifications.showSavedNotification(
                    ctx,
                    "Saved to Movies/A4 TV Bridge/$displayName",
                    savedUri
                )
            } else {
                ScreenRecordNotifications.showSavedNotification(ctx, "Recording finished but could not save to Movies.")
            }
        } else {
            pendingForegroundDelivery?.first?.delete()
            pendingForegroundDelivery = localFile to displayName
            ScreenRecordService.dismiss(ctx)
            resetState()
            ScreenRecordNotifications.showSavedNotification(ctx, "Recording ready — tap to choose where to save.")
        }
    }

    private fun saveToPhoneMovies(ctx: Context, source: File, displayName: String): Uri? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "${Environment.DIRECTORY_MOVIES}/A4 TV Bridge")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = ctx.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        return try {
            resolver.openOutputStream(uri)?.use { out ->
                source.inputStream().use { it.copyTo(out) }
            } ?: error("Output stream unavailable")
            values.clear()
            values.put(MediaStore.Video.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            uri
        } catch (_: Exception) {
            runCatching { resolver.delete(uri, null, null) }
            null
        }
    }

    fun cancelForDisconnect(context: Context) {
        val tv = activeTv
        val pid = activePid
        val remote = activeRemotePath
        val err = activeErrorPath
        val wasSaveToPhone = snapshot.settings.mode == ScreenRecordMode.SAVE_TO_PHONE
        monitorJob?.cancel()
        monitorJob = null
        ScreenRecordService.dismiss(context)
        resetState()
        if (tv != null && pid > 0) {
            scope.launch(Dispatchers.IO) {
                runCatching { tv.stopScreenRecordProcess(pid) }
                if (wasSaveToPhone && remote.isNotBlank()) {
                    runCatching { tv.cleanupRemotePaths(remote, err) }
                } else if (err.isNotBlank()) {
                    runCatching { tv.cleanupRemotePaths(err) }
                }
            }
        }
    }

    private fun resetState() {
        activeTv = null
        activePid = -1
        activeRemotePath = ""
        activeErrorPath = ""
        activeDisplayName = ""
        stopRequested = false
        monitorJob = null
        publish(ScreenRecordSnapshot())
    }
}

internal fun BridgeActivity.loadScreenRecordSettings(): ScreenRecordSettings =
    ScreenRecordSettings.load(preferences)

internal fun BridgeActivity.saveScreenRecordSettings(settings: ScreenRecordSettings) =
    ScreenRecordSettings.save(preferences, settings)

internal fun BridgeActivity.handleScreenRecordTap() {
    if (ScreenRecordSession.snapshot.phase == ScreenRecordPhase.RECORDING) {
        ScreenRecordSession.requestStop()
        return
    }
    if (ScreenRecordSession.snapshot.phase == ScreenRecordPhase.SAVING) {
        report(getString(R.string.screen_record_notif_saving), NoticeTone.WORKING)
        return
    }
    val settings = loadScreenRecordSettings()
    if (settings.oneTapStart) {
        startScreenRecordWithNotificationCheck(settings)
    } else {
        openScreenRecordSettings()
    }
}

internal fun BridgeActivity.startScreenRecordWithNotificationCheck(settings: ScreenRecordSettings) {
    val tv = connection ?: return report("Connect a TV first.", NoticeTone.ERROR)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
        !askedNotificationPermission
    ) {
        askedNotificationPermission = true
        pendingRecordStartSettings = settings
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), BridgeActivity.NOTIF_PERMISSION)
        return
    }
    ScreenRecordSession.start(this, tv, settings)
}
