package dev.a4tvbridge.independent

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArraySet

internal enum class SleepTimerAction(val id: String, val label: String, val summary: String) {
    PAUSE_AND_SLEEP("pause_sleep", "Pause & Sleep TV", "Pauses media playback, then puts the TV to sleep."),
    SLEEP_ONLY("sleep", "Sleep TV only", "Sends the Android TV Sleep key immediately."),
    PAUSE_ONLY("pause", "Pause media only", "Pauses active playback while keeping the screen on.");

    companion object {
        fun fromId(id: String?): SleepTimerAction = entries.firstOrNull { it.id == id } ?: PAUSE_AND_SLEEP
    }
}

internal data class SleepTimerSnapshot(
    val active: Boolean = false,
    val remainingSeconds: Int = 0,
    val totalSeconds: Int = 0,
    val action: SleepTimerAction = SleepTimerAction.PAUSE_AND_SLEEP,
    val tvName: String = "TV",
    val targetAddress: TvAddress? = null
)

internal fun formatSleepCountdown(seconds: Int): String {
    val safe = seconds.coerceAtLeast(0)
    val hrs = safe / 3600
    val mins = (safe % 3600) / 60
    val secs = safe % 60
    return if (hrs > 0) {
        String.format(java.util.Locale.US, "%d:%02d:%02d", hrs, mins, secs)
    } else {
        String.format(java.util.Locale.US, "%02d:%02d", mins, secs)
    }
}

internal object SleepTimerSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val listeners = CopyOnWriteArraySet<(SleepTimerSnapshot) -> Unit>()
    private var tickJob: Job? = null
    private var appContext: Context? = null
    @Volatile
    private var deadlineElapsedMs: Long = 0L

    @Volatile
    var snapshot: SleepTimerSnapshot = SleepTimerSnapshot()
        private set

    fun addListener(listener: (SleepTimerSnapshot) -> Unit) {
        listeners.add(listener)
        listener(snapshot)
    }

    fun removeListener(listener: (SleepTimerSnapshot) -> Unit) {
        listeners.remove(listener)
    }

    private fun publish(next: SleepTimerSnapshot) {
        snapshot = next
        listeners.forEach { it(next) }
    }

    fun start(
        context: Context,
        minutes: Int,
        action: SleepTimerAction,
        tvName: String,
        targetAddress: TvAddress?
    ) {
        val safeMinutes = minutes.coerceIn(1, 360)
        val total = safeMinutes * 60
        appContext = context.applicationContext
        tickJob?.cancel()
        deadlineElapsedMs = SystemClock.elapsedRealtime() + total * 1000L
        val initial = SleepTimerSnapshot(
            active = true,
            remainingSeconds = total,
            totalSeconds = total,
            action = action,
            tvName = tvName,
            targetAddress = targetAddress
        )
        publish(initial)
        SleepTimerService.showActive(context.applicationContext, initial)
        startTicker()
    }

    fun extendMinutes(extraMinutes: Int = 15) {
        val current = snapshot
        if (!current.active) return
        val addedSec = extraMinutes.coerceIn(1, 180) * 60
        val now = SystemClock.elapsedRealtime()
        val maxRemainingMs = 360L * 60L * 1000L
        val baseDeadline = if (deadlineElapsedMs > now) deadlineElapsedMs else now + current.remainingSeconds * 1000L
        deadlineElapsedMs = (baseDeadline + addedSec * 1000L).coerceAtMost(now + maxRemainingMs)
        val nextRemaining = (((deadlineElapsedMs - now) + 999L) / 1000L).toInt().coerceIn(1, 360 * 60)
        val updated = current.copy(
            remainingSeconds = nextRemaining,
            totalSeconds = (current.totalSeconds + addedSec).coerceAtMost(360 * 60)
        )
        publish(updated)
        appContext?.let { SleepTimerService.showActive(it, updated) }
    }

    fun cancel(context: Context? = null) {
        tickJob?.cancel()
        tickJob = null
        deadlineElapsedMs = 0L
        val ctx = context?.applicationContext ?: appContext
        publish(SleepTimerSnapshot())
        if (ctx != null) SleepTimerService.dismiss(ctx)
    }

    private fun startTicker() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (snapshot.active && deadlineElapsedMs > 0L) {
                delay(1000)
                val current = snapshot
                if (!current.active) return@launch
                val remainingMs = deadlineElapsedMs - SystemClock.elapsedRealtime()
                if (remainingMs <= 0L) {
                    deadlineElapsedMs = 0L
                    executeExpiry(current)
                    return@launch
                } else {
                    val nextSec = ((remainingMs + 999L) / 1000L).toInt().coerceAtLeast(1)
                    if (nextSec != current.remainingSeconds) {
                        val updated = current.copy(remainingSeconds = nextSec)
                        publish(updated)
                        if (nextSec % 5 == 0 || nextSec <= 15) {
                            appContext?.let { SleepTimerService.showActive(it, updated) }
                        }
                    }
                }
            }
        }
    }

    private suspend fun executeExpiry(finalState: SleepTimerSnapshot) {
        val ctx = appContext
        deadlineElapsedMs = 0L
        publish(SleepTimerSnapshot())
        if (ctx != null) SleepTimerService.dismiss(ctx)
        val succeeded = withContext(Dispatchers.IO) {
            runCatching {
                val active = ActiveTvConnectionHolder.current()
                if (active != null && (finalState.targetAddress == null || active.address == finalState.targetAddress)) {
                    active.putTvToSleep(finalState.action)
                    true
                } else {
                    val addr = finalState.targetAddress
                        ?: ctx?.let { TvDirectory(it).saved().firstOrNull()?.address }
                        ?: return@runCatching false
                    if (ctx != null) TvConnection.configureIdentity(ctx.filesDir)
                    TvConnection.connect(addr).use { transient ->
                        transient.putTvToSleep(finalState.action)
                    }
                    true
                }
            }.getOrDefault(false)
        }
        if (ctx != null) {
            val detail = when {
                !succeeded -> "Could not reach ${finalState.tvName} to trigger ${finalState.action.label}."
                finalState.action == SleepTimerAction.PAUSE_ONLY -> "Paused media playback on ${finalState.tvName}."
                else -> "${finalState.tvName} was put to sleep."
            }
            SleepTimerNotifications.showDoneNotification(ctx, detail)
        }
    }
}

