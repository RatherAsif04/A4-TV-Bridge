package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class AdoptableUsbVolume(
    val volumeId: String,
    val fsUuid: String,
    val state: String,
    val isPrivate: Boolean
) {
    val isMounted: Boolean get() = state.equals("mounted", ignoreCase = true)
    val displayTitle: String
        get() = when {
            isPrivate && fsUuid.isNotBlank() -> "Adoptable USB Storage ($fsUuid)"
            fsUuid.isNotBlank() -> "USB Drive ($fsUuid)"
            else -> "Storage Volume ($volumeId)"
        }
}

internal data class MovableTvAppEntry(
    val packageName: String,
    val apkPath: String,
    val onExternalUsb: Boolean,
    val volumeUuid: String?
)

internal data class AdoptableStorageState(
    val forceAllowOnExternal: Boolean,
    val adoptableDisks: List<String>,
    val volumes: List<AdoptableUsbVolume>,
    val apps: List<MovableTvAppEntry>
) {
    val privateUsbVolumes: List<AdoptableUsbVolume>
        get() = volumes.filter { it.isPrivate && it.isMounted && it.fsUuid.isNotBlank() }
    val appsOnUsbCount: Int get() = apps.count { it.onExternalUsb }
}

internal fun parseAdoptableStorageState(rawOutput: String): AdoptableStorageState {
    var section = ""
    var forceAllow = false
    val disks = mutableListOf<String>()
    val volumes = mutableListOf<AdoptableUsbVolume>()
    val apps = mutableListOf<MovableTvAppEntry>()

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when (line) {
            "__force_ext" -> { section = "force"; continue }
            "__disks" -> { section = "disks"; continue }
            "__vols" -> { section = "vols"; continue }
            "__pkgs" -> { section = "pkgs"; continue }
        }
        if (line.isEmpty() || line == "null") continue

        when (section) {
            "force" -> {
                forceAllow = line == "1" || line.equals("true", ignoreCase = true)
            }
            "disks" -> {
                if (line.startsWith("disk:", ignoreCase = true)) {
                    disks += line.substringBefore(' ').trim()
                }
            }
            "vols" -> {
                // e.g. private:8,2 mounted 4f2a8b1c-9120-4abc-8def-112233445566
                // or public:8,1 mounted E8F3-19A2
                val parts = line.split(Regex("\\s+"))
                if (parts.size >= 2) {
                    val volId = parts[0]
                    val state = parts[1].lowercase()
                    val uuid = parts.getOrNull(2)?.takeUnless { it.equals("null", true) }.orEmpty()
                    if (!volId.equals("private", true) && !volId.startsWith("emulated", true)) {
                        val isPriv = volId.startsWith("private:", ignoreCase = true)
                        volumes += AdoptableUsbVolume(volId, uuid, state, isPriv)
                    }
                }
            }
            "pkgs" -> {
                // package:/mnt/expand/<uuid>/app/.../base.apk=org.xbmc.kodi
                // or package:/data/app/.../base.apk=com.teamsmart.videomanager.tv
                if (line.startsWith("package:") && line.contains('=')) {
                    val body = line.removePrefix("package:")
                    val path = body.substringBeforeLast('=').trim()
                    val pkg = body.substringAfterLast('=').trim()
                    if (pkg.isNotEmpty() && !isCoreProtectedPackage(pkg)) {
                        val expandMatch = Regex("""/mnt/expand/([^/]+)/""").find(path)
                        val onUsb = expandMatch != null || path.startsWith("/mnt/asec/") || path.startsWith("/storage/")
                        apps += MovableTvAppEntry(
                            packageName = pkg,
                            apkPath = path,
                            onExternalUsb = onUsb,
                            volumeUuid = expandMatch?.groupValues?.getOrNull(1)
                        )
                    }
                }
            }
        }
    }

    val sortedApps = apps.sortedWith(
        compareByDescending<MovableTvAppEntry> { it.onExternalUsb }
            .thenBy { displayName(it.packageName).lowercase() }
    )
    return AdoptableStorageState(
        forceAllowOnExternal = forceAllow,
        adoptableDisks = disks.distinct(),
        volumes = volumes,
        apps = sortedApps
    )
}

internal fun TvConnection.readAdoptableStorageState(): AdoptableStorageState {
    val raw = command("""
        echo "__force_ext"
        settings get global force_allow_on_external 2>/dev/null || echo 0
        echo "__disks"
        sm list-disks adoptable 2>/dev/null || sm list-disks 2>/dev/null || true
        echo "__vols"
        sm list-volumes all 2>/dev/null || sm list-volumes 2>/dev/null || true
        echo "__pkgs"
        pm list packages -f -3 --user 0 2>/dev/null || pm list packages -f -3 2>/dev/null || true
    """.trimIndent()).text
    return parseAdoptableStorageState(raw)
}

