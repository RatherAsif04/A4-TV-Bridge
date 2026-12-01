package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class DozeWhitelistAppItem(
    val packageName: String,
    val whitelisted: Boolean,
    val recommendedKeepAlive: Boolean
)

internal data class TvDozeWhitelistState(
    val userWhitelistedPackages: Set<String>,
    val apps: List<DozeWhitelistAppItem>
) {
    val whitelistedCount: Int get() = apps.count { it.whitelisted }
}

private val RECOMMENDED_KEEP_ALIVE_PACKAGES = setOf(
    "com.tailscale.ipn",
    "com.wireguard.android",
    "net.mullvad.mullvadvpn",
    "ch.protonvpn.android",
    "com.surfshark.vpnclient.android",
    "com.nordvpn.android",
    "com.plexapp.android",
    "org.jellyfin.androidtv",
    "org.xbmc.kodi",
    "com.nutomic.syncthingandroid",
    "io.homeassistant.companion.android",
    "com.spocky.projengmenu",
    "org.localsend.localsend_app",
    "flar2.homebutton"
)

internal fun parseTvDozeWhitelistState(rawOutput: String): TvDozeWhitelistState {
    var section = ""
    val whitelisted = linkedSetOf<String>()
    val userPkgs = linkedSetOf<String>()

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        when (line) {
            "__whitelist" -> { section = "wl"; continue }
            "__user_pkgs" -> { section = "pkgs"; continue }
        }
        if (line.isEmpty()) continue

        when (section) {
            "wl" -> {
                // Format: user,com.tailscale.ipn,10089 or system-excidle,com.foo,1000
                val parts = line.split(',')
                if (parts.size >= 2) {
                    val pkg = parts[1].trim()
                    if (pkg.contains('.')) whitelisted.add(pkg)
                } else if (line.contains('.') && !line.contains(' ')) {
                    whitelisted.add(line)
                }
            }
            "pkgs" -> {
                val pkg = line.removePrefix("package:").trim()
                if (pkg.isNotEmpty() && !isCoreProtectedPackage(pkg)) {
                    userPkgs.add(pkg)
                }
            }
        }
    }

    val items = userPkgs.map { pkg ->
        DozeWhitelistAppItem(
            packageName = pkg,
            whitelisted = pkg in whitelisted,
            recommendedKeepAlive = pkg in RECOMMENDED_KEEP_ALIVE_PACKAGES ||
                pkg.contains("vpn", true) ||
                pkg.contains("tailscale", true) ||
                pkg.contains("syncthing", true)
        )
    }.sortedWith(
        compareByDescending<DozeWhitelistAppItem> { it.recommendedKeepAlive }
            .thenByDescending { it.whitelisted }
            .thenBy { displayName(it.packageName).lowercase() }
    )

    return TvDozeWhitelistState(whitelisted, items)
}

internal fun TvConnection.readTvDozeWhitelistState(): TvDozeWhitelistState {
    val raw = command("""
        echo "__whitelist"
        dumpsys deviceidle whitelist 2>/dev/null || true
        echo "__user_pkgs"
        pm list packages -3 --user 0 2>/dev/null || pm list packages -3 2>/dev/null || true
    """.trimIndent()).text
    return parseTvDozeWhitelistState(raw)
}

internal fun TvConnection.setTvDozeWhitelist(packageName: String, keepAlive: Boolean) {
    val safePkg = packageId(packageName)
    val op = if (keepAlive) "+$safePkg" else "-$safePkg"
    command("dumpsys deviceidle whitelist ${shellText(op)} 2>/dev/null || true")
}

internal fun BridgeActivity.dozeWhitelistPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Per-App Doze & Standby Keep-Alive Whitelist",
        "Stop Android TV from killing background VPNs (Tailscale, WireGuard), Plex/Kodi servers & custom launchers during standby"
    )

    val host = column()
    host.addView(text("Reading Android TV Doze deviceidle whitelist…", 13, muted).apply {
        setPadding(px(4), px(6), px(4), px(6))
    })
    content.addView(host)

    fun loadState() {
        tvTask({ readTvDozeWhitelistState() }) { state ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val recommendedMissing = state.apps.filter { it.recommendedKeepAlive && !it.whitelisted }
            val hero = outlinedCard(field, radius = 18, stroke = 1)
            hero.addView(text("Background Keep-Alive Protection", 15, bold = true))
            hero.addView(text(
                "${state.whitelistedCount} of ${state.apps.size} user app(s) are currently exempt from TV Doze standby kills.",
                12,
                muted
            ).apply { setPadding(0, px(3), 0, px(10)) })

            if (recommendedMissing.isNotEmpty()) {
                hero.addView(button("Whitelist ${recommendedMissing.size} Recommended VPN / Server App(s)", emphasis = true) {
                    tvTask({
                        recommendedMissing.forEach { setTvDozeWhitelist(it.packageName, true) }
                    }) {
                        report("Added ${recommendedMissing.size} critical background app(s) to Doze Keep-Alive whitelist.", NoticeTone.SUCCESS)
                        loadState()
                    }
                })
            } else {
                hero.addView(text("✓ All detected VPN, media server & launcher helper apps are already whitelisted.", 12, successInk, bold = true))
            }
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            host.addView(sectionLabel("User Apps (${state.apps.size})", "Refresh") { loadState() },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            for (app in state.apps) {
                val card = outlinedCard(if (app.whitelisted) greenBg else field, radius = 15, stroke = 1)
                val r = row().apply { gravity = Gravity.CENTER_VERTICAL }
                r.addView(appBadge(app.packageName), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
                val col = column().apply {
                    val tag = if (app.recommendedKeepAlive) " ★" else ""
                    addView(text(displayName(app.packageName) + tag, 14, ink, bold = true))
                    val status = if (app.whitelisted) "Exempt from Doze Standby" else "Standard TV Battery Doze"
                    addView(text("${app.packageName} · $status", 11, if (app.whitelisted) successInk else muted).apply {
                        setPadding(0, px(2), 0, 0)
                    })
                }
                r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                val next = !app.whitelisted
                r.addView(button(if (app.whitelisted) "Remove" else "Keep Alive", emphasis = !app.whitelisted) {
                    tvTask({ setTvDozeWhitelist(app.packageName, next) }) {
                        report(
                            if (next) "Exempted ${displayName(app.packageName)} from TV Doze kills."
                            else "Removed ${displayName(app.packageName)} from Doze whitelist.",
                            NoticeTone.SUCCESS
                        )
                        loadState()
                    }
                })
                card.addView(r)
                host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }
    }

    loadState()
}
