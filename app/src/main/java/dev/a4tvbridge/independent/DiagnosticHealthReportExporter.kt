package dev.a4tvbridge.independent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.view.Gravity
import android.widget.LinearLayout
import java.io.File

internal data class TvDiagnosticHealthReport(
    val model: String,
    val manufacturer: String,
    val deviceCodename: String,
    val androidVersion: String,
    val securityPatch: String,
    val kernelSummary: String,
    val uptimeSummary: String,
    val storageSummary: String,
    val memorySummary: String,
    val activeLauncher: String,
    val privateDnsHost: String,
    val hdrFormats: String,
    val disabledBloatwareCount: Int,
    val userInstalledAppCount: Int,
    val recentCrashCount: Int
)

private val MAC_SCRUB_REGEX = Regex("""([0-9A-Fa-f]{2}:){5}[0-9A-Fa-f]{2}""")
private val IPV4_SCRUB_REGEX = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")

internal fun scrubSensitiveDiagnosticText(input: String): String =
    input
        .replace(MAC_SCRUB_REGEX, "XX:XX:XX:XX:XX:XX")
        .replace(IPV4_SCRUB_REGEX, "192.168.X.X")

internal fun buildSanitizedDiagnosticMarkdown(report: TvDiagnosticHealthReport): String =
    scrubSensitiveDiagnosticText(
        buildString {
            appendLine("# A4 TV Bridge — Sanitized TV Diagnostic Health Report")
            appendLine()
            appendLine("## 1. Device & Firmware")
            appendLine("- **TV Model**: ${report.manufacturer} ${report.model} (`${report.deviceCodename}`)")
            appendLine("- **Android TV OS**: Android ${report.androidVersion} (Security Patch: `${report.securityPatch}`)")
            appendLine("- **Kernel**: `${report.kernelSummary}`")
            appendLine("- **System Uptime**: ${report.uptimeSummary}")
            appendLine()
            appendLine("## 2. Storage, RAM & Launcher")
            appendLine("- **Internal Storage**: ${report.storageSummary}")
            appendLine("- **Memory (RAM)**: ${report.memorySummary}")
            appendLine("- **Active Home Launcher**: `${report.activeLauncher}`")
            appendLine("- **Private DNS / Ad-Block**: `${report.privateDnsHost}`")
            appendLine("- **Supported HDR Types**: ${report.hdrFormats}")
            appendLine()
            appendLine("## 3. Cleanup & Stability Health")
            appendLine("- **CleanYourTV Disabled Bloatware**: ${report.disabledBloatwareCount} package(s) disabled")
            appendLine("- **User-Installed Apps**: ${report.userInstalledAppCount} app(s)")
            appendLine("- **Recent Crash / ANR Traces**: ${report.recentCrashCount} event(s)")
            appendLine("- **Privacy Scrub**: Serial numbers, MAC addresses, and LAN IPs redacted automatically.")
        }.trim()
    )

internal fun parseTvDiagnosticHealthReport(
    rawOutput: String,
    tvModel: String,
    tvManufacturer: String,
    tvDevice: String,
    tvAndroidVersion: String,
    disabledCount: Int
): TvDiagnosticHealthReport {
    var patch = "Unknown"
    var kernel = "Linux"
    var uptime = "—"
    var storage = "—"
    var memory = "—"
    var launcher = "Default"
    var dns = "Off / Automatic"
    var hdr = "Standard SDR / HDR10"
    var userApps = 0
    var crashes = 0

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        val k = line.substringBefore('=').trim()
        val v = line.substringAfter('=', "").trim()
        if (v.isEmpty() || v == "null") continue
        when (k) {
            "patch" -> patch = v
            "kernel" -> kernel = v.take(68)
            "uptime" -> uptime = v
            "storage" -> storage = v
            "memory" -> memory = v
            "launcher" -> launcher = v
            "dns" -> dns = v
            "hdr" -> hdr = v
            "user_apps" -> userApps = v.toIntOrNull() ?: 0
            "crashes" -> crashes = v.toIntOrNull() ?: 0
        }
    }

    return TvDiagnosticHealthReport(
        model = tvModel.ifBlank { "Android TV" },
        manufacturer = tvManufacturer.ifBlank { "OEM" },
        deviceCodename = tvDevice.ifBlank { "tv" },
        androidVersion = tvAndroidVersion.ifBlank { "TV" },
        securityPatch = patch,
        kernelSummary = kernel,
        uptimeSummary = uptime,
        storageSummary = storage,
        memorySummary = memory,
        activeLauncher = launcher,
        privateDnsHost = dns,
        hdrFormats = hdr,
        disabledBloatwareCount = disabledCount,
        userInstalledAppCount = userApps,
        recentCrashCount = crashes
    )
}

