package dev.a4tvbridge.independent

import android.graphics.Color
import android.view.Gravity
import android.widget.LinearLayout
import java.util.TimeZone
import kotlin.math.abs

internal data class TvClockNtpState(
    val tvEpochSeconds: Long,
    val phoneEpochSeconds: Long,
    val tvDateFormatted: String,
    val tvTimezone: String,
    val phoneTimezone: String,
    val autoTimeEnabled: Boolean,
    val autoTimezoneEnabled: Boolean,
    val ntpServer: String
) {
    val driftSeconds: Long get() = abs(tvEpochSeconds - phoneEpochSeconds)
    val isClockHealthy: Boolean get() = tvEpochSeconds > 1_700_000_000L && driftSeconds < 120L
}

internal val NTP_SERVER_PRESETS = listOf(
    "Cloudflare NTP" to "time.cloudflare.com",
    "Google Public NTP" to "time.google.com",
    "Apple NTP" to "time.apple.com",
    "Global NTP Pool" to "pool.ntp.org"
)

internal fun parseClockNtpState(
    raw: String,
    phoneEpochSeconds: Long = System.currentTimeMillis() / 1000L,
    phoneTimezone: String = TimeZone.getDefault().id
): TvClockNtpState {
    fun sectionVal(marker: String): String =
        raw.substringAfter(marker, "")
            .substringBefore("__")
            .lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()

    val epoch = sectionVal("__epoch").toLongOrNull() ?: 0L
    val dateStr = sectionVal("__date").ifBlank { "Unknown" }
    val tz = sectionVal("__tz").takeUnless { it.equals("null", true) }.orEmpty().ifBlank { "UTC" }
    val autoTime = sectionVal("__auto_time") != "0"
    val autoTz = sectionVal("__auto_tz") != "0"
    val ntp = sectionVal("__ntp").takeUnless { it.equals("null", true) }.orEmpty().ifBlank { "System Default (Android)" }

    return TvClockNtpState(
        tvEpochSeconds = epoch,
        phoneEpochSeconds = phoneEpochSeconds,
        tvDateFormatted = dateStr,
        tvTimezone = tz,
        phoneTimezone = phoneTimezone,
        autoTimeEnabled = autoTime,
        autoTimezoneEnabled = autoTz,
        ntpServer = ntp
    )
}

internal fun formatClockDriftLabel(driftSeconds: Long): String = when {
    driftSeconds <= 3L -> "In Sync (<3s drift)"
    driftSeconds < 60L -> "${driftSeconds}s drift"
    driftSeconds < 3600L -> "${driftSeconds / 60}m ${driftSeconds % 60}s drift"
    driftSeconds < 86400L -> "${driftSeconds / 3600}h ${(driftSeconds % 3600) / 60}m drift"
    else -> "${driftSeconds / 86400}d ${(driftSeconds % 86400) / 3600}h drift (HTTPS/TLS Risk)"
}

internal fun TvConnection.readClockNtpState(): TvClockNtpState {
    val raw = command("""
        echo __epoch
        date +%s 2>/dev/null || echo 0
        echo __date
        date 2>/dev/null || true
        echo __tz
        getprop persist.sys.timezone 2>/dev/null || true
        echo __auto_time
        settings get global auto_time 2>/dev/null || echo 1
        echo __auto_tz
        settings get global auto_time_zone 2>/dev/null || echo 1
        echo __ntp
        settings get global ntp_server 2>/dev/null || true
    """.trimIndent()).text
    return parseClockNtpState(raw)
}

internal fun TvConnection.syncClockAndTimezoneFromPhone(
    phoneTimezone: String = TimeZone.getDefault().id,
    phoneEpochSeconds: Long = System.currentTimeMillis() / 1000L
): Boolean {
    val cleanTz = phoneTimezone.trim()
    require(cleanTz.matches(Regex("[A-Za-z0-9_+-]+(?:/[A-Za-z0-9_+-]+)*"))) { "Invalid timezone ID." }
    val out = runAsRoot("""
        setprop persist.sys.timezone ${shellText(cleanTz)} 2>/dev/null || true
        service call alarm 3 s16 ${shellText(cleanTz)} 2>/dev/null || true
        cmd time_detector set_auto_detection_enabled true 2>/dev/null || true
        settings put global auto_time_zone 1 2>/dev/null || true
        settings put global auto_time 0 2>/dev/null || true
        settings put global auto_time 1 2>/dev/null || true
        date @$phoneEpochSeconds 2>/dev/null || toybox date @$phoneEpochSeconds 2>/dev/null || true
        getprop persist.sys.timezone 2>/dev/null || true
    """.trimIndent()).text
    val activeTz = out.lineSequence().lastOrNull { it.isNotBlank() }?.trim().orEmpty()
    return activeTz.equals(cleanTz, ignoreCase = true)
}

