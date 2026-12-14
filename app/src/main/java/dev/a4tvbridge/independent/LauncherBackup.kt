package dev.a4tvbridge.independent

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

internal const val LAUNCHER_BACKUP_SCHEMA_VERSION = 1

internal fun ReleaseApp.isLauncherOrTheme(): Boolean =
    this == ReleaseApp.AURA_TV || this == ReleaseApp.PROJECTIVY || this == ReleaseApp.FLAUNCHER

internal data class LauncherExternalFileBackup(
    val remotePath: String,
    val contentBase64: String
)

internal data class LauncherLayoutBackup(
    val id: String,
    val schemaVersion: Int = LAUNCHER_BACKUP_SCHEMA_VERSION,
    val createdAtMs: Long,
    val tvSerial: String,
    val tvName: String,
    val triggerReason: String,
    val activeHomeComponent: String?,
    val activeHomePackage: String?,
    val homeRoleHolders: List<String>,
    val enabledHomeLaunchers: List<String>,
    val disabledHomeLaunchers: List<String>,
    val leanbackAppOrder: List<String>,
    val homeChannels: List<String>,
    val accessibilityEnabled: Boolean,
    val enabledAccessibilityServices: List<String>,
    val screensaverEnabled: String?,
    val screensaverComponents: String?,
    val animationScales: List<String>,
    val externalConfigFiles: List<LauncherExternalFileBackup> = emptyList(),
    val previewThumbnailPath: String? = null
)

internal data class LauncherBackupRestoreReport(
    val restoredHomeComponent: String?,
    val reEnabledPackages: List<String>,
    val reDisabledPackages: List<String>,
    val restoredAccessibilityCount: Int,
    val restoredConfigFileCount: Int,
    val needsManualHomeConfirmation: Boolean = false
)

internal fun serializeLauncherBackupJson(backup: LauncherLayoutBackup): String {
    val root = JSONObject()
    root.put("schemaVersion", backup.schemaVersion)
    root.put("kind", "a4-launcher-layout-backup")
    root.put("id", backup.id)
    root.put("createdAtMs", backup.createdAtMs)
    root.put("tvSerial", backup.tvSerial)
    root.put("tvName", backup.tvName)
    root.put("triggerReason", backup.triggerReason)
    if (backup.activeHomeComponent != null) root.put("activeHomeComponent", backup.activeHomeComponent)
    if (backup.activeHomePackage != null) root.put("activeHomePackage", backup.activeHomePackage)
    root.put("homeRoleHolders", JSONArray(backup.homeRoleHolders))
    root.put("enabledHomeLaunchers", JSONArray(backup.enabledHomeLaunchers))
    root.put("disabledHomeLaunchers", JSONArray(backup.disabledHomeLaunchers))
    root.put("leanbackAppOrder", JSONArray(backup.leanbackAppOrder))
    root.put("homeChannels", JSONArray(backup.homeChannels))
    root.put("accessibilityEnabled", backup.accessibilityEnabled)
    root.put("enabledAccessibilityServices", JSONArray(backup.enabledAccessibilityServices))
    if (backup.screensaverEnabled != null) root.put("screensaverEnabled", backup.screensaverEnabled)
    if (backup.screensaverComponents != null) root.put("screensaverComponents", backup.screensaverComponents)
    root.put("animationScales", JSONArray(backup.animationScales))
    val filesArr = JSONArray()
    for (file in backup.externalConfigFiles) {
        filesArr.put(JSONObject().apply {
            put("remotePath", file.remotePath)
            put("contentBase64", file.contentBase64)
        })
    }
    root.put("externalConfigFiles", filesArr)
    if (backup.previewThumbnailPath != null) root.put("previewThumbnailPath", backup.previewThumbnailPath)
    return root.toString(2)
}