internal fun BridgeActivity.createSleepTimerBanner(): Pair<LinearLayout, (SleepTimerSnapshot) -> Unit> {
    val badge = text("SLEEP", 10, orange, bold = true).apply {
        typeface = monoTypeface
        background = card(warningBg, 8, outlined = false).apply { setStroke(px(1), orange) }
        setPadding(px(7), px(3), px(7), px(3))
    }
    val label = text("", 12, ink, bold = true).apply {
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val extendBtn = text("+15m", 11, accent, bold = true).apply {
        background = interactiveBackground(card(tint, 10, outlined = true), radius = 10)
        minHeight = px(44)
        minimumHeight = px(44)
        gravity = Gravity.CENTER
        setPadding(px(10), px(6), px(10), px(6))
        isClickable = true
        isFocusable = true
        contentDescription = "Extend sleep timer by 15 minutes"
        setOnClickListener {
            SleepTimerSession.extendMinutes(15)
            report("Sleep timer extended by 15 minutes.", NoticeTone.INFO)
        }
    }
    val cancelBtn = text("Cancel", 11, dangerInk, bold = true).apply {
        background = interactiveBackground(
            card(dangerBg, 10, outlined = false).apply { setStroke(px(1), rose) },
            focusFill = dangerBg,
            radius = 10
        )
        minHeight = px(44)
        minimumHeight = px(44)
        gravity = Gravity.CENTER
        setPadding(px(10), px(6), px(10), px(6))
        isClickable = true
        isFocusable = true
        contentDescription = "Cancel sleep timer"
        setOnClickListener {
            SleepTimerSession.cancel(this@createSleepTimerBanner)
            report("Sleep timer cancelled.", NoticeTone.INFO)
        }
    }
    val banner = row().apply {
        background = card(if (dark) surfaceElevated else field, 14, outlined = false).apply {
            setStroke(px(1), orange)
        }
        setPadding(px(11), px(7), px(9), px(7))
        visibility = View.GONE
        contentDescription = "Active sleep timer banner"
        isClickable = true
        isFocusable = true
        setOnClickListener { showSleepTimerSheet() }
        addView(badge, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(8) })
        addView(label, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(6) })
        addView(extendBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(6) })
        addView(cancelBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    }
    val render: (SleepTimerSnapshot) -> Unit = { snap ->
        if (!snap.active) {
            banner.visibility = View.GONE
        } else {
            label.text = "${snap.tvName} · ${formatSleepCountdown(snap.remainingSeconds)}"
            banner.visibility = View.VISIBLE
        }
    }
    return banner to render
}

