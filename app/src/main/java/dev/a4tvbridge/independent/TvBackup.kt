package dev.a4tvbridge.independent

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.json.JSONArray
import org.json.JSONObject

internal const val TV_BACKUP_SCHEMA_VERSION = 1

internal data class TvBackupDeviceInfo(
    val model: String,
    val manufacturer: String = "",
    val brand: String = "",
    val device: String = "",
    val board: String = "",
    val androidVersion: String = "",
    val customName: String? = null,
    val serial: String = ""
)

internal data class BackedUpUserApp(
    val packageName: String,
    val displayName: String,
    val versionName: String? = null,
    val enabled: Boolean = true,
    val installerPackage: String? = null,
    val grantedPermissions: List<String> = emptyList(),
    val deniedPermissions: List<String> = emptyList(),
    val pinnedToRemote: Boolean = false
)

internal data class TvBackupSettings(
    val animationScales: List<String> = emptyList(),
    val privateDnsMode: String = "",
    val privateDnsSpecifier: String = "",
    val activeHomeLauncher: String? = null,
    val preferredHomeLauncher: String? = null,
    val disabledSystemPackages: List<String> = emptyList()
)

internal data class TvBackupSnapshot(
    val schemaVersion: Int = TV_BACKUP_SCHEMA_VERSION,
    val exportedAtIso: String,
    val tv: TvBackupDeviceInfo,
    val userApps: List<BackedUpUserApp>,
    val settings: TvBackupSettings
)

internal enum class MissingAppInstallKind {
    ONE_CLICK_RELEASE,
    PLAY_STORE,
    SIDELOAD_OR_MANUAL
}

internal data class RestorableInstalledUserApp(
    val backup: BackedUpUserApp,
    val currentEnabled: Boolean
)

internal data class MissingUserAppPlan(
    val backup: BackedUpUserApp,
    val releaseApp: ReleaseApp?,
    val installKind: MissingAppInstallKind
)

internal data class BackupRestorePlan(
    val snapshot: TvBackupSnapshot,
    val restorableDisabledSystemApps: List<String>,
    val alreadyDisabledSystemAppsCount: Int,
    val protectedSystemAppsSkipped: List<Pair<String, String>>,
    val installedUserApps: List<RestorableInstalledUserApp>,
    val missingUserApps: List<MissingUserAppPlan>,
    val targetHomeLauncher: String?,
    val targetHomeLauncherInstalled: Boolean,
    val hasAnimationScalesToRestore: Boolean,
    val hasDnsToRestore: Boolean,
    val hasCustomNameToRestore: Boolean
) {
    val hasAnySettingsToRestore: Boolean
        get() = hasAnimationScalesToRestore ||
            hasDnsToRestore ||
            hasCustomNameToRestore ||
            (targetHomeLauncher != null && targetHomeLauncherInstalled)

    val installedAppsNeedingChangesCount: Int
        get() = installedUserApps.count { item ->
            item.backup.enabled != item.currentEnabled ||
                item.backup.grantedPermissions.isNotEmpty() ||
                item.backup.deniedPermissions.isNotEmpty() ||
                item.backup.pinnedToRemote
        }
}

private val scalePattern = Regex("""^-?\d+(\.\d+)?$""")
private val componentPattern = Regex("""^[.a-zA-Z0-9_]+/[.a-zA-Z0-9_$]+$""")
private val permissionPattern = Regex("""^[A-Za-z0-9_.-]+$""")
private val allowedDnsModes = setOf("", "off", "opportunistic", "hostname")

internal fun validPermissionName(input: String): String {
    val trimmed = input.trim()
    require(trimmed.isNotEmpty() && permissionPattern.matches(trimmed)) { "Invalid permission name." }
    return trimmed
}

internal fun currentUtcIsoTimestamp(instant: Instant = Instant.now()): String =
    DateTimeFormatter.ISO_INSTANT.withZone(ZoneOffset.UTC).format(instant)

internal fun suggestedBackupFilename(snapshot: TvBackupSnapshot): String {
    val rawName = snapshot.tv.customName?.takeIf { it.isNotBlank() } ?: snapshot.tv.model
    val slug = rawName.lowercase()
        .replace(Regex("[^a-z0-9]+"), "-")
        .trim('-')
        .take(28)
        .ifBlank { "android-tv" }
    val datePart = snapshot.exportedAtIso.take(10).takeIf { it.matches(Regex("""\d{4}-\d{2}-\d{2}""")) }
        ?: "backup"
    return "a4-tv-backup-$slug-$datePart.json"
}

