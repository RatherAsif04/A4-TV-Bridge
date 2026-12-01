package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout

internal data class TvUsbVolume(
    val volumeId: String,
    val state: String,
    val fsUuid: String,
    val mountPath: String?,
    val fsType: String,
    val totalBytes: Long,
    val usedBytes: Long,
    val freeBytes: Long,
    val isInternal: Boolean
) {
    val isMounted: Boolean get() = state.equals("mounted", ignoreCase = true)
    val displayTitle: String
        get() = when {
            isInternal -> "Internal Shared Storage"
            fsUuid.isNotBlank() -> "USB / External Drive ($fsUuid)"
            else -> "Removable Volume ($volumeId)"
        }
    val usedPercent: Int
        get() = if (totalBytes > 0L) ((usedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
}

internal data class TvUsbStorageState(
    val volumes: List<TvUsbVolume>,
    val disks: List<String>
) {
    val externalVolumes: List<TvUsbVolume> get() = volumes.filterNot { it.isInternal }
}

internal fun parseUsbStorageState(raw: String): TvUsbStorageState {
    var section = ""
    val smLines = mutableListOf<String>()
    val diskLines = mutableListOf<String>()
    val dfMap = LinkedHashMap<String, Triple<Long, Long, Long>>()
    val mountFsMap = LinkedHashMap<String, String>()

    for (line in raw.lineSequence()) {
        val t = line.trim()
        when (t) {
            "__sm_vols" -> { section = "vols"; continue }
            "__sm_disks" -> { section = "disks"; continue }
            "__df" -> { section = "df"; continue }
            "__mounts" -> { section = "mounts"; continue }
        }
        if (t.isEmpty()) continue
        when (section) {
            "vols" -> smLines += t
            "disks" -> diskLines += t
            "df" -> {
                // Filesystem 1K-blocks Used Available Use% Mounted on
                val parts = t.split(Regex("\\s+"))
                if (parts.size >= 6 && parts[1].all(Char::isDigit)) {
                    val total = (parts[1].toLongOrNull() ?: 0L) * 1024L
                    val used = (parts[2].toLongOrNull() ?: 0L) * 1024L
                    val avail = (parts[3].toLongOrNull() ?: 0L) * 1024L
                    val mountPoint = parts.last()
                    if (total > 0L) {
                        dfMap[mountPoint] = Triple(total, used, avail)
                    }
                }
            }
            "mounts" -> {
                // /dev/block/vold/public:8,1 /mnt/media_rw/E8F3-19A2 exfat rw,...
                val parts = t.split(Regex("\\s+"))
                if (parts.size >= 3) {
                    mountFsMap[parts[1]] = parts[2]
                }
            }
        }
    }

    val volumes = mutableListOf<TvUsbVolume>()
    for (line in smLines) {
        // Example: public:8,1 mounted E8F3-19A2
        // Or: emulated;0 mounted null
        val parts = line.split(Regex("\\s+"))
        if (parts.size < 2) continue
        val volId = parts[0]
        val state = parts[1].lowercase()
        val uuid = parts.getOrNull(2)?.takeUnless { it.equals("null", true) }.orEmpty()
        val isInternal = volId.startsWith("private", true) || volId.startsWith("emulated", true)
        if (volId.equals("private", true)) continue

        val mountPath = when {
            isInternal -> "/sdcard"
            uuid.isNotBlank() && dfMap.containsKey("/storage/$uuid") -> "/storage/$uuid"
            uuid.isNotBlank() && dfMap.containsKey("/mnt/media_rw/$uuid") -> "/mnt/media_rw/$uuid"
            uuid.isNotBlank() -> "/storage/$uuid"
            else -> null
        }
        val dfEntry = mountPath?.let { path ->
            dfMap[path]
                ?: (if (isInternal) dfMap["/storage/emulated/0"] ?: dfMap["/data"] else null)
                ?: dfMap.entries.firstOrNull { uuid.isNotBlank() && it.key.contains(uuid, true) }?.value
        }
        val fsType = mountPath?.let { path ->
            mountFsMap[path]
                ?: (if (uuid.isNotBlank()) mountFsMap["/mnt/media_rw/$uuid"] else null)
        }?.uppercase() ?: if (isInternal) "F2FS/EXT4" else "USB"

        volumes += TvUsbVolume(
            volumeId = volId,
            state = state,
            fsUuid = uuid,
            mountPath = if (state == "mounted") mountPath else null,
            fsType = fsType,
            totalBytes = dfEntry?.first ?: 0L,
            usedBytes = dfEntry?.second ?: 0L,
            freeBytes = dfEntry?.third ?: 0L,
            isInternal = isInternal
        )
    }

    // Fallback if sm list-volumes didn't list internal storage
    if (volumes.none { it.isInternal }) {
        val internalDf = dfMap["/sdcard"] ?: dfMap["/storage/emulated/0"] ?: dfMap["/data"]
        if (internalDf != null) {
            volumes.add(
                0,
                TvUsbVolume(
                    volumeId = "emulated;0",
                    state = "mounted",
                    fsUuid = "internal",
                    mountPath = "/sdcard",
                    fsType = "EXT4",
                    totalBytes = internalDf.first,
                    usedBytes = internalDf.second,
                    freeBytes = internalDf.third,
                    isInternal = true
                )
            )
        }
    }

    return TvUsbStorageState(
        volumes = volumes.sortedWith(compareBy<TvUsbVolume> { it.isInternal }.thenByDescending { it.isMounted }),
        disks = diskLines
    )
}

internal fun TvConnection.readUsbStorageState(): TvUsbStorageState {
    val raw = command("""
        echo __sm_vols
        sm list-volumes all 2>/dev/null || true
        echo __sm_disks
        sm list-disks 2>/dev/null || true
        echo __df
        df -k 2>/dev/null || true
        echo __mounts
        grep -E '/storage/|/mnt/media_rw/' /proc/mounts 2>/dev/null || true
    """.trimIndent()).text
    return parseUsbStorageState(raw)
}

internal fun TvConnection.setUsbVolumeMounted(volumeId: String, mount: Boolean): String {
    val cleanId = volumeId.trim()
    require(cleanId.matches(Regex("[A-Za-z0-9:;._,-]{2,64}"))) { "Invalid storage volume ID." }
    val verb = if (mount) "mount" else "unmount"
    val res = command("sm $verb $cleanId 2>&1")
    return res.text.trim()
}

internal fun BridgeActivity.usbStoragePage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "USB Drive & External Storage Manager",
        "Inspect connected USB flash drives & SSDs, browse their files, or safely eject/remount drives"
    )

    val host = column()
    host.addView(text("Scanning connected USB & storage volumes…", 13, muted).apply { setPadding(px(4), px(6), px(4), px(6)) })
    content.addView(host)

    fun loadVolumes() {
        tvTask({ readUsbStorageState() }) { state ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val extCount = state.externalVolumes.size
            val mountedExt = state.externalVolumes.count { it.isMounted }
            val heroCard = outlinedCard(field, radius = 18, stroke = 1)
            val badgeText = if (extCount == 0) "No USB Connected" else "$mountedExt/$extCount Mounted"
            val badgeColor = if (mountedExt > 0) successInk else muted
            val badgeBg = if (mountedExt > 0) greenBg else surfaceElevated

            val topRow = row().apply {
                addView(text("Connected Storage Volumes", 16, bold = true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                addView(text(badgeText, 11, badgeColor, bold = true).apply {
                    background = card(badgeBg, 10, outlined = mountedExt == 0)
                    setPadding(px(10), px(4), px(10), px(4))
                })
            }
            heroCard.addView(topRow)
            heroCard.addView(text(
                if (extCount > 0) "Safely unmount USB drives before unplugging them from your TV to prevent exFAT/NTFS file corruption."
                else "Plug a USB flash drive, external SSD/HDD, or SD card into your TV and pull down to refresh.",
                12,
                muted
            ).apply { setPadding(0, px(6), 0, px(10)) })

            val actionsRow = row().apply {
                addView(button("Refresh Drives", emphasis = true) { loadVolumes() },
                    LinearLayout.LayoutParams(0, px(46), 1f))
                addView(button("TV Storage Settings") {
                    tvTask({
                        command("am start --user 0 -a android.settings.INTERNAL_STORAGE_SETTINGS 2>/dev/null || am start --user 0 -a android.settings.MEMORY_CARD_SETTINGS 2>/dev/null || true")
                    }) {
                        report("Opened Storage Settings on TV.", NoticeTone.INFO)
                    }
                }, LinearLayout.LayoutParams(0, px(46), 1f).apply { marginStart = px(8) })
            }
            heroCard.addView(actionsRow)
            host.addView(heroCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            host.addView(sectionLabel("Volumes (${state.volumes.size})"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

            state.volumes.forEach { vol ->
                val card = outlinedCard(field, radius = 16, stroke = 1)
                val header = row()
                val titleCol = column().apply {
                    addView(text(vol.displayTitle, 15, ink, bold = true))
                    val sub = buildString {
                        append(vol.volumeId)
                        append(" · ${vol.fsType}")
                        vol.mountPath?.let { append(" · $it") }
                    }
                    addView(text(sub, 11, accent).apply {
                        typeface = monoTypeface
                        setPadding(0, px(2), 0, 0)
                    })
                }
                header.addView(titleCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                val statusColor = if (vol.isMounted) successInk else orange
                header.addView(text(vol.state.uppercase(), 11, statusColor, bold = true).apply {
                    background = card(if (vol.isMounted) greenBg else warningBg, 9, outlined = false)
                    setPadding(px(9), px(4), px(9), px(4))
                })
                card.addView(header)

                if (vol.totalBytes > 0L) {
                    val capLine = "${formatBytes(vol.freeBytes)} free of ${formatBytes(vol.totalBytes)} (${vol.usedPercent}% used)"
                    card.addView(text(capLine, 12, muted).apply {
                        typeface = monoTypeface
                        setPadding(0, px(8), 0, 0)
                    })
                }

                val btnRow = row().apply { setPadding(0, px(10), 0, 0) }
                if (vol.isMounted && vol.mountPath != null) {
                    val path = vol.mountPath
                    val browseBtn = text("Browse in File Manager", 12, Color.WHITE, bold = true).apply {
                        background = interactiveBackground(card(accentStrong, 10, false), radius = 10)
                        gravity = Gravity.CENTER
                        minHeight = px(42)
                        minimumHeight = px(42)
                        setPadding(px(12), 0, px(12), 0)
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            folders.clear()
                            folders.add(path)
                            show(Panel.FILES)
                        }
                    }
                    btnRow.addView(browseBtn, LinearLayout.LayoutParams(0, px(42), 1.2f))
                }

                if (!vol.isInternal) {
                    val toggleLabel = if (vol.isMounted) "Safely Eject" else "Mount Drive"
                    val toggleColor = if (vol.isMounted) orange else green
                    val toggleBg = if (vol.isMounted) warningBg else greenBg
                    val ejectBtn = text(toggleLabel, 12, toggleColor, bold = true).apply {
                        background = interactiveBackground(
                            card(toggleBg, 10, outlined = false).apply { setStroke(px(1), toggleColor) },
                            radius = 10
                        )
                        gravity = Gravity.CENTER
                        minHeight = px(42)
                        minimumHeight = px(42)
                        setPadding(px(12), 0, px(12), 0)
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            val targetMount = !vol.isMounted
                            tvTask({ setUsbVolumeMounted(vol.volumeId, mount = targetMount) }) {
                                report(
                                    if (targetMount) "Mounted ${vol.displayTitle}."
                                    else "Safely unmounted ${vol.displayTitle}. You can unplug the drive now.",
                                    NoticeTone.SUCCESS
                                )
                                loadVolumes()
                            }
                        }
                    }
                    btnRow.addView(ejectBtn, LinearLayout.LayoutParams(0, px(42), 1f).apply {
                        if (btnRow.childCount > 0) marginStart = px(8)
                    })
                }
                if (btnRow.childCount > 0) {
                    card.addView(btnRow)
                }
                host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
            }
        }
    }

    loadVolumes()
}
