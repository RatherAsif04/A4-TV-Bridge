package dev.a4tvbridge.independent

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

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

internal enum class RemapTargetKind(val label: String) {
    LAUNCH_APP("Launch TV App"),
    RUN_ROUTINE("Run TV Macro"),
    SEND_KEY("Send Keycode")
}

internal data class RemoteKeyRemapRule(
    val id: String,
    val sourceLinuxKey: String,
    val sourceAndroidKeyCode: Int?,
    val friendlyKeyLabel: String,
    val targetKind: RemapTargetKind,
    val targetValue: String,
    val targetLabel: String,
    val sponsoredPackageToFreeze: String? = null,
    val enabled: Boolean = true
)

internal fun serializeKeyRemapRules(rules: List<RemoteKeyRemapRule>): String {
    val arr = JSONArray()
    for (r in rules) {
        arr.put(JSONObject().apply {
            put("id", r.id)
            put("sourceLinuxKey", r.sourceLinuxKey)
            if (r.sourceAndroidKeyCode != null) put("sourceAndroidKeyCode", r.sourceAndroidKeyCode)
            put("friendlyKeyLabel", r.friendlyKeyLabel)
            put("targetKind", r.targetKind.name)
            put("targetValue", r.targetValue)
            put("targetLabel", r.targetLabel)
            if (!r.sponsoredPackageToFreeze.isNullOrBlank()) {
                put("sponsoredPackageToFreeze", r.sponsoredPackageToFreeze)
            }
            put("enabled", r.enabled)
        })
    }
    return arr.toString()
}

internal fun parseKeyRemapRules(raw: String?): List<RemoteKeyRemapRule> {
    if (raw.isNullOrBlank()) return emptyList()
    val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
    val out = mutableListOf<RemoteKeyRemapRule>()
    for (i in 0 until arr.length()) {
        val obj = arr.optJSONObject(i) ?: continue
        val id = obj.optString("id").trim().ifBlank { continue }
        val linuxKey = obj.optString("sourceLinuxKey").trim().uppercase().ifBlank { continue }
        val androidCode = if (obj.has("sourceAndroidKeyCode")) obj.optInt("sourceAndroidKeyCode") else null
        val friendly = obj.optString("friendlyKeyLabel").trim().ifBlank { linuxKey }
        val kind = runCatching { RemapTargetKind.valueOf(obj.optString("targetKind")) }
            .getOrDefault(RemapTargetKind.LAUNCH_APP)
        val targetVal = obj.optString("targetValue").trim().ifBlank { continue }
        val targetLbl = obj.optString("targetLabel").trim().ifBlank { targetVal }
        val freezePkg = obj.optString("sponsoredPackageToFreeze").trim().takeIf { it.isNotBlank() }
        val enabled = obj.optBoolean("enabled", true)
        out += RemoteKeyRemapRule(id, linuxKey, androidCode, friendly, kind, targetVal, targetLbl, freezePkg, enabled)
    }
    return out
}

internal fun Context.loadKeyRemapRules(): List<RemoteKeyRemapRule> {
    val raw = getSharedPreferences("remote_key_remaps", Context.MODE_PRIVATE).getString("rules_json", null)
    return parseKeyRemapRules(raw)
}

internal fun Context.saveKeyRemapRules(rules: List<RemoteKeyRemapRule>) {
    getSharedPreferences("remote_key_remaps", Context.MODE_PRIVATE)
        .edit()
        .putString("rules_json", serializeKeyRemapRules(rules))
        .apply()
}

internal fun matchKeyRemapRule(
    rules: List<RemoteKeyRemapRule>,
    event: CapturedRemoteEvent
): RemoteKeyRemapRule? {
    val keyUpper = event.linuxKeyName.trim().uppercase()
    return rules.firstOrNull { rule ->
        rule.enabled && (
            rule.sourceLinuxKey.equals(keyUpper, ignoreCase = true) ||
                (rule.sourceAndroidKeyCode != null && rule.sourceAndroidKeyCode == event.androidKeyCode)
            )
    }
}

