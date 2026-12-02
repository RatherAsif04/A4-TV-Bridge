package dev.a4tvbridge.independent

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ClipDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MAX_BACKUP_JSON_BYTES = 4 * 1024 * 1024

internal fun BridgeActivity.gatherTvBackupSnapshot(tv: TvConnection): TvBackupSnapshot {
    val allPackages = tv.installed()
    val userPackages = allPackages.filter { !it.system }
    val details = tv.userAppsBackupDetails(userPackages.map { it.id })
    val pinned = pinnedPackages(tv)

    val userApps = userPackages.map { pkg ->
        val info = details[pkg.id]
        BackedUpUserApp(
            packageName = pkg.id,
            displayName = displayName(pkg.id),
            versionName = info?.versionName,
            enabled = pkg.enabled,
            installerPackage = info?.installerPackage,
            grantedPermissions = info?.grantedPermissions.orEmpty(),
            deniedPermissions = info?.deniedPermissions.orEmpty(),
            pinnedToRemote = pkg.id in pinned
        )
    }.sortedBy { it.displayName.lowercase() }

    val animScales = runCatching { tv.readAnimationScales() }
        .getOrDefault(listOf("1.0", "1.0", "1.0"))
        .takeIf { it.size == 3 } ?: listOf("1.0", "1.0", "1.0")
    val dns = runCatching { tv.readDns() }.getOrDefault(listOf("", ""))
    val dnsMode = dns.getOrNull(0).orEmpty()
    val dnsSpecifier = dns.getOrNull(1).orEmpty()
    val activeHome = runCatching { tv.activeHomeActivity() }.getOrNull()
    val preferredHome = preferences.getString("preferred-home-${tv.serial}", null)?.takeIf { it.isNotBlank() }
    val customName = preferences.getString("tv-model-${tv.address}", null)?.takeIf { it.isNotBlank() }

    val currentlyOffSystem = allPackages.filter { it.system && !it.enabled }.map { it.id }.toSet()
    val syncedOff = syncedChanges(tv).filter { id ->
        allPackages.any { it.id == id && it.system && !it.enabled }
    }
    val disabledSystem = (currentlyOffSystem + syncedOff).distinct().sorted()

    return TvBackupSnapshot(
        schemaVersion = TV_BACKUP_SCHEMA_VERSION,
        exportedAtIso = currentUtcIsoTimestamp(),
        tv = TvBackupDeviceInfo(
            model = tv.model,
            manufacturer = tv.manufacturer,
            brand = tv.brand,
            device = tv.device,
            board = tv.board,
            androidVersion = tv.androidVersion,
            customName = customName,
            serial = tv.serial
        ),
        userApps = userApps,
        settings = TvBackupSettings(
            animationScales = animScales,
            privateDnsMode = dnsMode,
            privateDnsSpecifier = dnsSpecifier,
            activeHomeLauncher = activeHome,
            preferredHomeLauncher = preferredHome,
            disabledSystemPackages = disabledSystem
        )
    )
}

internal fun BridgeActivity.readBackupFromUri(uri: Uri): Pair<String, TvBackupSnapshot> {
    val fileName = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }?.takeIf { it.isNotBlank() } ?: "tv-backup.json"

    val raw = contentResolver.openInputStream(uri)?.use { stream ->
        val bytes = stream.readBytes()
        require(bytes.size <= MAX_BACKUP_JSON_BYTES) { "The selected JSON file is too large." }
        bytes.toString(Charsets.UTF_8)
    } ?: error("Could not read the selected backup file.")

    return fileName to parseTvBackupJson(raw)
}

