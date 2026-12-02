package dev.a4tvbridge.independent

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.widget.LinearLayout

internal data class TvScreenActivationScan(
    val detectedUrls: List<String>,
    val detectedCodes: List<String>,
    val prominentLines: List<String>
) {
    val hasFindings: Boolean get() = detectedUrls.isNotEmpty() || detectedCodes.isNotEmpty() || prominentLines.isNotEmpty()
}

private val URL_EXTRACT_REGEX = Regex(
    """(?:https?://)?(?:[a-zA-Z0-9-]+\.)+(?:com|tv|net|org|io|gg|app|link|co|me)(?:/[a-zA-Z0-9._~:/?#\[\]@!$&'()*+,;=-]*)?""",
    RegexOption.IGNORE_CASE
)

private val ACTIVATION_CODE_REGEX = Regex(
    """\b(?:[A-Z0-9]{4}-[A-Z0-9]{4}|[A-Z0-9]{3}-[A-Z0-9]{3}|[A-Z]{2,5}[0-9]{2,5}[A-Z0-9]{0,3}|[0-9]{3}\s[0-9]{3})\b"""
)

internal fun parseTvScreenActivationText(rawUiDump: String): TvScreenActivationScan {
    val urls = linkedSetOf<String>()
    val codes = linkedSetOf<String>()
    val lines = linkedSetOf<String>()

    // 1. Extract text="..." and content-desc="..." attributes from uiautomator XML dump if present
    val attrRegex = Regex("""(?:text|content-desc)="([^"]+)"""")
    val attrMatches = attrRegex.findAll(rawUiDump).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.toList()
    val candidates = if (attrMatches.isNotEmpty()) attrMatches else rawUiDump.lines().map { it.trim() }.filter { it.isNotEmpty() }

    val ignoredCodeWords = setOf(
        "UTF-8", "TRUE", "FALSE", "NULL", "HOME", "BACK", "MENU", "WIFI", "HDMI", "AUTO", "1080P", "2160P"
    )

    for (raw in candidates) {
        val cleaned = raw
            .replace("&amp;", "&")
            .replace("&#10;", " ")
            .trim()
        if (cleaned.length !in 2..180) continue
        if (cleaned.startsWith("<?xml") || cleaned.startsWith("<hierarchy") || cleaned.startsWith("<node")) continue

        for (m in URL_EXTRACT_REGEX.findAll(cleaned)) {
            val candidateUrl = m.value.trimEnd('.', ',', ')', ']', '"', '\'')
            // Skip Android package names like com.google.android.tv
            val looksLikePackage = !candidateUrl.contains('/') &&
                (candidateUrl.startsWith("com.") || candidateUrl.startsWith("org.") || candidateUrl.startsWith("android."))
            if (!looksLikePackage && candidateUrl.length >= 6) {
                val normalized = if (candidateUrl.startsWith("http://", true) || candidateUrl.startsWith("https://", true)) {
                    candidateUrl
                } else {
                    "https://$candidateUrl"
                }
                urls.add(normalized)
            }
        }

        for (m in ACTIVATION_CODE_REGEX.findAll(cleaned)) {
            val token = m.value.trim()
            if (token.uppercase() !in ignoredCodeWords && token.length in 5..11) {
                codes.add(token)
            }
        }

        if (cleaned.length in 3..110 && !cleaned.startsWith("com.") && !cleaned.startsWith("android.")) {
            lines.add(cleaned)
        }
    }

    return TvScreenActivationScan(
        detectedUrls = urls.take(6),
        detectedCodes = codes.take(6),
        prominentLines = lines.take(18)
    )
}

internal fun TvConnection.scanTvScreenForActivationAndText(): TvScreenActivationScan {
    val raw = command("""
        uiautomator dump /sdcard/Download/a4_ui_scan.xml >/dev/null 2>&1 || true
        if [ -f /sdcard/Download/a4_ui_scan.xml ]; then
            cat /sdcard/Download/a4_ui_scan.xml
            rm -f /sdcard/Download/a4_ui_scan.xml
        else
            dumpsys activity top 2>/dev/null | grep -iE 'text=|https?://|activate|code|pair|sign in' | head -n 60 || true
        fi
    """.trimIndent()).text
    return parseTvScreenActivationText(raw)
}

internal fun BridgeActivity.showTvScreenActivationSheet() {
    showSheet("TV Screen Activation, URL & Text Reader") { popup, frame ->
        val body = column()
        val host = column()
        host.addView(text("Scanning current TV screen for activation codes, pairing URLs & text…", 13, muted).apply {
            setPadding(px(4), px(6), px(4), px(6))
        })
        body.addView(host)

        fun copyToPhoneClipboard(label: String, value: String) {
            getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText(label, value))
            report("Copied \"$value\" to phone clipboard.", NoticeTone.SUCCESS)
        }

        fun runScreenScan() {
            host.removeAllViews()
            host.addView(text("Scanning current TV screen for activation codes, pairing URLs & text…", 13, muted).apply {
                setPadding(px(4), px(6), px(4), px(6))
            })
            tvTask({ scanTvScreenForActivationAndText() }) { scan ->
                if (!popup.isShowing) return@tvTask
                host.removeAllViews()

                val hero = outlinedCard(field, radius = 18, stroke = 1)
                hero.addView(text("On-Screen Activation & Text Grabber", 15, bold = true))
                hero.addView(text(
                    "Extracts activation codes (e.g., ABCD-1234), sign-in links (youtube.com/activate, plex.tv/link), and unselectable text straight from your TV screen.",
                    12,
                    muted
                ).apply { setPadding(0, px(3), 0, px(10)) })
                hero.addView(button("Re-Scan TV Screen Now", emphasis = true) { runScreenScan() })
                host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(12)
                })

                // 1. Detected Activation Codes
                if (scan.detectedCodes.isNotEmpty()) {
                    host.addView(sectionLabel("Detected TV Activation Codes (${scan.detectedCodes.size})"),
                        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
                    scan.detectedCodes.forEach { code ->
                        val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                        val rowView = row().apply {
                            gravity = Gravity.CENTER_VERTICAL
                            addView(text(code, 18, accent, bold = true).apply {
                                typeface = monoTypeface
                            }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                            addView(button("Copy Code", emphasis = true) {
                                copyToPhoneClipboard("TV Activation Code", code)
                            }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                        }
                        card.addView(rowView)
                        host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                            bottomMargin = px(8)
                        })
                    }
                }

                // 2. Detected Sign-In / Activation URLs
                if (scan.detectedUrls.isNotEmpty()) {
                    host.addView(sectionLabel("Detected On-Screen URLs (${scan.detectedUrls.size})"),
                        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
                    scan.detectedUrls.forEach { url ->
                        val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                        card.addView(text(url, 13, accent, bold = true).apply {
                            typeface = monoTypeface
                            setPadding(0, 0, 0, px(8))
                        })
                        val btns = column()
                        val openPhoneBtn = button("Open on Phone", emphasis = true) {
                            scan.detectedCodes.firstOrNull()?.let { firstCode ->
                                copyToPhoneClipboard("TV Activation Code", firstCode)
                            }
                            runCatching {
                                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                            }
                        }
                        val copyUrlBtn = button("Copy URL") {
                            copyToPhoneClipboard("TV Screen URL", url)
                        }
                        adaptiveGrid(btns, listOf(openPhoneBtn, copyUrlBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 340)
                        card.addView(btns)
                        host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                            bottomMargin = px(8)
                        })
                    }
                }

                // 3. Extracted On-Screen Text Lines
                host.addView(sectionLabel("Extracted On-Screen TV Text (${scan.prominentLines.size})"),
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

                if (scan.prominentLines.isEmpty()) {
                    host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                        addView(text(
                            "No accessible text nodes found on the current TV frame (some video/canvas apps draw text via OpenGL). Use Take Screenshot on Remote Control to capture a visual frame.",
                            12,
                            muted
                        ))
                    })
                } else {
                    scan.prominentLines.forEach { line ->
                        val rowCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1)
                        val rowView = row().apply {
                            gravity = Gravity.CENTER_VERTICAL
                            addView(text(line, 13, ink), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                                marginEnd = px(8)
                            })
                            addView(button("Copy") {
                                copyToPhoneClipboard("TV Screen Text", line)
                            }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
                        }
                        rowCard.addView(rowView)
                        host.addView(rowCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                            bottomMargin = px(6)
                        })
                    }
                }
            }
        }

        attachSheetBody(frame, body)
        frame.addView(button("Close") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(6)
        })
        runScreenScan()
    }
}
