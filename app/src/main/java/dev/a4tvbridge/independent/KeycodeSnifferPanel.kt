package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout
import java.util.UUID

internal data class CapturedRemoteEvent(
    val linuxKeyName: String,
    val androidKeyCode: Int?,
    val devicePath: String,
    val timestamp: String
) {
    val friendlyLabel: String
        get() = androidKeyCode?.let(::describeRemoteKeyCode)
            ?: linuxKeyName.removePrefix("KEY_").removePrefix("BTN_").replace('_', ' ')
                .lowercase().replaceFirstChar { it.uppercase() }
}

private val LINUX_TO_ANDROID_KEYCODE = mapOf(
    "KEY_HOME" to 3,
    "KEY_HOMEPAGE" to 3,
    "KEY_BACK" to 4,
    "KEY_ESC" to 4,
    "KEY_UP" to 19,
    "KEY_DOWN" to 20,
    "KEY_LEFT" to 21,
    "KEY_RIGHT" to 22,
    "KEY_ENTER" to 23,
    "KEY_SELECT" to 23,
    "KEY_OK" to 23,
    "KEY_DPAD_CENTER" to 23,
    "KEY_VOLUMEUP" to 24,
    "KEY_VOLUMEDOWN" to 25,
    "KEY_POWER" to 26,
    "KEY_MENU" to 82,
    "KEY_SEARCH" to 84,
    "KEY_PLAYPAUSE" to 85,
    "KEY_NEXTSONG" to 87,
    "KEY_PREVIOUSSONG" to 88,
    "KEY_REWIND" to 89,
    "KEY_FASTFORWARD" to 90,
    "KEY_MUTE" to 164,
    "KEY_SUBTITLE" to 175,
    "KEY_TV" to 170,
    "KEY_TV2" to 178,
    "KEY_AUDIO" to 222,
    "KEY_SLEEP" to 223,
    "KEY_WAKEUP" to 224,
    "KEY_RED" to 183,
    "KEY_GREEN" to 184,
    "KEY_YELLOW" to 185,
    "KEY_BLUE" to 186,
    "KEY_PROG1" to 183,
    "KEY_PROG2" to 184,
    "KEY_PROG3" to 185,
    "KEY_PROG4" to 186
)

internal fun parseGeteventKeyPresses(raw: String): List<CapturedRemoteEvent> {
    val events = mutableListOf<CapturedRemoteEvent>()
    // Example: [   123.456789] /dev/input/event2: EV_KEY       KEY_VOLUMEUP         DOWN
    val lineRegex = Regex("""(?:\[\s*([0-9.]+)]\s+)?(/dev/input/\S+):\s+EV_KEY\s+(KEY_[A-Z0-9_]+|BTN_[A-Z0-9_]+|[0-9a-fA-F]{4})\s+DOWN""", RegexOption.IGNORE_CASE)
    for (line in raw.lineSequence()) {
        val m = lineRegex.find(line.trim()) ?: continue
        val ts = m.groupValues[1].ifBlank { "live" }
        val dev = m.groupValues[2].substringAfterLast('/')
        val keyName = m.groupValues[3].uppercase()
        val androidCode = LINUX_TO_ANDROID_KEYCODE[keyName]
        events += CapturedRemoteEvent(keyName, androidCode, dev, ts)
    }
    return events
}

