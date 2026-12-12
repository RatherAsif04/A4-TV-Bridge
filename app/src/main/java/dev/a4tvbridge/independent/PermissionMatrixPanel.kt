package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal enum class PermissionMatrixGroup(val id: String, val label: String) {
    MIC("mic", "Microphone"),
    CAMERA("camera", "Camera"),
    LOCATION("location", "Location"),
    STORAGE("storage", "Storage")
}

internal data class PermissionAppGrant(
    val packageName: String,
    val grantedGroups: Set<PermissionMatrixGroup>
)

internal fun parsePermissionMatrix(rawOutput: String, userPackages: Set<String>): List<PermissionAppGrant> {
    val map = LinkedHashMap<String, MutableSet<PermissionMatrixGroup>>()
    var currentGroup: PermissionMatrixGroup? = null
    var inRuntime = false
    var currentRuntimePkg = ""

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when (line) {
            "__mic" -> { inRuntime = false; currentGroup = PermissionMatrixGroup.MIC; continue }
            "__cam" -> { inRuntime = false; currentGroup = PermissionMatrixGroup.CAMERA; continue }
            "__loc" -> { inRuntime = false; currentGroup = PermissionMatrixGroup.LOCATION; continue }
            "__sto" -> { inRuntime = false; currentGroup = PermissionMatrixGroup.STORAGE; continue }
            "__runtime_grants" -> { inRuntime = true; currentGroup = null; currentRuntimePkg = ""; continue }
        }
        if (line.isEmpty()) continue
        if (inRuntime) {
            if (line.startsWith("PKG:")) {
                currentRuntimePkg = line.removePrefix("PKG:").trim()
                continue
            }
            if (currentRuntimePkg.isBlank() || (userPackages.isNotEmpty() && currentRuntimePkg !in userPackages)) continue
            if (!line.contains("granted=true", ignoreCase = true)) continue
            val g = when {
                line.contains("RECORD_AUDIO", ignoreCase = true) -> PermissionMatrixGroup.MIC
                line.contains("CAMERA", ignoreCase = true) -> PermissionMatrixGroup.CAMERA
                line.contains("ACCESS_FINE_LOCATION", ignoreCase = true) ||
                    line.contains("ACCESS_COARSE_LOCATION", ignoreCase = true) -> PermissionMatrixGroup.LOCATION
                line.contains("READ_EXTERNAL_STORAGE", ignoreCase = true) ||
                    line.contains("WRITE_EXTERNAL_STORAGE", ignoreCase = true) -> PermissionMatrixGroup.STORAGE
                else -> null
            }
            if (g != null) {
                map.getOrPut(currentRuntimePkg) { linkedSetOf() }.add(g)
            }
            continue
        }
        val group = currentGroup ?: continue
        val uidPkgMatch = Regex("""Uid\s+\d+\s+([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+)|([a-zA-Z0-9_]+(?:\.[a-zA-Z0-9_]+)+):\s*allow""", RegexOption.IGNORE_CASE)
            .find(line)
        val pkg = (uidPkgMatch?.groupValues?.get(1)?.ifEmpty { null }
            ?: uidPkgMatch?.groupValues?.get(2)?.ifEmpty { null }
            ?: line.takeIf { it.contains('.') && !it.contains(' ') })
            ?.trim()
            ?: continue
        if (userPackages.isNotEmpty() && pkg !in userPackages) continue
        map.getOrPut(pkg) { linkedSetOf() }.add(group)
    }

    return map.entries
        .map { (pkg, groups) -> PermissionAppGrant(pkg, groups.toSet()) }
        .sortedWith(compareByDescending<PermissionAppGrant> { it.grantedGroups.size }.thenBy { it.packageName })
}

internal fun TvConnection.readPermissionMatrix(): List<PermissionAppGrant> {
    val userPkgs = runCatching { userPackages() }.getOrDefault(emptySet())
    val runtimeScript = userPkgs.take(50).joinToString("; ") { pkg ->
        val id = packageId(pkg)
        "echo 'PKG:$id'; dumpsys package $id 2>/dev/null | grep -E '(RECORD_AUDIO|CAMERA|ACCESS_COARSE_LOCATION|ACCESS_FINE_LOCATION|READ_EXTERNAL_STORAGE|WRITE_EXTERNAL_STORAGE): granted=true' || true"
    }
    val raw = command("""
        echo "__mic"
        appops query-op RECORD_AUDIO allow 2>/dev/null || true
        echo "__cam"
        appops query-op CAMERA allow 2>/dev/null || true
        echo "__loc"
        appops query-op COARSE_LOCATION allow 2>/dev/null || true
        appops query-op FINE_LOCATION allow 2>/dev/null || true
        echo "__sto"
        appops query-op READ_EXTERNAL_STORAGE allow 2>/dev/null || true
        echo "__runtime_grants"
        $runtimeScript
    """.trimIndent()).text
    return parsePermissionMatrix(raw, userPkgs)
}

