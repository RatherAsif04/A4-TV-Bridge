package dev.a4tvbridge.independent

import android.content.Intent
import android.view.Gravity
import android.widget.LinearLayout
import androidx.core.content.FileProvider
import java.io.File

internal data class AppProfileFootprint(
    val packageName: String,
    val sizeKb: Long,
    val dataPath: String
) {
    val sizeFormatted: String get() = formatBytes(sizeKb * 1024L)
}

internal val KNOWN_MIGRATABLE_TV_APPS = setOf(
    "com.teamsmart.videomanager.tv",
    "org.xbmc.kodi",
    "org.videolan.vlc",
    "org.courville.nova",
    "org.jellyfin.androidtv",
    "com.spocky.projengmenu",
    "me.efesser.flauncher",
    "org.polymorphicshade.tubular",
    "com.neilturner.aerialviews",
    "com.limelight",
    "org.localsend.localsend_app"
)

internal fun parseAppConfigFootprints(rawOutput: String): List<AppProfileFootprint> {
    val items = mutableListOf<AppProfileFootprint>()
    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || !line.contains("/Android/data/")) continue
        val parts = line.split(Regex("\\s+"), limit = 2)
        if (parts.size < 2) continue
        val kb = parts[0].toLongOrNull() ?: continue
        val path = parts[1].trim()
        val pkg = path.substringAfter("/Android/data/", "").substringBefore('/').trim()
        if (pkg.isBlank() || !pkg.contains('.')) continue
        items.add(AppProfileFootprint(pkg, kb, path))
    }
    return items.sortedWith(
        compareByDescending<AppProfileFootprint> { it.packageName in KNOWN_MIGRATABLE_TV_APPS }
            .thenByDescending { it.sizeKb }
            .thenBy { displayName(it.packageName).lowercase() }
    )
}

internal fun TvConnection.readMigratableAppProfiles(): List<AppProfileFootprint> {
    val raw = command("""
        du -sk /sdcard/Android/data/* 2>/dev/null || true
    """.trimIndent()).text
    val parsed = parseAppConfigFootprints(raw)
    if (parsed.isNotEmpty()) return parsed

    // Fallback when /sdcard/Android/data listing is restricted on Android 11+: list installed media/launcher apps
    val installedUser = runCatching { userPackages() }.getOrDefault(emptySet())
    return installedUser.map { pkg ->
        AppProfileFootprint(
            packageName = pkg,
            sizeKb = 64L,
            dataPath = "/sdcard/Android/data/$pkg"
        )
    }.sortedByDescending { it.packageName in KNOWN_MIGRATABLE_TV_APPS }
}

internal fun TvConnection.exportAppProfileSnapshotToPhone(
    profilesDir: File,
    packageName: String
): File {
    val cleanPkg = packageId(packageName)
    profilesDir.mkdirs()
    val remoteName = "a4_profile_${cleanPkg}.tar.gz"
    val remoteArchive = "/sdcard/Download/$remoteName"
    val localArchive = File(profilesDir, "${cleanPkg}-profile.tar.gz")
    prepareDownloads()
    command(
        "mkdir -p /sdcard/Android/data/$cleanPkg/files 2>/dev/null || true; " +
            "tar -czf ${shellText(remoteArchive)} --exclude='*cache*' --exclude='*Thumbnails*' --exclude='*thumbnails*' " +
            "-C /sdcard/Android/data $cleanPkg 2>/dev/null || " +
            "tar -czf ${shellText(remoteArchive)} -C /sdcard/Android/data $cleanPkg 2>/dev/null"
    )
    try {
        download("/sdcard/Download", remoteName, localArchive)
    } finally {
        command("rm -f ${shellText(remoteArchive)} 2>/dev/null || true")
    }
    check(localArchive.isFile && localArchive.length() > 0L) {
        "Could not archive /sdcard/Android/data/$cleanPkg on this TV."
    }
    return localArchive
}

internal fun TvConnection.restoreAppProfileSnapshotToTv(localArchive: File, packageName: String) {
    val cleanPkg = packageId(packageName)
    require(localArchive.isFile && localArchive.length() > 0L) { "Saved profile archive not found on phone." }
    val remoteName = "a4_restore_${cleanPkg}.tar.gz"
    val remoteArchive = "/sdcard/Download/$remoteName"
    prepareDownloads()
    uploadOverwrite("/sdcard/Download", remoteName, localArchive)
    try {
        forceStop(cleanPkg)
        command(
            "mkdir -p /sdcard/Android/data 2>/dev/null || true; " +
                "tar -xzf ${shellText(remoteArchive)} -C /sdcard/Android/data 2>/dev/null"
        )
    } finally {
        command("rm -f ${shellText(remoteArchive)} 2>/dev/null || true")
    }
}

