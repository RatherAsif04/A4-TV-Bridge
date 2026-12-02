package dev.a4tvbridge.independent

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal enum class RoutineStepType(val id: String, val label: String) {
    LAUNCH_APP("launch_app", "Open TV App"),
    SEND_KEY("send_key", "Send Remote Key"),
    OPEN_URL("open_url", "Open Link / Stream"),
    START_SCREENSAVER("start_screensaver", "Start Screensaver"),
    SLEEP_TV("sleep_tv", "Sleep TV"),
    SWITCH_HDMI("switch_hdmi", "Switch HDMI Input"),
    DELAY_MS("delay_ms", "Wait Delay");

    companion object {
        fun fromId(id: String): RoutineStepType? = entries.firstOrNull { it.id == id }
    }
}

internal data class RoutineStep(
    val type: RoutineStepType,
    val value: String = "",
    val repeatCount: Int = 1
) {
    fun describe(): String = when (type) {
        RoutineStepType.LAUNCH_APP -> "Open ${displayName(value)}"
        RoutineStepType.SEND_KEY -> {
            val code = value.toIntOrNull()
            val keyLabel = if (code != null) describeRemoteKeyCode(code) else "Key $value"
            if (repeatCount > 1) "$keyLabel ×$repeatCount" else keyLabel
        }
        RoutineStepType.OPEN_URL -> "Open ${value.take(36)}"
        RoutineStepType.START_SCREENSAVER -> "Start TV screensaver"
        RoutineStepType.SLEEP_TV -> "Put TV to sleep"
        RoutineStepType.SWITCH_HDMI -> {
            val label = value.substringAfter('|', "").ifBlank { value.substringAfterLast('/') }
            "Switch to $label"
        }
        RoutineStepType.DELAY_MS -> {
            val ms = value.toIntOrNull() ?: 500
            if (ms >= 1000 && ms % 1000 == 0) "Wait ${ms / 1000}s" else "Wait $ms ms"
        }
    }
}

internal data class TvRoutine(
    val id: String,
    val name: String,
    val subtitle: String,
    val steps: List<RoutineStep>,
    val builtIn: Boolean = false
)

internal val ROUTINE_KEY_PRESETS = listOf(
    "HDMI / TV Input" to 178,
    "Home" to 3,
    "Back" to 4,
    "OK / Select" to 23,
    "D-Pad Up" to 19,
    "D-Pad Down" to 20,
    "D-Pad Left" to 21,
    "D-Pad Right" to 22,
    "Menu" to 82,
    "Play / Pause" to 85,
    "Pause Media" to 127,
    "Rewind (−10s)" to 89,
    "Fast Forward (+10s)" to 90,
    "CC / Subtitles" to 175,
    "Audio Track" to 222,
    "Mute" to 164,
    "Volume Up" to 24,
    "Volume Down" to 25,
    "Power" to 26,
    "Sleep" to 223,
    "Wake Up" to 224
)

internal fun defaultTvRoutines(): List<TvRoutine> = listOf(
    TvRoutine(
        id = "builtin_hdmi_input",
        name = "Switch HDMI Input",
        subtitle = "Opens your TV's HDMI input switcher",
        steps = listOf(RoutineStep(RoutineStepType.SEND_KEY, "178")),
        builtIn = true
    ),
    TvRoutine(
        id = "builtin_movie_night",
        name = "Movie Night",
        subtitle = "Opens Jellyfin or SmartTube & sets comfort volume",
        steps = listOf(
            RoutineStep(RoutineStepType.LAUNCH_APP, "org.jellyfin.androidtv"),
            RoutineStep(RoutineStepType.DELAY_MS, "700"),
            RoutineStep(RoutineStepType.SEND_KEY, "24", repeatCount = 2)
        ),
        builtIn = true
    ),
    TvRoutine(
        id = "builtin_ambient_art",
        name = "Ambient Art Mode",
        subtitle = "Launches your TV screensaver (great with Aerial Views)",
        steps = listOf(RoutineStep(RoutineStepType.START_SCREENSAVER)),
        builtIn = true
    ),
    TvRoutine(
        id = "builtin_pause_mute",
        name = "Quick Pause & Mute",
        subtitle = "Pauses active playback and mutes TV audio",
        steps = listOf(
            RoutineStep(RoutineStepType.SEND_KEY, "127"),
            RoutineStep(RoutineStepType.SEND_KEY, "164")
        ),
        builtIn = true
    )
)