internal fun parseLauncherBackupJson(raw: String): LauncherLayoutBackup {
    val trimmed = raw.trim()
    require(trimmed.isNotEmpty()) { "Launcher backup file is empty." }
    val root = JSONObject(trimmed)
    val kind = root.optString("kind", "")
    require(kind == "a4-launcher-layout-backup") { "Not an A4 TV Bridge launcher backup." }
    val schema = root.optInt("schemaVersion", -1)
    require(schema == LAUNCHER_BACKUP_SCHEMA_VERSION) { "Unsupported launcher backup version ($schema)." }

    fun stringList(key: String): List<String> {
        val arr = root.optJSONArray(key) ?: return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optString(i, "").trim()
                if (item.isNotEmpty()) add(item)
            }
        }
    }

    val extFiles = buildList {
        val arr = root.optJSONArray("externalConfigFiles")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val path = obj.optString("remotePath", "").trim()
                val b64 = obj.optString("contentBase64", "").trim()
                if (path.isNotEmpty() && b64.isNotEmpty()) {
                    add(LauncherExternalFileBackup(path, b64))
                }
            }
        }
    }

    return LauncherLayoutBackup(
        id = root.optString("id", UUID.randomUUID().toString()),
        schemaVersion = schema,
        createdAtMs = root.optLong("createdAtMs", 0L),
        tvSerial = root.optString("tvSerial", ""),
        tvName = root.optString("tvName", "Android TV"),
        triggerReason = root.optString("triggerReason", "Manual backup"),
        activeHomeComponent = root.optString("activeHomeComponent", "").ifBlank { null },
        activeHomePackage = root.optString("activeHomePackage", "").ifBlank { null },
        homeRoleHolders = stringList("homeRoleHolders"),
        enabledHomeLaunchers = stringList("enabledHomeLaunchers"),
        disabledHomeLaunchers = stringList("disabledHomeLaunchers"),
        leanbackAppOrder = stringList("leanbackAppOrder"),
        homeChannels = stringList("homeChannels"),
        accessibilityEnabled = root.optBoolean("accessibilityEnabled", false),
        enabledAccessibilityServices = stringList("enabledAccessibilityServices"),
        screensaverEnabled = root.optString("screensaverEnabled", "").ifBlank { null },
        screensaverComponents = root.optString("screensaverComponents", "").ifBlank { null },
        animationScales = stringList("animationScales"),
        externalConfigFiles = extFiles,
        previewThumbnailPath = root.optString("previewThumbnailPath", "").ifBlank { null }
    )
}

internal object LauncherBackupStore {
    private const val MAX_BACKUPS_PER_TV = 10

    private fun dir(context: Context): File =
        File(context.filesDir, "launcher-backups").apply { mkdirs() }

    fun save(context: Context, backup: LauncherLayoutBackup, previewPngBytes: ByteArray? = null): LauncherLayoutBackup {
        val folder = dir(context)
        var savedThumbPath = backup.previewThumbnailPath
        if (previewPngBytes != null && previewPngBytes.isNotEmpty()) {
            val thumbFile = File(folder, "${backup.id}.jpg")
            runCatching {
                val decoded = BitmapFactory.decodeByteArray(previewPngBytes, 0, previewPngBytes.size)
                if (decoded != null) {
                    val targetW = 640
                    val targetH = ((decoded.height.toFloat() / decoded.width.coerceAtLeast(1)) * targetW)
                        .toInt().coerceIn(240, 480)
                    val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
                    try {
                        thumbFile.outputStream().use { out ->
                            scaled.compress(Bitmap.CompressFormat.JPEG, 78, out)
                        }
                        savedThumbPath = thumbFile.absolutePath
                    } finally {
                        if (scaled !== decoded) scaled.recycle()
                        decoded.recycle()
                    }
                }
            }
        }
        val persisted = backup.copy(previewThumbnailPath = savedThumbPath)
        File(folder, "${persisted.id}.json").writeText(serializeLauncherBackupJson(persisted))
        pruneOldBackups(context, persisted.tvSerial)
        return persisted
    }

    fun listForTv(context: Context, tvSerial: String?): List<LauncherLayoutBackup> {
        val folder = dir(context)
        val all = folder.listFiles { f -> f.isFile && f.name.endsWith(".json") }
            ?.mapNotNull { file -> runCatching { parseLauncherBackupJson(file.readText()) }.getOrNull() }
            .orEmpty()
        val filtered = if (tvSerial.isNullOrBlank()) all else all.filter { it.tvSerial == tvSerial || it.tvSerial.isBlank() }
        return filtered.sortedByDescending { it.createdAtMs }
    }

