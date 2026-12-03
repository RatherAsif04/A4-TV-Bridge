package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.widget.LinearLayout

/**
 * Converts a channel string like "501" or "12-1" into sequential Android keycodes
 * followed by KEYCODE_ENTER (66) so IPTV, Live Channels, and OTA tuners tune immediately.
 */
internal fun buildChannelDigitKeyCodes(channelInput: String): List<Int> {
    val clean = channelInput.trim()
    if (clean.isEmpty()) return emptyList()
    val codes = mutableListOf<Int>()
    for (ch in clean) {
        when (ch) {
            in '0'..'9' -> codes += (7 + (ch - '0')) // KEYCODE_0 = 7 .. KEYCODE_9 = 16
            '-', '.' -> codes += 69 // KEYCODE_MINUS / sub-channel separator
        }
    }
    if (codes.isNotEmpty()) {
        codes += 66 // KEYCODE_ENTER
    }
    return codes
}

internal fun BridgeActivity.showVirtualGamepadSheet(onSendKey: ((Int) -> Unit)? = null) {
    val dispatch: (Int) -> Unit = onSendKey ?: { code -> sendKey(code) }
    showSheet("Virtual Gamepad Controller", icon = Mark.GAMEPAD) { _, frame ->
        val body = column()
        body.addView(text(
            "Designed for Moonlight, Steam Link, RetroArch & Android TV games. Every button emits standard gamepad keycodes with tactile feedback.",
            12,
            muted
        ).apply { setPadding(0, 0, 0, px(10)) })

        fun padBtn(
            label: String,
            desc: String,
            keyCode: Int,
            fillColor: Int = surfaceElevated,
            textColor: Int = ink,
            strokeColor: Int = edge,
            heightDp: Int = 48,
            fontSizeSp: Float = 14f
        ) = text(label, fontSizeSp.toInt(), textColor, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = px(heightDp)
            minimumHeight = px(heightDp)
            background = interactiveBackground(
                card(fillColor, 14, outlined = false).apply { setStroke(px(1), strokeColor) },
                radius = 14
            )
            isClickable = true
            isFocusable = true
            contentDescription = desc
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                dispatch(keyCode)
            }
        }

        // 1. Shoulder Triggers Row: L2 | L1 | R1 | R2
        val triggerRow = row()
        val triggers = listOf(
            Triple("L2", "Left Trigger L2", 104),
            Triple("L1", "Left Bumper L1", 102),
            Triple("R1", "Right Bumper R1", 103),
            Triple("R2", "Right Trigger R2", 105)
        )
        triggers.forEachIndexed { idx, (lbl, desc, code) ->
            triggerRow.addView(
                padBtn(lbl, desc, code, fillColor = tint, textColor = accent, strokeColor = accent, heightDp = 44, fontSizeSp = 13f),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { if (idx > 0) marginStart = px(7) }
            )
        }
        body.addView(triggerRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

        // 2. Center System Row: Select | Guide/Mode | Start
        val sysRow = row()
        val sysButtons = listOf(
            Triple("Select", "Gamepad Select", 109),
            Triple("Guide", "Gamepad Mode / Guide", 110),
            Triple("Start", "Gamepad Start", 108)
        )
        sysButtons.forEachIndexed { idx, (lbl, desc, code) ->
            sysRow.addView(
                padBtn(lbl, desc, code, heightDp = 40, fontSizeSp = 12f),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { if (idx > 0) marginStart = px(8) }
            )
        }
        body.addView(sysRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

        // 3. Dual Cluster: Left D-Pad + Right A/B/X/Y Diamond
        val clusterRow = row()

        // Left D-Pad card
        val dpadCard = outlinedCard(field, radius = 18, stroke = 1).apply {
            setPadding(px(10), px(10), px(10), px(10))
        }
        dpadCard.addView(text("D-PAD", 10, dim, bold = true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.08f
            setPadding(0, 0, 0, px(6))
        })
        val dpadTop = row().apply {
            gravity = Gravity.CENTER
            addView(android.view.View(this@showVirtualGamepadSheet), LinearLayout.LayoutParams(0, 1, 0.9f))
            addView(padBtn("▲", "D-Pad Up", 19, heightDp = 50, fontSizeSp = 17f),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.1f))
            addView(android.view.View(this@showVirtualGamepadSheet), LinearLayout.LayoutParams(0, 1, 0.9f))
        }
        val dpadMid = row().apply {
            gravity = Gravity.CENTER
            addView(padBtn("◄", "D-Pad Left", 21, heightDp = 50, fontSizeSp = 17f),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            addView(padBtn("L3", "Left Thumbstick Click L3", 106, heightDp = 50, fontSizeSp = 12f),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 0.9f).apply { marginStart = px(5); marginEnd = px(5) })
            addView(padBtn("►", "D-Pad Right", 22, heightDp = 50, fontSizeSp = 17f),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        }
        val dpadBot = row().apply {
            gravity = Gravity.CENTER
            addView(android.view.View(this@showVirtualGamepadSheet), LinearLayout.LayoutParams(0, 1, 0.9f))
            addView(padBtn("▼", "D-Pad Down", 20, heightDp = 50, fontSizeSp = 17f),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.1f))
            addView(android.view.View(this@showVirtualGamepadSheet), LinearLayout.LayoutParams(0, 1, 0.9f))
        }
        dpadCard.addView(dpadTop, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(5) })
        dpadCard.addView(dpadMid, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(5) })
        dpadCard.addView(dpadBot, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        // Right A/B/X/Y card
        val abxyCard = outlinedCard(field, radius = 18, stroke = 1).apply {
            setPadding(px(10), px(10), px(10), px(10))
        }
        abxyCard.addView(text("ACTION (A/B/X/Y)", 10, dim, bold = true).apply {
            gravity = Gravity.CENTER
            letterSpacing = 0.08f
            setPadding(0, 0, 0, px(6))
        })
        val abxyTop = row().apply {
            gravity = Gravity.CENTER
            addView(android.view.View(this@showVirtualGamepadSheet), LinearLayout.LayoutParams(0, 1, 0.9f))
            addView(padBtn("Y", "Button Y", 100, fillColor = warningBg, textColor = orange, strokeColor = orange, heightDp = 50, fontSizeSp = 16f),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.1f))
            addView(android.view.View(this@showVirtualGamepadSheet), LinearLayout.LayoutParams(0, 1, 0.9f))
        }
        val abxyMid = row().apply {
            gravity = Gravity.CENTER
            addView(padBtn("X", "Button X", 99, fillColor = tint, textColor = accent, strokeColor = accent, heightDp = 50, fontSizeSp = 16f),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            addView(padBtn("R3", "Right Thumbstick Click R3", 107, heightDp = 50, fontSizeSp = 12f),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 0.9f).apply { marginStart = px(5); marginEnd = px(5) })
            addView(padBtn("B", "Button B", 97, fillColor = dangerBg, textColor = dangerInk, strokeColor = rose, heightDp = 50, fontSizeSp = 16f),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        }
        val abxyBot = row().apply {
            gravity = Gravity.CENTER
            addView(android.view.View(this@showVirtualGamepadSheet), LinearLayout.LayoutParams(0, 1, 0.9f))
            addView(padBtn("A", "Button A", 96, fillColor = greenBg, textColor = successInk, strokeColor = greenStroke, heightDp = 50, fontSizeSp = 16f),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.1f))
            addView(android.view.View(this@showVirtualGamepadSheet), LinearLayout.LayoutParams(0, 1, 0.9f))
        }
        abxyCard.addView(abxyTop, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(5) })
        abxyCard.addView(abxyMid, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(5) })
        abxyCard.addView(abxyBot, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        val narrowGamepad = resources.configuration.screenWidthDp < 350
        if (narrowGamepad) {
            clusterRow.orientation = LinearLayout.VERTICAL
            clusterRow.addView(dpadCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
            clusterRow.addView(abxyCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        } else {
            clusterRow.addView(dpadCard, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            clusterRow.addView(abxyCard, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(10) })
        }
        body.addView(clusterRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        attachSheetBody(frame, body)
    }
}

internal fun BridgeActivity.showChannelZapperSheet(onSendKey: ((Int) -> Unit)? = null) {
    val dispatch: (Int) -> Unit = onSendKey ?: { code -> sendKey(code) }
    showSheet("TV Channels, Tuner & IPTV Keypad", icon = Mark.TV) { _, frame ->
        val body = column()

        // 1. Direct Channel Number Input Bar
        val directRow = row()
        val chInput = input("Channel number (e.g. 501 or 12-1)").apply {
            setSingleLine()
            setPadding(px(12), px(10), px(12), px(10))
        }
        val tuneBtn = button("Tune", emphasis = true) {
            val codes = buildChannelDigitKeyCodes(chInput.text.toString())
            if (codes.isEmpty()) {
                chInput.error = "Enter channel digits"
                return@button
            }
            val label = chInput.text.toString().trim()
            chInput.setText("")
            tvTask({
                for (code in codes) {
                    key(code)
                    Thread.sleep(90)
                }
            }) {
                report("Tuned to channel $label on TV.", NoticeTone.SUCCESS)
            }
        }
        directRow.addView(chInput.apply {
            minHeight = px(48)
            minimumHeight = px(48)
        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        directRow.addView(tuneBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginStart = px(8) })
        body.addView(directRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

        fun zapBtn(
            label: String,
            desc: String,
            keyCode: Int,
            fill: Int = field,
            inkColor: Int = ink,
            stroke: Int = edge,
            heightDp: Int = 48
        ) = text(label, 14, inkColor, bold = true).apply {
            gravity = Gravity.CENTER
            minHeight = px(heightDp)
            minimumHeight = px(heightDp)
            setPadding(px(6), px(6), px(6), px(6))
            background = interactiveBackground(
                card(fill, 13, outlined = false).apply { setStroke(px(1), stroke) },
                radius = 13
            )
            isClickable = true
            isFocusable = true
            contentDescription = desc
            setOnClickListener {
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                dispatch(keyCode)
            }
        }

        // 2. Live Tuner Strip: CH − | Guide / EPG | Info | CH +
        val tunerRow = row()
        val tunerItems = listOf(
            Triple("CH −", "Channel Down", 167),
            Triple("Guide", "TV Program Guide / EPG", 172),
            Triple("Info", "Channel & Program Info", 165),
            Triple("CH +", "Channel Up", 166)
        )
        tunerItems.forEachIndexed { idx, (lbl, desc, code) ->
            val highlight = idx == 0 || idx == 3
            tunerRow.addView(
                zapBtn(
                    lbl,
                    desc,
                    code,
                    fill = if (highlight) tint else surfaceElevated,
                    inkColor = if (highlight) accent else ink,
                    stroke = if (highlight) accent else edge,
                    heightDp = 46
                ),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { if (idx > 0) marginStart = px(6) }
            )
        }
        body.addView(tunerRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

        // 3. 3x4 Numeric Keypad (1-9, -/., 0, Last CH)
        val numRows = listOf(
            listOf(Triple("1", "Digit 1", 8), Triple("2", "Digit 2", 9), Triple("3", "Digit 3", 10)),
            listOf(Triple("4", "Digit 4", 11), Triple("5", "Digit 5", 12), Triple("6", "Digit 6", 13)),
            listOf(Triple("7", "Digit 7", 14), Triple("8", "Digit 8", 15), Triple("9", "Digit 9", 16)),
            listOf(Triple("− / .", "Sub-channel separator", 69), Triple("0", "Digit 0", 7), Triple("Last CH", "Previous / Last Channel", 229))
        )
        for (rowSpec in numRows) {
            val r = row()
            rowSpec.forEachIndexed { idx, (lbl, desc, code) ->
                r.addView(
                    zapBtn(lbl, desc, code, heightDp = 48),
                    LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { if (idx > 0) marginStart = px(8) }
                )
            }
            body.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        }

        // 4. IPTV / Teletext Color Buttons (Red, Green, Yellow, Blue)
        val colorRow = row()
        val colors = listOf(
            Triple("Red", 183, 0xFFE11D48.toInt()),
            Triple("Green", 184, 0xFF059669.toInt()),
            Triple("Yellow", 185, 0xFFD97706.toInt()),
            Triple("Blue", 186, 0xFF0284C7.toInt())
        )
        colors.forEachIndexed { idx, (lbl, code, hex) ->
            colorRow.addView(
                zapBtn(lbl, "$lbl color button", code, fill = hex, inkColor = Color.WHITE, stroke = hex, heightDp = 40),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { if (idx > 0) marginStart = px(6) }
            )
        }
        body.addView(colorRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        attachSheetBody(frame, body)
    }
}
