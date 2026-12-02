package dev.a4tvbridge.independent

import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

internal data class TvHdmiInput(
    val id: String,
    val label: String,
    val portNumber: Int? = null,
    val connected: Boolean = false
)

internal fun parseTvHdmiInputs(raw: String): List<TvHdmiInput> {
    val inputs = linkedMapOf<String, TvHdmiInput>()
    val osdByPort = mutableMapOf<Int, String>()

    // 1. Parse HDMI-CEC OSD device names by port if present in dumpsys hdmi_control
    val cecPortRegex = Regex("""port_id\s*[:=]\s*(\d+).*?(?:display_name|osd_name)\s*[:=]\s*([^\n,;]+)""", RegexOption.IGNORE_CASE)
    cecPortRegex.findAll(raw).forEach { match ->
        val port = match.groupValues[1].toIntOrNull() ?: return@forEach
        val name = match.groupValues[2].trim().trim('"', '\'')
        if (name.isNotBlank() && !name.equals("null", true)) {
            osdByPort[port] = name
        }
    }

    // 2. Parse TvInputInfo records from dumpsys tv_input
    var currentId: String? = null
    var currentLabel: String? = null
    var currentPort: Int? = null
    var currentConnected = false

    val idRegex = Regex("""(?:TvInputInfo\{id=|id=)([A-Za-z0-9._/$:+-]+)""")
    val labelRegex = Regex("""(?:mLabel|label|customLabel)\s*=\s*([^\n,}]+)""", RegexOption.IGNORE_CASE)
    val hdmiPortRegex = Regex("""HDMI\s*[-_ ]?(\d+)""", RegexOption.IGNORE_CASE)
    val portIdRegex = Regex("""(?:portId|mPortId|hdmiPortId)\s*=\s*(\d+)""", RegexOption.IGNORE_CASE)

    fun flush() {
        val id = currentId ?: return
        val looksLikeHardwareInput = id.contains("HW", ignoreCase = true) ||
            id.contains("HDMI", ignoreCase = true) ||
            (currentLabel?.contains("HDMI", ignoreCase = true) == true) ||
            (currentLabel?.contains("ARC", ignoreCase = true) == true) ||
            (currentLabel?.contains("AV", ignoreCase = true) == true) ||
            (currentLabel?.contains("Composite", ignoreCase = true) == true) ||
            currentPort != null
        if (looksLikeHardwareInput) {
            val port = currentPort ?: hdmiPortRegex.find(currentLabel.orEmpty())?.groupValues?.get(1)?.toIntOrNull()
            val baseLabel = currentLabel?.takeIf { it.isNotBlank() && !it.equals("null", true) }
                ?: port?.let { "HDMI $it" }
                ?: id.substringAfterLast('/')
            val osd = port?.let { osdByPort[it] }
            val displayLabel = if (!osd.isNullOrBlank() && !baseLabel.contains(osd, ignoreCase = true)) {
                "$baseLabel · $osd"
            } else {
                baseLabel
            }
            inputs[id] = TvHdmiInput(id = id, label = displayLabel, portNumber = port, connected = currentConnected)
        }
        currentId = null
        currentLabel = null
        currentPort = null
        currentConnected = false
    }

    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.contains("TvInputInfo{")) {
            flush()
            currentId = idRegex.find(trimmed)?.groupValues?.get(1)?.trimEnd(',', '}')
        }
        if (currentId != null) {
            labelRegex.find(trimmed)?.groupValues?.get(1)?.trim()?.trim('"', '\'')?.let { lbl ->
                if (lbl.isNotBlank() && !lbl.equals("null", true)) currentLabel = lbl
            }
            portIdRegex.find(trimmed)?.groupValues?.get(1)?.toIntOrNull()?.let { p ->
                if (p in 1..8) currentPort = p
            }
            if (trimmed.contains("state=0") || trimmed.contains("INPUT_STATE_CONNECTED") || trimmed.contains("isConnected=true")) {
                currentConnected = true
            }
        }
    }
    flush()

    // 3. Fallback: if dumpsys tv_input listed HW ids inline like `com.droidlogic.tvinput/.services.Hdmi1InputService/HW5`
    if (inputs.isEmpty()) {
        val inlineHw = Regex("""([A-Za-z0-9._]+/[A-Za-z0-9._$]+/HW\d+)""")
        inlineHw.findAll(raw).forEachIndexed { idx, match ->
            val id = match.groupValues[1]
            val port = hdmiPortRegex.find(id)?.groupValues?.get(1)?.toIntOrNull() ?: (idx + 1)
            val osd = osdByPort[port]
            val label = if (!osd.isNullOrBlank()) "HDMI $port · $osd" else "HDMI $port"
            inputs.putIfAbsent(id, TvHdmiInput(id = id, label = label, portNumber = port, connected = false))
        }
    }

    return inputs.values.sortedWith(compareBy<TvHdmiInput> { it.portNumber ?: 99 }.thenBy { it.label.lowercase() })
}

