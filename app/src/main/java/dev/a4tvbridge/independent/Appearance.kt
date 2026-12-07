package dev.a4tvbridge.independent

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

internal enum class Appearance(val label: String, val summary: String) {
    SYSTEM("System Default", "Follow Android’s light or dark setting."),
    LIGHT("Light", "Crisp white surfaces with cool slate borders."),
    DARK("Dark", "Deep slate-black with ocean-blue controls.");

    fun usesDark(systemDark: Boolean) = this == DARK || (this == SYSTEM && systemDark)

    companion object {
        fun read(value: String?): Appearance = when (value?.uppercase(java.util.Locale.ROOT)) {
            "LIGHT", "WHITE", "GLACIER", "SANDSTONE", "ORIGINAL" -> LIGHT
            "DARK", "MIDNIGHT", "AMOLED" -> DARK
            else -> SYSTEM
        }
    }
}

internal enum class AppMode(val label: String, val badge: String, val summary: String) {
    LITE(
        "Lite",
        "Essential",
        "Clean, fast layout with Remote, Apps, Files, ADB Shell, Clean Up TV, Free Space & Ad-Block."
    ),
    ADVANCED(
        "Advanced",
        "Full Suite",
        "All 60+ TV tools, live telemetry metrics, ADB Shell terminal & specialized toolboxes."
    );

    companion object {
        const val PREF_KEY = "app_mode"

        fun read(value: String?): AppMode = when (value?.uppercase(java.util.Locale.ROOT)) {
            "ADVANCED", "FULL", "PRO" -> ADVANCED
            else -> LITE
        }
    }
}

internal fun BridgeActivity.appModeChoice(): AppMode =
    AppMode.read(preferences.getString(AppMode.PREF_KEY, null))

internal fun BridgeActivity.isLiteMode(): Boolean = appModeChoice() == AppMode.LITE

internal const val PREF_LIVE_METRICS_ENABLED = "live_tv_metrics_enabled"

internal fun BridgeActivity.setAppMode(mode: AppMode) {
    preferences.edit().putString(AppMode.PREF_KEY, mode.name).apply()
}

internal fun BridgeActivity.liveMetricsEnabled(): Boolean =
    preferences.getBoolean(PREF_LIVE_METRICS_ENABLED, true)

internal fun BridgeActivity.setLiveMetricsEnabled(enabled: Boolean) {
    preferences.edit().putBoolean(PREF_LIVE_METRICS_ENABLED, enabled).apply()
}

internal fun BridgeActivity.appearanceChoice(): Appearance {
    val saved = preferences.getString("theme", null)
        ?: getSharedPreferences("appearance", Context.MODE_PRIVATE).getString("theme", null)
    return Appearance.read(saved)
}

internal fun BridgeActivity.dynamicColorEnabled(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && preferences.getBoolean("dynamic_color", false)

internal fun Context.systemUsesDark() =
    resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

internal data class PhoneAppBackupSummary(
    val exportedAt: String,
    val appVersion: String,
    val appMode: String,
    val themeMode: String,
    val dynamicColor: Boolean,
    val totalKeys: Int,
    val savedTvCount: Int,
    val routinesCount: Int,
    val quickActionsCount: Int
)

private val PHONE_APP_PREF_STORES = listOf("bridge", "appearance", "remote_key_remaps")

internal fun Context.exportPhoneAppBackupJson(): String {
    val storesObj = org.json.JSONObject()
    for (storeName in PHONE_APP_PREF_STORES) {
        val prefs = getSharedPreferences(storeName, Context.MODE_PRIVATE)
        val entriesArr = org.json.JSONArray()
        for ((key, value) in prefs.all.entries.sortedBy { it.key }) {
            if (key.isBlank() || value == null) continue
            val entry = org.json.JSONObject().put("key", key)
            when (value) {
                is Boolean -> entry.put("type", "boolean").put("value", value)
                is Int -> entry.put("type", "int").put("value", value)
                is Long -> entry.put("type", "long").put("value", value)
                is Float -> entry.put("type", "float").put("value", value.toDouble())
                is String -> entry.put("type", "string").put("value", value)
                is Set<*> -> {
                    val setArr = org.json.JSONArray()
                    value.filterIsInstance<String>().sorted().forEach { setArr.put(it) }
                    entry.put("type", "string_set").put("value", setArr)
                }
                else -> continue
            }
            entriesArr.put(entry)
        }
        storesObj.put(storeName, entriesArr)
    }

    val timestamp = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US).format(java.util.Date())
    return org.json.JSONObject()
        .put("schema", "a4tvbridge_phone_app_backup")
        .put("schemaVersion", 1)
        .put("appVersion", BuildConfig.VERSION_NAME)
        .put("exportedAt", timestamp)
        .put("stores", storesObj)
        .toString(2)
}