internal fun BridgeActivity.keycodeSnifferPage() {
    val tv = connection ?: return
    val owner = content
    pageHeader(
        "Physical Remote Button Inspector",
        "Press any button on your physical TV remote (including Netflix/Prime/Disney+ keys) to capture its live keycode"
    )

    val capturedEvents = mutableListOf<CapturedRemoteEvent>()
    var listening = false

    val heroCard = outlinedCard(field, radius = 18, stroke = 1)
    val heroTitle = text("Ready to Listen (6-Second Capture)", 17, bold = true)
    val heroSub = text("Tap \"Listen for Remote Keys\", then press buttons on your physical TV remote within 6 seconds.", 13, muted).apply {
        setPadding(0, px(4), 0, 0)
        setLineSpacing(px(2).toFloat(), 1f)
    }
    val listenBtn = button("Listen for Physical Remote Keys (6s)", emphasis = true) {}
    heroCard.addView(heroTitle)
    heroCard.addView(heroSub)
    heroCard.addView(listenBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(50)).apply { topMargin = px(12) })
    content.addView(heroCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    // Quick Keycode Tester
    content.addView(sectionLabel("Test any Android keycode"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
    val testRow = row()
    val codeInput = input("Keycode (e.g. 178, 175, 222)").apply {
        setSingleLine()
        inputType = android.text.InputType.TYPE_CLASS_NUMBER
        setPadding(px(14), px(11), px(14), px(11))
    }
    testRow.addView(codeInput, LinearLayout.LayoutParams(0, px(48), 1.3f))
    testRow.addView(button("Send Key") {
        val code = codeInput.text.toString().trim().toIntOrNull()
        if (code == null || code !in 1..300) {
            codeInput.error = "Enter 1–300"
            return@button
        }
        sendKey(code)
        report("Sent keycode $code (${describeRemoteKeyCode(code)}) to TV.", NoticeTone.SUCCESS)
    }, LinearLayout.LayoutParams(0, px(48), 0.8f).apply { marginStart = px(8) })
    content.addView(testRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    content.addView(sectionLabel("Captured button presses"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
    val listHost = column()
    content.addView(listHost)

    fun renderEvents() {
        listHost.removeAllViews()
        if (capturedEvents.isEmpty()) {
            listHost.addView(text("No physical remote presses captured yet. Tap Listen above and press any button on your TV remote.", 13, muted).apply {
                background = card(field, 16, outlined = true)
                setPadding(px(14), px(14), px(14), px(14))
            })
            return
        }
        capturedEvents.take(25).forEach { ev ->
            val r = row().apply {
                background = card(field, 16, outlined = true)
                minimumHeight = px(58)
                setPadding(px(12), px(10), px(12), px(10))
            }
            val col = column().apply {
                addView(text(ev.friendlyLabel, 14, bold = true))
                val meta = buildString {
                    append(ev.linuxKeyName)
                    ev.androidKeyCode?.let { append(" · Android #$it") }
                    append(" · ${ev.devicePath}")
                }
                addView(text(meta, 11, accent).apply {
                    typeface = monoTypeface
                    setPadding(0, px(2), 0, 0)
                })
            }
            r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
            if (ev.androidKeyCode != null) {
                r.addView(text("Test", 11, ink, bold = true).apply {
                    background = interactiveBackground(card(surfaceElevated, 9, outlined = true), radius = 9)
                    minHeight = px(38)
                    minimumHeight = px(38)
                    gravity = Gravity.CENTER
                    setPadding(px(10), px(4), px(10), px(4))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        sendKey(ev.androidKeyCode)
                        report("Sent ${ev.friendlyLabel} (Key ${ev.androidKeyCode}).", NoticeTone.SUCCESS)
                    }
                }, LinearLayout.LayoutParams(BridgeActivity.WRAP, px(38)).apply { marginEnd = px(6) })
                r.addView(text("+Macro", 11, Color.WHITE, bold = true).apply {
                    background = interactiveBackground(card(accentStrong, 9, false), radius = 9)
                    minHeight = px(38)
                    minimumHeight = px(38)
                    gravity = Gravity.CENTER
                    setPadding(px(10), px(4), px(10), px(4))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        val macro = TvRoutine(
                            id = "key_${UUID.randomUUID().toString().take(8)}",
                            name = ev.friendlyLabel,
                            subtitle = "Captured from ${ev.linuxKeyName} (Key ${ev.androidKeyCode})",
                            steps = listOf(RoutineStep(RoutineStepType.SEND_KEY, ev.androidKeyCode.toString())),
                            builtIn = false
                        )
                        saveTvRoutines(loadTvRoutines() + macro)
                        report("Saved \"${ev.friendlyLabel}\" to TV Routines & Remote Macro Bar.", NoticeTone.SUCCESS)
                    }
                }, LinearLayout.LayoutParams(BridgeActivity.WRAP, px(38)))
            }
            listHost.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        }
    }

    listenBtn.setOnClickListener {
        if (listening) return@setOnClickListener
        listening = true
        heroTitle.text = "Listening on ${tvTitle() ?: tv.model}…"
        heroSub.text = "Press buttons on your physical TV remote right now (capturing for 6 seconds)."
        listenBtn.isEnabled = false
        listenBtn.text = "Capturing Live Input…"
        tvTask({
            capturePhysicalRemoteKeys(seconds = 6)
        }) { found ->
            if (content !== owner) return@tvTask
            listening = false
            listenBtn.isEnabled = true
            listenBtn.text = "Listen for Physical Remote Keys (6s)"
            if (found.isEmpty()) {
                heroTitle.text = "No Key Events Received"
                heroSub.text = "Try pressing physical remote keys during the 6-second window. Some TV kernels restrict /dev/input reads."
            } else {
                heroTitle.text = "Captured ${found.size} Button Press(es)"
                heroSub.text = "Tap Test to replay a key or +Macro to add it as a 1-tap shortcut."
                capturedEvents.addAll(0, found.reversed())
            }
            renderEvents()
        }
    }

    renderEvents()
}