internal fun TvConnection.setForceAllowAppsOnExternal(enabled: Boolean) {
    val flag = if (enabled) "1" else "0"
    command("""
        settings put global force_allow_on_external $flag 2>/dev/null || true
        sm set-force-adoptable ${if (enabled) "true" else "false"} 2>/dev/null || true
    """.trimIndent())
}

internal fun TvConnection.moveTvPackageToVolume(packageName: String, targetVolumeUuid: String): String {
    val safePkg = packageId(packageName)
    val safeVol = targetVolumeUuid.trim().ifBlank { "internal" }
    require(safeVol == "internal" || safeVol.matches(Regex("[A-Za-z0-9._-]+"))) {
        "Invalid target storage volume UUID."
    }
    val out = command("pm move-package ${shellText(safePkg)} ${shellText(safeVol)} 2>&1").text.trim()
    check(out.contains("Success", ignoreCase = true)) {
        out.ifBlank { "TV could not move $safePkg to $safeVol. Make sure Force Allow on External is enabled and a USB drive is formatted as Adoptable (Device) Storage." }
    }
    return out
}

internal fun TvConnection.partitionUsbDiskAsAdoptable(diskId: String, mixedPercentPublic: Int = 0) {
    val cleanDisk = diskId.trim()
    require(cleanDisk.matches(Regex("disk:[0-9]+[,:][0-9]+"))) { "Invalid disk identifier: $cleanDisk" }
    val res = if (mixedPercentPublic in 10..90) {
        command("sm partition ${shellText(cleanDisk)} mixed $mixedPercentPublic 2>&1")
    } else {
        command("sm partition ${shellText(cleanDisk)} private 2>&1")
    }
    val out = res.text.trim()
    check(
        res.status == 0 &&
            !out.contains("Error", ignoreCase = true) &&
            !out.contains("Exception", ignoreCase = true) &&
            !out.contains("Failure", ignoreCase = true)
    ) {
        out.ifBlank { "TV firmware refused to partition $cleanDisk as Adoptable Storage." }
    }
}