internal object RemoteKeyRemapMonitor {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    @Volatile
    var isActiveListening: Boolean = false
        private set

    fun start(context: Context, onTriggered: ((RemoteKeyRemapRule) -> Unit)? = null) {
        if (monitorJob?.isActive == true) return
        val appContext = context.applicationContext
        isActiveListening = true
        monitorJob = scope.launch {
            try {
                while (isActive && isActiveListening) {
                    val tv = ActiveTvConnectionHolder.current()
                    val rules = appContext.loadKeyRemapRules().filter { it.enabled }
                    if (tv == null || rules.isEmpty()) {
                        delay(1500L)
                        continue
                    }
                    val captured = runCatching { tv.capturePhysicalRemoteKeys(seconds = 3) }.getOrDefault(emptyList())
                    for (ev in captured) {
                        val rule = matchKeyRemapRule(rules, ev) ?: continue
                        runCatching { executeRemapRuleOnTv(appContext, tv, rule) }
                        onTriggered?.invoke(rule)
                        break
                    }
                }
            } finally {
                isActiveListening = false
            }
        }
    }

    fun stop() {
        isActiveListening = false
        monitorJob?.cancel()
        monitorJob = null
    }
}

internal fun executeRemapRuleOnTv(context: Context, tv: TvConnection, rule: RemoteKeyRemapRule) {
    when (rule.targetKind) {
        RemapTargetKind.LAUNCH_APP -> {
            tv.openApp(rule.targetValue)
        }
        RemapTargetKind.SEND_KEY -> {
            val code = rule.targetValue.toIntOrNull() ?: return
            tv.key(code)
        }
        RemapTargetKind.RUN_ROUTINE -> {
            val routine = context.loadTvRoutines().firstOrNull { it.id == rule.targetValue } ?: return
            for (step in routine.steps) {
                when (step.type) {
                    RoutineStepType.LAUNCH_APP -> tv.openApp(step.value)
                    RoutineStepType.SEND_KEY -> {
                        val code = step.value.toIntOrNull() ?: continue
                        repeat(step.repeatCount.coerceIn(1, 15)) { tv.key(code) }
                    }
                    RoutineStepType.OPEN_URL -> tv.openStreamOnTv(step.value, "text/html")
                    RoutineStepType.SWITCH_HDMI -> tv.switchHdmiInputById(step.value.substringBefore('|'))
                    RoutineStepType.START_SCREENSAVER -> tv.startScreensaverNow()
                    RoutineStepType.SLEEP_TV -> tv.key(223)
                    RoutineStepType.DELAY_MS -> Thread.sleep((step.value.toLongOrNull() ?: 500L).coerceIn(100L, 5000L))
                }
            }
        }
    }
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
    "KEY_INFO" to 165,
    "KEY_CHANNELUP" to 166,
    "KEY_CHANNELDOWN" to 167,
    "KEY_TV" to 170,
    "KEY_GUIDE" to 172,
    "KEY_SUBTITLE" to 175,
    "KEY_TV2" to 178,
    "KEY_RED" to 183,
    "KEY_GREEN" to 184,
    "KEY_YELLOW" to 185,
    "KEY_BLUE" to 186,
    "KEY_PROG1" to 183,
    "KEY_PROG2" to 184,
    "KEY_PROG3" to 185,
    "KEY_PROG4" to 186,
    "KEY_AUDIO" to 222,
    "KEY_SLEEP" to 223,
    "KEY_WAKEUP" to 224
)