internal fun BridgeActivity.appProfileMigratorPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "App Config & Profile Migrator",
        "Snapshot and clone SmartTube, Kodi, VLC, Nova & launcher settings (/sdcard/Android/data) between TVs"
    )

    val profilesDir = File(filesDir, "app_profiles").apply { mkdirs() }
    val host = column()
    host.addView(text("Scanning migratable TV app profiles & saved phone snapshots…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadProfiles() {
        tvTask({ readMigratableAppProfiles() }) { footprints ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val savedArchives = profilesDir.listFiles { f -> f.isFile && f.name.endsWith("-profile.tar.gz") }
                .orEmpty()
                .sortedByDescending { it.lastModified() }

            // 1. Saved Phone Snapshots Section (Ready to Restore onto Any Connected TV)
            host.addView(sectionLabel("Saved App Profile Snapshots on Phone (${savedArchives.size})"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            if (savedArchives.isEmpty()) {
                host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                    addView(text(
                        "No app profiles backed up to your phone yet. Tap \"Backup Profile\" on any TV app below to snapshot its settings.",
                        12,
                        muted
                    ))
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
            } else {
                savedArchives.forEach { archive ->
                    val pkg = archive.name.removeSuffix("-profile.tar.gz")
                    val card = outlinedCard(field, radius = 16, stroke = 1)
                    val top = row().apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(text(displayName(pkg), 15, bold = true),
                            LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                        addView(text(formatBytes(archive.length()), 11, successInk, bold = true).apply {
                            typeface = monoTypeface
                            background = card(greenBg, 8, outlined = false)
                            setPadding(px(8), px(3), px(8), px(3))
                        })
                    }
                    card.addView(top)
                    card.addView(text("$pkg · Snapshot ready to clone to connected TV", 11, muted).apply {
                        typeface = monoTypeface
                        setPadding(0, px(3), 0, px(8))
                    })

                    val restoreBtn = button("Restore to This TV", emphasis = true) {
                        confirm(
                            "Restore ${displayName(pkg)} Profile?",
                            "Overwrites /sdcard/Android/data/$pkg on ${tvTitle() ?: "this TV"} with your saved snapshot."
                        ) {
                            tvTask({ restoreAppProfileSnapshotToTv(archive, pkg) }) {
                                report("Restored ${displayName(pkg)} profile to TV.", NoticeTone.SUCCESS)
                            }
                        }
                    }
                    val shareBtn = button("Share") {
                        runCatching {
                            val uri = FileProvider.getUriForFile(
                                this@appProfileMigratorPage,
                                "$packageName.fileprovider",
                                archive
                            )
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "application/gzip"
                                putExtra(Intent.EXTRA_STREAM, uri)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            startActivity(Intent.createChooser(share, "Share ${displayName(pkg)} Profile"))
                        }.onFailure { err ->
                            report(err.message?.take(120) ?: "Could not share profile archive.", NoticeTone.ERROR)
                        }
                    }
                    val deleteBtn = button("Delete") {
                        archive.delete()
                        loadProfiles()
                    }
                    val btns = column()
                    adaptiveGrid(
                        parent = btns,
                        views = listOf(restoreBtn, shareBtn, deleteBtn),
                        compactCols = 1,
                        wideCols = 3,
                        gapDp = 6,
                        rowGapDp = 6,
                        compactThresholdDp = 400
                    )
                    card.addView(btns)
                    host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
            }

            // 2. Installed TV Apps Available for Profile Snapshot
            host.addView(sectionLabel("TV App Profiles Available to Snapshot (${footprints.size})"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    topMargin = px(6)
                    bottomMargin = px(6)
                })

            if (footprints.isEmpty()) {
                host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                    addView(text("No user app data folders found under /sdcard/Android/data.", 12, muted))
                })
            } else {
                footprints.forEach { fp ->
                    val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                    val top = row().apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(text(displayName(fp.packageName), 14, bold = true),
                            LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                        val tag = if (fp.packageName in KNOWN_MIGRATABLE_TV_APPS) "MEDIA / LAUNCHER" else fp.sizeFormatted
                        addView(text(tag, 10, accent, bold = true).apply {
                            background = card(tint, 8, outlined = false)
                            setPadding(px(8), px(3), px(8), px(3))
                        })
                    }
                    card.addView(top)
                    card.addView(text("${fp.dataPath} · ${fp.sizeFormatted}", 11, muted).apply {
                        typeface = monoTypeface
                        setPadding(0, px(3), 0, px(8))
                    })

                    card.addView(button("Backup Profile to Phone", emphasis = fp.packageName in KNOWN_MIGRATABLE_TV_APPS) {
                        tvTask({ exportAppProfileSnapshotToPhone(profilesDir, fp.packageName) }) { saved ->
                            report(
                                "Saved ${displayName(fp.packageName)} profile (${formatBytes(saved.length())}) to phone.",
                                NoticeTone.SUCCESS
                            )
                            loadProfiles()
                        }
                    })
                    host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
            }
        }
    }

    loadProfiles()
}
