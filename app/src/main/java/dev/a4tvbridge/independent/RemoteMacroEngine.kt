package dev.a4tvbridge.independent

import android.graphics.Color
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import java.util.UUID
import kotlin.math.roundToLong

internal fun describeRemoteKeyCode(code: Int): String = when (code) {
    3 -> "Home"
    4 -> "Back"
    in 7..16 -> "Digit ${code - 7}"
    19 -> "D-Pad Up"
    20 -> "D-Pad Down"
    21 -> "D-Pad Left"
    22 -> "D-Pad Right"
    23 -> "OK / Select"
    24 -> "Volume Up"
    25 -> "Volume Down"
    26 -> "Power"
    66 -> "Enter"
    69 -> "Sub-Channel (−)"
    82 -> "Menu"
    84 -> "TV Search"
    85 -> "Play / Pause"
    87 -> "Next Track"
    88 -> "Previous Track"
    89 -> "Rewind (−10s)"
    90 -> "Fast Forward (+10s)"
    96 -> "Gamepad A"
    97 -> "Gamepad B"
    99 -> "Gamepad X"
    100 -> "Gamepad Y"
    102 -> "Gamepad L1"
    103 -> "Gamepad R1"
    104 -> "Gamepad L2"
    105 -> "Gamepad R2"
    106 -> "Gamepad L3"
    107 -> "Gamepad R3"
    108 -> "Gamepad Start"
    109 -> "Gamepad Select"
    110 -> "Gamepad Guide"
    126 -> "Play Media"
    127 -> "Pause Media"
    164 -> "Mute"
    165 -> "Channel Info"
    166 -> "Channel Up"
    167 -> "Channel Down"
    170 -> "Live TV"
    171 -> "Picture-in-Picture"
    172 -> "TV Guide / EPG"
    175 -> "CC / Subtitles"
    178 -> "HDMI / TV Input"
    183 -> "Red Button"
    184 -> "Green Button"
    185 -> "Yellow Button"
    186 -> "Blue Button"
    222 -> "Audio Track"
    223 -> "Sleep"
    224 -> "Wake Up"
    229 -> "Last Channel"
    else -> "Key $code"
}

internal class RemoteMacroRecorder {
    var isRecording: Boolean = false
        private set
    private val recorded = mutableListOf<RoutineStep>()
    private var lastEventAtMs: Long = 0L

    val stepCount: Int get() = recorded.size
    val steps: List<RoutineStep> get() = recorded.toList()

    fun start(nowMs: Long = SystemClock.elapsedRealtime()) {
        recorded.clear()
        lastEventAtMs = nowMs
        isRecording = true
    }

    fun recordKey(keyCode: Int, nowMs: Long = SystemClock.elapsedRealtime()) {
        if (!isRecording) return
        val codeStr = keyCode.toString()
        val gapMs = if (recorded.isEmpty()) 0L else (nowMs - lastEventAtMs).coerceAtLeast(0L)
        lastEventAtMs = nowMs

        if (recorded.isNotEmpty() && gapMs < 550L) {
            val prev = recorded.last()
            if (prev.type == RoutineStepType.SEND_KEY && prev.value == codeStr && prev.repeatCount < 15) {
                recorded[recorded.lastIndex] = prev.copy(repeatCount = prev.repeatCount + 1)
                return
            }
        }
        if (recorded.isNotEmpty() && gapMs >= 600L) {
            val quantized = (((gapMs / 250.0).roundToLong()) * 250L).coerceIn(500L, 5000L)
            recorded += RoutineStep(RoutineStepType.DELAY_MS, quantized.toString())
        }
        recorded += RoutineStep(RoutineStepType.SEND_KEY, codeStr)
    }

    fun recordLaunchApp(packageName: String, nowMs: Long = SystemClock.elapsedRealtime()) {
        if (!isRecording) return
        val gapMs = if (recorded.isEmpty()) 0L else (nowMs - lastEventAtMs).coerceAtLeast(0L)
        lastEventAtMs = nowMs
        if (recorded.isNotEmpty() && gapMs >= 600L) {
            val quantized = (((gapMs / 250.0).roundToLong()) * 250L).coerceIn(500L, 5000L)
            recorded += RoutineStep(RoutineStepType.DELAY_MS, quantized.toString())
        }
        recorded += RoutineStep(RoutineStepType.LAUNCH_APP, packageName)
    }

    fun stop(): List<RoutineStep> {
        isRecording = false
        return recorded.toList()
    }

    fun cancel() {
        isRecording = false
        recorded.clear()
    }

