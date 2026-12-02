package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout

internal enum class RiskyGrantKind(val label: String, val revokeType: String, val targetName: String) {
    OVERLAY("Draw Over Other Apps", "appops", "SYSTEM_ALERT_WINDOW"),
    INSTALL_UNKNOWN("Install Unknown Apps", "appops", "REQUEST_INSTALL_PACKAGES"),
    MICROPHONE("Microphone", "runtime", "android.permission.RECORD_AUDIO"),
    CAMERA("Camera", "runtime", "android.permission.CAMERA"),
    LOCATION("Location", "runtime", "android.permission.ACCESS_FINE_LOCATION")
}

internal data class RiskyAppGrant(
    val packageName: String,
    val kind: RiskyGrantKind
)

internal data class TvSecurityAuditReport(
    val score: Int,
    val adbSecure: Boolean,
    val securityPatch: String?,
    val selinuxMode: String?,
    val privateDnsHost: String?,
    val enabledAccessibilityServices: List<String>,
    val riskyGrants: List<RiskyAppGrant>
)

internal fun parseSecurityAuditReport(raw: String, userPackages: Set<String>): TvSecurityAuditReport {
    val sections = mutableMapOf<String, MutableList<String>>()
    var cur = ""
    for (line in raw.lineSequence()) {
        val t = line.trim()
        if (t.startsWith("__") && ' ' !in t) cur = t
        else if (cur.isNotEmpty() && t.isNotEmpty()) sections.getOrPut(cur) { mutableListOf() }.add(t)
    }

    val adbSecure = sections["__adb_sec"].orEmpty().firstOrNull()?.trim() != "0"
    val patch = sections["__patch"].orEmpty().firstOrNull()?.takeIf { it.isNotBlank() && it != "null" }
    val selinux = sections["__selinux"].orEmpty().firstOrNull()?.takeIf { it.isNotBlank() }
    val dnsMode = sections["__dns_mode"].orEmpty().firstOrNull().orEmpty()
    val dnsHost = sections["__dns_host"].orEmpty().firstOrNull()?.takeIf {
        dnsMode.equals("hostname", true) && it.isNotBlank() && it != "null"
    }
    val accessibility = sections["__a11y"].orEmpty()
        .joinToString(":")
        .split(':')
        .map { it.trim() }
        .filter { '/' in it && it != "null" }
        .distinct()

    val pkgRegex = Regex("""([A-Za-z0-9_]+(?:\.[A-Za-z0-9_]+)+)""")
    val grants = mutableListOf<RiskyAppGrant>()
    val seen = hashSetOf<String>()

    fun addAppOpSection(secKey: String, kind: RiskyGrantKind) {
        sections[secKey].orEmpty().forEach { line ->
            val pkg = pkgRegex.find(line)?.groupValues?.get(1) ?: return@forEach
            if (pkg in userPackages && seen.add("$pkg|${kind.name}")) {
                grants += RiskyAppGrant(pkg, kind)
            }
        }
    }
    addAppOpSection("__op_overlay", RiskyGrantKind.OVERLAY)
    addAppOpSection("__op_install", RiskyGrantKind.INSTALL_UNKNOWN)

    var currentPkg = ""
    for (line in sections["__runtime"].orEmpty()) {
        if (line.startsWith("PKG:")) {
            currentPkg = line.removePrefix("PKG:").trim()
            continue
        }
        if (currentPkg !in userPackages || !line.contains("granted=true")) continue
        val kind = when {
            "android.permission.RECORD_AUDIO" in line -> RiskyGrantKind.MICROPHONE
            "android.permission.CAMERA" in line -> RiskyGrantKind.CAMERA
            "android.permission.ACCESS_FINE_LOCATION" in line -> RiskyGrantKind.LOCATION
            else -> null
        }
        if (kind != null && seen.add("$currentPkg|${kind.name}")) {
            grants += RiskyAppGrant(currentPkg, kind)
        }
    }

    var score = 100
    if (!adbSecure) score -= 20
    if (selinux != null && !selinux.equals("Enforcing", true)) score -= 20
    if (dnsHost == null) score -= 8
    score -= (grants.size * 7).coerceAtMost(35)
    score -= (accessibility.size * 5).coerceAtMost(15)

    return TvSecurityAuditReport(
        score = score.coerceIn(15, 100),
        adbSecure = adbSecure,
        securityPatch = patch,
        selinuxMode = selinux,
        privateDnsHost = dnsHost,
        enabledAccessibilityServices = accessibility,
        riskyGrants = grants.sortedWith(compareBy<RiskyAppGrant> { it.kind.ordinal }.thenBy { displayName(it.packageName).lowercase() })
    )
}

