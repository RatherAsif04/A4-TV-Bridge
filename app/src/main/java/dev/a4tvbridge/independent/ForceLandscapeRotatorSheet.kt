package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal enum class TvRotationPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val userRotationCode: Int,
    val fixToUserRotation: String,
    val ignoreAppOrientationRequest: Boolean
) {
    FORCE_LANDSCAPE_WIDESCREEN(
        "force_landscape",
        "Force Widescreen Landscape (Recommended for Sideloaded Apps)",
        "Locks 0° landscape & forces portrait phone APKs (TikTok, browsers, utilities) into 16:9 widescreen",
        0,
        "enabled",
        true
    ),
    FORCE_LANDSCAPE_FLIPPED(
        "landscape_180",
        "Inverted Landscape (180° Ceiling / Inverted Mount)",
        "Rotates TV output 180° while forcing sideloaded portrait apps into landscape",
        2,
        "enabled",
        true
    ),
    PORTRAIT_VERTICAL_DISPLAY(
        "portrait_90",
        "Vertical / Portrait Digital Signage (90°)",
        "Rotates TV screen 90° for vertical monitors or arcade cabinets",
        1,
        "enabled",
        true
    ),
    DEFAULT_TV_AUTO(
        "default_auto",
        "Restore Default Android TV Orientation Policy",
        "Resets user rotation lock & lets apps request their native orientation",
        0,
        "default",
        false
    )
}

internal data class TvOrientationState(
    val accelerometerRotation: Int,
    val userRotation: Int,
    val fixToUserRotation: String,
    val ignoreOrientationRequest: Boolean
) {
    val isForceLandscapeActive: Boolean
        get() = accelerometerRotation == 0 && userRotation == 0 &&
            (fixToUserRotation.contains("enabled", true) || ignoreOrientationRequest)
}

internal fun parseTvOrientationState(rawOutput: String): TvOrientationState {
    var accel = 0
    var userRot = 0
    var fixToUser = "default"
    var ignoreReq = false

    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        val k = line.substringBefore('=').trim()
        val v = line.substringAfter('=', "").trim()
        if (v.isEmpty() || v == "null") continue
        when (k) {
            "accel" -> accel = v.toIntOrNull() ?: 0
            "user_rot" -> userRot = v.toIntOrNull()?.coerceIn(0, 3) ?: 0
            "fix_rot" -> fixToUser = v
            "ignore_req" -> ignoreReq = v.equals("true", true) || v == "1"
        }
    }

    return TvOrientationState(
        accelerometerRotation = accel,
        userRotation = userRot,
        fixToUserRotation = fixToUser,
        ignoreOrientationRequest = ignoreReq
    )
}

internal fun TvConnection.readTvOrientationState(): TvOrientationState {
    val raw = command("""
        echo "accel=${'$'}(settings get system accelerometer_rotation 2>/dev/null)"
        echo "user_rot=${'$'}(settings get system user_rotation 2>/dev/null)"
        echo "fix_rot=${'$'}(wm get-fix-to-user-rotation 2>/dev/null || echo default)"
        IG=${'$'}(dumpsys window displays 2>/dev/null | grep -i 'mIgnoreOrientationRequest' | head -n 1)
        if echo "${'$'}IG" | grep -qi 'true'; then
            echo "ignore_req=true"
        else
            echo "ignore_req=false"
        fi
    """.trimIndent()).text
    return parseTvOrientationState(raw)
}

internal fun TvConnection.applyTvRotationPreset(preset: TvRotationPreset) {
    val ignoreFlag = if (preset.ignoreAppOrientationRequest) "true" else "false"
    command("""
        settings put system accelerometer_rotation 0 2>/dev/null || true
        settings put system user_rotation ${preset.userRotationCode} 2>/dev/null || true
        wm set-fix-to-user-rotation ${preset.fixToUserRotation} 2>/dev/null || cmd window set-fix-to-user-rotation ${preset.fixToUserRotation} 2>/dev/null || true
        wm set-ignore-orientation-request $ignoreFlag 2>/dev/null || cmd window set-ignore-orientation-request $ignoreFlag 2>/dev/null || true
    """.trimIndent())
}

internal fun BridgeActivity.showForceLandscapeRotatorSheet() {
    showSheet("Sideloaded App Force-Landscape Rotator") { popup, frame ->
        val body = column()
        val host = column()
        host.addView(text("Reading TV window manager rotation & orientation lock state…", 13, muted).apply {
            setPadding(px(4), px(6), px(4), px(6))
        })
        body.addView(host)

        fun loadState() {
            tvTask({ readTvOrientationState() }) { state ->
                if (!popup.isShowing) return@tvTask
                host.removeAllViews()

                val statusCard = outlinedCard(if (state.isForceLandscapeActive) greenBg else field, radius = 16, stroke = 1)
                val rotDeg = when (state.userRotation) {
                    1 -> "90° Portrait"
                    2 -> "180° Inverted Landscape"
                    3 -> "270° Portrait"
                    else -> "0° Widescreen Landscape"
                }
                statusCard.addView(text(
                    if (state.isForceLandscapeActive) "✓ Force Landscape Widescreen Active ($rotDeg)"
                    else "Orientation Mode: $rotDeg (${state.fixToUserRotation})",
                    14,
                    if (state.isForceLandscapeActive) successInk else ink,
                    bold = true
                ))
                statusCard.addView(text(
                    "Fixes sideloaded mobile apps (browsers, TikTok, utility APKs) that render sideways or in a narrow portrait pillarbox on your 16:9 TV.",
                    12,
                    muted
                ).apply { setPadding(0, px(3), 0, 0) })
                host.addView(statusCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(12)
                })

                for (preset in TvRotationPreset.entries) {
                    val card = outlinedCard(field, radius = 15, stroke = 1)
                    card.addView(text(preset.title, 14, ink, bold = true))
                    card.addView(text(preset.subtitle, 11, muted).apply {
                        setPadding(0, px(3), 0, px(8))
                    })
                    val isRecommended = preset == TvRotationPreset.FORCE_LANDSCAPE_WIDESCREEN
                    card.addView(button("Apply ${preset.title.substringBefore(" (")}", emphasis = isRecommended) {
                        tvTask({ applyTvRotationPreset(preset) }) {
                            report("Applied ${preset.title.substringBefore(" (")} on TV.", NoticeTone.SUCCESS)
                            loadState()
                        }
                    })
                    host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
            }
        }

        attachSheetBody(frame, body)
        frame.addView(button("Close") { popup.dismiss() },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(8) })
        loadState()
    }
}