internal fun TvConnection.setTvNtpServer(serverHost: String?) {
    if (serverHost.isNullOrBlank()) {
        command("settings delete global ntp_server 2>/dev/null || true")
    } else {
        val clean = serverHost.trim().lowercase()
        require(clean.matches(Regex("[a-z0-9.-]{3,120}"))) { "Invalid NTP hostname." }
        command("settings put global ntp_server ${shellText(clean)}")
    }
    // Toggle auto_time to trigger immediate NTP poll
    command("settings put global auto_time 0 2>/dev/null || true; settings put global auto_time 1 2>/dev/null || true")
}

internal fun BridgeActivity.clockNtpSyncPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "TV Clock, NTP & Timezone Fixer",
        "Fix HTTPS certificate failures after TV power outages by syncing timezone & configuring fast NTP servers"
    )
    capabilityBanner(TvFeature.CLOCK_NTP)?.let { banner ->
        content.addView(banner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })
    }

    val host = column()
    host.addView(text("Checking TV clock, timezone & NTP server…", 13, muted).apply { setPadding(px(4), px(6), px(4), px(6)) })
    content.addView(host)

    fun loadClock() {
        tvTask({ readClockNtpState() }) { state ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            val hero = outlinedCard(field, radius = 18, stroke = 1)
            val healthy = state.isClockHealthy
            val statusColor = if (healthy) successInk else dangerInk
            val statusBg = if (healthy) greenBg else dangerBg

            val topRow = row().apply {
                addView(text("TV Clock & TLS Certificate Health", 16, bold = true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                addView(text(formatClockDriftLabel(state.driftSeconds), 11, statusColor, bold = true).apply {
                    background = card(statusBg, 9, outlined = false)
                    setPadding(px(10), px(4), px(10), px(4))
                })
            }
            hero.addView(topRow)
            hero.addView(text("TV Time: ${state.tvDateFormatted}", 13, ink, bold = true).apply {
                typeface = monoTypeface
                setPadding(0, px(6), 0, 0)
            })
            hero.addView(text(
                "TV Timezone: ${state.tvTimezone} · Phone Timezone: ${state.phoneTimezone}\nActive NTP: ${state.ntpServer}",
                12,
                muted
            ).apply {
                setPadding(0, px(4), 0, px(12))
                setLineSpacing(px(2).toFloat(), 1f)
            })

            val syncBtn = button("1-Tap Sync Timezone & Force NTP Refresh", emphasis = true) {
                tvTask({ syncClockAndTimezoneFromPhone() }) { tzMatched ->
                    if (tzMatched) {
                        report("Synced timezone (${TimeZone.getDefault().id}) & triggered automatic NTP refresh on TV.", NoticeTone.SUCCESS)
                    } else {
                        report("Triggered automatic NTP sync, but non-rooted Android TV restricts changing timezone/date over ADB. Open 'TV Date Settings' below.", NoticeTone.INFO)
                    }
                    loadClock()
                }
            }
            hero.addView(syncBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
            host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

            host.addView(sectionLabel("1-Tap Fast NTP Server Presets"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            NTP_SERVER_PRESETS.forEach { (title, hostName) ->
                val active = state.ntpServer.equals(hostName, ignoreCase = true)
                val r = row().apply {
                    background = interactiveBackground(
                        card(field, 16, outlined = !active).apply {
                            if (active) setStroke(px(1), accent)
                        },
                        radius = 16
                    )
                    minimumHeight = px(58)
                    setPadding(px(14), px(10), px(12), px(10))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        tvTask({ setTvNtpServer(hostName) }) {
                            report("Set TV NTP server to $hostName.", NoticeTone.SUCCESS)
                            loadClock()
                        }
                    }
                }
                val col = column().apply {
                    addView(text(title, 14, ink, bold = true))
                    addView(text(hostName, 11, accent).apply {
                        typeface = monoTypeface
                        setPadding(0, px(2), 0, 0)
                    })
                }
                r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                r.addView(text(if (active) "Active" else "Apply", 11, if (active) successInk else Color.WHITE, bold = true).apply {
                    background = card(if (active) greenBg else accentStrong, 9, false)
                    setPadding(px(10), px(5), px(10), px(5))
                })
                host.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            }

            // Custom NTP + Reset Row
            val footerHost = column()
            adaptiveGrid(
                parent = footerHost,
                views = listOf(
                    button("Reset Default NTP") {
                        tvTask({ setTvNtpServer(null) }) {
                            report("Reset TV NTP server to Android default.", NoticeTone.INFO)
                            loadClock()
                        }
                    },
                    button("TV Date Settings") {
                        tvTask({
                            command("am start --user 0 -a android.settings.DATE_SETTINGS 2>/dev/null || true")
                        }) {
                            report("Opened Date & Time Settings on TV.", NoticeTone.INFO)
                        }
                    }
                ),
                compactCols = 1,
                wideCols = 2,
                gapDp = 8,
                rowGapDp = 8,
                compactThresholdDp = 360
            )
            host.addView(footerHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(4) })
        }
    }

    loadClock()
}
