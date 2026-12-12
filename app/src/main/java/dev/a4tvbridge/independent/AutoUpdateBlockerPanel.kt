package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class SideloadedAppInstallerInfo(
    val packageName: String,
    val installerPackage: String
) {
    val isPlayStoreManaged: Boolean
        get() = installerPackage.equals("com.android.vending", ignoreCase = true)
    val isProtectedFromPlayAutoUpdate: Boolean
        get() = !isPlayStoreManaged
    val installerLabel: String
        get() = when {
            isPlayStoreManaged -> "Google Play Store (Auto-Update Vulnerable)"
            installerPackage.isBlank() || installerPackage.equals("null", true) -> "Detached / ADB Sideload (Protected)"
            else -> "Sideloaded via $installerPackage (Protected)"
        }
}

internal data class AutoUpdateGuardState(
    val playStoreBackgroundRestricted: Boolean,
    val apps: List<SideloadedAppInstallerInfo>
) {
    val playManagedCount: Int get() = apps.count { it.isPlayStoreManaged }
    val protectedCount: Int get() = apps.count { it.isProtectedFromPlayAutoUpdate }
}

internal fun parseAutoUpdateGuardState(rawOutput: String): AutoUpdateGuardState {
    var section = ""
    var playRestricted = false
    val apps = mutableListOf<SideloadedAppInstallerInfo>()

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when (line) {
            "__vending_ops" -> { section = "vending"; continue }
            "__pkg_installers" -> { section = "pkgs"; continue }
        }
        if (line.isEmpty()) continue

        when (section) {
            "vending" -> {
                if (line.contains("RUN_ANY_IN_BACKGROUND: ignore", true) ||
                    line.contains("RUN_IN_BACKGROUND: ignore", true)
                ) {
                    playRestricted = true
                }
            }
            "pkgs" -> {
                // package:org.smarttube.stable  installer=com.android.vending
                // or package:org.xbmc.kodi  installer=null
                if (line.startsWith("package:")) {
                    val afterPrefix = line.removePrefix("package:")
                    val pkg = afterPrefix.substringBefore(' ').trim()
                    val installer = afterPrefix.substringAfter("installer=", "").trim()
                    if (pkg.isNotEmpty() && !isCoreProtectedPackage(pkg)) {
                        apps += SideloadedAppInstallerInfo(pkg, installer)
                    }
                }
            }
        }
    }

    val sorted = apps.sortedWith(
        compareByDescending<SideloadedAppInstallerInfo> { it.isPlayStoreManaged }
            .thenBy { displayName(it.packageName).lowercase() }
    )
    return AutoUpdateGuardState(playRestricted, sorted)
}

internal fun TvConnection.readAutoUpdateGuardState(): AutoUpdateGuardState {
    val raw = command("""
        echo "__vending_ops"
        cmd appops get com.android.vending 2>/dev/null | grep -iE 'RUN_ANY_IN_BACKGROUND|RUN_IN_BACKGROUND' || true
        echo "__pkg_installers"
        pm list packages -i -3 --user 0 2>/dev/null || pm list packages -i -3 2>/dev/null || true
    """.trimIndent()).text
    return parseAutoUpdateGuardState(raw)
}

internal fun TvConnection.setPlayStoreBackgroundUpdateBlock(blocked: Boolean) {
    val mode = if (blocked) "ignore" else "allow"
    command("""
        cmd appops set com.android.vending RUN_ANY_IN_BACKGROUND $mode 2>/dev/null || true
        cmd appops set com.android.vending RUN_IN_BACKGROUND $mode 2>/dev/null || true
        if [ "$mode" = "ignore" ]; then
            am force-stop com.android.vending 2>/dev/null || true
        fi
    """.trimIndent())
}