internal fun parseGeteventKeyPresses(raw: String): List<CapturedRemoteEvent> {
    val events = mutableListOf<CapturedRemoteEvent>()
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
        "Physical Remote Button Remapper",
        "Intercept Netflix/Prime/Disney+ or any physical remote button and remap it to open SmartTube, VLC, Projectivy, or a TV Macro"
    )
    capabilityBanner(TvFeature.KEY_REMAPPER)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
    }

    val capturedEvents = mutableListOf<CapturedRemoteEvent>()
    var listening = false
    val rulesHost = column()
    val listHost = column()

    // 1. Live Background Interceptor Hero Card
    val interceptorCard = outlinedCard(field, radius = 18, stroke = 1)
    val interceptorHeader = row()
    val interceptorTitle = text("Live Button Remapper", 16, bold = true)
    val interceptorStatusBadge = text("", 11, bold = true).apply {
        setPadding(px(10), px(4), px(10), px(4))
    }
    interceptorHeader.addView(interceptorTitle, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
    interceptorHeader.addView(interceptorStatusBadge)
    interceptorCard.addView(interceptorHeader)

    val interceptorSub = text(
        "Monitors physical TV remote presses while A4 TV Bridge stays connected over Wi-Fi ADB and redirects mapped keys to your chosen TV app or macro. For Netflix/Prime/YouTube buttons, use Capture Physical Remote Key below to sniff your remote's exact Linux keycode.",
        12,
        muted
    ).apply {
        setPadding(0, px(4), 0, px(10))
        setLineSpacing(px(2).toFloat(), 1f)
    }
    interceptorCard.addView(interceptorSub)

    val toggleMonitorBtn = button("", emphasis = true) {}
    val presetBtn = button("+ Standard Key Preset") {}
    val monitorBtnHost = column()
    adaptiveGrid(
        monitorBtnHost,
        listOf(toggleMonitorBtn, presetBtn),
        compactCols = 1,
        wideCols = 2,
        gapDp = 8,
        rowGapDp = 8,
        compactThresholdDp = 380
    )
    interceptorCard.addView(monitorBtnHost)
    content.addView(interceptorCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    fun syncMonitorUi() {
        val active = RemoteKeyRemapMonitor.isActiveListening
        val ruleCount = loadKeyRemapRules().count { it.enabled }
        interceptorStatusBadge.text = if (active) "Active · $ruleCount rule(s)" else "Paused · $ruleCount rule(s)"
        interceptorStatusBadge.setTextColor(if (active) successInk else muted)
        interceptorStatusBadge.background = card(if (active) greenBg else surfaceElevated, 10, outlined = !active).apply {
            if (active) setStroke(px(1), greenStroke)
        }
        toggleMonitorBtn.text = if (active) "Pause Live Remapper" else "Start Live Remapper"
    }

    fun renderRules() {
        rulesHost.removeAllViews()
        val rules = loadKeyRemapRules()
        syncMonitorUi()
        if (rules.isEmpty()) {
            rulesHost.addView(text(
                "No button remaps configured yet. Tap \"Listen for Physical Remote Keys (6s)\" below to capture your exact remote button, or add a standard key preset above.",
                12,
                muted
            ).apply {
                background = card(field, 16, outlined = true)
                setPadding(px(14), px(12), px(14), px(12))
            })
            return
        }
        rules.forEach { rule ->
            val card = outlinedCard(field, radius = 16, stroke = 1)
            val top = row()
            val col = column().apply {
                addView(text("${rule.friendlyKeyLabel} → ${rule.targetLabel}", 14, ink, bold = true))
                val meta = buildString {
                    append(rule.sourceLinuxKey)
                    rule.sourceAndroidKeyCode?.let { append(" (#$it)") }
                    append(" · ${rule.targetKind.label}")
                }
                addView(text(meta, 11, accent).apply {
                    typeface = monoTypeface
                    setPadding(0, px(2), 0, 0)
                })
            }
            top.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

            val testBtn = text("Test", 11, accent, bold = true).apply {
                background = interactiveBackground(card(tint, 9, outlined = false), radius = 9)
                minHeight = px(40)
                minimumHeight = px(40)
                gravity = Gravity.CENTER
                setPadding(px(10), px(6), px(10), px(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    tvTask({ executeRemapRuleOnTv(this@keycodeSnifferPage, this, rule) }) {
                        report("Triggered remap: ${rule.targetLabel}", NoticeTone.SUCCESS)
                    }
                }
            }
            val delBtn = text("Remove", 11, dangerInk, bold = true).apply {
                background = interactiveBackground(card(dangerBg, 9, outlined = false), radius = 9)
                minHeight = px(40)
                minimumHeight = px(40)
                gravity = Gravity.CENTER
                setPadding(px(10), px(6), px(10), px(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    saveKeyRemapRules(loadKeyRemapRules().filterNot { it.id == rule.id })
                    renderRules()
                    report("Removed ${rule.friendlyKeyLabel} remap.", NoticeTone.INFO)
                }
            }
            top.addView(testBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(6) })
            top.addView(delBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
            card.addView(top)

            if (!rule.sponsoredPackageToFreeze.isNullOrBlank()) {
                val pkg = rule.sponsoredPackageToFreeze
                val freezeRow = row().apply {
                    setPadding(0, px(8), 0, 0)
                    addView(text("Block stock app ($pkg) from intercepting button", 11, muted),
                        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                }
                val freezeBtn = text("Freeze Original", 11, orange, bold = true).apply {
                    background = interactiveBackground(card(warningBg, 8, outlined = false).apply { setStroke(px(1), orange) }, radius = 8)
                    setPadding(px(9), px(4), px(9), px(4))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        tvTask({
                            val res = command("am force-stop $pkg 2>/dev/null || true; pm disable-user --user 0 $pkg 2>&1")
                            val textOut = res.text
                            if (res.status == 0 && textOut.contains("disabled", ignoreCase = true) && !textOut.contains("Exception", ignoreCase = true)) {
                                invalidatePackageCache()
                                true to textOut
                            } else {
                                false to textOut
                            }
                        }) { (ok, out) ->
                            if (ok) {
                                report("Frozen $pkg so physical button won't launch stock app.", NoticeTone.SUCCESS)
                            } else {
                                val reason = out.lineSequence().firstOrNull { it.isNotBlank() }?.take(120) ?: "package not installed or protected by ROM"
                                report("Could not freeze $pkg: $reason", NoticeTone.ERROR)
                            }
                        }
                    }
                }
                freezeRow.addView(freezeBtn)
                card.addView(freezeRow)
            }
            rulesHost.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        }
    }

    toggleMonitorBtn.setOnClickListener {
        if (RemoteKeyRemapMonitor.isActiveListening) {
            RemoteKeyRemapMonitor.stop()
            report("Live physical button remapper paused.", NoticeTone.INFO)
        } else {
            RemoteKeyRemapMonitor.start(this) { triggered ->
                runOnUiThread {
                    report("Remapped ${triggered.friendlyKeyLabel} → ${triggered.targetLabel}", NoticeTone.SUCCESS)
                }
            }
            report("Live button remapper active.", NoticeTone.SUCCESS)
        }
        syncMonitorUi()
    }

    presetBtn.setOnClickListener {
        val presets = listOf(
            RemoteKeyRemapRule(
                id = "preset_prog1_smarttube",
                sourceLinuxKey = "KEY_PROG1",
                sourceAndroidKeyCode = 183,
                friendlyKeyLabel = "Prog 1 / Red Button",
                targetKind = RemapTargetKind.LAUNCH_APP,
                targetValue = "com.teamsmart.videomanager.tv",
                targetLabel = "SmartTube",
                sponsoredPackageToFreeze = "com.netflix.ninja"
            ),
            RemoteKeyRemapRule(
                id = "preset_prog2_jellyfin",
                sourceLinuxKey = "KEY_PROG2",
                sourceAndroidKeyCode = 184,
                friendlyKeyLabel = "Prog 2 / Green Button",
                targetKind = RemapTargetKind.LAUNCH_APP,
                targetValue = "org.jellyfin.androidtv",
                targetLabel = "Jellyfin",
                sponsoredPackageToFreeze = "com.amazon.amazonvideo.livingroom"
            ),
            RemoteKeyRemapRule(
                id = "preset_prog3_kodi",
                sourceLinuxKey = "KEY_PROG3",
                sourceAndroidKeyCode = 185,
                friendlyKeyLabel = "Prog 3 / Yellow Button",
                targetKind = RemapTargetKind.LAUNCH_APP,
                targetValue = "org.xbmc.kodi",
                targetLabel = "Kodi",
                sponsoredPackageToFreeze = "com.google.android.youtube.tv"
            ),
            RemoteKeyRemapRule(
                id = "preset_prog4_vlc",
                sourceLinuxKey = "KEY_PROG4",
                sourceAndroidKeyCode = 186,
                friendlyKeyLabel = "Prog 4 / Blue Button",
                targetKind = RemapTargetKind.LAUNCH_APP,
                targetValue = "org.videolan.vlc",
                targetLabel = "VLC Player",
                sponsoredPackageToFreeze = "com.disney.disneyplus"
            ),
            RemoteKeyRemapRule(
                id = "preset_tv_projectivy",
                sourceLinuxKey = "KEY_TV",
                sourceAndroidKeyCode = 170,
                friendlyKeyLabel = "Live TV Button",
                targetKind = RemapTargetKind.LAUNCH_APP,
                targetValue = "com.spocky.projengmenu",
                targetLabel = "Projectivy Launcher"
            ),
            RemoteKeyRemapRule(
                id = "preset_info_smarttube",
                sourceLinuxKey = "KEY_INFO",
                sourceAndroidKeyCode = 165,
                friendlyKeyLabel = "Info Button",
                targetKind = RemapTargetKind.LAUNCH_APP,
                targetValue = "com.teamsmart.videomanager.tv",
                targetLabel = "SmartTube"
            )
        )
        choose(
            "Add Standard Linux Remote Key Preset",
            presets.map { preset ->
                "${preset.friendlyKeyLabel} (${preset.sourceLinuxKey}) → ${preset.targetLabel}" to {
                    val existing = loadKeyRemapRules().filterNot { it.sourceLinuxKey == preset.sourceLinuxKey }
                    saveKeyRemapRules(existing + preset)
                    renderRules()
                    report("Added ${preset.friendlyKeyLabel} → ${preset.targetLabel}.", NoticeTone.SUCCESS)
                }
            }
        )
    }

    content.addView(sectionLabel("Active Button Remap Rules"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
    content.addView(rulesHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    // 2. Live 6-Second Keycode Sniffer Card
    val heroCard = outlinedCard(field, radius = 18, stroke = 1)
    val heroTitle = text("Capture Physical Remote Key (6s)", 16, bold = true)
    val heroSub = text("Tap \"Listen for Remote Keys\", then press any button on your physical TV remote within 6 seconds to inspect or remap it.", 12, muted).apply {
        setPadding(0, px(4), 0, 0)
        setLineSpacing(px(2).toFloat(), 1f)
    }
    val listenBtn = button("Listen for Physical Remote Keys (6s)", emphasis = true) {}
    heroCard.addView(heroTitle)
    heroCard.addView(heroSub)
    heroCard.addView(listenBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(12) })
    content.addView(heroCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    // 3. Quick Keycode Tester
    content.addView(sectionLabel("Test any Android keycode"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
    val testRow = row()
    val codeInput = input("Keycode (e.g. 171 PiP, 178 Input, 175 CC)").apply {
        setSingleLine()
        minHeight = px(48)
        minimumHeight = px(48)
        inputType = android.text.InputType.TYPE_CLASS_NUMBER
        setPadding(px(14), px(11), px(14), px(11))
    }
    testRow.addView(codeInput, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.3f))
    testRow.addView(button("Send Key") {
        val code = codeInput.text.toString().trim().toIntOrNull()
        if (code == null || code !in 1..300) {
            codeInput.error = "Enter 1–300"
            return@button
        }
        sendKey(code)
        report("Sent keycode $code (${describeRemoteKeyCode(code)}) to TV.", NoticeTone.SUCCESS)
    }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 0.8f).apply { marginStart = px(8) })
    content.addView(testRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    content.addView(sectionLabel("Captured button presses"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
    content.addView(listHost)

    fun showRemapPickerForEvent(ev: CapturedRemoteEvent) {
        val targets = mutableListOf<Pair<String, () -> Unit>>()
        val commonApps = listOf(
            "SmartTube" to "org.smarttube.stable",
            "Projectivy Launcher" to "com.spocky.projengmenu",
            "VLC Player" to "org.videolan.vlc",
            "Jellyfin" to "org.jellyfin.androidtv",
            "Kodi" to "org.xbmc.kodi",
            "Nova Video Player" to "org.courville.nova",
            "Moonlight" to "com.limelight",
            "FLauncher" to "me.efesser.flauncher",
            "Tubular" to "org.polymorphicshade.tubular",
            "Aerial Views" to "com.neilturner.aerialviews"
        )
        for ((appName, pkg) in commonApps) {
            targets += "Open $appName" to {
                val rule = RemoteKeyRemapRule(
                    id = "remap_${UUID.randomUUID().toString().take(8)}",
                    sourceLinuxKey = ev.linuxKeyName,
                    sourceAndroidKeyCode = ev.androidKeyCode,
                    friendlyKeyLabel = ev.friendlyLabel,
                    targetKind = RemapTargetKind.LAUNCH_APP,
                    targetValue = pkg,
                    targetLabel = appName
                )
                val updated = loadKeyRemapRules().filterNot { it.sourceLinuxKey == ev.linuxKeyName } + rule
                saveKeyRemapRules(updated)
                renderRules()
                report("Remapped ${ev.friendlyLabel} → $appName", NoticeTone.SUCCESS)
            }
        }
        for (routine in loadTvRoutines()) {
            targets += "Run Macro: ${routine.name}" to {
                val rule = RemoteKeyRemapRule(
                    id = "remap_${UUID.randomUUID().toString().take(8)}",
                    sourceLinuxKey = ev.linuxKeyName,
                    sourceAndroidKeyCode = ev.androidKeyCode,
                    friendlyKeyLabel = ev.friendlyLabel,
                    targetKind = RemapTargetKind.RUN_ROUTINE,
                    targetValue = routine.id,
                    targetLabel = routine.name
                )
                val updated = loadKeyRemapRules().filterNot { it.sourceLinuxKey == ev.linuxKeyName } + rule
                saveKeyRemapRules(updated)
                renderRules()
                report("Remapped ${ev.friendlyLabel} → ${routine.name}", NoticeTone.SUCCESS)
            }
        }
        choose("Remap ${ev.friendlyLabel} (${ev.linuxKeyName})", targets)
    }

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
            r.addView(text("Remap", 11, Color.WHITE, bold = true).apply {
                background = interactiveBackground(card(accentStrong, 9, false), radius = 9)
                minHeight = px(44)
                minimumHeight = px(44)
                gravity = Gravity.CENTER
                setPadding(px(10), px(6), px(10), px(6))
                isClickable = true
                isFocusable = true
                setOnClickListener { showRemapPickerForEvent(ev) }
            }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(6) })
            if (ev.androidKeyCode != null) {
                r.addView(text("+Macro", 11, ink, bold = true).apply {
                    background = interactiveBackground(card(surfaceElevated, 9, outlined = true), radius = 9)
                    minHeight = px(44)
                    minimumHeight = px(44)
                    gravity = Gravity.CENTER
                    setPadding(px(10), px(6), px(10), px(6))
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
                }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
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
                heroSub.text = "Try pressing physical remote keys during the 6-second window, or add a + Standard Key Preset above."
            } else {
                heroTitle.text = "Captured ${found.size} Button Press(es)"
                heroSub.text = "Tap Remap on any captured button below to redirect it to an app or macro."
                capturedEvents.addAll(0, found.reversed())
            }
            renderEvents()
        }
    }

    renderRules()
    renderEvents()
}