internal fun BridgeActivity.showSleepTimerSheet() {
    val tv = connection ?: return run {
        report("Connect a TV first.", NoticeTone.ERROR)
        connectionPicker()
    }
    val name = tvTitle() ?: tv.model
    val current = SleepTimerSession.snapshot
    var selectedMinutes = if (current.active) ((current.remainingSeconds + 59) / 60).coerceIn(1, 360) else preferences.getInt("sleep_timer_last_min", 30)
    var selectedAction = if (current.active) current.action else SleepTimerAction.fromId(preferences.getString("sleep_timer_action", null))

    showSheet("TV Sleep Timer") { popup, frame ->
        val body = column()

        if (current.active) {
            val activeCard = column().apply {
                background = card(warningBg, 16, outlined = false).apply { setStroke(px(1), orange) }
                setPadding(px(14), px(12), px(14), px(12))
                addView(text("TIMER ACTIVE · ${formatSleepCountdown(current.remainingSeconds)} REMAINING", 11, orange, bold = true).apply {
                    typeface = monoTypeface
                    letterSpacing = 0.06f
                })
                addView(text("${current.action.label} on ${current.tvName}", 13, ink, bold = true).apply {
                    setPadding(0, px(4), 0, px(10))
                })
                val actRow = column()
                val extend15Btn = button("+15 min") {
                    SleepTimerSession.extendMinutes(15)
                    popup.dismiss()
                    report("Sleep timer extended by 15 minutes.", NoticeTone.SUCCESS)
                }
                val cancelTimerBtn = button("Cancel timer") {
                    SleepTimerSession.cancel(this@showSleepTimerSheet)
                    popup.dismiss()
                    report("Sleep timer cancelled.", NoticeTone.INFO)
                }
                adaptiveGrid(actRow, listOf(extend15Btn, cancelTimerBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 340)
                addView(actRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            }
            body.addView(activeCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })
        }

        body.addView(text("DURATION PRESETS", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(8))
        })

        val presets = listOf(15, 30, 45, 60, 90, 120)
        val presetViews = mutableListOf<Pair<Int, TextView>>()
        val customInput = input("Custom minutes (1–360)").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setSingleLine()
            setText(selectedMinutes.toString())
            typeface = monoTypeface
            background = inputBackground(surfaceElevated, 14)
            setPadding(px(14), px(11), px(14), px(11))
            contentDescription = "Custom sleep timer minutes"
        }

        fun stylePresets() {
            presetViews.forEach { (mins, chip) ->
                val active = mins == selectedMinutes
                chip.setTextColor(if (active) Color.WHITE else ink)
                chip.background = interactiveBackground(
                    if (active) card(accentStrong, 12, outlined = false).apply { if (dark) setStroke(px(1), accent) }
                    else card(surfaceElevated, 12, outlined = true),
                    focusFill = if (active) accentStrong else tint,
                    radius = 12
                )
            }
        }

        val presetGridHost = column()
        val presetChips = presets.map { mins ->
            val chip = text("${mins}m", 13, ink, bold = true).apply {
                gravity = Gravity.CENTER
                minHeight = px(48)
                minimumHeight = px(48)
                setPadding(px(6), px(8), px(6), px(8))
                isClickable = true
                isFocusable = true
                contentDescription = "Set sleep timer to $mins minutes"
                setOnClickListener {
                    selectedMinutes = mins
                    customInput.setText(mins.toString())
                    stylePresets()
                }
            }
            presetViews += mins to chip
            chip
        }
        adaptiveGrid(presetGridHost, presetChips, compactCols = 2, wideCols = 3, gapDp = 8, rowGapDp = 8, compactThresholdDp = 320)
        body.addView(presetGridHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        stylePresets()

        body.addView(customInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

        body.addView(text("WHEN TIMER ENDS", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(8))
        })

        val actionCards = mutableListOf<Pair<SleepTimerAction, LinearLayout>>()
        fun styleActions() {
            actionCards.forEach { (act, cardView) ->
                val active = act == selectedAction
                cardView.background = RippleDrawable(
                    ColorStateList.valueOf(ripple),
                    card(if (active) tint else surfaceElevated, 14, outlined = !active).apply {
                        if (active) setStroke(px(2), accent)
                    },
                    null
                )
            }
        }
        for (act in SleepTimerAction.entries) {
            val rowCard = column().apply {
                setPadding(px(13), px(10), px(13), px(10))
                minimumHeight = px(54)
                isClickable = true
                isFocusable = true
                contentDescription = act.label
                addView(text(act.label, 14, ink, bold = true))
                addView(text(act.summary, 11, muted).apply { setPadding(0, px(2), 0, 0) })
                setOnClickListener {
                    selectedAction = act
                    styleActions()
                }
            }
            actionCards += act to rowCard
            body.addView(rowCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        }
        styleActions()

        attachSheetBody(frame, body)

        val btnRow = column()
        val dismissBtn = button(getString(R.string.action_cancel)) { popup.dismiss() }
        val startBtn = button(if (current.active) "Update timer" else "Start timer", emphasis = true) {
            val entered = customInput.text.toString().trim().toIntOrNull()
            if (entered == null || entered !in 1..360) {
                customInput.error = "Enter between 1 and 360 minutes."
                return@button
            }
            preferences.edit()
                .putInt("sleep_timer_last_min", entered)
                .putString("sleep_timer_action", selectedAction.id)
                .apply()
            SleepTimerSession.start(this@showSleepTimerSheet, entered, selectedAction, name, tv.address)
            popup.dismiss()
            report("Sleep timer set for $entered min (${selectedAction.label}).", NoticeTone.SUCCESS)
        }
        adaptiveGrid(btnRow, listOf(dismissBtn, startBtn), compactCols = 1, wideCols = 2, gapDp = 10, rowGapDp = 8, compactThresholdDp = 340)
        frame.addView(btnRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(4) })
    }
}