internal fun BridgeActivity.showHdmiInputSwitcherSheet(onPickForRoutine: ((TvHdmiInput) -> Unit)? = null) {
    if (connection == null) return report("Connect a TV first.", NoticeTone.ERROR)
    val sheetTitle = if (onPickForRoutine != null) "Choose HDMI Input Step" else "HDMI Input Switcher"

    showSheet(sheetTitle) { popup, frame ->
        val body = column()
        val statusText = text("Scanning TV HDMI inputs…", 13, muted).apply {
            background = card(surfaceElevated, 14, outlined = true)
            setPadding(px(14), px(12), px(14), px(12))
        }
        val listHost = column().apply { addView(statusText) }
        body.addView(listHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        if (onPickForRoutine == null) {
            body.addView(button("Open TV Input Menu (Remote Key)") {
                popup.dismiss()
                sendInput { key(178) }
                report("Opened TV input selector.", NoticeTone.INFO)
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
        }

        attachSheetBody(frame, body)
        frame.addView(button(getString(R.string.action_close)) { popup.dismiss() },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(10) })

        tvTask({ readHdmiInputs() }) { inputs ->
            listHost.removeAllViews()
            if (inputs.isEmpty()) {
                listHost.addView(text(
                    "No direct HDMI input IDs were exposed by this TV firmware. You can still use \"Open TV Input Menu\" (KEYCODE_TV_INPUT) below.",
                    13,
                    muted
                ).apply {
                    background = card(surfaceElevated, 14, outlined = true)
                    setLineSpacing(px(3).toFloat(), 1f)
                    setPadding(px(14), px(12), px(14), px(12))
                })
                frame.requestLayout()
                return@tvTask
            }

            inputs.forEach { input ->
                val rowCard = row().apply {
                    val fill = if (input.connected) tint else field
                    val bg = card(fill, 15, outlined = false).apply {
                        setStroke(px(1), if (input.connected) accent else edge)
                    }
                    background = interactiveBackground(bg, radius = 15)
                    minimumHeight = px(58)
                    setPadding(px(13), px(10), px(13), px(10))
                    isClickable = true
                    isFocusable = true
                    contentDescription = "Switch to ${input.label}"

                    val iconBox = FrameLayout(this@showHdmiInputSwitcherSheet).apply {
                        background = card(if (input.connected) greenBg else surfaceElevated, 10, outlined = false).apply {
                            setStroke(px(1), if (input.connected) greenStroke else edge)
                        }
                        addView(Glyph(this@showHdmiInputSwitcherSheet, Mark.HDMI, if (input.connected) green else accent, 18),
                            FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
                    }
                    addView(iconBox, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(12) })

                    val copy = column().apply {
                        addView(text(input.label, 15, ink, bold = true))
                        val stateLabel = if (input.connected) "Device connected" else "Available port"
                        addView(text("$stateLabel · ${input.id.substringAfterLast('/')}", 11, muted).apply {
                            typeface = monoTypeface
                            setPadding(0, px(2), 0, 0)
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                    }
                    addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    if (input.connected) {
                        addView(View(this@showHdmiInputSwitcherSheet).apply {
                            background = rounded(greenStroke, 6)
                        }, LinearLayout.LayoutParams(px(8), px(8)).apply { marginEnd = px(6) })
                    }
                    addView(text("›", 19, dim, bold = true))
                    setOnClickListener {
                        popup.dismiss()
                        if (onPickForRoutine != null) {
                            onPickForRoutine(input)
                        } else {
                            tvTask({ switchHdmiInput(input) }) {
                                report("Switched TV to ${input.label}.", NoticeTone.SUCCESS)
                            }
                        }
                    }
                }
                listHost.addView(rowCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }
    }
}