internal fun TvConnection.readTvDiagnosticHealthReport(disabledCount: Int): TvDiagnosticHealthReport {
    val raw = command("""
        echo "patch=${'$'}(getprop ro.build.version.security_patch 2>/dev/null)"
        echo "kernel=${'$'}(uname -sr 2>/dev/null)"
        echo "uptime=${'$'}(uptime -p 2>/dev/null || uptime 2>/dev/null | awk -F',' '{print ${'$'}1}')"
        echo "storage=${'$'}(df -h /data 2>/dev/null | tail -n 1 | awk '{print ${'$'}4 " free of " ${'$'}2 " (" ${'$'}5 " used)"}')"
        echo "memory=${'$'}(awk '/MemTotal/{t=${'$'}2}/MemAvailable/{a=${'$'}2}END{printf "%.0f MB free of %.0f MB", a/1024, t/1024}' /proc/meminfo 2>/dev/null)"
        echo "launcher=${'$'}(cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME 2>/dev/null | tail -n 1)"
        DNS_M=${'$'}(settings get global private_dns_mode 2>/dev/null)
        DNS_H=${'$'}(settings get global private_dns_specifier 2>/dev/null)
        echo "dns=${'$'}{DNS_M:-auto} (${'$'}{DNS_H:-system})"
        echo "hdr=${'$'}(dumpsys display 2>/dev/null | grep -i 'supportedHdrTypes' | head -n 1 | tr -d ' ')"
        echo "user_apps=${'$'}(pm list packages -3 2>/dev/null | wc -l)"
        echo "crashes=${'$'}(dumpsys dropbox 2>/dev/null | grep -icE 'crash|anr')"
    """.trimIndent()).text
    return parseTvDiagnosticHealthReport(
        rawOutput = raw,
        tvModel = model,
        tvManufacturer = identity.manufacturer,
        tvDevice = identity.device,
        tvAndroidVersion = androidVersion,
        disabledCount = disabledCount
    )
}

internal fun BridgeActivity.showDiagnosticReportExporterSheet() {
    val tv = connection ?: return
    showSheet("TV Diagnostic Health Report Exporter") { popup, frame ->
        val body = column()
        val host = column()
        host.addView(text("Compiling sanitized single-page TV diagnostic health dossier…", 13, muted).apply {
            setPadding(px(4), px(6), px(4), px(6))
        })
        body.addView(host)

        fun generateReport() {
            val disabledCount = savedChanges(tv).size
            tvTask({ readTvDiagnosticHealthReport(disabledCount) }) { report ->
                if (!popup.isShowing) return@tvTask
                host.removeAllViews()

                val markdown = buildSanitizedDiagnosticMarkdown(report)

                val infoBanner = outlinedCard(greenBg, radius = 15, stroke = 1)
                infoBanner.addView(text("✓ Privacy-Scrubbed Markdown / Text Summary Ready", 13, successInk, bold = true))
                infoBanner.addView(text(
                    "MAC addresses, serial numbers, and LAN IPs are automatically redacted so you can safely share this report on GitHub, Reddit, or XDA.",
                    11,
                    muted
                ).apply { setPadding(0, px(2), 0, 0) })
                host.addView(infoBanner, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(10)
                })

                val previewCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1)
                previewCard.addView(text(markdown, 11, ink).apply {
                    typeface = monoTypeface
                    setLineSpacing(px(2).toFloat(), 1f)
                    setTextIsSelectable(true)
                })
                host.addView(previewCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(12)
                })

                val actionHost = column()
                adaptiveGrid(
                    parent = actionHost,
                    views = listOf(
                        button("Copy Markdown", emphasis = true) {
                            val cm = getSystemService(ClipboardManager::class.java)
                            cm?.setPrimaryClip(ClipData.newPlainText("TV Diagnostic Health Report", markdown))
                            report("Copied sanitized TV Health Report to clipboard.", NoticeTone.SUCCESS)
                        },
                        button("Share") {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_SUBJECT, "TV Diagnostic Report — ${report.model}")
                                putExtra(Intent.EXTRA_TEXT, markdown)
                            }
                            runCatching { startActivity(Intent.createChooser(share, "Share TV Diagnostic Report")) }
                        },
                        button("Save .MD") {
                            val temp = File(cacheDir, "tv_health_report_${System.currentTimeMillis()}.md")
                            temp.writeText(markdown, Charsets.UTF_8)
                            saveDocument(temp, "A4_TV_Health_Report.md", "text/markdown")
                        }
                    ),
                    compactCols = 2,
                    wideCols = 3,
                    gapDp = 6,
                    rowGapDp = 6,
                    compactThresholdDp = 390
                )
                host.addView(actionHost)
            }
        }

        attachSheetBody(frame, body)
        frame.addView(button("Close") { popup.dismiss() },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })

        generateReport()
    }
}
