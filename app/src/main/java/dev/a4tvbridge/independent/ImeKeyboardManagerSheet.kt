package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class TvImeItem(
    val imeId: String,
    val packageName: String,
    val isActive: Boolean
) {
    val label: String
        get() = when {
            packageName.contains("gboard", true) || packageName.contains("inputmethod.latin", true) -> "Gboard (Google Keyboard)"
            packageName.contains("leanback", true) -> "Android TV Leanback Keyboard"
            packageName.contains("adbkeyboard", true) || imeId.contains("AdbIME", true) -> "ADB Silent / Virtual Keyboard"
            packageName.contains("amazon", true) -> "Fire TV Keyboard"
            else -> displayName(packageName)
        }
}

internal data class TvImeState(
    val activeImeId: String,
    val hideSoftKeyboardWithHardware: Boolean,
    val availableImes: List<TvImeItem>
)

internal fun parseTvImeState(rawOutput: String): TvImeState {
    var section = ""
    var active = ""
    var showWithHard = 1
    val ids = linkedSetOf<String>()

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when (line) {
            "__active_ime" -> { section = "active"; continue }
            "__show_hard" -> { section = "hard"; continue }
            "__ime_list" -> { section = "list"; continue }
        }
        if (line.isEmpty() || line == "null") continue

        when (section) {
            "active" -> if (active.isEmpty()) active = line
            "hard" -> showWithHard = line.toIntOrNull() ?: 1
            "list" -> {
                if (line.contains('/') && !line.contains(' ')) {
                    ids.add(line)
                }
            }
        }
    }
    if (active.isNotEmpty()) ids.add(active)

    val items = ids.map { id ->
        TvImeItem(
            imeId = id,
            packageName = id.substringBefore('/'),
            isActive = id == active
        )
    }.sortedByDescending { it.isActive }

    return TvImeState(
        activeImeId = active,
        hideSoftKeyboardWithHardware = showWithHard == 0,
        availableImes = items
    )
}

internal fun TvConnection.readTvImeState(): TvImeState {
    val raw = command("""
        echo "__active_ime"
        settings get secure default_input_method 2>/dev/null || true
        echo "__show_hard"
        settings get secure show_ime_with_hard_keyboard 2>/dev/null || echo 1
        echo "__ime_list"
        ime list -a -s 2>/dev/null || ime list -s 2>/dev/null || true
    """.trimIndent()).text
    return parseTvImeState(raw)
}

internal fun TvConnection.setHideOnScreenKeyboardWithHardware(hide: Boolean) {
    val value = if (hide) "0" else "1"
    command("settings put secure show_ime_with_hard_keyboard $value 2>/dev/null || true")
}

internal fun TvConnection.switchTvIme(imeId: String) {
    require(imeId.contains('/') && imeId.matches(Regex("[A-Za-z0-9._/$]+"))) {
        "Invalid IME identifier."
    }
    command("""
        ime enable ${shellText(imeId)} 2>/dev/null || true
        ime set ${shellText(imeId)} 2>/dev/null || true
    """.trimIndent())
}

internal fun TvConnection.dismissTvSoftKeyboardNow() {
    command("""
        input keyevent 111 2>/dev/null || true
        service call input_method 2 2>/dev/null || true
    """.trimIndent())
}

internal fun BridgeActivity.showImeKeyboardManagerSheet() {
    showSheet("TV Virtual Keyboard (IME) & Auto-Hide") { popup, frame ->
        val body = column()
        val host = column()
        host.addView(text("Reading installed TV keyboards & IME settings…", 13, muted).apply {
            setPadding(px(4), px(6), px(4), px(6))
        })
        body.addView(host)

        fun loadIme() {
            tvTask({ readTvImeState() }) { state ->
                if (!popup.isShowing) return@tvTask
                host.removeAllViews()

                // 1. Instant Dismiss + Auto-Hide Toggle Card
                val hero = outlinedCard(field, radius = 18, stroke = 1)
                hero.addView(text("Eliminate Giant On-Screen TV Keyboards", 15, bold = true))
                hero.addView(text(
                    "Hide Gboard / Leanback IME when using a Bluetooth keyboard or typing from A4 TV Bridge, or dismiss a stuck keyboard instantly.",
                    12,
                    muted
                ).apply { setPadding(0, px(3), 0, px(10)) })

                hero.addView(button("Dismiss On-Screen Keyboard Now", emphasis = true) {
                    tvTask({ dismissTvSoftKeyboardNow() }) {
                        report("Dismissed on-screen TV keyboard.", NoticeTone.SUCCESS)
                    }
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

                val hideOn = state.hideSoftKeyboardWithHardware
                hero.addView(button(
                    if (hideOn) "✓ Auto-Hide On-Screen Keyboard: ON (Tap to Disable)"
                    else "Enable Auto-Hide On-Screen Keyboard (Hardware/BT)"
                ) {
                    val next = !hideOn
                    tvTask({ setHideOnScreenKeyboardWithHardware(next) }) {
                        report(
                            if (next) "TV will now hide the virtual keyboard when a hardware/BT keyboard is active."
                            else "Restored default virtual keyboard visibility.",
                            NoticeTone.SUCCESS
                        )
                        loadIme()
                    }
                })
                host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(14)
                })

                // 2. Installed IME List
                host.addView(sectionLabel("Installed TV Keyboards (${state.availableImes.size})"),
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

                for (ime in state.availableImes) {
                    val card = outlinedCard(if (ime.isActive) greenBg else field, radius = 14, stroke = 1)
                    val r = row().apply { gravity = Gravity.CENTER_VERTICAL }
                    val col = column().apply {
                        addView(text(ime.label, 14, ink, bold = true))
                        addView(text(ime.imeId, 11, if (ime.isActive) successInk else muted).apply {
                            typeface = monoTypeface
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    r.addView(button(if (ime.isActive) "Active" else "Use", emphasis = !ime.isActive) {
                        tvTask({ switchTvIme(ime.imeId) }) {
                            report("Switched TV keyboard to ${ime.label}.", NoticeTone.SUCCESS)
                            loadIme()
                        }
                    })
                    card.addView(r)
                    host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
            }
        }

        attachSheetBody(frame, body)
        frame.addView(button("Close") { popup.dismiss() },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
        loadIme()
    }
}