internal fun serializeTvRoutines(routines: List<TvRoutine>): String {
    val root = JSONArray()
    routines.forEach { routine ->
        val obj = JSONObject()
            .put("id", routine.id)
            .put("name", routine.name)
            .put("subtitle", routine.subtitle)
            .put("builtIn", routine.builtIn)
        val stepsArr = JSONArray()
        routine.steps.forEach { step ->
            stepsArr.put(
                JSONObject()
                    .put("type", step.type.id)
                    .put("value", step.value)
                    .put("repeat", step.repeatCount.coerceIn(1, 20))
            )
        }
        obj.put("steps", stepsArr)
        root.put(obj)
    }
    return root.toString()
}

internal fun parseTvRoutines(raw: String?): List<TvRoutine> {
    if (raw.isNullOrBlank()) return defaultTvRoutines()
    return runCatching {
        val arr = JSONArray(raw)
        val list = mutableListOf<TvRoutine>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").ifBlank { UUID.randomUUID().toString() }
            val name = obj.optString("name").trim()
            if (name.isBlank()) continue
            val subtitle = obj.optString("subtitle").trim()
            val builtIn = obj.optBoolean("builtIn", false)
            val stepsArr = obj.optJSONArray("steps") ?: JSONArray()
            val steps = mutableListOf<RoutineStep>()
            for (s in 0 until stepsArr.length()) {
                val st = stepsArr.optJSONObject(s) ?: continue
                val type = RoutineStepType.fromId(st.optString("type")) ?: continue
                steps += RoutineStep(
                    type = type,
                    value = st.optString("value", ""),
                    repeatCount = st.optInt("repeat", 1).coerceIn(1, 20)
                )
            }
            if (steps.isNotEmpty()) {
                list += TvRoutine(id, name, subtitle.ifBlank { steps.joinToString(" → ") { it.describe() } }, steps, builtIn)
            }
        }
        list
    }.getOrDefault(defaultTvRoutines())
}

internal fun Context.loadTvRoutines(): List<TvRoutine> {
    val prefs = getSharedPreferences("bridge", Context.MODE_PRIVATE)
    return parseTvRoutines(prefs.getString("tv_routines_json", null))
}

internal fun Context.saveTvRoutines(routines: List<TvRoutine>) {
    getSharedPreferences("bridge", Context.MODE_PRIVATE)
        .edit()
        .putString("tv_routines_json", serializeTvRoutines(routines))
        .apply()
}

internal fun TvConnection.executeRoutineStep(step: RoutineStep) {
    when (step.type) {
        RoutineStepType.LAUNCH_APP -> {
            val pkg = packageId(step.value.trim())
            openApp(pkg)
        }
        RoutineStepType.SEND_KEY -> {
            val code = step.value.toIntOrNull() ?: throw IllegalArgumentException("Invalid key code.")
            repeat(step.repeatCount.coerceIn(1, 15)) {
                key(code)
                if (step.repeatCount > 1) Thread.sleep(160)
            }
        }
        RoutineStepType.OPEN_URL -> {
            openUrl(step.value.trim())
        }
        RoutineStepType.START_SCREENSAVER -> {
            startScreensaverNow()
        }
        RoutineStepType.SLEEP_TV -> {
            putTvToSleep(SleepTimerAction.PAUSE_AND_SLEEP)
        }
        RoutineStepType.SWITCH_HDMI -> {
            val inputId = step.value.substringBefore('|').trim()
            switchHdmiInputById(inputId)
        }
        RoutineStepType.DELAY_MS -> {
            val wait = (step.value.toLongOrNull() ?: 500L).coerceIn(100L, 5000L)
            Thread.sleep(wait)
        }
    }
}