    companion object {
        fun stripDelays(steps: List<RoutineStep>): List<RoutineStep> =
            steps.filter { it.type != RoutineStepType.DELAY_MS }
    }
}

internal fun BridgeActivity.showSaveRecordedMacroSheet(
    recordedSteps: List<RoutineStep>,
    onSaved: () -> Unit
) {
    if (recordedSteps.isEmpty()) {
        report("No remote presses were recorded.", NoticeTone.INFO)
        return
    }
    showSheet("Save Recorded Macro", icon = Mark.SPARK) { popup, frame ->
        val body = column()
        var keepDelays = true
        val hasDelays = recordedSteps.any { it.type == RoutineStepType.DELAY_MS }

        body.addView(text("MACRO NAME", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(5))
        })
        val nameInput = input("e.g. Open Netflix & Play, Switch Audio").apply {
            setSingleLine()
            setText("Remote Macro ${loadTvRoutines().count { !it.builtIn } + 1}")
            setSelection(text.length)
            setPadding(px(14), px(12), px(14), px(12))
        }
        body.addView(nameInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

        val previewHost = column()
        fun currentSteps(): List<RoutineStep> =
            if (keepDelays) recordedSteps else RemoteMacroRecorder.stripDelays(recordedSteps)

        fun renderPreview() {
            previewHost.removeAllViews()
            val active = currentSteps()
            active.forEachIndexed { idx, step ->
                val line = row().apply {
                    background = card(surfaceElevated, 11, outlined = true)
                    setPadding(px(12), px(8), px(12), px(8))
                    addView(text("${idx + 1}. ${step.describe()}", 12, ink, bold = true).apply {
                        typeface = monoTypeface
                    })
                }
                previewHost.addView(line, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
            }
        }

        if (hasDelays) {
            val delayToggle = row().apply {
                minimumHeight = px(48)
                setPadding(px(12), px(8), px(12), px(8))
                isClickable = true
                isFocusable = true
            }
            val delayLabel = text("Keep natural pause delays", 13, ink, bold = true)
            val delayPill = text("On", 11, Color.WHITE, bold = true).apply {
                setPadding(px(10), px(5), px(10), px(5))
            }
            fun syncDelayToggle() {
                delayToggle.background = interactiveBackground(
                    card(if (keepDelays) tint else surfaceElevated, 12, outlined = !keepDelays).apply {
                        if (keepDelays) setStroke(px(1), accent)
                    },
                    radius = 12
                )
                delayPill.text = if (keepDelays) "On" else "Off"
                delayPill.setTextColor(if (keepDelays) Color.WHITE else muted)
                delayPill.background = if (keepDelays) rounded(accentStrong, 9) else card(field, 9, outlined = true)
                renderPreview()
            }
            delayToggle.addView(delayLabel, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            delayToggle.addView(delayPill)
            delayToggle.setOnClickListener {
                keepDelays = !keepDelays
                syncDelayToggle()
            }
            syncDelayToggle()
            body.addView(delayToggle, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
        } else {
            renderPreview()
        }

        body.addView(text("RECORDED SEQUENCE", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(6))
        })
        body.addView(previewHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
        attachSheetBody(frame, body)

        val footer = column()
        val testRunBtn = button("Test Run") {
            val previewRoutine = TvRoutine(
                id = "preview",
                name = nameInput.text.toString().trim().ifBlank { "Macro Preview" },
                subtitle = "",
                steps = currentSteps()
            )
            runTvRoutine(previewRoutine)
        }
        val saveMacroBtn = button("Save Macro", emphasis = true) {
            val macroName = nameInput.text.toString().trim().take(36)
            if (macroName.isBlank()) {
                nameInput.error = "Enter a name for this macro."
                return@button
            }
            val finalSteps = currentSteps()
            if (finalSteps.isEmpty()) {
                report("No steps to save.", NoticeTone.ERROR)
                return@button
            }
            val saved = TvRoutine(
                id = "macro_${UUID.randomUUID().toString().take(8)}",
                name = macroName,
                subtitle = finalSteps.joinToString(" → ") { it.describe() },
                steps = finalSteps,
                builtIn = false
            )
            saveTvRoutines(loadTvRoutines() + saved)
            popup.dismiss()
            report("Saved macro \"$macroName\" (${finalSteps.size} steps).", NoticeTone.SUCCESS)
            onSaved()
        }
        adaptiveGrid(footer, listOf(testRunBtn, saveMacroBtn), compactCols = 1, wideCols = 2, gapDp = 10, rowGapDp = 8, compactThresholdDp = 340)
        frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
    }
}

internal data class RemoteMacroBarHandle(
    val root: LinearLayout,
    val syncRecordingUi: () -> Unit
)

internal fun BridgeActivity.createRemoteMacroBar(
    recorder: RemoteMacroRecorder,
    onSaved: () -> Unit
): RemoteMacroBarHandle {
    val container = column()

    val headerRow = row()
    headerRow.addView(
        text("REMOTE MACRO ENGINE", 11, dim, bold = true).apply {
            letterSpacing = 0.08f
            isSingleLine = true
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        },
        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(6) }
    )

    val recDot = View(this).apply { background = rounded(rose, 8) }
    val recLabel = text("Rec Macro", 11, rose, bold = true).apply {
        isSingleLine = true
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val recBtn = row().apply {
        gravity = Gravity.CENTER
        minimumHeight = px(44)
        setPadding(px(11), px(6), px(11), px(6))
        isClickable = true
        isFocusable = true
        contentDescription = "Record a live remote macro sequence"
        addView(recDot, LinearLayout.LayoutParams(px(8), px(8)).apply { marginEnd = px(6) })
        addView(recLabel)
    }

    val manageBtn = textButton("All ›", "Manage all TV routines & macros") {
        show(Panel.ROUTINES)
    }.apply {
        textSize = 12f
        minHeight = px(44)
        minimumHeight = px(44)
        setPadding(px(8), px(6), px(4), px(6))
    }

    headerRow.addView(recBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    headerRow.addView(manageBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginStart = px(4) })
    container.addView(headerRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

    val recordingBanner = text("", 12, dangerInk, bold = true).apply {
        background = card(dangerBg, 12, outlined = false).apply { setStroke(px(1), rose) }
        setPadding(px(12), px(8), px(12), px(8))
        visibility = View.GONE
    }
    container.addView(recordingBanner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

    fun syncUi() {
        if (recorder.isRecording) {
            recBtn.background = interactiveBackground(
                card(rose, 11, outlined = false),
                focusFill = rose,
                radius = 11
            )
            recDot.background = rounded(Color.WHITE, 2)
            recLabel.text = "Stop (${recorder.stepCount})"
            recLabel.setTextColor(Color.WHITE)
            recBtn.contentDescription = "Stop recording macro and save"
            recordingBanner.visibility = View.VISIBLE
            recordingBanner.text = if (recorder.stepCount == 0) {
                "Recording macro… Press D-Pad, Back, Home, Volume, Media, or pinned apps above."
            } else {
                val tail = recorder.steps.takeLast(3).joinToString(" → ") { it.describe() }
                "Recording (${recorder.stepCount} steps): $tail"
            }
        } else {
            recBtn.background = interactiveBackground(
                card(dangerBg, 11, outlined = false).apply { setStroke(px(1), rose) },
                focusFill = dangerBg,
                radius = 11
            )
            recDot.background = rounded(rose, 8)
            recLabel.text = "Rec Macro"
            recLabel.setTextColor(dangerInk)
            recBtn.contentDescription = "Record a live remote macro sequence"
            recordingBanner.visibility = View.GONE
        }
    }

    recBtn.setOnClickListener {
        if (!recorder.isRecording) {
            recorder.start()
            syncUi()
            report("Macro recording started. Press TV keys to record.", NoticeTone.INFO)
        } else {
            val captured = recorder.stop()
            syncUi()
            if (captured.isEmpty()) {
                report("Macro recording cancelled (no keys pressed).", NoticeTone.INFO)
            } else {
                showSaveRecordedMacroSheet(captured, onSaved)
            }
        }
    }

    val routines = loadTvRoutines()
    val strip = row()
    routines.take(8).forEachIndexed { idx, routine ->
        val chip = row().apply {
            background = interactiveBackground(card(field, 13, outlined = true), radius = 13)
            minimumHeight = px(44)
            setPadding(px(11), px(8), px(12), px(8))
            isClickable = true
            isFocusable = true
            contentDescription = "Run macro ${routine.name}"
            addView(Glyph(this@createRemoteMacroBar, Mark.SPARK, purple, 15),
                LinearLayout.LayoutParams(px(17), px(17)).apply { marginEnd = px(6) })
            addView(text(routine.name, 12, ink, bold = true).apply {
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            setOnClickListener { runTvRoutine(routine) }
        }
        strip.addView(chip, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
            if (idx > 0) marginStart = px(7)
        })
    }
    container.addView(HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(strip)
    }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    syncUi()
    return RemoteMacroBarHandle(container, ::syncUi)
}
