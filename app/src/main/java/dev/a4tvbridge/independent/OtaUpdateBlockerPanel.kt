package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class OtaPackageEntry(
    val packageName: String,
    val label: String,
    val enabled: Boolean,
    val installed: Boolean
)

internal data class OtaUpdateGuardState(
    val otaPackages: List<OtaPackageEntry>,
    val autoUpdateSetting: String,
    val otaInstallPending: Boolean
) {
    val blockedCount: Int get() = otaPackages.count { it.installed && !it.enabled }
    val activeCount: Int get() = otaPackages.count { it.installed && it.enabled }
}

private val KNOWN_TV_OTA_PACKAGES = listOf(
    "com.google.android.tv.ota" to "Google TV System Updater",
    "com.google.android.gms.update" to "Android TV OTA Module",
    "com.amazon.device.software.ota" to "Fire OS Software Updater",
    "com.amazon.device.software.ota.override" to "Fire OS OTA Override Service",
    "com.xiaomi.mitv.upgrade" to "Xiaomi Mi TV Firmware Updater",
    "com.tcl.ota" to "TCL System Firmware OTA",
    "com.sony.dtv.osupdate" to "Sony Bravia OS Updater",
    "com.nvidia.ota" to "NVIDIA Shield Upgrade Service",
    "com.droidlogic.otaupgrade" to "Amlogic / Droidlogic OTA Upgrade",
    "com.hisense.ota" to "Hisense VIDAA / Android OTA",
    "com.android.dynsystem" to "Dynamic System Updates (DSU)"
)

internal fun parseOtaUpdateGuardState(
    rawOutput: String,
    installedPackages: List<InstalledPackage>
): OtaUpdateGuardState {
    var autoUpdateSetting = "default"
    var otaPending = false

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when {
            line.startsWith("ota_disable_automatic_update=") -> {
                val valStr = line.substringAfter('=', "").trim()
                if (valStr.isNotEmpty() && valStr != "null") autoUpdateSetting = valStr
            }
            line.startsWith("pending_update=") -> {
                otaPending = line.substringAfter('=', "").contains("1") ||
                    line.substringAfter('=', "").contains("true", ignoreCase = true)
            }
        }
    }

    val byPkg = installedPackages.associateBy { it.id }
    val entries = KNOWN_TV_OTA_PACKAGES.mapNotNull { (pkg, title) ->
        val found = byPkg[pkg] ?: return@mapNotNull null
        OtaPackageEntry(
            packageName = pkg,
            label = title,
            enabled = found.enabled,
            installed = true
        )
    }

    return OtaUpdateGuardState(
        otaPackages = entries,
        autoUpdateSetting = autoUpdateSetting,
        otaInstallPending = otaPending
    )
}

internal fun TvConnection.readOtaUpdateGuardState(): OtaUpdateGuardState {
    val installedList = installed()
    val raw = command("""
        echo "ota_disable_automatic_update=${'$'}(settings get global ota_disable_automatic_update 2>/dev/null)"
        PENDING=${'$'}(ls /cache/*.zip /data/ota_package/*.zip 2>/dev/null | head -n 1)
        if [ -n "${'$'}PENDING" ]; then echo "pending_update=1"; else echo "pending_update=0"; fi
    """.trimIndent()).text
    return parseOtaUpdateGuardState(raw, installedList)
}

internal fun TvConnection.toggleOtaPackageBlocked(packageName: String, block: Boolean): Boolean {
    val id = packageId(packageName)
    if (id !in KNOWN_TV_OTA_PACKAGES.map { it.first }) return false
    val op = if (block) "pm disable-user --user 0" else "pm enable"
    val res = command("$op $id 2>&1")
    val out = res.text
    val ok = res.status == 0 &&
        !out.contains("Exception", ignoreCase = true) &&
        !out.contains("SecurityException", ignoreCase = true) &&
        !out.contains("Error", ignoreCase = true) &&
        !out.contains("Failure", ignoreCase = true)
    if (ok) invalidatePackageCache()
    return ok
}

internal fun TvConnection.setGlobalOtaAutoUpdateDisabled(disable: Boolean) {
    command("settings put global ota_disable_automatic_update ${if (disable) 1 else 0} 2>/dev/null || true")
}