internal fun BridgeActivity.backupRestorePage() {
    val tv = connection ?: return
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Backup & Restore",
        "Export installed user apps and TV setup to JSON, or restore after a TV reset"
    )

    // 1. Export TV Setup Card
    val exportCard = outlinedCard(field, radius = 18, stroke = 1)
    val exportTop = row()
    exportTop.addView(
        text("EXPORT CONNECTED TV", 11, dim, bold = true).apply { letterSpacing = 0.08f },
        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f)
    )
    exportTop.addView(
        text(tvTitle() ?: tv.model, 11, accent, bold = true).apply {
            background = card(tint, 10, outlined = false)
            setPadding(px(9), px(4), px(9), px(4))
            isSingleLine = true
            maxWidth = px(150)
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
    )
    exportCard.addView(exportTop, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(8)
    })
    exportCard.addView(text("Save user apps & TV settings to JSON", 17, bold = true))
    exportCard.addView(
        text(
            "Includes installed user apps, versions, runtime permissions, Remote shortcuts, " +
                "UI animation speeds, Private DNS, default launcher, and disabled bloatware.",
            13,
            muted
        ).apply {
            setLineSpacing(px(2).toFloat(), 1f)
            setPadding(0, px(5), 0, px(12))
        }
    )
    exportCard.addView(
        button("Export Setup to JSON", description = "Export Setup to JSON", emphasis = true) {
            tvTask({
                val snapshot = gatherTvBackupSnapshot(this)
                val json = serializeTvBackupJson(snapshot)
                val filename = suggestedBackupFilename(snapshot)
                val temp = File.createTempFile("a4-tv-backup-", ".json", cacheDir)
                try {
                    temp.writeText(json, Charsets.UTF_8)
                } catch (error: Exception) {
                    temp.delete()
                    throw error
                }
                Triple(temp, filename, snapshot)
            }) { (tempFile, filename, snapshot) ->
                report(
                    "Prepared ${snapshot.userApps.size} user app(s) for export. Choose where to save.",
                    NoticeTone.INFO
                )
                saveDocument(tempFile, filename, "application/json")
            }
        },
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP)
    )
    content.addView(exportCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(14)
    })

    // 2. Restore from JSON Card & Preview Host
    val importCard = outlinedCard(field, radius = 18, stroke = 1)
    importCard.addView(text("RESTORE FROM BACKUP", 11, dim, bold = true).apply {
        letterSpacing = 0.08f
        setPadding(0, 0, 0, px(6))
    })
    importCard.addView(text("Restore setup after a TV reset", 17, bold = true))
    importCard.addView(
        text(
            "Open an exported A4 TV Bridge JSON file to re-apply settings, re-disable bloatware " +
                "safely, restore app permissions, and reinstall missing user apps.",
            13,
            muted
        ).apply {
            setLineSpacing(px(2).toFloat(), 1f)
            setPadding(0, px(5), 0, px(12))
        }
    )
    val importBtn = button("Import Backup JSON", description = "Import Backup JSON") {
        chooseDocuments("*/*", false) { uris ->
            val uri = uris.firstOrNull() ?: return@chooseDocuments
            backgroundTask({
                readBackupFromUri(uri)
            }) { (name, snapshot) ->
                importedBackupName = name
                importedBackupSnapshot = snapshot
                report("Loaded backup (${snapshot.userApps.size} user apps).", NoticeTone.SUCCESS)
                refresh()
            }
        }
    }
    importCard.addView(importBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
    content.addView(importCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(14)
    })

    val previewHost = column()
    content.addView(previewHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    val activeSnapshot = importedBackupSnapshot
    if (activeSnapshot == null) {
        val tipCard = outlinedCard(surfaceSubtle, radius = 16, stroke = 1)
        tipCard.addView(text("How post-reset restore works", 14, bold = true))
        tipCard.addView(
            text(
                "• TV settings (Private DNS, animations, default launcher) apply automatically.\n" +
                    "• Debloated system apps are re-checked with CleanYourTV Safety Guards.\n" +
                    "• Already-installed user apps get their permissions, enabled state & Remote pins back.\n" +
                    "• Missing apps can be reinstalled with 1-Click Install, Google Play, or local APKs.",
                12,
                muted
            ).apply {
                setLineSpacing(px(3).toFloat(), 1f)
                setPadding(0, px(6), 0, 0)
            }
        )
        previewHost.addView(tipCard)
        return
    }

    renderBackupRestorePlan(tv, activeSnapshot, importedBackupName ?: "backup.json", previewHost, owner)
}

