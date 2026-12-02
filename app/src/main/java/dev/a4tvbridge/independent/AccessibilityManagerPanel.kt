package dev.a4tvbridge.independent

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout

internal data class TvAccessibilityServiceItem(
    val componentName: String,
    val packageName: String,
    val enabled: Boolean,
    val isPopularTvHelper: Boolean
) {
    val shortServiceLabel: String
        get() = componentName.substringAfterLast('/').substringAfterLast('.')
}

internal data class TvAccessibilityState(
    val masterEnabled: Boolean,
    val enabledServicesRaw: String,
    val services: List<TvAccessibilityServiceItem>
) {
    val enabledCount: Int get() = services.count { it.enabled }
}

private val POPULAR_TV_A11Y_PACKAGES = setOf(
    "com.spocky.projengmenu",
    "flar2.homebutton",
    "dev.vodik7.tvquickactions",
    "dev.vodik7.tvquickactions.free",
    "me.efesser.flauncher",
    "com.wolf.firelauncher",
    "com.b.m.launcher",
    "com.google.android.marvin.talkback",
    "com.arlosoft.macrodroid"
)

internal fun parseTvAccessibilityState(rawOutput: String): TvAccessibilityState {
    var section = ""
    var masterOn = false
    var enabledRaw = ""
    val installedComponents = linkedSetOf<String>()
    val enabledComponents = linkedSetOf<String>()

    val compRegex = Regex("""([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+/[a-zA-Z0-9_.$]+)""")

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when (line) {
            "__a11y_on" -> { section = "on"; continue }
            "__a11y_enabled" -> { section = "enabled"; continue }
            "__a11y_installed" -> { section = "installed"; continue }
        }
        if (line.isEmpty() || line == "null") continue

        when (section) {
            "on" -> masterOn = line == "1" || line.equals("true", ignoreCase = true)
            "enabled" -> {
                if (enabledRaw.isEmpty()) enabledRaw = line
                line.split(':').map { it.trim() }.filter { it.contains('/') }.forEach { comp ->
                    val normalized = normalizeComponentName(comp)
                    enabledComponents.add(normalized)
                    installedComponents.add(normalized)
                }
            }
            "installed" -> {
                for (m in compRegex.findAll(line)) {
                    val comp = normalizeComponentName(m.groupValues[1])
                    installedComponents.add(comp)
                }
            }
        }
    }

    val items = installedComponents.map { comp ->
        val pkg = comp.substringBefore('/')
        TvAccessibilityServiceItem(
            componentName = comp,
            packageName = pkg,
            enabled = comp in enabledComponents,
            isPopularTvHelper = pkg in POPULAR_TV_A11Y_PACKAGES
        )
    }.sortedWith(
        compareByDescending<TvAccessibilityServiceItem> { it.isPopularTvHelper }
            .thenByDescending { it.enabled }
            .thenBy { displayName(it.packageName).lowercase() }
    )

    return TvAccessibilityState(
        masterEnabled = masterOn,
        enabledServicesRaw = enabledRaw,
        services = items
    )
}

internal fun normalizeComponentName(component: String): String {
    val pkg = component.substringBefore('/').trim()
    val cls = component.substringAfter('/', "").trim()
    if (cls.startsWith("$pkg.")) return "$pkg/${cls.removePrefix(pkg)}"
    return "$pkg/$cls"
}

internal fun toggleAccessibilityServiceInList(
    currentEnabled: Collection<String>,
    targetComponent: String,
    enable: Boolean
): List<String> {
    val normTarget = normalizeComponentName(targetComponent)
    val set = currentEnabled.map(::normalizeComponentName).toMutableSet()
    if (enable) set.add(normTarget) else set.remove(normTarget)
    return set.toList()
}

internal fun Context.saveAccessibilitySnapshot(tvSerial: String, components: Collection<String>) {
    getSharedPreferences("bridge", Context.MODE_PRIVATE)
        .edit()
        .putStringSet("a11y-snapshot-$tvSerial", components.map(::normalizeComponentName).toSet())
        .apply()
}

internal fun Context.loadAccessibilitySnapshot(tvSerial: String): Set<String> =
    getSharedPreferences("bridge", Context.MODE_PRIVATE)
        .getStringSet("a11y-snapshot-$tvSerial", emptySet())
        .orEmpty()

internal fun TvConnection.readTvAccessibilityState(): TvAccessibilityState {
    val raw = command("""
        echo "__a11y_on"
        settings get secure accessibility_enabled 2>/dev/null || echo 0
        echo "__a11y_enabled"
        settings get secure enabled_accessibility_services 2>/dev/null || true
        echo "__a11y_installed"
        cmd package query-services --brief -a android.accessibilityservice.AccessibilityService 2>/dev/null || true
        dumpsys accessibility 2>/dev/null | grep -oE '[a-zA-Z0-9_]+(\.[a-zA-Z0-9_]+)+/[a-zA-Z0-9_.$]+' | sort -u | head -n 40 || true
    """.trimIndent()).text
    return parseTvAccessibilityState(raw)
}