internal fun BridgeActivity.otaUpdateBlockerPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "System OTA Firmware Blocker & Guard",
        "Prevent forced Android TV / Fire TV / OEM firmware updates from removing launchers or breaking ADB"
    )

    val host = column()
    host.addView(text("Scanning TV firmware updater services & OTA partitions…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadState() {
        tvTask({ readOtaUpdateGuardState() }) { st ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val otaDisabledGlobally = st.autoUpdateSetting == "1"
            val summaryCard = outlinedCard(if (otaDisabledGlobally || st.blockedCount > 0) greenBg else field, radius = 18, stroke = 1)
            val top = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(text(
                    if (otaDisabledGlobally || st.blockedCount > 0) "OTA Firmware Guard Active"
                    else "Automatic OS Updates Allowed",
                    16,
                    if (otaDisabledGlobally || st.blockedCount > 0) successInk else ink,
                    bold = true
                ), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                addView(text("${st.blockedCount} blocked", 12, accent, bold = true).apply {
                    background = card(tint, 9, outlined = false)
                    setPadding(px(10), px(4), px(10), px(4))
                })
            }
            summaryCard.addView(top)
            summaryCard.addView(text(
                "Global OTA flag: ${st.autoUpdateSetting} · ${st.otaPackages.size} OEM OTA service(s) detected" +
                    if (st.otaInstallPending) " · Staged OTA zip found in /data/ota_package" else "",
                12,
                muted
            ).apply { setPadding(0, px(4), 0, px(10)) })

            val actionBtns = listOf(
                button(
                    if (otaDisabledGlobally) "Allow Global OTA" else "Block Global OTA Flag",
                    emphasis = !otaDisabledGlobally
                ) {
                    tvTask({ setGlobalOtaAutoUpdateDisabled(!otaDisabledGlobally) }) {
                        report(
                            if (!otaDisabledGlobally) "Disabled global automatic OTA updates."
                            else "Restored global automatic OTA flag.",
                            NoticeTone.SUCCESS
                        )
                        loadState()
                    }
                },
                button("Block All Found OTAs") {
                    if (st.otaPackages.isEmpty()) {
                        report("No OEM OTA updater packages found to block.", NoticeTone.INFO)
                        return@button
                    }
                    confirm("Block all ${st.otaPackages.size} OTA updater(s)?", "Freezes manufacturer firmware updater services via pm disable-user --user 0. Reversible at any time.") {
                        tvTask({
                            var blocked = 0
                            for (entry in st.otaPackages) {
                                if (toggleOtaPackageBlocked(entry.packageName, block = true)) blocked++
                            }
                            setGlobalOtaAutoUpdateDisabled(true)
                            blocked
                        }) { count ->
                            report("Blocked $count TV firmware updater package(s).", NoticeTone.SUCCESS)
                            loadState()
                        }
                    }
                }
            )
            adaptiveGrid(summaryCard, actionBtns, compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 380)
            host.addView(summaryCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(14)
            })

            host.addView(sectionLabel("Detected TV OTA Updater Packages"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            if (st.otaPackages.isEmpty()) {
                val empty = outlinedCard(field, radius = 16, stroke = 1)
                empty.addView(text("No separate OEM OTA updater packages were reported.", 14, bold = true))
                empty.addView(text(
                    "Some Google TV builds handle updates directly inside Play Services. Use the Global OTA Flag toggle above so staged downloads wait for confirmation.",
                    12,
                    muted
                ).apply { setPadding(0, px(4), 0, 0) })
                host.addView(empty, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                return@tvTask
            }

            st.otaPackages.forEach { pkg ->
                val rowCard = outlinedCard(field, radius = 16, stroke = 1)
                val line = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val col = column().apply {
                        addView(text(pkg.label, 14, bold = true))
                        addView(text(pkg.packageName, 11, muted).apply { typeface = monoTypeface })
                        addView(text(
                            if (!pkg.enabled) "Blocked / Frozen" else "Active (Can auto-download OS updates)",
                            11,
                            if (!pkg.enabled) successInk else orange,
                            bold = true
                        ).apply { setPadding(0, px(3), 0, 0) })
                    }
                    addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    addView(button(if (!pkg.enabled) "Unblock" else "Block OTA", emphasis = pkg.enabled) {
                        val willBlock = pkg.enabled
                        tvTask({ toggleOtaPackageBlocked(pkg.packageName, block = willBlock) }) { ok ->
                            if (ok) {
                                report("${if (willBlock) "Blocked" else "Unblocked"} ${pkg.label}.", NoticeTone.SUCCESS)
                            } else {
                                report("Firmware ROM restricted disabling ${pkg.packageName} without root.", NoticeTone.ERROR)
                            }
                            loadState()
                        }
                    }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                }
                rowCard.addView(line)
                host.addView(rowCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }
    }

    loadState()
}