internal fun serializeTvBackupJson(snapshot: TvBackupSnapshot): String {
    val root = JSONObject()
    root.put("schemaVersion", snapshot.schemaVersion)
    root.put("exportedAt", snapshot.exportedAtIso)

    val tvJson = JSONObject().apply {
        put("model", snapshot.tv.model)
        put("manufacturer", snapshot.tv.manufacturer)
        put("brand", snapshot.tv.brand)
        put("device", snapshot.tv.device)
        put("board", snapshot.tv.board)
        put("androidVersion", snapshot.tv.androidVersion)
        if (!snapshot.tv.customName.isNullOrBlank()) put("customName", snapshot.tv.customName)
        if (snapshot.tv.serial.isNotBlank()) put("serial", snapshot.tv.serial)
    }
    root.put("tv", tvJson)

    val appsArray = JSONArray()
    for (app in snapshot.userApps.sortedBy { it.packageName.lowercase() }) {
        val obj = JSONObject().apply {
            put("packageName", packageId(app.packageName))
            put("displayName", app.displayName)
            if (!app.versionName.isNullOrBlank()) put("versionName", app.versionName)
            put("enabled", app.enabled)
            if (!app.installerPackage.isNullOrBlank()) put("installerPackage", app.installerPackage)
            put("pinnedToRemote", app.pinnedToRemote)
            put("grantedPermissions", JSONArray(app.grantedPermissions.distinct().sorted()))
            put("deniedPermissions", JSONArray(app.deniedPermissions.distinct().sorted()))
        }
        appsArray.put(obj)
    }
    root.put("userApps", appsArray)

    val settingsJson = JSONObject().apply {
        put("animationScales", JSONArray(snapshot.settings.animationScales))
        put("privateDnsMode", snapshot.settings.privateDnsMode)
        put("privateDnsSpecifier", snapshot.settings.privateDnsSpecifier)
        if (!snapshot.settings.activeHomeLauncher.isNullOrBlank()) {
            put("activeHomeLauncher", snapshot.settings.activeHomeLauncher)
        }
        if (!snapshot.settings.preferredHomeLauncher.isNullOrBlank()) {
            put("preferredHomeLauncher", snapshot.settings.preferredHomeLauncher)
        }
        put(
            "disabledSystemPackages",
            JSONArray(snapshot.settings.disabledSystemPackages.map(::packageId).distinct().sorted())
        )
    }
    root.put("settings", settingsJson)

    return root.toString(2)
}

internal fun parseTvBackupJson(raw: String): TvBackupSnapshot {
    val trimmed = raw.trim()
    require(trimmed.isNotEmpty()) { "The selected backup file is empty." }
    val root = runCatching { JSONObject(trimmed) }.getOrElse {
        throw IllegalArgumentException("The selected file is not valid JSON.")
    }

    val schema = root.optInt("schemaVersion", -1)
    require(schema in 1..TV_BACKUP_SCHEMA_VERSION) {
        if (schema == -1) "This file is not an A4 TV Bridge backup."
        else "Unsupported backup schema version ($schema)."
    }
    require(root.has("userApps") && root.has("settings")) {
        "This file is missing required A4 TV Bridge backup sections."
    }

    val exportedAt = root.optString("exportedAt", "").trim().ifBlank { currentUtcIsoTimestamp() }
    val tvObj = root.optJSONObject("tv") ?: JSONObject()
    val tv = TvBackupDeviceInfo(
        model = tvObj.optString("model", "").trim().ifBlank { "Android TV" },
        manufacturer = tvObj.optString("manufacturer", "").trim(),
        brand = tvObj.optString("brand", "").trim(),
        device = tvObj.optString("device", "").trim(),
        board = tvObj.optString("board", "").trim(),
        androidVersion = tvObj.optString("androidVersion", "").trim(),
        customName = tvObj.optString("customName", "").trim().takeIf { it.isNotEmpty() },
        serial = tvObj.optString("serial", "").trim()
    )

    val appsArray = root.optJSONArray("userApps")
        ?: throw IllegalArgumentException("Invalid userApps section in backup file.")
    val apps = mutableListOf<BackedUpUserApp>()
    val seenApps = HashSet<String>()
    for (i in 0 until appsArray.length()) {
        val obj = appsArray.optJSONObject(i) ?: continue
        val pkg = packageId(obj.optString("packageName", "").trim())
        if (!seenApps.add(pkg)) continue
        val label = obj.optString("displayName", "").trim().ifBlank { displayName(pkg) }
        val version = obj.optString("versionName", "").trim().takeIf { it.isNotEmpty() && it != "null" }
        val enabled = obj.optBoolean("enabled", true)
        val installer = obj.optString("installerPackage", "").trim()
            .takeIf { it.isNotEmpty() && it != "null" }
            ?.let { runCatching { packageId(it) }.getOrNull() }
        val pinned = obj.optBoolean("pinnedToRemote", false)
        val granted = readStringList(obj.optJSONArray("grantedPermissions"))
            .map(::validPermissionName).distinct().sorted()
        val denied = readStringList(obj.optJSONArray("deniedPermissions"))
            .map(::validPermissionName).distinct().sorted()
        apps.add(
            BackedUpUserApp(
                packageName = pkg,
                displayName = label,
                versionName = version,
                enabled = enabled,
                installerPackage = installer,
                grantedPermissions = granted,
                deniedPermissions = denied,
                pinnedToRemote = pinned
            )
        )
    }

    val settingsObj = root.optJSONObject("settings")
        ?: throw IllegalArgumentException("Invalid settings section in backup file.")
    val scales = readStringList(settingsObj.optJSONArray("animationScales")).map { it.trim() }
    if (scales.isNotEmpty()) {
        require(scales.size == 3 && scales.all { scalePattern.matches(it) }) {
            "Invalid animationScales in backup file."
        }
    }
    val dnsMode = settingsObj.optString("privateDnsMode", "").trim().lowercase()
    require(dnsMode in allowedDnsModes) { "Unsupported Private DNS mode ($dnsMode) in backup file." }
    val dnsSpecifier = settingsObj.optString("privateDnsSpecifier", "").trim()
    val activeHome = settingsObj.optString("activeHomeLauncher", "").trim()
        .takeIf { it.isNotEmpty() }
        ?.also { require(componentPattern.matches(it)) { "Invalid launcher component in backup file." } }
    val preferredHome = settingsObj.optString("preferredHomeLauncher", "").trim()
        .takeIf { it.isNotEmpty() }
        ?.also { require(componentPattern.matches(it)) { "Invalid preferred launcher component in backup file." } }
    val disabledSystem = readStringList(settingsObj.optJSONArray("disabledSystemPackages"))
        .map { packageId(it.trim()) }
        .distinct()
        .sorted()

    return TvBackupSnapshot(
        schemaVersion = schema,
        exportedAtIso = exportedAt,
        tv = tv,
        userApps = apps.sortedBy { it.displayName.lowercase() },
        settings = TvBackupSettings(
            animationScales = scales,
            privateDnsMode = dnsMode,
            privateDnsSpecifier = dnsSpecifier,
            activeHomeLauncher = activeHome,
            preferredHomeLauncher = preferredHome,
            disabledSystemPackages = disabledSystem
        )
    )
}