internal fun BridgeActivity.runTvRoutine(routine: TvRoutine) {
    if (connection == null) return report("Connect a TV first.", NoticeTone.ERROR)
    tvTask({
        var completed = 0
        var lastError: String? = null
        for (step in routine.steps) {
            try {
                executeRoutineStep(step)
                completed++
            } catch (e: Exception) {
                // For the built-in Movie Night starter, fall back to SmartTube if Jellyfin isn't installed
                if (routine.id == "builtin_movie_night" && step.type == RoutineStepType.LAUNCH_APP) {
                    val installed = runCatching { enabledPackages() }.getOrDefault(emptySet())
                    val fallback = SMARTTUBE_PACKAGES.firstOrNull { it in installed }
                    if (fallback != null) {
                        openApp(fallback)
                        completed++
                        continue
                    }
                }
                lastError = e.message
            }
        }
        completed to lastError
    }) { (completed, err) ->
        if (completed == routine.steps.size) {
            report("Ran routine \"${routine.name}\".", NoticeTone.SUCCESS)
        } else if (completed > 0) {
            report("Ran $completed/${routine.steps.size} steps in \"${routine.name}\".", NoticeTone.INFO)
        } else {
            report(err?.take(180) ?: "Could not run routine \"${routine.name}\".", NoticeTone.ERROR)
        }
    }
}

internal fun BridgeActivity.addDashboardRoutinesStrip() {
    val routines = loadTvRoutines()
    if (routines.isEmpty()) return
    content.addView(sectionLabel("One-tap routines", "Manage") { show(Panel.ROUTINES) },
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
    val strip = row()
    routines.take(6).forEachIndexed { idx, routine ->
        val chip = row().apply {
            background = interactiveBackground(card(field, 14, outlined = true), radius = 14)
            minimumHeight = px(48)
            setPadding(px(12), px(8), px(14), px(8))
            isClickable = true
            isFocusable = true
            contentDescription = "Run routine ${routine.name}"
            addView(Glyph(this@addDashboardRoutinesStrip, Mark.SPARK, accentBright, 16),
                LinearLayout.LayoutParams(px(18), px(18)).apply { marginEnd = px(7) })
            addView(text(routine.name, 13, ink, bold = true).apply {
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            setOnClickListener { runTvRoutine(routine) }
        }
        strip.addView(chip, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
            if (idx > 0) marginStart = px(8)
        })
    }
    content.addView(HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(strip)
    }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })
}