internal fun TvConnection.writeTvEnabledAccessibilityServices(components: Collection<String>) {
    val cleaned = components.map(::normalizeComponentName).filter { it.contains('/') }.distinct()
    val joined = cleaned.joinToString(":")
    val flag = if (cleaned.isNotEmpty()) "1" else "0"
    command("""
        settings put secure enabled_accessibility_services ${shellText(joined)} 2>/dev/null || true
        settings put secure accessibility_enabled $flag 2>/dev/null || true
    """.trimIndent())
}

internal fun BridgeActivity.accessibilityManagerPage() {
    val tv = connection ?: return
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Accessibility Service Manager & Auto-Repair",
        "Instantly toggle or restore Accessibility permissions for Projectivy Launcher, Button Mapper & tvQuickActions after TV reboots"
    )

    val host = column()
    host.addView(text("Reading installed & enabled TV Accessibility services…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadState() {
        tvTask({ readTvAccessibilityState() }) { state ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val savedSnapshot = loadAccessibilitySnapshot(tv.serial)
            val currentEnabled = state.services.filter { it.enabled }.map { it.componentName }

            // 1. Auto-Repair Snapshot Hero Card
            val hero = outlinedCard(field, radius = 18, stroke = 1)
            val top = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                val col = column().apply {
                    addView(text("Accessibility Auto-Repair Guard", 15, bold = true))
                    val detail = if (savedSnapshot.isNotEmpty()) {
                        "${state.enabledCount} active now · ${savedSnapshot.size} saved in Known-Good Snapshot"
                    } else {
                        "${state.enabledCount} of ${state.services.size} service(s) currently active on TV"
                    }
                    addView(text(detail, 12, muted).apply { setPadding(0, px(3), 0, 0) })
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                addView(text(if (state.masterEnabled) "ACTIVE" else "OFF", 10, if (state.masterEnabled) successInk else orange, bold = true).apply {
                    background = card(if (state.masterEnabled) greenBg else warningBg, 9, outlined = true)
                    setPadding(px(9), px(4), px(9), px(4))
                })
            }
            hero.addView(top)

            val btnHost = column()
            adaptiveGrid(
                parent = btnHost,
                views = listOf(
                    button("Save Known-Good") {
                        if (currentEnabled.isEmpty()) {
                            report("Enable at least one Accessibility service first before saving a snapshot.", NoticeTone.INFO)
                            return@button
                        }
                        saveAccessibilitySnapshot(tv.serial, currentEnabled)
                        report("Saved ${currentEnabled.size} Accessibility service(s) for 1-tap post-reboot repair.", NoticeTone.SUCCESS)
                        loadState()
                    },
                    button("1-Tap Auto-Repair", emphasis = true) {
                        val targetList = if (savedSnapshot.isNotEmpty()) savedSnapshot.toList() else currentEnabled
                        if (targetList.isEmpty()) {
                            report("No saved snapshot yet. Enable your launcher/remapper below, then tap Save Known-Good.", NoticeTone.INFO)
                            return@button
                        }
                        tvTask({ writeTvEnabledAccessibilityServices(targetList) }) {
                            report("Restored ${targetList.size} Accessibility service(s) on TV.", NoticeTone.SUCCESS)
                            loadState()
                        }
                    }
                ),
                compactCols = 1,
                wideCols = 2,
                gapDp = 8,
                rowGapDp = 8,
                compactThresholdDp = 360
            )
            hero.addView(btnHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(10) })
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // 2. Installed Services List
            host.addView(
                sectionLabel("TV Accessibility Services (${state.services.size})", "TV Settings") {
                    tvTask({ command("am start -a android.settings.ACCESSIBILITY_SETTINGS >/dev/null 2>&1 || true") }) {
                        report("Opened TV Accessibility Settings.", NoticeTone.SUCCESS)
                    }
                },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) }
            )

            if (state.services.isEmpty()) {
                host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                    addView(text("No Accessibility services reported by this TV.", 13, muted))
                })
            } else {
                for (svc in state.services) {
                    val card = outlinedCard(if (svc.enabled) greenBg else field, radius = 15, stroke = 1)
                    val r = row().apply { gravity = Gravity.CENTER_VERTICAL }
                    r.addView(appBadge(svc.packageName), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                    val col = column().apply {
                        val title = displayName(svc.packageName) + if (svc.isPopularTvHelper) " ★" else ""
                        addView(text(title, 14, ink, bold = true))
                        addView(text("${svc.shortServiceLabel} · ${svc.packageName}", 11, muted).apply {
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    val nextEnable = !svc.enabled
                    r.addView(button(if (svc.enabled) "Disable" else "Enable", emphasis = !svc.enabled) {
                        val updated = toggleAccessibilityServiceInList(currentEnabled, svc.componentName, nextEnable)
                        tvTask({ writeTvEnabledAccessibilityServices(updated) }) {
                            report(
                                if (nextEnable) "Enabled Accessibility for ${displayName(svc.packageName)}."
                                else "Disabled Accessibility for ${displayName(svc.packageName)}.",
                                NoticeTone.SUCCESS
                            )
                            loadState()
                        }
                    })
                    card.addView(r)
                    host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
            }
        }
    }

    loadState()
}