private fun BridgeActivity.renderBackupRestorePlan(
    tv: TvConnection,
    snapshot: TvBackupSnapshot,
    fileName: String,
    host: LinearLayout,
    owner: LinearLayout
) {
    fun loadPlan() {
        host.removeAllViews()
        host.addView(outlinedCard(field, radius = 16, stroke = 1).apply {
            addView(text("Comparing backup against ${tvTitle() ?: tv.model}…", 14, muted))
        })

        tvTask({
            val installed = installed()
            val protection = runCatching { cleanupProtection() }.getOrDefault(CleanupProtection())
            val homes = runCatching { homeOptions() }.getOrDefault(emptyList())
            buildBackupRestorePlan(snapshot, installed, protection, homes)
        }) { plan ->
            if (content !== owner || connection !== tv) return@tvTask
            showBackupPlanDetails(tv, plan, fileName, host, owner, ::loadPlan)
        }
    }

    loadPlan()
}

private fun BridgeActivity.showBackupPlanDetails(
    tv: TvConnection,
    plan: BackupRestorePlan,
    fileName: String,
    host: LinearLayout,
    owner: LinearLayout,
    reloadPlan: () -> Unit
) {
    host.removeAllViews()
    val snapshot = plan.snapshot

    // Origin Summary Banner
    val summaryCard = column().apply {
        background = card(tint, 18, outlined = false).apply {
            setStroke(px(1), if (dark) accentBright else edge)
        }
        setPadding(px(15), px(13), px(15), px(13))
    }
    val bannerTop = row()
    bannerTop.addView(
        text("BACKUP PREVIEW", 10, accent, bold = true).apply { letterSpacing = 0.08f },
        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f)
    )
    bannerTop.addView(
        textButton("Clear", "Clear imported backup") {
            importedBackupSnapshot = null
            importedBackupName = null
            refresh()
        }.apply {
            textSize = 12f
            minHeight = px(48)
            minimumHeight = px(48)
            setPadding(px(8), 0, px(2), 0)
        }
    )
    summaryCard.addView(bannerTop)

    val originName = snapshot.tv.customName?.takeIf { it.isNotBlank() } ?: snapshot.tv.model
    val androidLabel = snapshot.tv.androidVersion.takeIf { it.isNotBlank() }?.let { "Android $it" } ?: "Android TV"
    val dateLabel = snapshot.exportedAtIso.take(10)
    summaryCard.addView(text(originName, 17, bold = true).apply { setPadding(0, px(2), 0, 0) })
    summaryCard.addView(
        text("$fileName · $androidLabel · $dateLabel", 11, muted).apply {
            typeface = monoTypeface
            setPadding(0, px(3), 0, 0)
        }
    )
    summaryCard.addView(
        text(
            "${snapshot.userApps.size} user apps (${plan.installedUserApps.size} installed, ${plan.missingUserApps.size} missing) · " +
                "${snapshot.settings.disabledSystemPackages.size} disabled system apps",
            12,
            ink,
            bold = true
        ).apply { setPadding(0, px(6), 0, 0) }
    )
    host.addView(summaryCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(12)
    })

    // Selectable restore categories
    var restoreSettings = plan.hasAnySettingsToRestore
    var restoreDebloat = plan.restorableDisabledSystemApps.isNotEmpty()
    var restoreUserStates = plan.installedUserApps.isNotEmpty()

    val checklistHost = column()
    val restoreBtn = button("Restore Selected Setup", description = "Restore Selected Setup", emphasis = true) {}

    fun updateRestoreButtonState() {
        val anySelected = (restoreSettings && plan.hasAnySettingsToRestore) ||
            (restoreDebloat && plan.restorableDisabledSystemApps.isNotEmpty()) ||
            (restoreUserStates && plan.installedUserApps.isNotEmpty())
        restoreBtn.isEnabled = anySelected
        restoreBtn.alpha = if (anySelected) 1f else 0.55f
    }

    fun renderChecklist() {
        checklistHost.removeAllViews()
        if (plan.hasAnySettingsToRestore) {
            val parts = buildList {
                if (plan.hasAnimationScalesToRestore) add("Animations (${snapshot.settings.animationScales.first()}x)")
                if (plan.hasDnsToRestore) {
                    val dnsDesc = if (snapshot.settings.privateDnsMode == "hostname" && snapshot.settings.privateDnsSpecifier.isNotBlank()) {
                        "DNS (${snapshot.settings.privateDnsSpecifier})"
                    } else {
                        "DNS (${snapshot.settings.privateDnsMode})"
                    }
                    add(dnsDesc)
                }
                if (plan.targetHomeLauncher != null && plan.targetHomeLauncherInstalled) {
                    add("Launcher (${displayName(plan.targetHomeLauncher.substringBefore('/'))})")
                }
                if (plan.hasCustomNameToRestore) add("TV name (${snapshot.tv.customName})")
            }
            checklistHost.addView(
                backupCheckRow(
                    title = "Restore TV Settings",
                    subtitle = parts.joinToString(" · "),
                    checked = restoreSettings
                ) {
                    restoreSettings = !restoreSettings
                    renderChecklist()
                    updateRestoreButtonState()
                },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
            )
        }

        if (plan.restorableDisabledSystemApps.isNotEmpty()) {
            checklistHost.addView(
                backupCheckRow(
                    title = "Re-disable Debloated System Apps (${plan.restorableDisabledSystemApps.size})",
                    subtitle = "Protected by CleanYourTV Safety Guards" +
                        if (plan.alreadyDisabledSystemAppsCount > 0) " · ${plan.alreadyDisabledSystemAppsCount} already off" else "",
                    checked = restoreDebloat
                ) {
                    restoreDebloat = !restoreDebloat
                    renderChecklist()
                    updateRestoreButtonState()
                },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
            )
        }

        if (plan.installedUserApps.isNotEmpty()) {
            val permCount = plan.installedUserApps.sumOf {
                it.backup.grantedPermissions.size + it.backup.deniedPermissions.size
            }
            val pinCount = plan.installedUserApps.count { it.backup.pinnedToRemote }
            checklistHost.addView(
                backupCheckRow(
                    title = "Restore User App States & Permissions (${plan.installedUserApps.size})",
                    subtitle = "$permCount permission(s) · $pinCount Remote shortcut(s)",
                    checked = restoreUserStates
                ) {
                    restoreUserStates = !restoreUserStates
                    renderChecklist()
                    updateRestoreButtonState()
                },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
            )
        }
    }

    if (plan.hasAnySettingsToRestore || plan.restorableDisabledSystemApps.isNotEmpty() || plan.installedUserApps.isNotEmpty()) {
        host.addView(
            sectionLabel("Ready to restore on this TV"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) }
        )
        renderChecklist()
        updateRestoreButtonState()
        host.addView(checklistHost)

        restoreBtn.setOnClickListener {
            confirm(
                "Restore selected TV setup?",
                "Applies selected TV settings, re-disables safe bloatware packages, and restores permissions/shortcuts for installed user apps."
            ) {
                runBackupRestore(
                    tv = tv,
                    plan = plan,
                    applySettings = restoreSettings,
                    applyDebloat = restoreDebloat,
                    applyUserApps = restoreUserStates,
                    host = host,
                    owner = owner,
                    onDone = reloadPlan
                )
            }
        }
        host.addView(restoreBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(4)
            bottomMargin = px(14)
        })
    } else if (plan.missingUserApps.isEmpty()) {
        host.addView(
            outlinedCard(greenBg, radius = 16, stroke = 1).apply {
                addView(text("Everything in this backup is already active on this TV.", 14, successInk, bold = true))
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) }
        )
    }

    if (plan.protectedSystemAppsSkipped.isNotEmpty()) {
        val guardCard = column().apply {
            background = card(greenBg, 16, outlined = false).apply { setStroke(px(1), greenStroke) }
            setPadding(px(14), px(12), px(14), px(12))
        }
        guardCard.addView(
            text("SAFETY GUARDS SKIPPED (${plan.protectedSystemAppsSkipped.size})", 10, successInk, bold = true).apply {
                letterSpacing = 0.08f
            }
        )
        guardCard.addView(
            text(
                plan.protectedSystemAppsSkipped.joinToString("\n") { (pkg, reason) ->
                    "• ${displayName(pkg)} ($pkg): $reason"
                },
                12,
                muted
            ).apply { setPadding(0, px(5), 0, 0) }
        )
        host.addView(guardCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(14)
        })
    }

    // Missing User Apps Reinstall Assistant
    if (plan.missingUserApps.isNotEmpty()) {
        host.addView(
            sectionLabel("Missing user apps (${plan.missingUserApps.size})", "Refresh", reloadPlan),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) }
        )
        host.addView(
            text(
                "Reinstall these apps on your reset TV, then tap Refresh to restore their saved permissions and Remote shortcuts.",
                12,
                muted
            ).apply { setPadding(0, 0, 0, px(10)) }
        )

        for (missing in plan.missingUserApps) {
            val app = missing.backup
            val rowView = row().apply {
                background = interactiveBackground(card(field, 16, outlined = true), radius = 16)
                setPadding(px(12), px(11), px(10), px(11))
                minimumHeight = px(60)
                isClickable = true
                isFocusable = true
                contentDescription = "Reinstall ${app.displayName}"
            }
            rowView.addView(appBadge(app.packageName), LinearLayout.LayoutParams(px(38), px(38)).apply { marginEnd = px(11) })

            val detailsCol = column()
            detailsCol.addView(text(app.displayName, 15, bold = true).apply {
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            val sourceTag = when (missing.installKind) {
                MissingAppInstallKind.ONE_CLICK_RELEASE -> "1-Click Verified"
                MissingAppInstallKind.PLAY_STORE -> "Google Play"
                MissingAppInstallKind.SIDELOAD_OR_MANUAL -> "APK / Sideload"
            }
            val verText = app.versionName?.let { "v$it · " } ?: ""
            detailsCol.addView(
                text("${app.packageName} · $verText$sourceTag", 11, dim).apply {
                    typeface = monoTypeface
                    setPadding(0, px(2), 0, 0)
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
            )
            rowView.addView(detailsCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

            val actionLabel = when (missing.installKind) {
                MissingAppInstallKind.ONE_CLICK_RELEASE -> "Install"
                MissingAppInstallKind.PLAY_STORE -> "Play Store"
                MissingAppInstallKind.SIDELOAD_OR_MANUAL -> "Sideload"
            }
            val pill = text(actionLabel, 12, accent, bold = true).apply {
                background = card(tint, 12, outlined = false).apply {
                    setStroke(px(1), if (dark) accentBright else edge)
                }
                minHeight = px(48)
                minimumHeight = px(48)
                gravity = Gravity.CENTER
                setPadding(px(13), 0, px(13), 0)
            }
            rowView.addView(pill, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))

            val onTap = {
                when (missing.installKind) {
                    MissingAppInstallKind.ONE_CLICK_RELEASE -> {
                        val release = missing.releaseApp!!
                        installOfficialRelease(release, actionVerb = "Install") {
                            report("Installed ${release.title}. Refreshing restore status…", NoticeTone.SUCCESS)
                            reloadPlan()
                        }
                    }
                    MissingAppInstallKind.PLAY_STORE -> {
                        tvTask({
                            command("am start -a android.intent.action.VIEW -d 'market://details?id=${app.packageName}'")
                        }) { res ->
                            commandStatus(res, "Opened ${app.displayName} in Google Play on your TV.")
                        }
                    }
                    MissingAppInstallKind.SIDELOAD_OR_MANUAL -> {
                        choose(
                            "Reinstall ${app.displayName}",
                            listOf(
                                "Sideload APK / split APKs from device" to {
                                    chooseDocuments("*/*", true) { uris ->
                                        confirm("Install ${app.displayName} on TV?", "Send ${uris.size} selected package file(s) to the connected TV.") {
                                            tvTask({
                                                val apks = mutableListOf<File>()
                                                try {
                                                    for (uri in uris) {
                                                        val (name, file) = stage(uri)
                                                        apks.add(file)
                                                        require(name.endsWith(".apk", true)) { "Select APK files only." }
                                                    }
                                                    install(apks)
                                                } finally {
                                                    apks.forEach(File::delete)
                                                }
                                            }) {
                                                report("Installed ${app.displayName} on TV.", NoticeTone.SUCCESS)
                                                reloadPlan()
                                            }
                                        }
                                    }
                                },
                                "Search in Google Play on TV" to {
                                    tvTask({
                                        command("am start -a android.intent.action.VIEW -d 'market://details?id=${app.packageName}'")
                                    }) { res ->
                                        commandStatus(res, "Opened Google Play on your TV.")
                                    }
                                }
                            )
                        )
                    }
                }
            }
            rowView.setOnClickListener { onTap() }
            host.addView(rowView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })
        }
    }
}