    fun delete(context: Context, id: String) {
        val folder = dir(context)
        File(folder, "$id.json").delete()
        File(folder, "$id.jpg").delete()
    }

    private fun pruneOldBackups(context: Context, tvSerial: String) {
        val existing = listForTv(context, tvSerial)
        if (existing.size <= MAX_BACKUPS_PER_TV) return
        existing.drop(MAX_BACKUPS_PER_TV).forEach { old -> delete(context, old.id) }
    }
}

private val ALLOWED_LAUNCHER_CONFIG_ROOTS = listOf(
    "/sdcard/Projectivy",
    "/sdcard/Download",
    "/sdcard/Documents/A4TVBridge",
    "/sdcard/Android/data/com.spocky.projengmenu/files",
    "/sdcard/Android/data/me.efesser.flauncher/files",
    "/sdcard/Android/data/app.aura.home/files",
    "/sdcard/Android/data/com.aura.tv/files"
)

internal fun TvConnection.captureLauncherLayoutBackup(
    tvName: String? = null,
    rememberedDisabled: Collection<String> = emptyList(),
    triggerReason: String = "Manual backup",
    capturePreviewPng: Boolean = true
): Pair<LauncherLayoutBackup, ByteArray?> {
    val resolvedTvName = tvName?.takeIf { it.isNotBlank() } ?: model.ifBlank { "Android TV" }
    val entries = homeLauncherEntries(rememberedDisabled)
    val activeComponent = activeHomeActivity()
    val activePkg = activeComponent?.substringBefore('/')

    val roleHolders = command("cmd role get-role-holders --user 0 android.app.role.HOME 2>/dev/null || true")
        .text.lineSequence()
        .map(String::trim)
        .filter { it.matches(Regex("^[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+$")) }
        .distinct()
        .toList()

    val enabledHomes = entries.filter { it.enabled }.map { it.component }
    val disabledHomes = entries.filter { !it.enabled }.map { it.component }

    val leanbackApps = command(
        "cmd package query-activities --brief -a android.intent.action.MAIN -c android.intent.category.LEANBACK_LAUNCHER 2>/dev/null || true"
    ).text.lineSequence()
        .map(String::trim)
        .filter { it.contains('/') && !it.startsWith("priority=") }
        .map { it.substringBefore('/') }
        .distinct()
        .take(120)
        .toList()

    val channels = command(
        "content query --uri content://android.media.tv/channel --projection package_name:display_name:browsable 2>/dev/null | head -n 40 || true"
    ).text.lineSequence()
        .map(String::trim)
        .filter { it.startsWith("Row:") }
        .take(30)
        .toList()

    val accEnabledRaw = command("settings get secure accessibility_enabled 2>/dev/null || echo 0").text.trim()
    val accServicesRaw = command("settings get secure enabled_accessibility_services 2>/dev/null || true").text.trim()
    val accServices = if (accServicesRaw.isBlank() || accServicesRaw == "null") {
        emptyList()
    } else {
        accServicesRaw.split(':').map(String::trim).filter(String::isNotEmpty)
    }

    val screensaverEnabled = command("settings get secure screensaver_enabled 2>/dev/null || true")
        .text.trim().takeUnless { it.isBlank() || it == "null" }
    val screensaverComp = command("settings get secure screensaver_components 2>/dev/null || true")
        .text.trim().takeUnless { it.isBlank() || it == "null" }

    val animScales = listOf(
        "window_animation_scale",
        "transition_animation_scale",
        "animator_duration_scale"
    ).map { key ->
        command("settings get global $key 2>/dev/null || echo 1.0").text.trim()
            .takeUnless { it.isBlank() || it == "null" } ?: "1.0"
    }

    // Opportunistically capture small (<256KB) exported launcher backup/config files on shared storage
    val configFiles = mutableListOf<LauncherExternalFileBackup>()
    val probeCmd = buildString {
        append("for d in ")
        append(ALLOWED_LAUNCHER_CONFIG_ROOTS.joinToString(" ") { shellText(it) })
        append("; do [ -d \"\$d\" ] && find \"\$d\" -maxdepth 2 -type f \\( -name '*.json' -o -name '*.backup' -o -name '*.pb' -o -name '*projectivy*' -o -name '*flauncher*' -o -name '*aura*' \\) 2>/dev/null; done | head -n 8")
    }
    val candidatePaths = command(probeCmd).text.lineSequence()
        .map(String::trim)
        .filter { it.startsWith("/sdcard/") }
        .distinct()
        .take(6)
        .toList()

    for (remotePath in candidatePaths) {
        val sizeBytes = command("wc -c < ${shellText(remotePath)} 2>/dev/null || echo 0")
            .text.trim().toLongOrNull() ?: 0L
        if (sizeBytes in 1L..262_144L) {
            val encoded = command("base64 ${shellText(remotePath)} 2>/dev/null | tr -d '\\r\\n' || true")
                .text.trim()
            if (encoded.isNotEmpty()) {
                configFiles += LauncherExternalFileBackup(remotePath, encoded)
            }
        }
    }

    val previewPng = if (capturePreviewPng) {
        runCatching { screenshot().takeIf { it.isNotEmpty() } }.getOrNull()
    } else null

    val snapshot = LauncherLayoutBackup(
        id = "lb-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}",
        createdAtMs = System.currentTimeMillis(),
        tvSerial = serial,
        tvName = resolvedTvName,
        triggerReason = triggerReason,
        activeHomeComponent = activeComponent,
        activeHomePackage = activePkg,
        homeRoleHolders = roleHolders,
        enabledHomeLaunchers = enabledHomes,
        disabledHomeLaunchers = disabledHomes,
        leanbackAppOrder = leanbackApps,
        homeChannels = channels,
        accessibilityEnabled = accEnabledRaw == "1",
        enabledAccessibilityServices = accServices,
        screensaverEnabled = screensaverEnabled,
        screensaverComponents = screensaverComp,
        animationScales = animScales,
        externalConfigFiles = configFiles
    )
    return snapshot to previewPng
}