internal fun Context.inspectPhoneAppBackupJson(rawJson: String): PhoneAppBackupSummary {
    val root = org.json.JSONObject(rawJson)
    val schema = root.optString("schema", "")
    require(schema == "a4tvbridge_phone_app_backup") {
        "Not a valid A4 TV Bridge phone app backup file."
    }
    val storesObj = root.optJSONObject("stores")
        ?: throw IllegalArgumentException("Backup file is missing settings data.")

    var totalKeys = 0
    var appMode = AppMode.LITE.label
    var themeMode = "System Default"
    var dynamicColor = false
    var savedTvCount = 0
    var routinesCount = 0
    var quickActionsCount = DEFAULT_QUICK_ACTION_FEATURE_IDS.size

    for (storeName in PHONE_APP_PREF_STORES) {
        val arr = storesObj.optJSONArray(storeName) ?: continue
        totalKeys += arr.length()
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val key = item.optString("key", "")
            when (key) {
                AppMode.PREF_KEY -> appMode = AppMode.read(item.optString("value", "")).label
                "theme" -> themeMode = Appearance.read(item.optString("value", null)).label
                "dynamic_color" -> dynamicColor = item.optBoolean("value", false)
                "saved_tvs" -> {
                    val lines = item.optString("value", "").lines().filter { it.isNotBlank() }
                    savedTvCount = lines.size
                }
                "tv_routines_json" -> {
                    routinesCount = runCatching { org.json.JSONArray(item.optString("value", "[]")).length() }.getOrDefault(0)
                }
                "home_quick_action_feature_ids" -> {
                    val ids = item.optString("value", "").split(",").map { it.trim() }.filter { it.isNotEmpty() }
                    quickActionsCount = ids.size
                }
            }
        }
    }

    return PhoneAppBackupSummary(
        exportedAt = root.optString("exportedAt", "Unknown date"),
        appVersion = root.optString("appVersion", BuildConfig.VERSION_NAME),
        appMode = appMode,
        themeMode = themeMode,
        dynamicColor = dynamicColor,
        totalKeys = totalKeys,
        savedTvCount = savedTvCount,
        routinesCount = routinesCount,
        quickActionsCount = quickActionsCount
    )
}

internal fun Context.restorePhoneAppBackupJson(rawJson: String, clearExisting: Boolean = false): PhoneAppBackupSummary {
    val summary = inspectPhoneAppBackupJson(rawJson)
    val root = org.json.JSONObject(rawJson)
    val storesObj = root.getJSONObject("stores")

    for (storeName in PHONE_APP_PREF_STORES) {
        val prefs = getSharedPreferences(storeName, Context.MODE_PRIVATE)
        val editor = prefs.edit()
        if (clearExisting) editor.clear()
        val arr = storesObj.optJSONArray(storeName)
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val key = item.optString("key", "")
                if (key.isBlank()) continue
                when (item.optString("type", "")) {
                    "boolean" -> editor.putBoolean(key, item.optBoolean("value", false))
                    "int" -> editor.putInt(key, item.optInt("value", 0))
                    "long" -> editor.putLong(key, item.optLong("value", 0L))
                    "float" -> editor.putFloat(key, item.optDouble("value", 0.0).toFloat())
                    "string" -> editor.putString(key, item.optString("value", ""))
                    "string_set" -> {
                        val setArr = item.optJSONArray("value") ?: org.json.JSONArray()
                        val set = linkedSetOf<String>()
                        for (s in 0 until setArr.length()) {
                            set += setArr.optString(s, "")
                        }
                        editor.putStringSet(key, set)
                    }
                }
            }
        }
        editor.apply()
    }
    return summary
}