internal fun BridgeActivity.securityAuditPage() {
    val owner = content
    pageHeader(
        "TV Security & Privacy Audit",
        "Inspect ADB authentication, SELinux, accessibility hooks, and user apps holding sensitive permissions"
    )

    val host = column()
    content.addView(host)

    fun runAudit() {
        host.removeAllViews()
        host.addView(text("Auditing TV security posture & app permissions…", 13, muted).apply {
            background = card(field, 16, outlined = true)
            setPadding(px(14), px(14), px(14), px(14))
        })
        tvTask({ readTvSecurityAudit() }) { report ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val (verdictColor, verdictBg, verdictLabel) = when {
                report.score >= 85 -> Triple(greenStroke, greenBg, "Strong TV Security")
                report.score >= 65 -> Triple(orange, warningBg, "Moderate Risk · Review Items")
                else -> Triple(rose, dangerBg, "Attention Needed")
            }

            // Score Hero Card
            val hero = row().apply {
                background = card(verdictBg, 18, false).apply { setStroke(px(2), verdictColor) }
                setPadding(px(16), px(14), px(16), px(14))
            }
            val scoreBadge = text("${report.score}", 26, Color.WHITE, bold = true).apply {
                gravity = Gravity.CENTER
                background = rounded(verdictColor, 14)
            }
            hero.addView(scoreBadge, LinearLayout.LayoutParams(px(58), px(58)).apply { marginEnd = px(14) })
            val heroCopy = column().apply {
                addView(text(verdictLabel, 18, ink, bold = true))
                val patchInfo = report.securityPatch?.let { "Security Patch: $it" } ?: "Security Patch: Unknown"
                addView(text("$patchInfo · ${report.riskyGrants.size} sensitive grant(s)", 12, muted).apply {
                    setPadding(0, px(4), 0, 0)
                })
            }
            hero.addView(heroCopy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // System Posture Card
            host.addView(sectionLabel("System security checks"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
            val sysCard = outlinedCard(field, radius = 18, stroke = 1).apply { setPadding(px(14), px(6), px(14), px(6)) }
            val sysChecks = listOf(
                Triple("ADB Key Authentication", if (report.adbSecure) "Authorized keys required" else "ro.adb.secure=0 (disable ADB when idle)", if (report.adbSecure) "SAFE" to greenStroke else "WARN" to orange),
                Triple("SELinux Enforcement", report.selinuxMode ?: "Not exposed", if (report.selinuxMode.equals("Enforcing", true)) "SAFE" to greenStroke else "INFO" to accent),
                Triple("Encrypted Private DNS", report.privateDnsHost ?: "Automatic / Off · Tap Block Ads", if (report.privateDnsHost != null) "ACTIVE" to greenStroke else "OFF" to dim),
                Triple("Accessibility Services", if (report.enabledAccessibilityServices.isEmpty()) "None active" else "${report.enabledAccessibilityServices.size} active service(s)", if (report.enabledAccessibilityServices.isEmpty()) "CLEAN" to greenStroke else "CHECK" to orange)
            )
            sysChecks.forEachIndexed { idx, (title, sub, badge) ->
                val (bLabel, bCol) = badge
                val r = row().apply { setPadding(0, px(10), 0, px(10)) }
                val c = column().apply {
                    addView(text(title, 14, bold = true))
                    addView(text(sub, 12, muted).apply { setPadding(0, px(2), 0, 0) })
                }
                r.addView(c, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                r.addView(text(bLabel, 10, bCol, bold = true).apply {
                    background = card(surfaceElevated, 8, false).apply { setStroke(px(1), bCol) }
                    setPadding(px(9), px(4), px(9), px(4))
                })
                sysCard.addView(r)
                if (idx < sysChecks.lastIndex) sysCard.addView(rule())
            }
            host.addView(sysCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            // Risky App Permissions & AppOps
            host.addView(sectionLabel("User apps with sensitive permissions (${report.riskyGrants.size})"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
            if (report.riskyGrants.isEmpty()) {
                host.addView(text("No sideloaded or user TV apps currently hold high-risk overlay, mic, camera, location, or unknown-source install permissions.", 13, successInk).apply {
                    background = card(greenBg, 16, false).apply { setStroke(px(1), greenStroke) }
                    setPadding(px(14), px(12), px(14), px(12))
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
            } else {
                report.riskyGrants.forEach { grant ->
                    val r = row().apply {
                        background = card(field, 16, outlined = true)
                        minimumHeight = px(58)
                        setPadding(px(12), px(10), px(12), px(10))
                    }
                    r.addView(appBadge(grant.packageName), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                    val c = column().apply {
                        addView(text(displayName(grant.packageName), 14, bold = true))
                        addView(text(grant.kind.label, 12, orange, bold = true).apply { setPadding(0, px(2), 0, 0) })
                    }
                    r.addView(c, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                    r.addView(text("Revoke", 11, dangerInk, bold = true).apply {
                        background = interactiveBackground(card(dangerBg, 10, false).apply { setStroke(px(1), rose) }, radius = 10)
                        minHeight = px(44)
                        minimumHeight = px(44)
                        gravity = Gravity.CENTER
                        setPadding(px(11), px(5), px(11), px(5))
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            confirm("Revoke ${grant.kind.label}?", "Removes ${grant.kind.label} access from ${displayName(grant.packageName)}.") {
                                tvTask({ revokeRiskyAppGrant(grant) }) {
                                    report("Revoked ${grant.kind.label} for ${displayName(grant.packageName)}.", NoticeTone.SUCCESS)
                                    runAudit()
                                }
                            }
                        }
                    })
                    host.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
                }
            }

            host.addView(button("Re-Run Security Audit", emphasis = true) { runAudit() },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6) })
        }
    }

    runAudit()
}