internal fun BridgeActivity.routinesPage() {
    pageHeader(
        "TV Routines & Macros",
        "Combine TV app launches, HDMI input switching, volume steps, links & screensaver into 1-tap macros"
    )
    val routines = loadTvRoutines()

    val topBtns = column()
    val newRoutineBtn = button("New Routine", emphasis = true) {
        showCreateRoutineSheet()
    }
    val recordLiveBtn = button("Record Live") {
        show(Panel.REMOTE)
        report("Tap 'Rec Macro' on Remote to record live key presses.", NoticeTone.INFO)
    }
    val scheduleBtn = button("Schedule") {
        showCreateScheduleSheet { refresh() }
    }
    adaptiveGrid(topBtns, listOf(newRoutineBtn, recordLiveBtn, scheduleBtn), compactCols = 1, wideCols = 3, gapDp = 8, rowGapDp = 8, compactThresholdDp = 420)
    content.addView(topBtns, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    if (routines.isEmpty()) {
        val emptyCard = outlinedCard(field, radius = 18, stroke = 1)
        emptyCard.addView(text("No routines saved.", 14, ink, bold = true))
        emptyCard.addView(text("Tap \"New Routine\" above to create a custom macro, or restore the default starter routines.", 12, muted).apply {
            setPadding(0, px(4), 0, px(10))
        })
        emptyCard.addView(button("Restore Default Routines") {
            saveTvRoutines(defaultTvRoutines())
            report("Restored default routines.", NoticeTone.SUCCESS)
            refresh()
        })
        content.addView(emptyCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
    }

    routines.forEach { routine ->
        val cardView = outlinedCard(field, radius = 18, stroke = 1)
        val topRow = row()
        val infoCol = column().apply {
            addView(text(routine.name, 15, ink, bold = true))
            addView(text(routine.subtitle, 12, muted).apply {
                setPadding(0, px(3), 0, 0)
                setLineSpacing(px(2).toFloat(), 1f)
            })
        }
        topRow.addView(infoCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
        topRow.addView(text("Run", 12, onAccent, bold = true).apply {
            background = interactiveBackground(card(accentStrong, 12, outlined = false), focusFill = accentStrong, radius = 12)
            minHeight = px(48)
            minimumHeight = px(48)
            gravity = Gravity.CENTER
            setPadding(px(16), px(8), px(16), px(8))
            isClickable = true
            isFocusable = true
            contentDescription = "Run ${routine.name}"
            setOnClickListener { runTvRoutine(routine) }
        }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
        cardView.addView(topRow)

        val stepsSummary = routine.steps.mapIndexed { i, step -> "${i + 1}. ${step.describe()}" }.joinToString("  ·  ")
        cardView.addView(text(stepsSummary, 11, accent).apply {
            typeface = monoTypeface
            setPadding(0, px(9), 0, 0)
            setLineSpacing(px(2).toFloat(), 1f)
        })

        val footerRow = row().apply {
            gravity = Gravity.END
            setPadding(0, px(8), 0, 0)
        }
        footerRow.addView(textButton("Edit", "Edit ${routine.name}") {
            showCreateRoutineSheet(existing = routine)
        }.apply {
            setTextColor(accent)
        }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(8) })
        footerRow.addView(textButton("Delete", "Delete ${routine.name}") {
            confirm("Delete routine?", "Remove \"${routine.name}\" from your saved TV routines?") {
                saveTvRoutines(loadTvRoutines().filterNot { it.id == routine.id })
                report("Deleted routine \"${routine.name}\".", NoticeTone.INFO)
                refresh()
            }
        }.apply { setTextColor(dangerInk) })
        cardView.addView(footerRow)
        content.addView(cardView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
    }

    // Scheduled TV Automations section
    val schedules = loadScheduledRoutines()
    content.addView(sectionLabel("Scheduled automations", "+ Add") {
        showCreateScheduleSheet { refresh() }
    }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8); bottomMargin = px(8) })

    if (schedules.isEmpty()) {
        content.addView(text("No scheduled routines yet. Tap \"Schedule\" above to automatically run any routine at a set time on home Wi-Fi.", 13, muted).apply {
            background = card(field, 16, outlined = true)
            setPadding(px(14), px(12), px(14), px(12))
        }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
    } else {
        schedules.forEach { sched ->
            val scCard = row().apply {
                background = card(if (sched.enabled) tint else field, 16, outlined = !sched.enabled).apply {
                    if (sched.enabled) setStroke(px(1), accent)
                }
                minimumHeight = px(62)
                setPadding(px(13), px(10), px(12), px(10))
            }
            val scCol = column().apply {
                addView(text("${sched.timeLabel()} · ${sched.routineName}", 14, ink, bold = true))
                val meta = "${sched.daysLabel()} · ${sched.targetName}" + if (sched.wakeOnLanFirst) " · WoL" else ""
                addView(text(meta, 11, muted).apply { setPadding(0, px(2), 0, 0) })
            }
            scCard.addView(scCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
            scCard.addView(text(if (sched.enabled) "ON" else "OFF", 11, if (sched.enabled) onAccent else muted, bold = true).apply {
                background = if (sched.enabled) rounded(accentStrong, 9) else card(surfaceElevated, 9, outlined = true)
                minHeight = px(44)
                minimumHeight = px(44)
                gravity = Gravity.CENTER
                setPadding(px(10), px(6), px(10), px(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val updated = sched.copy(enabled = !sched.enabled)
                    saveScheduledRoutines(loadScheduledRoutines().map { if (it.id == sched.id) updated else it })
                    scheduleRoutineAlarm(updated)
                    refresh()
                }
            }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(6) })
            scCard.addView(text("✕", 13, dangerInk, bold = true).apply {
                background = card(dangerBg, 9, false).apply { setStroke(px(1), rose) }
                minWidth = px(44)
                minHeight = px(44)
                minimumWidth = px(44)
                minimumHeight = px(44)
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                contentDescription = "Delete schedule ${sched.routineName}"
                setOnClickListener {
                    cancelRoutineAlarm(sched.id)
                    saveScheduledRoutines(loadScheduledRoutines().filterNot { it.id == sched.id })
                    refresh()
                }
            }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
            content.addView(scCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        }
    }
}

internal fun BridgeActivity.showCreateRoutineSheet(existing: TvRoutine? = null) {
    val isEditing = existing != null
    showSheet(if (isEditing) "Edit TV Routine" else "Create TV Routine") { popup, frame ->
        val body = column()
        val nameInput = input("e.g. Sports HDMI, Bedtime").apply {
            setSingleLine()
            textSize = 14f
            background = inputBackground(surfaceElevated, 14)
            setPadding(px(14), px(12), px(14), px(12))
            contentDescription = "Routine name"
            if (existing != null) setText(existing.name)
        }
        body.addView(text("ROUTINE NAME", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(5))
        })
        body.addView(nameInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

        val subtitleInput = input("Optional description (auto-generated if blank)").apply {
            setSingleLine()
            textSize = 13f
            background = inputBackground(surfaceElevated, 14)
            setPadding(px(14), px(11), px(14), px(11))
            contentDescription = "Routine description"
            if (existing != null) setText(existing.subtitle)
        }
        body.addView(text("DESCRIPTION", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(5))
        })
        body.addView(subtitleInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

        val steps = mutableListOf<RoutineStep>().apply {
            if (existing != null) addAll(existing.steps)
        }
        val stepsList = column()

        fun renderSteps() {
            stepsList.removeAllViews()
            if (steps.isEmpty()) {
                stepsList.addView(text("Tap buttons below to add steps to this routine.", 12, muted).apply {
                    background = card(surfaceElevated, 12, outlined = true)
                    setPadding(px(12), px(10), px(12), px(10))
                })
                return
            }
            steps.forEachIndexed { idx, step ->
                val stepRow = row().apply {
                    background = card(surfaceElevated, 12, outlined = true)
                    setPadding(px(12), px(8), px(8), px(8))
                    addView(text("${idx + 1}. ${step.describe()}", 12, ink, bold = true).apply {
                        typeface = monoTypeface
                    }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    if (idx > 0) {
                        addView(text("↑", 13, accent, bold = true).apply {
                            minWidth = px(34)
                            minHeight = px(38)
                            gravity = Gravity.CENTER
                            isClickable = true
                            isFocusable = true
                            contentDescription = "Move step ${idx + 1} up"
                            setOnClickListener {
                                val item = steps.removeAt(idx)
                                steps.add(idx - 1, item)
                                renderSteps()
                            }
                        })
                    }
                    if (idx < steps.lastIndex) {
                        addView(text("↓", 13, accent, bold = true).apply {
                            minWidth = px(34)
                            minHeight = px(38)
                            gravity = Gravity.CENTER
                            isClickable = true
                            isFocusable = true
                            contentDescription = "Move step ${idx + 1} down"
                            setOnClickListener {
                                val item = steps.removeAt(idx)
                                steps.add(idx + 1, item)
                                renderSteps()
                            }
                        })
                    }
                    addView(text("✕", 13, dangerInk, bold = true).apply {
                        minWidth = px(38)
                        minHeight = px(38)
                        gravity = Gravity.CENTER
                        isClickable = true
                        isFocusable = true
                        contentDescription = "Remove step ${idx + 1}"
                        setOnClickListener {
                            steps.removeAt(idx)
                            renderSteps()
                        }
                    })
                }
                stepsList.addView(stepRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
            }
        }
        renderSteps()

        body.addView(text("STEPS", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(6))
        })
        body.addView(stepsList, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

        body.addView(text("ADD STEP", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(6))
        })

        fun addStepRow(a: Pair<String, () -> Unit>, b: Pair<String, () -> Unit>) {
            val r = column()
            val b1 = button(a.first, action = a.second).apply { textSize = 12f }
            val b2 = button(b.first, action = b.second).apply { textSize = 12f }
            adaptiveGrid(r, listOf(b1, b2), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 360)
            body.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        }

        addStepRow(
            "+ Launch App" to {
                ask("Package ID to launch", "org.smarttube.stable") { entered ->
                    val pkg = runCatching { packageId(entered.trim()) }.getOrNull()
                    if (pkg != null) {
                        steps += RoutineStep(RoutineStepType.LAUNCH_APP, pkg)
                        renderSteps()
                    } else {
                        report("Enter a valid Android package ID (e.g. org.jellyfin.androidtv).", NoticeTone.ERROR)
                    }
                }
            },
            "+ Remote Key" to {
                choose("Choose TV key", ROUTINE_KEY_PRESETS.map { (label, code) ->
                    label to {
                        steps += RoutineStep(RoutineStepType.SEND_KEY, code.toString())
                        renderSteps()
                    }
                })
            }
        )
        addStepRow(
            "+ Open Link" to {
                ask("URL to open on TV", "https://") { entered ->
                    val safe = extractShareableUrl(entered)
                    if (safe != null) {
                        steps += RoutineStep(RoutineStepType.OPEN_URL, safe)
                        renderSteps()
                    } else {
                        report("Enter a valid http:// or https:// URL.", NoticeTone.ERROR)
                    }
                }
            },
            "+ Screensaver / Sleep" to {
                choose("Display action", listOf(
                    "Start Screensaver" to {
                        steps += RoutineStep(RoutineStepType.START_SCREENSAVER)
                        renderSteps()
                    },
                    "Put TV to Sleep" to {
                        steps += RoutineStep(RoutineStepType.SLEEP_TV)
                        renderSteps()
                    },
                    "Wait 1 second" to {
                        steps += RoutineStep(RoutineStepType.DELAY_MS, "1000")
                        renderSteps()
                    }
                ))
            }
        )
        addStepRow(
            "+ Direct HDMI Port" to {
                showHdmiInputSwitcherSheet { picked ->
                    steps += RoutineStep(RoutineStepType.SWITCH_HDMI, "${picked.id}|${picked.label}")
                    renderSteps()
                }
            },
            "+ Wait / Delay" to {
                choose("Insert Wait Delay", listOf(
                    "0.5 seconds (500 ms)" to { steps += RoutineStep(RoutineStepType.DELAY_MS, "500"); renderSteps() },
                    "1 second" to { steps += RoutineStep(RoutineStepType.DELAY_MS, "1000"); renderSteps() },
                    "2 seconds" to { steps += RoutineStep(RoutineStepType.DELAY_MS, "2000"); renderSteps() },
                    "3 seconds" to { steps += RoutineStep(RoutineStepType.DELAY_MS, "3000"); renderSteps() },
                    "5 seconds" to { steps += RoutineStep(RoutineStepType.DELAY_MS, "5000"); renderSteps() }
                ))
            }
        )

        attachSheetBody(frame, body)

        val btnRow = column()
        val cancelBtn = button(getString(R.string.action_cancel)) { popup.dismiss() }
        val saveBtn = button(if (isEditing) "Save Changes" else "Save Routine", emphasis = true) {
            val routineName = nameInput.text.toString().trim().take(36)
            if (routineName.isBlank()) {
                nameInput.error = "Enter a name for this routine."
                return@button
            }
            if (steps.isEmpty()) {
                report("Add at least one step before saving.", NoticeTone.ERROR)
                return@button
            }
            val enteredSubtitle = subtitleInput.text.toString().trim().take(80)
            val resolvedSubtitle = enteredSubtitle.ifBlank { steps.joinToString(" → ") { it.describe() } }
            val currentList = loadTvRoutines()
            if (existing != null) {
                val updated = existing.copy(
                    name = routineName,
                    subtitle = resolvedSubtitle,
                    steps = steps.toList()
                )
                val nextList = currentList.map { if (it.id == existing.id) updated else it }
                saveTvRoutines(nextList)
                popup.dismiss()
                report("Updated routine \"$routineName\".", NoticeTone.SUCCESS)
                refresh()
            } else {
                val created = TvRoutine(
                    id = "custom_${UUID.randomUUID().toString().take(8)}",
                    name = routineName,
                    subtitle = resolvedSubtitle,
                    steps = steps.toList(),
                    builtIn = false
                )
                saveTvRoutines(currentList + created)
                popup.dismiss()
                report("Saved routine \"$routineName\".", NoticeTone.SUCCESS)
                refresh()
            }
        }
        adaptiveGrid(btnRow, listOf(cancelBtn, saveBtn), compactCols = 1, wideCols = 2, gapDp = 10, rowGapDp = 8, compactThresholdDp = 340)
        frame.addView(btnRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(10) })
    }
}