private fun BridgeActivity.runBackupRestore(
    tv: TvConnection,
    plan: BackupRestorePlan,
    applySettings: Boolean,
    applyDebloat: Boolean,
    applyUserApps: Boolean,
    host: LinearLayout,
    owner: LinearLayout,
    onDone: () -> Unit
) {
    host.removeAllViews()
    val progressCard = outlinedCard(field, radius = 18, stroke = 1)
    val titleView = text("Restoring TV setup…", 18, bold = true)
    val detailView = text("Preparing restore plan…", 13, muted).apply { setPadding(0, px(6), 0, px(10)) }
    val bar = backupProgressBar()
    progressCard.addView(titleView)
    progressCard.addView(detailView)
    progressCard.addView(bar, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(8)))
    host.addView(progressCard)

    launchSheetTask {
        val appliedNotes = mutableListOf<String>()
        val skippedNotes = mutableListOf<String>()
        val totalSteps = (if (applySettings && plan.hasAnySettingsToRestore) 1 else 0) +
            (if (applyDebloat) plan.restorableDisabledSystemApps.size else 0) +
            (if (applyUserApps) plan.installedUserApps.size else 0)
        var completed = 0

        fun bumpProgress(message: String) {
            detailView.text = message
            bar.progress = if (totalSteps <= 0) 100 else ((completed * 100) / totalSteps).coerceIn(0, 100)
        }

        // 1. Restore TV settings
        if (applySettings && plan.hasAnySettingsToRestore && content === owner && connection === tv) {
            bumpProgress("Applying TV settings…")
            val settings = plan.snapshot.settings
            withContext(Dispatchers.IO) {
                if (plan.hasAnimationScalesToRestore) {
                    runCatching { tv.writeAnimationScales(settings.animationScales) }
                        .onSuccess { appliedNotes += "Animation scales set to ${settings.animationScales.first()}x" }
                        .onFailure { skippedNotes += "Animation scales: ${it.message ?: "TV rejected"}" }
                }
                if (plan.hasDnsToRestore) {
                    runCatching { tv.writeDns(listOf(settings.privateDnsMode, settings.privateDnsSpecifier)) }
                        .onSuccess { appliedNotes += "Private DNS restored (${settings.privateDnsMode})" }
                        .onFailure { skippedNotes += "Private DNS: ${it.message ?: "TV rejected"}" }
                }
                if (plan.targetHomeLauncher != null && plan.targetHomeLauncherInstalled) {
                    preferences.edit().putString("preferred-home-${tv.serial}", plan.targetHomeLauncher).apply()
                    runCatching { tv.setHomeActivity(plan.targetHomeLauncher) }
                        .onSuccess { ok ->
                            if (ok) appliedNotes += "Default launcher set to ${displayName(plan.targetHomeLauncher.substringBefore('/'))}"
                            else skippedNotes += "Launcher: opened Home Settings on TV to confirm"
                        }
                        .onFailure { skippedNotes += "Launcher: ${it.message ?: "could not set"}" }
                }
                if (plan.hasCustomNameToRestore) {
                    preferences.edit().putString("tv-model-${tv.address}", plan.snapshot.tv.customName).apply()
                    appliedNotes += "TV nickname restored (${plan.snapshot.tv.customName})"
                }
            }
            completed++
            bumpProgress("TV settings updated.")
        }

        // 2. Re-disable debloated system apps safely
        if (applyDebloat && plan.restorableDisabledSystemApps.isNotEmpty() && content === owner && connection === tv) {
            val protection = withContext(Dispatchers.IO) {
                runCatching { tv.cleanupProtection() }.getOrDefault(CleanupProtection())
            }
            val plannedIds = plan.restorableDisabledSystemApps.toSet()
            var disabledOk = 0
            val attempted = mutableListOf<String>()

            for (pkg in plan.restorableDisabledSystemApps) {
                if (content !== owner || connection !== tv) return@launchSheetTask
                bumpProgress("Re-disabling ${displayName(pkg)}…")
                val reason = protection.blockReason(pkg, plannedIds)
                if (reason != null) {
                    skippedNotes += "${displayName(pkg)} — $reason"
                } else {
                    try {
                        withContext(Dispatchers.IO) { rememberDisabled(tv, pkg) }
                        attempted += pkg
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        skippedNotes += "${displayName(pkg)} — TV refused to disable"
                    }
                }
                completed++
            }

            if (attempted.isNotEmpty() && content === owner && connection === tv) {
                val stillEnabled = withContext(Dispatchers.IO) {
                    runCatching { tv.enabledPackages() }.getOrDefault(emptySet())
                }
                for (pkg in attempted) {
                    if (pkg in stillEnabled) skippedNotes += "${displayName(pkg)} — stayed enabled after readback"
                    else disabledOk++
                }
            }
            if (disabledOk > 0) appliedNotes += "Disabled $disabledOk debloated system app(s)"
        }

        // 3. Restore User App permissions, enabled states, and Remote shortcuts
        if (applyUserApps && plan.installedUserApps.isNotEmpty() && content === owner && connection === tv) {
            val protection = withContext(Dispatchers.IO) {
                runCatching { tv.cleanupProtection() }.getOrDefault(CleanupProtection())
            }
            var appsRestored = 0
            var permissionsUpdated = 0
            var pinsRestored = 0

            for (item in plan.installedUserApps) {
                if (content !== owner || connection !== tv) return@launchSheetTask
                val app = item.backup
                bumpProgress("Restoring ${app.displayName}…")
                withContext(Dispatchers.IO) {
                    if (app.pinnedToRemote) {
                        setPinned(tv, app.packageName, true)
                        pinsRestored++
                    }
                    if (!app.enabled && item.currentEnabled) {
                        if (!protection.isProtected(app.packageName)) {
                            runCatching { rememberDisabled(tv, app.packageName) }
                                .onFailure { skippedNotes += "${app.displayName}: could not disable" }
                        }
                    } else if (app.enabled && !item.currentEnabled) {
                        runCatching { rememberEnabled(tv, app.packageName) }
                            .onFailure { skippedNotes += "${app.displayName}: could not enable" }
                    }
                    if (app.enabled) {
                        for (perm in app.grantedPermissions) {
                            runCatching { tv.setPackageRuntimePermission(app.packageName, perm, grant = true) }
                                .onSuccess { permissionsUpdated++ }
                        }
                        for (perm in app.deniedPermissions) {
                            runCatching { tv.setPackageRuntimePermission(app.packageName, perm, grant = false) }
                                .onSuccess { permissionsUpdated++ }
                        }
                    }
                }
                appsRestored++
                completed++
            }
            if (appsRestored > 0) {
                appliedNotes += "Processed $appsRestored user app(s) ($permissionsUpdated permission(s), $pinsRestored Remote pin(s))"
            }
        }

        if (content !== owner || connection !== tv) return@launchSheetTask

        host.removeAllViews()
        val doneCard = column().apply {
            background = card(greenBg, 18, outlined = false).apply { setStroke(px(1), greenStroke) }
            setPadding(px(16), px(15), px(16), px(15))
        }
        doneCard.addView(text("Restore complete", 19, bold = true))
        val summaryText = if (appliedNotes.isNotEmpty()) appliedNotes.joinToString("\n• ", prefix = "• ")
        else "No changes were required on the TV."
        doneCard.addView(text(summaryText, 13, ink).apply {
            setLineSpacing(px(3).toFloat(), 1f)
            setPadding(0, px(8), 0, 0)
        })
        host.addView(doneCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        if (skippedNotes.isNotEmpty()) {
            val skipCard = outlinedCard(field, radius = 16, stroke = 1)
            skipCard.addView(text("Skipped / notes", 14, orange, bold = true))
            skipCard.addView(text(skippedNotes.joinToString("\n• ", prefix = "• "), 12, muted).apply {
                setLineSpacing(px(3).toFloat(), 1f)
                setPadding(0, px(6), 0, 0)
            })
            host.addView(skipCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            })
        }

        host.addView(
            button("Back to Backup Preview", emphasis = true) { onDone() },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP)
        )
        report("TV setup restored.", NoticeTone.SUCCESS)
    }
}