internal fun TvConnection.restoreLauncherLayoutBackup(backup: LauncherLayoutBackup): LauncherBackupRestoreReport {
    val reEnabled = mutableListOf<String>()
    val reDisabled = mutableListOf<String>()

    // 1. Re-enable every launcher that was enabled at backup time
    for (comp in backup.enabledHomeLaunchers) {
        val pkg = comp.substringBefore('/')
        if (pkg.isNotBlank() && !isProtectedSettingsPackage(pkg)) {
            command("pm enable --user 0 $pkg 2>&1 || true")
            reEnabled += pkg
        }
    }

    // 2. Re-disable launchers that were intentionally disabled in the backup (never disabling the target active home or Settings)
    val activePkg = backup.activeHomeComponent?.substringBefore('/') ?: backup.activeHomePackage
    for (comp in backup.disabledHomeLaunchers) {
        val pkg = comp.substringBefore('/')
        if (pkg.isNotBlank() && pkg != activePkg && !isProtectedSettingsPackage(pkg)) {
            command("pm disable-user --user 0 $pkg 2>&1 || true")
            reDisabled += pkg
        }
    }
    invalidatePackageCache()

    // 3. Restore active Home launcher (using competing-stock override if needed when restoring a custom launcher)
    var restoredHome: String? = null
    var needsManual = false
    val targetComponent = backup.activeHomeComponent
    if (!targetComponent.isNullOrBlank()) {
        val needsOverride = backup.disabledHomeLaunchers.isNotEmpty()
        val res = setHomeActivityDetailed(targetComponent, disableCompetingStock = needsOverride)
        if (res.status == HomeSwitchStatus.APPLIED) {
            restoredHome = res.activeAfter ?: targetComponent
        } else if (res.status == HomeSwitchStatus.NEEDS_STOCK_DISABLE) {
            val forced = setHomeActivityDetailed(targetComponent, disableCompetingStock = true)
            restoredHome = forced.activeAfter ?: targetComponent
            needsManual = forced.status != HomeSwitchStatus.APPLIED
        } else {
            needsManual = true
        }
    }

    // 4. Restore Accessibility services (important for Projectivy / launcher button remapping)
    var restoredAcc = 0
    if (backup.enabledAccessibilityServices.isNotEmpty()) {
        val joined = backup.enabledAccessibilityServices.joinToString(":")
        command("settings put secure enabled_accessibility_services ${shellText(joined)} 2>/dev/null || true")
        command("settings put secure accessibility_enabled ${if (backup.accessibilityEnabled) "1" else "0"} 2>/dev/null || true")
        restoredAcc = backup.enabledAccessibilityServices.size
    }

    // 5. Restore screensaver & animation scales
    backup.screensaverComponents?.let {
        command("settings put secure screensaver_components ${shellText(it)} 2>/dev/null || true")
    }
    backup.screensaverEnabled?.let {
        command("settings put secure screensaver_enabled ${shellText(it)} 2>/dev/null || true")
    }
    if (backup.animationScales.size == 3) {
        command("settings put global window_animation_scale ${shellText(backup.animationScales[0])} 2>/dev/null || true")
        command("settings put global transition_animation_scale ${shellText(backup.animationScales[1])} 2>/dev/null || true")
        command("settings put global animator_duration_scale ${shellText(backup.animationScales[2])} 2>/dev/null || true")
    }

    // 6. Restore any backed-up external launcher config files to their original /sdcard paths
    var restoredFiles = 0
    for (cfg in backup.externalConfigFiles) {
        if (!cfg.remotePath.startsWith("/sdcard/")) continue
        val parentDir = cfg.remotePath.substringBeforeLast('/')
        if (parentDir.isNotBlank()) {
            command("mkdir -p ${shellText(parentDir)} 2>/dev/null || true")
        }
        val tmp = File.createTempFile("a4-lcfg-", ".bin")
        try {
            val bytes = android.util.Base64.decode(cfg.contentBase64, android.util.Base64.DEFAULT)
            tmp.writeBytes(bytes)
            val fileName = cfg.remotePath.substringAfterLast('/')
            if (parentDir.isNotBlank() && fileName.isNotBlank()) {
                uploadOverwrite(parentDir, fileName, tmp)
                restoredFiles++
            }
        } catch (_: Exception) {
            // Skip any file whose target storage path is no longer writable
        } finally {
            tmp.delete()
        }
    }

    return LauncherBackupRestoreReport(
        restoredHomeComponent = restoredHome,
        reEnabledPackages = reEnabled,
        reDisabledPackages = reDisabled,
        restoredAccessibilityCount = restoredAcc,
        restoredConfigFileCount = restoredFiles,
        needsManualHomeConfirmation = needsManual
    )
}