internal fun TvConnection.revokePermissionGroupFromApp(pkg: String, group: PermissionMatrixGroup) {
    val cleanPkg = packageId(pkg)
    val ops = when (group) {
        PermissionMatrixGroup.MIC -> listOf("RECORD_AUDIO") to listOf("android.permission.RECORD_AUDIO")
        PermissionMatrixGroup.CAMERA -> listOf("CAMERA") to listOf("android.permission.CAMERA")
        PermissionMatrixGroup.LOCATION -> listOf("COARSE_LOCATION", "FINE_LOCATION") to listOf("android.permission.ACCESS_COARSE_LOCATION", "android.permission.ACCESS_FINE_LOCATION")
        PermissionMatrixGroup.STORAGE -> listOf("READ_EXTERNAL_STORAGE", "WRITE_EXTERNAL_STORAGE") to listOf("android.permission.READ_EXTERNAL_STORAGE", "android.permission.WRITE_EXTERNAL_STORAGE")
    }
    val script = buildString {
        ops.first.forEach { op -> appendLine("appops set $cleanPkg $op ignore 2>/dev/null || true") }
        ops.second.forEach { perm -> appendLine("pm revoke $cleanPkg $perm 2>/dev/null || true") }
    }
    command(script)
}

internal fun BridgeActivity.permissionMatrixPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Installed App Permission Matrix",
        "Audit which installed TV apps currently hold live Microphone, Camera, Location, or Storage grants and revoke access in 1 tap"
    )

    val host = column()
    host.addView(text("Auditing AppOps Microphone, Camera, Location & Storage grants…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    var selectedFilter: PermissionMatrixGroup? = null

    fun render(allGrants: List<PermissionAppGrant>) {
        if (content !== owner) return
        host.removeAllViews()

        val filterBtns = listOf(null to "All (${allGrants.size})") +
            PermissionMatrixGroup.entries.map { g -> g to "${g.label} (${allGrants.count { g in it.grantedGroups }})" }
        val chipViews = filterBtns.map { (group, title) ->
            val active = group == selectedFilter
            button(title, emphasis = active) {
                selectedFilter = group
                render(allGrants)
            }
        }
        adaptiveGrid(host, chipViews, compactCols = 2, wideCols = 5, gapDp = 6, rowGapDp = 6, compactThresholdDp = 480)
        host.addView(android.view.View(this@permissionMatrixPage), LinearLayout.LayoutParams(BridgeActivity.MATCH, px(10)))

        val visible = if (selectedFilter == null) allGrants else allGrants.filter { selectedFilter in it.grantedGroups }
        if (visible.isEmpty()) {
            val empty = outlinedCard(greenBg, radius = 16, stroke = 1)
            empty.addView(text("No user-installed apps hold sensitive grants in this category.", 14, successInk, bold = true))
            host.addView(empty, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            return
        }

        visible.forEach { item ->
            val cardView = outlinedCard(field, radius = 16, stroke = 1)
            val top = row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(appBadge(item.packageName), LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(10) })
                val col = column().apply {
                    addView(text(displayName(item.packageName), 14, bold = true))
                    addView(text(
                        item.grantedGroups.joinToString(" · ") { it.label },
                        12,
                        orange,
                        bold = true
                    ).apply { setPadding(0, px(2), 0, 0) })
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            }
            cardView.addView(top)

            val revokeBtns = item.grantedGroups.map { g ->
                button("Revoke ${g.label}") {
                    tvTask({ revokePermissionGroupFromApp(item.packageName, g) }) {
                        report("Revoked ${g.label} permission from ${displayName(item.packageName)}.", NoticeTone.SUCCESS)
                        tvTask({ readPermissionMatrix() }) { render(it) }
                    }
                }
            }
            cardView.addView(android.view.View(this@permissionMatrixPage), LinearLayout.LayoutParams(BridgeActivity.MATCH, px(8)))
            adaptiveGrid(cardView, revokeBtns, compactCols = 2, wideCols = 3, gapDp = 6, rowGapDp = 6, compactThresholdDp = 420)
            host.addView(cardView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })
        }
    }

    tvTask({ readPermissionMatrix() }) { grants -> render(grants) }
}