private fun BridgeActivity.backupProgressBar(): ProgressBar =
    ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 100
        progress = 0
        progressDrawable = LayerDrawable(
            arrayOf(
                card(edge, 6, outlined = false),
                ClipDrawable(card(accent, 6, outlined = false), Gravity.START, ClipDrawable.HORIZONTAL)
            )
        ).apply {
            setId(0, android.R.id.background)
            setId(1, android.R.id.progress)
        }
    }

private fun BridgeActivity.backupCheckRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onToggle: () -> Unit
): View = row().apply {
    val rowBg = card(field, 16, outlined = false).apply {
        setStroke(px(1), if (checked) accent else edge)
    }
    background = interactiveBackground(rowBg, radius = 16)
    minimumHeight = px(58)
    setPadding(px(13), px(12), px(13), px(12))

    val checkbox = FrameLayout(this@backupCheckRow).apply {
        background = if (checked) {
            card(accentStrong, 7, outlined = false).apply { setStroke(px(1), accent) }
        } else {
            card(Color.TRANSPARENT, 7, outlined = false).apply { setStroke(px(2), dim) }
        }
        if (checked) {
            addView(
                text("✓", 14, Color.WHITE, bold = true),
                FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.CENTER)
            )
        }
    }
    addView(checkbox, LinearLayout.LayoutParams(px(24), px(24)))

    val copy = column().apply {
        addView(text(title, 14, bold = true))
        if (subtitle.isNotBlank()) {
            addView(text(subtitle, 12, muted).apply {
                setPadding(0, px(3), 0, 0)
            })
        }
    }
    addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(12) })

    isClickable = true
    isFocusable = true
    contentDescription = "$title, ${if (checked) "selected" else "not selected"}"
    setOnClickListener { onToggle() }
}