internal fun BridgeActivity.formatBackupTimestamp(epochMs: Long): String {
    if (epochMs <= 0L) return "Saved snapshot"
    return SimpleDateFormat("MMM d, h:mm a", Locale.getDefault()).format(Date(epochMs))
}

/**
 * Shown automatically before installing any 1-click TV launcher/theme (Aura TV, Projectivy, FLauncher)
 * so the user can back up their current launcher layout & settings in 1 tap before making changes.
 */
internal fun BridgeActivity.showPreInstallLauncherBackupSheet(
    release: ReleaseApp,
    actionVerb: String,
    onProceedInstall: () -> Unit
) {
    val tvSerial = connection?.serial.orEmpty()
    val existing = LauncherBackupStore.listForTv(this, tvSerial)
    val latest = existing.firstOrNull()

    showSheet("$actionVerb ${release.title}", icon = Mark.SHIELD) { popup, frame ->
        val body = column()
        body.addView(
            text(
                "Back up your current TV Home launcher, app layout, accessibility hooks & settings before applying ${release.title} so you can revert in 1 tap anytime.",
                13,
                muted
            ),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            }
        )

        val statusCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
            addView(text("PRE-INSTALL SAFETY BACKUP", 10, dim, bold = true).apply {
                letterSpacing = 0.08f
                setPadding(0, 0, 0, px(6))
            })
            val latestText = if (latest != null) {
                val activeName = latest.activeHomePackage?.let { displayName(it) } ?: "TV Home"
                "Latest backup: $activeName · ${formatBackupTimestamp(latest.createdAtMs)} (${existing.size} saved)"
            } else {
                "No launcher layout backup saved yet for this TV."
            }
            addView(text(latestText, 13, if (latest != null) successInk else ink, bold = latest != null))
            addView(text(
                "Captures active Home launcher, enabled/disabled launchers, leanback app layout, accessibility services, screensaver, config files & a TV screen preview.",
                12,
                muted
            ).apply {
                setPadding(0, px(4), 0, 0)
            })
        }
        body.addView(statusCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(14)
        })

        body.addView(
            button("Back Up Current Layout & $actionVerb", emphasis = true, description = "Back up current launcher layout and $actionVerb ${release.title}") {
                popup.dismiss()
                val disabledKey = "disabled-home-launchers-$tvSerial"
                val remembered = preferences.getStringSet(disabledKey, emptySet()).orEmpty()
                val currentTvName = tvTitle()
                tvTask({
                    val (snapshot, png) = captureLauncherLayoutBackup(
                        tvName = currentTvName,
                        rememberedDisabled = remembered,
                        triggerReason = "Before $actionVerb ${release.title}",
                        capturePreviewPng = true
                    )
                    val saved = LauncherBackupStore.save(this@showPreInstallLauncherBackupSheet, snapshot, png)
                    val abis = command("getprop ro.product.cpu.abilist").text
                        .split(',').map(String::trim).filter(String::isNotEmpty)
                    val file = downloadOfficialRelease(this@showPreInstallLauncherBackupSheet, release, abis)
                    try { install(listOf(file)) } finally { file.delete() }
                    saved
                }) { saved ->
                    val oldName = saved.activeHomePackage?.let { displayName(it) } ?: "previous launcher"
                    report(
                        "Backed up $oldName layout & installed ${release.title}. Restore anytime in Home & Themes.",
                        NoticeTone.SUCCESS
                    )
                    onProceedInstall()
                }
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            }
        )

        body.addView(
            button("$actionVerb Without Backup", description = "$actionVerb ${release.title} without backup") {
                popup.dismiss()
                tvTask({
                    val abis = command("getprop ro.product.cpu.abilist").text
                        .split(',').map(String::trim).filter(String::isNotEmpty)
                    val file = downloadOfficialRelease(this@showPreInstallLauncherBackupSheet, release, abis)
                    try { install(listOf(file)) } finally { file.delete() }
                }) { onProceedInstall() }
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP)
        )
        attachSheetBody(frame, body)
    }
}