internal fun TvConnection.setAppVersionUpdateFreeze(packageName: String, freezeFromPlayStore: Boolean): Pair<Boolean, String> {
    val safePkg = packageId(packageName)
    val cmd = if (freezeFromPlayStore) {
        "pm set-installer ${shellText(safePkg)} com.android.shell 2>&1"
    } else {
        "pm set-installer ${shellText(safePkg)} com.android.vending 2>&1"
    }
    val res = runAsRoot(cmd)
    val out = res.text.trim()
    val failed = res.status != 0 ||
        out.contains("Exception", ignoreCase = true) ||
        out.contains("Error", ignoreCase = true) ||
        out.contains("Failure", ignoreCase = true)
    return if (!failed) {
        true to if (freezeFromPlayStore) "Detached ${displayName(safePkg)} from Play Store auto-updates."
        else "Relinked ${displayName(safePkg)} to Google Play Store."
    } else {
        false to "Android 11+ blocks 'pm set-installer' over non-rooted ADB. Use the global Play Store Background Blocker above or disable auto-update in Play Store."
    }
}

internal fun BridgeActivity.autoUpdateBlockerPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Play Store Auto-Update Blocker & App Version Freeze",
        "Prevent Google Play from silently overwriting your sideloaded or custom TV apps (Kodi, SmartTube, custom APK builds)"
    )
    capabilityBanner(TvFeature.AUTO_UPDATE_GUARD)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })
    }

    val host = column()
    host.addView(text("Inspecting Play Store background state & package installer ownership…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadState() {
        tvTask({ readAutoUpdateGuardState() }) { state ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. Global Play Store Background Auto-Update Throttle Card
            val hero = outlinedCard(if (state.playStoreBackgroundRestricted) greenBg else field, radius = 18, stroke = 1)
            val top = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                val col = column().apply {
                    addView(text("Block Play Store Background Auto-Updates", 15, bold = true))
                    addView(text(
                        "Restricts com.android.vending from running silent background auto-updates while keeping manual Play Store installs working whenever you open the store.",
                        12,
                        muted
                    ).apply { setPadding(0, px(3), 0, 0) })
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(10) })
                val badgeTone = if (state.playStoreBackgroundRestricted) successInk else orange
                addView(text(if (state.playStoreBackgroundRestricted) "GUARDED" else "AUTO", 10, badgeTone, bold = true).apply {
                    background = card(if (state.playStoreBackgroundRestricted) field else warningBg, 9, outlined = true)
                    setPadding(px(9), px(4), px(9), px(4))
                })
            }
            hero.addView(top)
            hero.addView(button(
                if (state.playStoreBackgroundRestricted) "Allow Play Store Background Auto-Updates" else "Block Background Play Store Auto-Updates",
                emphasis = !state.playStoreBackgroundRestricted
            ) {
                val next = !state.playStoreBackgroundRestricted
                tvTask({ setPlayStoreBackgroundUpdateBlock(next) }) {
                    report(
                        if (next) "Blocked silent background Play Store auto-updates."
                        else "Re-enabled Play Store background updates.",
                        NoticeTone.SUCCESS
                    )
                    loadState()
                }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(10) })
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(14)
            })

            // 2. Per-App Version Freeze (Detach from Play Store Ownership)
            host.addView(
                sectionLabel("Per-App Version Freeze (${state.protectedCount} protected · ${state.playManagedCount} Play-linked)"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) }
            )

            for (app in state.apps) {
                val card = outlinedCard(field, radius = 15, stroke = 1)
                val r = row().apply { gravity = Gravity.CENTER_VERTICAL }
                r.addView(appBadge(app.packageName), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                val info = column().apply {
                    addView(text(displayName(app.packageName), 14, ink, bold = true))
                    addView(text(
                        "${app.packageName} · ${app.installerLabel}",
                        11,
                        if (app.isProtectedFromPlayAutoUpdate) successInk else orange
                    ).apply { setPadding(0, px(2), 0, 0) })
                }
                r.addView(info, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

                val btnLabel = if (app.isPlayStoreManaged) "Freeze Version" else "Relink Play"
                r.addView(button(btnLabel, emphasis = app.isPlayStoreManaged) {
                    val freeze = app.isPlayStoreManaged
                    tvTask({ setAppVersionUpdateFreeze(app.packageName, freeze) }) { (ok, msg) ->
                        report(msg, if (ok) NoticeTone.SUCCESS else NoticeTone.INFO)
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

    loadState()
}