internal fun BridgeActivity.adoptableStoragePage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Adoptable Storage & Move Apps to USB",
        "Expand 8GB/16GB TV internal storage by enabling Force Allow on External and moving heavy apps to a USB flash drive or SSD"
    )
    capabilityBanner(TvFeature.ADOPTABLE_STORAGE)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
    }

    val host = column()
    host.addView(text("Inspecting TV storage volumes, adoptable disks & movable apps…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadState() {
        tvTask({ readAdoptableStorageState() }) { state ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. Force Allow Apps on External Storage Hero Toggle
            val forceCard = outlinedCard(if (state.forceAllowOnExternal) greenBg else field, radius = 18, stroke = 1)
            val forceTop = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                val col = column().apply {
                    addView(text("Force Allow Apps on External USB", 15, bold = true))
                    addView(text(
                        "Overrides manifest restrictions so any sideloaded or Play Store TV app can be moved to an Adoptable USB drive.",
                        12,
                        muted
                    ).apply { setPadding(0, px(3), 0, 0) })
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(10) })
                val pillTone = if (state.forceAllowOnExternal) successInk else orange
                addView(text(if (state.forceAllowOnExternal) "ENABLED" else "OFF", 11, pillTone, bold = true).apply {
                    background = card(if (state.forceAllowOnExternal) field else warningBg, 10, outlined = true)
                    setPadding(px(10), px(5), px(10), px(5))
                })
            }
            forceCard.addView(forceTop)
            forceCard.addView(button(
                if (state.forceAllowOnExternal) "Disable Force Allow on External" else "Enable Force Allow Apps on USB",
                emphasis = !state.forceAllowOnExternal
            ) {
                val next = !state.forceAllowOnExternal
                tvTask({ setForceAllowAppsOnExternal(next) }) {
                    report(
                        if (next) "Enabled Force Allow Apps on External USB."
                        else "Restored default external storage policy.",
                        NoticeTone.SUCCESS
                    )
                    loadState()
                }
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(10) })
            host.addView(forceCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            })

            // 2. Adoptable USB Volumes & Disks
            host.addView(sectionLabel("USB Volumes & Adoptable Partitioning", "USB Manager") {
                show(Panel.USB_STORAGE)
            }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            val usbCard = outlinedCard(field, radius = 16, stroke = 1)
            val targetPrivateVolume = state.privateUsbVolumes.firstOrNull()
            if (targetPrivateVolume != null) {
                usbCard.addView(text("✓ Adoptable USB Ready: ${targetPrivateVolume.displayTitle}", 14, successInk, bold = true))
                usbCard.addView(text(
                    "${state.appsOnUsbCount} of ${state.apps.size} user app(s) currently stored on external USB.",
                    12,
                    muted
                ).apply { setPadding(0, px(3), 0, 0) })
            } else {
                usbCard.addView(text("No Adoptable (Device-Formatted) USB Volume Mounted", 14, orange, bold = true))
                usbCard.addView(text(
                    "To move apps to USB, insert a USB 3.0 flash drive or SSD and format it as Adoptable / Device Storage below (or in TV Storage Settings).",
                    12,
                    muted
                ).apply { setPadding(0, px(3), 0, 0) })
            }

            if (state.adoptableDisks.isNotEmpty()) {
                for (diskId in state.adoptableDisks) {
                    val diskRow = row().apply {
                        background = card(surfaceElevated, 12, outlined = true)
                        setPadding(px(12), px(10), px(10), px(10))
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    val info = column().apply {
                        addView(text("USB Disk $diskId", 13, ink, bold = true).apply { typeface = monoTypeface })
                        addView(text("Format as Adoptable TV Storage (100% Private or 50/50 Mixed)", 11, muted).apply {
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    diskRow.addView(info, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    diskRow.addView(button("Format USB") {
                        choose("Format $diskId as Adoptable Storage", listOf(
                            "100% Adoptable App Storage (Erases USB)" to {
                                confirm(
                                    "Format $diskId as Adoptable Storage?",
                                    "WARNING: This permanently erases all files on $diskId and encrypts it as internal app storage for this TV."
                                ) {
                                    tvTask({ partitionUsbDiskAsAdoptable(diskId, 0) }) {
                                        report("Formatted $diskId as Adoptable TV Storage.", NoticeTone.SUCCESS)
                                        loadState()
                                    }
                                }
                            },
                            "50% App Storage + 50% Public Media Drive (Erases USB)" to {
                                confirm(
                                    "Split $diskId 50/50?",
                                    "WARNING: This erases all files on $diskId and creates 50% Adoptable App Storage + 50% standard FAT/exFAT media storage."
                                ) {
                                    tvTask({ partitionUsbDiskAsAdoptable(diskId, 50) }) {
                                        report("Partitioned $diskId as 50/50 Mixed Storage.", NoticeTone.SUCCESS)
                                        loadState()
                                    }
                                }
                            }
                        ))
                    })
                    usbCard.addView(diskRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        topMargin = px(8)
                    })
                }
            }
            host.addView(usbCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(14)
            })

            // 3. Movable User Apps List
            host.addView(sectionLabel("Move Installed Apps (${state.apps.size})", "Refresh") { loadState() },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            if (state.apps.isEmpty()) {
                host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                    addView(text("No user-installed TV apps found.", 13, muted))
                })
            } else {
                for (app in state.apps) {
                    val rowCard = outlinedCard(field, radius = 15, stroke = 1)
                    val top = row().apply { gravity = Gravity.CENTER_VERTICAL }
                    top.addView(appBadge(app.packageName), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                    val meta = column().apply {
                        addView(text(displayName(app.packageName), 14, ink, bold = true))
                        val locBadge = if (app.onExternalUsb) "On USB Storage (${app.volumeUuid ?: "External"})" else "On Internal TV Storage"
                        addView(text("${app.packageName} · $locBadge", 11, if (app.onExternalUsb) successInk else muted).apply {
                            setPadding(0, px(2), 0, 0)
                        })
                    }
                    top.addView(meta, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

                    val btnLabel = if (app.onExternalUsb) "Move to Internal" else "Move to USB"
                    val moveBtn = button(btnLabel, emphasis = !app.onExternalUsb) {
                        if (app.onExternalUsb) {
                            tvTask({ moveTvPackageToVolume(app.packageName, "internal") }) {
                                report("Moved ${displayName(app.packageName)} back to Internal TV Storage.", NoticeTone.SUCCESS)
                                loadState()
                            }
                        } else {
                            val targetUuid = targetPrivateVolume?.fsUuid
                                ?: state.volumes.firstOrNull { it.fsUuid.isNotBlank() }?.fsUuid
                            if (targetUuid.isNullOrBlank()) {
                                report("Insert and format a USB drive as Adoptable Storage first.", NoticeTone.ERROR)
                            } else {
                                tvTask({ moveTvPackageToVolume(app.packageName, targetUuid) }) {
                                    report("Moved ${displayName(app.packageName)} to USB ($targetUuid).", NoticeTone.SUCCESS)
                                    loadState()
                                }
                            }
                        }
                    }
                    top.addView(moveBtn)
                    rowCard.addView(top)
                    host.addView(rowCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
            }
        }
    }

    loadState()
}
