package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout

internal data class PipAppState(
    val packageName: String,
    val pipAllowed: Boolean,
    val isUserApp: Boolean
)

internal fun parsePipMediaAppsState(
    raw: String,
    installed: List<InstalledPackage>,
    userPackages: Set<String>
): List<PipAppState> {
    var section = ""
    val deniedPkgs = HashSet<String>()

    for (line in raw.lineSequence()) {
        val t = line.trim()
        when (t) {
            "__pip_deny" -> { section = "deny"; continue }
            "__pip_ignore" -> { section = "ignore"; continue }
        }
        if (t.isEmpty()) continue
        if ((section == "deny" || section == "ignore") && t.matches(Regex("[A-Za-z0-9._]+"))) {
            deniedPkgs += t
        }
    }

    val candidates = installed.filter { pkg ->
        pkg.enabled && (
            pkg.id in userPackages ||
                categorizePackage(pkg.id, pkg.system) == AppCategory.MEDIA ||
                pkg.id.contains("browser", true) ||
                pkg.id.contains("firefox", true) ||
                pkg.id.contains("chrome", true)
            )
    }

    return candidates.map { pkg ->
        PipAppState(
            packageName = pkg.id,
            pipAllowed = pkg.id !in deniedPkgs,
            isUserApp = pkg.id in userPackages
        )
    }.sortedWith(
        compareByDescending<PipAppState> { it.isUserApp }
            .thenBy { displayName(it.packageName).lowercase() }
    )
}

internal fun TvConnection.readPipMediaAppsState(): List<PipAppState> {
    val all = installed()
    val userPkgs = runCatching { userPackages() }.getOrDefault(emptySet())
    val raw = command("""
        echo __pip_deny
        appops query-op PICTURE_IN_PICTURE deny 2>/dev/null || true
        echo __pip_ignore
        appops query-op PICTURE_IN_PICTURE ignore 2>/dev/null || true
    """.trimIndent()).text
    return parsePipMediaAppsState(raw, all, userPkgs)
}

internal fun TvConnection.setAppPipAllowed(packageName: String, allowed: Boolean) {
    val id = packageId(packageName)
    val mode = if (allowed) "allow" else "ignore"
    command("appops set $id PICTURE_IN_PICTURE $mode")
}

internal fun TvConnection.triggerPictureInPictureOnTv() {
    key(171) // KEYCODE_WINDOW (Picture-in-Picture trigger on Android TV)
}

internal fun BridgeActivity.pipEnablerPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Picture-in-Picture (PiP) Enabler",
        "Trigger floating corner PiP video mode on your TV and manage per-app Picture-in-Picture permissions"
    )
    capabilityBanner(TvFeature.PIP_ENABLER)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
    }

    val host = column()
    host.addView(text("Checking Picture-in-Picture permissions…", 13, muted).apply { setPadding(px(4), px(6), px(4), px(6)) })
    content.addView(host)

    fun loadPipApps() {
        tvTask({ readPipMediaAppsState() }) { apps ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // Hero Card: Enter PiP Now + Allow All Media Apps
            val hero = outlinedCard(field, radius = 18, stroke = 1)
            hero.addView(text("Instant Floating Corner Video (PiP)", 16, bold = true))
            hero.addView(text(
                "While a video is playing in SmartTube, VLC, Jellyfin, Kodi, or a browser, tap \"Enter PiP Mode Now\" to dock the video into a floating corner window on your TV.",
                12,
                muted
            ).apply {
                setPadding(0, px(4), 0, px(12))
                setLineSpacing(px(2).toFloat(), 1f)
            })

            val actionRow = column()
            val enterPipBtn = button("Enter PiP Mode Now", emphasis = true) {
                tvTask({ triggerPictureInPictureOnTv() }) {
                    report("Sent Picture-in-Picture (KEYCODE_WINDOW) to TV.", NoticeTone.SUCCESS)
                }
            }
            val allowAllBtn = button("Allow All Media Apps") {
                tvTask({
                    for (a in apps) {
                        runCatching { setAppPipAllowed(a.packageName, true) }
                    }
                }) {
                    report("Enabled Picture-in-Picture for ${apps.size} TV media app(s).", NoticeTone.SUCCESS)
                    loadPipApps()
                }
            }
            adaptiveGrid(actionRow, listOf(enterPipBtn, allowAllBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 380)
            hero.addView(actionRow)
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            host.addView(sectionLabel("TV Media & Video Apps (${apps.size})"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            if (apps.isEmpty()) {
                host.addView(text("No media or video apps detected on the TV.", 13, muted).apply {
                    background = card(field, 16, outlined = true)
                    setPadding(px(14), px(14), px(14), px(14))
                })
                return@tvTask
            }

            apps.forEach { app ->
                val r = row().apply {
                    background = card(field, 16, outlined = true)
                    minimumHeight = px(58)
                    setPadding(px(12), px(10), px(12), px(10))
                }
                r.addView(appBadge(app.packageName), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                val col = column().apply {
                    addView(text(displayName(app.packageName), 14, ink, bold = true).apply {
                        isSingleLine = true
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    addView(text(
                        "${app.packageName} · PiP ${if (app.pipAllowed) "Allowed" else "Blocked"}",
                        11,
                        if (app.pipAllowed) successInk else orange
                    ).apply {
                        typeface = monoTypeface
                        setPadding(0, px(2), 0, 0)
                        isSingleLine = true
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                }
                r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

                val toggleBtn = text(
                    if (app.pipAllowed) "PiP Allowed" else "Allow PiP",
                    11,
                    if (app.pipAllowed) successInk else Color.WHITE,
                    bold = true
                ).apply {
                    background = interactiveBackground(
                        card(if (app.pipAllowed) greenBg else accentStrong, 9, false).apply {
                            if (app.pipAllowed) setStroke(px(1), greenStroke)
                        },
                        radius = 9
                    )
                    gravity = Gravity.CENTER
                    minHeight = px(44)
                    minimumHeight = px(44)
                    setPadding(px(10), px(6), px(10), px(6))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        val next = !app.pipAllowed
                        tvTask({ setAppPipAllowed(app.packageName, next) }) {
                            report(
                                if (next) "Enabled PiP for ${displayName(app.packageName)}."
                                else "Disabled PiP for ${displayName(app.packageName)}.",
                                NoticeTone.SUCCESS
                            )
                            loadPipApps()
                        }
                    }
                }
                r.addView(toggleBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                host.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            }
        }
    }

    loadPipApps()
}