internal fun BridgeActivity.showLauncherBackupManagerSheet(onChanged: () -> Unit = {}) {
    val tvSerial = connection?.serial.orEmpty()
    val loadedBitmaps = mutableListOf<Bitmap>()

    showSheet("Launcher Layout Backups", icon = Mark.SHIELD) { popup, frame ->
        val body = column()
        popup.setOnDismissListener {
            loadedBitmaps.forEach { if (!it.isRecycled) it.recycle() }
            loadedBitmaps.clear()
        }

        val listHost = column()
        fun renderBackups() {
            loadedBitmaps.forEach { if (!it.isRecycled) it.recycle() }
            loadedBitmaps.clear()
            listHost.removeAllViews()
            val backups = LauncherBackupStore.listForTv(this, tvSerial)
            if (backups.isEmpty()) {
                listHost.addView(
                    outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                        addView(text("No launcher backups saved yet", 14, bold = true))
                        addView(text(
                            "Tap \"Back Up Current Launcher\" below to save your active Home launcher, app layout, accessibility services & settings before testing a new theme.",
                            12,
                            muted
                        ).apply { setPadding(0, px(4), 0, 0) })
                    },
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) }
                )
                return
            }

            backups.forEachIndexed { idx, item ->
                val activeLabel = item.activeHomePackage?.let { displayName(it) } ?: "Unknown Launcher"
                val cardBox = outlinedCard(surfaceElevated, radius = 16, stroke = 1).apply {
                    // Show visual TV thumbnail if captured
                    val thumbFile = item.previewThumbnailPath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
                    if (thumbFile != null) {
                        val bmp = BitmapFactory.decodeFile(thumbFile.absolutePath)
                        if (bmp != null) {
                            loadedBitmaps += bmp
                            val frame = Aspect16x9PreviewFrame(this@showLauncherBackupManagerSheet, cornerRadiusDp = 12).apply {
                                setBackgroundColor(0xFF0D1321.toInt())
                            }
                            frame.addView(ImageView(this@showLauncherBackupManagerSheet).apply {
                                setImageBitmap(bmp)
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                contentDescription = "$activeLabel backed up home screen thumbnail"
                            }, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))
                            addView(frame, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                                bottomMargin = px(10)
                            })
                        }
                    }

                    val header = row().apply {
                        val titleCol = column().apply {
                            addView(text(activeLabel, 15, bold = true))
                            addView(text("${formatBackupTimestamp(item.createdAtMs)} · ${item.triggerReason}", 11, muted).apply {
                                setPadding(0, px(2), 0, 0)
                            })
                        }
                        addView(titleCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    }
                    addView(header, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(6)
                    })

                    val summaryParts = buildList {
                        add("${item.enabledHomeLaunchers.size} launcher(s)")
                        if (item.leanbackAppOrder.isNotEmpty()) add("${item.leanbackAppOrder.size} TV apps")
                        if (item.enabledAccessibilityServices.isNotEmpty()) add("${item.enabledAccessibilityServices.size} accessibility")
                        if (item.externalConfigFiles.isNotEmpty()) add("${item.externalConfigFiles.size} config file(s)")
                    }
                    addView(text(summaryParts.joinToString(" · "), 11, dim).apply {
                        setPadding(0, 0, 0, px(10))
                    })

                    val btnRow = row()
                    btnRow.addView(
                        button("Restore", emphasis = true, description = "Restore $activeLabel launcher backup") {
                            confirm(
                                "Restore $activeLabel layout?",
                                "Re-enables your backed-up launchers, switches default Home back to $activeLabel, and restores saved accessibility & launcher settings."
                            ) {
                                tvTask({ restoreLauncherLayoutBackup(item) }) { rep ->
                                    val serial = connection?.serial
                                    if (serial != null) {
                                        val disabledKey = "disabled-home-launchers-$serial"
                                        preferences.edit()
                                            .putString("preferred-home-$serial", rep.restoredHomeComponent ?: item.activeHomeComponent)
                                            .putStringSet(disabledKey, item.disabledHomeLaunchers.toSet())
                                            .apply()
                                    }
                                    popup.dismiss()
                                    report(
                                        if (rep.needsManualHomeConfirmation) {
                                            "Restored settings for $activeLabel. Confirm it as default Home on TV Settings."
                                        } else {
                                            "Restored $activeLabel layout & settings (${rep.restoredAccessibilityCount} accessibility, ${rep.restoredConfigFileCount} config files)."
                                        },
                                        NoticeTone.SUCCESS
                                    )
                                    onChanged()
                                    refresh()
                                }
                            }
                        },
                        LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f)
                    )
                    btnRow.addView(
                        button("Delete", description = "Delete $activeLabel launcher backup") {
                            LauncherBackupStore.delete(this@showLauncherBackupManagerSheet, item.id)
                            renderBackups()
                            onChanged()
                        },
                        LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
                            marginStart = px(8)
                        }
                    )
                    addView(btnRow)
                }
                listHost.addView(cardBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    if (idx < backups.lastIndex) bottomMargin = px(10)
                })
            }
        }

        body.addView(
            button("Back Up Current Launcher Now", emphasis = true, description = "Back up current TV launcher layout now") {
                val disabledKey = "disabled-home-launchers-$tvSerial"
                val remembered = preferences.getStringSet(disabledKey, emptySet()).orEmpty()
                val currentTvName = tvTitle()
                tvTask({
                    val (snapshot, png) = captureLauncherLayoutBackup(
                        tvName = currentTvName,
                        rememberedDisabled = remembered,
                        triggerReason = "Manual backup",
                        capturePreviewPng = true
                    )
                    LauncherBackupStore.save(this@showLauncherBackupManagerSheet, snapshot, png)
                }) { saved ->
                    val name = saved.activeHomePackage?.let { displayName(it) } ?: "current launcher"
                    report("Saved launcher backup for $name.", NoticeTone.SUCCESS)
                    renderBackups()
                    onChanged()
                }
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            }
        )

        body.addView(listHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        renderBackups()
        attachSheetBody(frame, body)
    }
}