private fun readStringList(array: JSONArray?): List<String> {
    if (array == null) return emptyList()
    val list = ArrayList<String>(array.length())
    for (i in 0 until array.length()) {
        val value = array.optString(i, "").trim()
        if (value.isNotEmpty()) list.add(value)
    }
    return list
}

internal fun buildBackupRestorePlan(
    snapshot: TvBackupSnapshot,
    installedPackages: List<InstalledPackage>,
    protection: CleanupProtection,
    installedHomeOptions: List<String>
): BackupRestorePlan {
    val installedById = installedPackages.associateBy { it.id }

    val plannedDisableIds = snapshot.settings.disabledSystemPackages.toSet()
    val restorableDisabled = mutableListOf<String>()
    var alreadyDisabledCount = 0
    val protectedSkipped = mutableListOf<Pair<String, String>>()

    for (pkg in snapshot.settings.disabledSystemPackages) {
        val current = installedById[pkg] ?: continue
        val guardReason = protection.blockReason(pkg, plannedDisableIds)
        if (guardReason != null) {
            protectedSkipped += pkg to guardReason
        } else if (current.enabled) {
            restorableDisabled += pkg
        } else {
            alreadyDisabledCount++
        }
    }

    val installedUserApps = mutableListOf<RestorableInstalledUserApp>()
    val missingUserApps = mutableListOf<MissingUserAppPlan>()

    for (app in snapshot.userApps) {
        val current = installedById[app.packageName]
        if (current != null) {
            installedUserApps += RestorableInstalledUserApp(app, current.enabled)
        } else {
            val release = visibleReleaseApps().firstOrNull {
                it.packageName.equals(app.packageName, ignoreCase = true)
            }
            val kind = when {
                release != null -> MissingAppInstallKind.ONE_CLICK_RELEASE
                app.installerPackage == "com.android.vending" -> MissingAppInstallKind.PLAY_STORE
                else -> MissingAppInstallKind.SIDELOAD_OR_MANUAL
            }
            missingUserApps += MissingUserAppPlan(app, release, kind)
        }
    }

    val targetHome = snapshot.settings.preferredHomeLauncher?.takeIf { it.isNotBlank() }
        ?: snapshot.settings.activeHomeLauncher?.takeIf { it.isNotBlank() }
    val targetHomeInstalled = targetHome != null && (
        targetHome in installedHomeOptions ||
            installedById[targetHome.substringBefore('/')]?.enabled == true
        )

    return BackupRestorePlan(
        snapshot = snapshot,
        restorableDisabledSystemApps = restorableDisabled.sorted(),
        alreadyDisabledSystemAppsCount = alreadyDisabledCount,
        protectedSystemAppsSkipped = protectedSkipped,
        installedUserApps = installedUserApps,
        missingUserApps = missingUserApps,
        targetHomeLauncher = targetHome,
        targetHomeLauncherInstalled = targetHomeInstalled,
        hasAnimationScalesToRestore = snapshot.settings.animationScales.size == 3,
        hasDnsToRestore = snapshot.settings.privateDnsMode.isNotBlank(),
        hasCustomNameToRestore = !snapshot.tv.customName.isNullOrBlank()
    )
}