internal fun BridgeActivity.appearancePage() {
    pageHeader("App Settings", "App mode, theme & appearance, phone app backup & restore")

    // 1. APP MODE SECTION (Advanced & Lite)
    content.addView(sectionLabel(getString(R.string.settings_mode_section)),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

    val selectedMode = appModeChoice()
    for (mode in AppMode.entries) {
        val active = selectedMode == mode
        val modeLabel = if (mode == AppMode.ADVANCED) getString(R.string.mode_advanced_label) else getString(R.string.mode_lite_label)
        val modeBadge = if (mode == AppMode.ADVANCED) getString(R.string.mode_advanced_badge) else getString(R.string.mode_lite_badge)
        val modeSummary = if (mode == AppMode.ADVANCED) getString(R.string.mode_advanced_summary) else getString(R.string.mode_lite_summary)
        val modeIcon = if (mode == AppMode.ADVANCED) Mark.TUNE else Mark.SPARK
        val modeAccent = if (mode == AppMode.ADVANCED) accent else green
        val modeFill = if (mode == AppMode.ADVANCED) tint else greenBg

        val modeTile = row().apply {
            minimumHeight = px(74)
            setPadding(px(14), px(12), px(14), px(12))
            val tileSurface = card(if (active) tint else field, corner).apply {
                if (active) setStroke(px(2), accent)
            }
            background = interactiveBackground(tileSurface)
            isFocusable = true
            isClickable = true
            isSelected = active
            contentDescription = modeLabel
            setOnClickListener {
                if (!active) {
                    setAppMode(mode)
                    refresh()
                    report("Switched to $modeLabel mode.", NoticeTone.SUCCESS)
                }
            }
        }
        val iconBadge = FrameLayout(this).apply {
            background = card(if (active) modeFill else surfaceElevated, 12, outlined = false).apply {
                setStroke(px(1), if (active) modeAccent else edge)
            }
            addView(
                Glyph(this@appearancePage, modeIcon, if (active) modeAccent else muted, 18),
                FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER)
            )
        }
        modeTile.addView(iconBadge, LinearLayout.LayoutParams(px(36), px(36)))

        val legend = column().apply {
            val titleRow = row().apply {
                addView(text(modeLabel, 16, bold = true))
                addView(text(modeBadge, 11, if (active) modeAccent else muted, bold = true).apply {
                    background = card(if (active) modeFill else surfaceElevated, 8, outlined = false).apply {
                        setStroke(px(1), if (active) modeAccent else edge)
                    }
                    setPadding(px(8), px(2), px(8), px(2))
                }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
                    marginStart = px(8)
                })
            }
            addView(titleRow)
            addView(text(modeSummary, 13, muted).apply {
                setPadding(0, px(4), 0, 0)
                setLineSpacing(px(2).toFloat(), 1f)
            })
        }
        modeTile.addView(legend, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
            marginStart = px(12)
            marginEnd = px(10)
        })

        val radio = object : View(this) {
            private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (active) accent else muted
                strokeWidth = resources.displayMetrics.density * 2
            }
            override fun onDraw(canvas: Canvas) {
                val center = width / 2f
                brush.style = Paint.Style.STROKE
                canvas.drawCircle(center, height / 2f, center - brush.strokeWidth, brush)
                if (active) {
                    brush.style = Paint.Style.FILL
                    canvas.drawCircle(center, height / 2f, center * .52f, brush)
                }
            }
        }
        modeTile.addView(radio, LinearLayout.LayoutParams(px(22), px(22)).apply { gravity = Gravity.CENTER_VERTICAL })
        content.addView(modeTile, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
    }

    // 2. DUAL CONNECTIVITY (BT HID + WI-FI ADB) SECTION
    content.addView(sectionLabel("Connectivity & latency"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6); bottomMargin = px(8) })

    val btSnap = BluetoothHidController.currentStatus(this)
    val btActive = BluetoothHidController.isReadyForFastInput(this)
    val dualCard = row().apply {
        minimumHeight = px(70)
        setPadding(px(14), px(12), px(14), px(12))
        val surfaceBg = card(if (btActive) greenBg else field, corner).apply {
            if (btActive) setStroke(px(2), greenStroke)
        }
        background = interactiveBackground(surfaceBg)
        isFocusable = true
        isClickable = true
        contentDescription = "Hybrid Dual Connectivity (Bluetooth HID + Wi-Fi)"
        setOnClickListener { showBluetoothHidSheet() }
    }
    val dualIcon = FrameLayout(this).apply {
        background = card(if (btActive) greenBg else tint, 12, outlined = false).apply {
            setStroke(px(1), if (btActive) greenStroke else accent)
        }
        addView(
            Glyph(this@appearancePage, Mark.WIFI, if (btActive) green else accent, 18),
            FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER)
        )
    }
    dualCard.addView(dualIcon, LinearLayout.LayoutParams(px(36), px(36)))
    val dualCopy = column().apply {
        addView(text("Dual Connectivity (BT HID + Wi-Fi)", 15, bold = true))
        val dualSub = when {
            btActive -> "Connected to ${btSnap.hostName ?: "TV"} · Remote, Keyboard & Mouse at ~10ms"
            !BluetoothHidController.isDualModeEnabled(this@appearancePage) -> "Paused · Tap to enable low-latency Bluetooth HID alongside Wi-Fi ADB."
            else -> "Pair TV over Bluetooth for ~10ms Remote & native TV mouse cursor alongside Wi-Fi ADB."
        }
        addView(text(dualSub, 12, muted).apply {
            setPadding(0, px(3), 0, 0)
            setLineSpacing(px(2).toFloat(), 1f)
        })
    }
    dualCard.addView(dualCopy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
        marginStart = px(12)
        marginEnd = px(8)
    })
    dualCard.addView(text(if (btActive) "Active" else "Setup", 11, if (btActive) green else accent, bold = true).apply {
        background = card(if (btActive) greenBg else tint, 10, outlined = false).apply {
            setStroke(px(1), if (btActive) greenStroke else accent)
        }
        setPadding(px(10), px(5), px(10), px(5))
    })
    content.addView(dualCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

    val widgetsCard = row().apply {
        minimumHeight = px(68)
        setPadding(px(14), px(12), px(14), px(12))
        background = interactiveBackground(card(field, corner))
        isFocusable = true
        isClickable = true
        contentDescription = "Home Screen Widgets"
        setOnClickListener { showHomeWidgetsSheet() }
    }
    val widgetsIcon = FrameLayout(this).apply {
        background = card(tint, 12, outlined = false).apply { setStroke(px(1), accent) }
        addView(
            Glyph(this@appearancePage, Mark.APPS, accent, 18),
            FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER)
        )
    }
    widgetsCard.addView(widgetsIcon, LinearLayout.LayoutParams(px(36), px(36)))
    val widgetsCopy = column().apply {
        addView(text("Home Screen Widgets", 15, bold = true))
        addView(text("Add resizable Full Remote, Quick Bar, Mini D-Pad & Media widgets to your phone home screen.", 12, muted).apply {
            setPadding(0, px(3), 0, 0)
            setLineSpacing(px(2).toFloat(), 1f)
        })
    }
    widgetsCard.addView(widgetsCopy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
        marginStart = px(12)
        marginEnd = px(8)
    })
    widgetsCard.addView(text("4 widgets", 11, accent, bold = true).apply {
        background = card(tint, 10, outlined = false).apply { setStroke(px(1), accent) }
        setPadding(px(10), px(5), px(10), px(5))
    })
    content.addView(widgetsCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

    // 3. THEME & APPEARANCE SECTION
    content.addView(sectionLabel("Theme & appearance"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6); bottomMargin = px(8) })

    val selected = appearanceChoice()
    for (choice in Appearance.entries) {
        val sampleDark = choice.usesDark(systemUsesDark())
        val active = selected == choice
        val tile = row().apply {
            minimumHeight = px(70)
            setPadding(px(14), px(12), px(14), px(12))
            val tileSurface = card(if (active) tint else field, corner).apply { if (active) setStroke(px(2), accent) }
            background = interactiveBackground(tileSurface)
            isFocusable = true
            isClickable = true
            isSelected = active
            contentDescription = choice.label
            setOnClickListener {
                if (!active) {
                    preferences.edit().putString("theme", choice.name).apply()
                    refresh()
                }
            }
        }
        val previewBg = if (sampleDark) 0xFF142835.toInt() else 0xFFDDF3FC.toInt()
        val preview = View(this).apply {
            background = card(previewBg, 32, outlined = false)
        }
        val swatch = object : View(this) {
            private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (sampleDark) 0xFF38BDF8.toInt() else 0xFF00587B.toInt()
            }
            override fun onDraw(canvas: Canvas) {
                canvas.drawCircle(width / 2f, height / 2f, width / 4f, brush)
            }
        }
        val layered = FrameLayout(this).apply {
            addView(preview)
            addView(swatch)
        }
        tile.addView(layered, LinearLayout.LayoutParams(px(32), px(32)))
        val legend = column().apply {
            addView(text(choice.label, 16, bold = true))
            addView(text(choice.summary, 13, muted).apply { setPadding(0, px(3), 0, 0) })
        }
        tile.addView(legend, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
            marginStart = px(12)
            marginEnd = px(10)
        })
        val radio = object : View(this) {
            private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (active) accent else muted
                strokeWidth = resources.displayMetrics.density * 2
            }
            override fun onDraw(canvas: Canvas) {
                val center = width / 2f
                brush.style = Paint.Style.STROKE
                canvas.drawCircle(center, height / 2f, center - brush.strokeWidth, brush)
                if (active) {
                    brush.style = Paint.Style.FILL
                    canvas.drawCircle(center, height / 2f, center * .52f, brush)
                }
            }
        }
        tile.addView(radio, LinearLayout.LayoutParams(px(22), px(22)).apply { gravity = Gravity.CENTER_VERTICAL })
        content.addView(tile, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val dynOn = dynamicColorEnabled()
        content.addView(sectionLabel("Accent color"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6); bottomMargin = px(8) })
        val dynCard = row().apply {
            minimumHeight = px(66)
            setPadding(px(14), px(12), px(14), px(12))
            val bg = card(if (dynOn) tint else field, corner).apply {
                if (dynOn) setStroke(px(2), accent)
            }
            background = RippleDrawable(ColorStateList.valueOf(ripple), bg, null)
            isFocusable = true
            isClickable = true
            isSelected = dynOn
            contentDescription = "Material You Dynamic Color"
            setOnClickListener {
                preferences.edit().putBoolean("dynamic_color", !dynOn).apply()
                refresh()
            }
        }
        val copy = column().apply {
            addView(text("Material You Dynamic Color", 15, bold = true))
            addView(text("Match accent controls to your Android wallpaper palette.", 12, muted).apply {
                setPadding(0, px(3), 0, 0)
            })
        }
        dynCard.addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(10) })
        dynCard.addView(text(if (dynOn) "On" else "Off", 12, if (dynOn) onAccent else muted, bold = true).apply {
            background = if (dynOn) rounded(accentStrong, 12) else card(surfaceElevated, 12, outlined = true)
            setPadding(px(12), px(6), px(12), px(6))
        })
        content.addView(dynCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })
    }

    // 2. PHONE APP BACKUP & RESTORE SECTION
    content.addView(sectionLabel("Phone app backup & restore"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6); bottomMargin = px(8) })

    val savedTvsCount = TvDirectory(this).saved().size
    val routinesCount = loadTvRoutines().size
    val quickActionsCount = loadQuickActionFeatureIds().size
    val totalPrefCount = PHONE_APP_PREF_STORES.sumOf { getSharedPreferences(it, Context.MODE_PRIVATE).all.size }

    val backupCard = outlinedCard(field, radius = 18, stroke = 1)
    val headerRow = row().apply {
        val iconBox = FrameLayout(this@appearancePage).apply {
            background = card(tint, 11, outlined = false).apply { setStroke(px(1), accent) }
            addView(Glyph(this@appearancePage, Mark.DOCUMENT, accent, 18),
                FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
        }
        addView(iconBox, LinearLayout.LayoutParams(px(38), px(38)).apply { marginEnd = px(12) })
        val titleCol = column().apply {
            addView(text("Phone App Data & Settings Backup", 15, ink, bold = true))
            addView(text("Back up or restore your phone app theme, Quick Actions layout, saved TVs, routines, schedules, webhooks & preferences.", 12, muted).apply {
                setPadding(0, px(3), 0, 0)
                setLineSpacing(px(2).toFloat(), 1f)
            })
        }
        addView(titleCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
    }
    backupCard.addView(headerRow)

    val summaryStats = "Mode: ${selectedMode.label}  ·  Theme: ${selected.label}  ·  Saved TVs: $savedTvsCount  ·  Quick Actions: $quickActionsCount  ·  Routines: $routinesCount  ·  Settings keys: $totalPrefCount"
    backupCard.addView(text(summaryStats, 11, accent).apply {
        typeface = monoTypeface
        background = card(surfaceElevated, 12, outlined = true)
        setPadding(px(12), px(9), px(12), px(9))
        setLineSpacing(px(2).toFloat(), 1f)
    }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        topMargin = px(12)
        bottomMargin = px(12)
    })

    val exportBtn = button("Backup Phone App Data (.json)", emphasis = true) {
        backgroundTask({
            val json = exportPhoneAppBackupJson()
            val out = java.io.File(cacheDir, "a4-tv-bridge-phone-backup.json")
            out.writeText(json, Charsets.UTF_8)
            out
        }) { file ->
            val dateSlug = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
            saveDocument(file, "a4-tv-bridge-app-backup-$dateSlug.json", "application/json")
        }
    }
    val importBtn = button("Restore Phone App Data") {
        chooseDocuments("application/json", multiple = false) { uris ->
            val uri = uris.firstOrNull() ?: return@chooseDocuments
            backgroundTask({
                val raw = contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: error("Could not read the selected backup file.")
                raw to inspectPhoneAppBackupJson(raw)
            }) { (raw, summary) ->
                val details = "Backup from ${summary.exportedAt} (v${summary.appVersion})\n" +
                    "• Mode: ${summary.appMode}  ·  Theme: ${summary.themeMode} (Dynamic Color: ${if (summary.dynamicColor) "On" else "Off"})\n" +
                    "• Saved TVs: ${summary.savedTvCount}  ·  Quick Actions: ${summary.quickActionsCount}\n" +
                    "• Routines: ${summary.routinesCount}  ·  Settings entries: ${summary.totalKeys}\n\n" +
                    "Restore all phone app settings, theme, and saved data now?"
                confirm("Restore Phone App Backup?", details) {
                    runCatching {
                        restorePhoneAppBackupJson(raw, clearExisting = true)
                    }.onSuccess {
                        TvRemoteWidgetProvider.refreshAll(this)
                        refresh()
                        report("Restored phone app settings, theme & data (${summary.totalKeys} entries).", NoticeTone.SUCCESS)
                    }.onFailure { err ->
                        report(err.message ?: "Could not restore backup.", NoticeTone.ERROR)
                    }
                }
            }
        }
    }
    val btnGrid = column()
    adaptiveGrid(btnGrid, listOf(exportBtn, importBtn), compactCols = 1, wideCols = 2, gapDp = 10, rowGapDp = 8, compactThresholdDp = 400)
    backupCard.addView(btnGrid, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    val resetRow = row().apply {
        gravity = Gravity.END
        setPadding(0, px(8), 0, 0)
    }
    resetRow.addView(textButton("Reset Phone App Settings to Default", "Reset phone app settings") {
        confirm(
            "Reset phone app settings?",
            "Reset theme, Quick Actions layout, custom routines, and local app preferences on this phone back to factory defaults?"
        ) {
            for (storeName in PHONE_APP_PREF_STORES) {
                getSharedPreferences(storeName, Context.MODE_PRIVATE).edit().clear().apply()
            }
            TvRemoteWidgetProvider.refreshAll(this)
            refresh()
            report("Reset phone app settings to default.", NoticeTone.INFO)
        }
    }.apply { setTextColor(dangerInk) })
    backupCard.addView(resetRow)

    content.addView(backupCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    content.addView(textButton("About A4 TV Bridge") { openAbout() },
        LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { topMargin = px(4) })
}

internal fun BridgeActivity.appLogoRes(): Int = R.drawable.a4_mark



