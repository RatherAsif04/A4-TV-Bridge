package dev.a4tvbridge.independent

import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

internal data class TvNowPlayingState(
    val hasSession: Boolean = false,
    val packageName: String = "",
    val appLabel: String = "",
    val title: String = "",
    val artist: String = "",
    val isPlaying: Boolean = false,
    val volumeCurrent: Int = 0,
    val volumeMax: Int = 15,
    val isMuted: Boolean = false
) {
    val volumePercent: Int
        get() = if (volumeMax <= 0) 0 else ((volumeCurrent * 100) / volumeMax).coerceIn(0, 100)
}

internal fun parseNowPlayingAndVolume(raw: String): TvNowPlayingState {
    var mediaSection = ""
    var volumeSection = ""
    var current = ""
    val mediaBuf = StringBuilder()
    val volBuf = StringBuilder()

    for (line in raw.lineSequence()) {
        val trimmed = line.trim()
        when (trimmed) {
            "__media" -> { current = "media"; continue }
            "__volume" -> { current = "volume"; continue }
        }
        when (current) {
            "media" -> mediaBuf.appendLine(line)
            "volume" -> volBuf.appendLine(line)
        }
    }
    mediaSection = mediaBuf.toString()
    volumeSection = volBuf.toString()

    // Parse volume
    var volCurrent = 0
    var volMax = parseMaxMusicVolume(volumeSection)
    var isMuted = false
    val cmdVolMatch = Regex("""volume\s+is\s+(\d+)\s+in\s+range\s+\[\d+\.\.(\d+)]""", RegexOption.IGNORE_CASE)
        .find(volumeSection)
    if (cmdVolMatch != null) {
        volCurrent = cmdVolMatch.groupValues[1].toIntOrNull() ?: 0
        volMax = (cmdVolMatch.groupValues[2].toIntOrNull() ?: volMax).coerceIn(1, 100)
    } else {
        val currentMatch = Regex("""Current:\s*[^:\n]*:\s*(\d+)""", RegexOption.IGNORE_CASE).find(volumeSection)
            ?: Regex("""index=(\d+)""", RegexOption.IGNORE_CASE).find(volumeSection)
        if (currentMatch != null) {
            volCurrent = currentMatch.groupValues[1].toIntOrNull() ?: 0
        }
    }
    val mutedMatch = Regex("""Muted:\s*(true|false)""", RegexOption.IGNORE_CASE).find(volumeSection)
    if (mutedMatch != null) {
        isMuted = mutedMatch.groupValues[1].equals("true", ignoreCase = true)
    } else if (volCurrent == 0 && volumeSection.contains("muted", ignoreCase = true)) {
        isMuted = true
    }
    volCurrent = volCurrent.coerceIn(0, volMax)

    // Parse active media session
    data class ParsedSession(
        val pkg: String,
        val active: Boolean,
        val playing: Boolean,
        val title: String,
        val artist: String
    )

    val sessions = mutableListOf<ParsedSession>()
    var curPkg = ""
    var curActive = false
    var curPlaying = false
    var curTitle = ""
    var curArtist = ""

    fun flushSession() {
        if (curPkg.isNotBlank() && (curActive || curPlaying || curTitle.isNotBlank())) {
            sessions += ParsedSession(curPkg, curActive, curPlaying, curTitle, curArtist)
        }
        curPkg = ""
        curActive = false
        curPlaying = false
        curTitle = ""
        curArtist = ""
    }

    val pkgRegex = Regex("""package=([A-Za-z0-9_.]+)""")
    val stateRegex = Regex("""state=PlaybackState\s*\{[^}]*state=(?:(\d+)|([A-Z_]+))""", RegexOption.IGNORE_CASE)
    val descRegex = Regex("""description=(.+)$""")

    for (line in mediaSection.lineSequence()) {
        val trimmed = line.trim()
        if (trimmed.contains("ownerPid=") || (trimmed.startsWith("com.") || trimmed.startsWith("org.")) && trimmed.contains("package=")) {
            if (curPkg.isNotBlank()) flushSession()
            pkgRegex.find(trimmed)?.let { curPkg = it.groupValues[1] }
        } else if (trimmed.startsWith("package=")) {
            if (curPkg.isNotBlank()) flushSession()
            pkgRegex.find(trimmed)?.let { curPkg = it.groupValues[1] }
        }
        if (curPkg.isBlank()) {
            pkgRegex.find(trimmed)?.let { curPkg = it.groupValues[1] }
        }
        if (trimmed.startsWith("active=")) {
            curActive = trimmed.substringAfter("active=").startsWith("true", ignoreCase = true)
        }
        val stateMatch = stateRegex.find(trimmed)
        if (stateMatch != null) {
            val numeric = stateMatch.groupValues[1].toIntOrNull()
            val word = stateMatch.groupValues[2].uppercase()
            // Android PlaybackState: 3 = STATE_PLAYING, 6 = STATE_BUFFERING
            curPlaying = numeric == 3 || numeric == 6 || word == "PLAYING" || word == "BUFFERING"
        }
        if (trimmed.contains("metadata:") && trimmed.contains("description=")) {
            val desc = descRegex.find(trimmed)?.groupValues?.get(1)?.trim().orEmpty()
            val parts = desc.split(',').map(String::trim).filter { it.isNotEmpty() && !it.equals("null", true) }
            if (parts.isNotEmpty()) curTitle = parts[0]
            if (parts.size >= 2) curArtist = parts[1]
        }
    }
    flushSession()

    val best = sessions.firstOrNull { it.playing && it.title.isNotBlank() }
        ?: sessions.firstOrNull { it.playing }
        ?: sessions.firstOrNull { it.active && it.title.isNotBlank() }
        ?: sessions.firstOrNull { it.active }
        ?: sessions.firstOrNull { it.title.isNotBlank() }

    if (best == null) {
        return TvNowPlayingState(
            hasSession = false,
            volumeCurrent = volCurrent,
            volumeMax = volMax,
            isMuted = isMuted
        )
    }

    val appName = displayName(best.pkg)
    return TvNowPlayingState(
        hasSession = true,
        packageName = best.pkg,
        appLabel = appName,
        title = best.title.ifBlank { appName },
        artist = best.artist,
        isPlaying = best.playing,
        volumeCurrent = volCurrent,
        volumeMax = volMax,
        isMuted = isMuted
    )
}

internal data class NowPlayingVolumeHolder(
    val root: LinearLayout,
    val update: (TvNowPlayingState) -> Unit
)

internal fun BridgeActivity.createNowPlayingVolumeCard(): NowPlayingVolumeHolder {
    var userDraggingSlider = false
    var latestMax = 15

    val container = outlinedCard(field, radius = 18, stroke = 1).apply {
        setPadding(px(14), px(12), px(14), px(12))
    }

    // Top Now Playing strip
    val mediaRow = row()
    val iconBox = FrameLayout(this).apply {
        background = card(if (dark) 0xFF1C1436.toInt() else 0xFFF3E8FF.toInt(), 11, outlined = false).apply {
            setStroke(px(1), purple)
        }
        addView(Glyph(this@createNowPlayingVolumeCard, Mark.MUSIC, purple, 18),
            FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
    }
    mediaRow.addView(iconBox, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })

    val titleView = text("Nothing playing on TV", 14, ink, bold = true).apply {
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val subtitleView = text("Audio & media controls ready", 11, muted).apply {
        setPadding(0, px(2), 0, 0)
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val metaCol = column().apply {
        addView(titleView)
        addView(subtitleView)
    }
    mediaRow.addView(metaCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

    fun miniMediaBtn(label: String, desc: String, primary: Boolean = false, action: () -> Unit): TextView =
        text(label, 12, if (primary) onAccent else ink, bold = true).apply {
            background = interactiveBackground(
                if (primary) card(accentStrong, 11, outlined = false) else card(surfaceElevated, 11, outlined = true),
                focusFill = if (primary) accentStrong else tint,
                radius = 11
            )
            minWidth = px(44)
            minHeight = px(44)
            minimumHeight = px(44)
            gravity = Gravity.CENTER
            setPadding(px(10), px(8), px(10), px(8))
            isClickable = true
            isFocusable = true
            contentDescription = desc
            setOnClickListener { action() }
        }

    val playPauseBtn = miniMediaBtn("▶", "Play or pause TV media", primary = true) {
        sendInput { key(85) }
    }
    val nextBtn = miniMediaBtn("⏭", "Next track or video") {
        sendInput { key(87) }
    }
    mediaRow.addView(playPauseBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(6) })
    mediaRow.addView(nextBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    container.addView(mediaRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    container.addView(rule(), LinearLayout.LayoutParams(BridgeActivity.MATCH, px(1)).apply {
        topMargin = px(10)
        bottomMargin = px(8)
    })

    // Interactive TV Volume Slider Row
    val volRow = row()
    val muteBtn = text("Vol", 11, accent, bold = true).apply {
        background = interactiveBackground(
            card(tint, 10, outlined = false).apply { setStroke(px(1), if (dark) accentBright else edge) },
            radius = 10
        )
        minWidth = px(48)
        minHeight = px(44)
        minimumHeight = px(44)
        gravity = Gravity.CENTER
        setPadding(px(10), px(6), px(10), px(6))
        isClickable = true
        isFocusable = true
        contentDescription = "Toggle TV Mute"
        setOnClickListener { sendInput { key(164) } }
    }
    val volPct = text("—%", 12, ink, bold = true).apply {
        typeface = monoTypeface
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        minWidth = px(40)
    }
    val seekBar = SeekBar(this).apply {
        max = 15
        progress = 0
        progressTintList = ColorStateList.valueOf(accentBright)
        thumbTintList = ColorStateList.valueOf(accentStrong)
        contentDescription = "TV volume slider"
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, value: Int, fromUser: Boolean) {
                if (fromUser) {
                    val pct = if (latestMax <= 0) 0 else ((value * 100) / latestMax).coerceIn(0, 100)
                    volPct.text = "$pct%"
                }
            }
            override fun onStartTrackingTouch(bar: SeekBar?) {
                userDraggingSlider = true
            }
            override fun onStopTrackingTouch(bar: SeekBar?) {
                userDraggingSlider = false
                val targetIndex = bar?.progress ?: return
                sendInput { setMediaVolumeIndex(targetIndex) }
            }
        })
    }

    volRow.addView(muteBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(8) })
    volRow.addView(seekBar, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
    volRow.addView(volPct, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginStart = px(6) })
    container.addView(volRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    val updater: (TvNowPlayingState) -> Unit = { state ->
        latestMax = state.volumeMax.coerceAtLeast(1)
        if (state.hasSession) {
            titleView.text = state.title
            val statusWord = if (state.isPlaying) "Playing" else "Paused"
            subtitleView.text = buildString {
                append(statusWord)
                if (state.appLabel.isNotBlank()) append(" · ").append(state.appLabel)
                if (state.artist.isNotBlank()) append(" · ").append(state.artist)
            }
            playPauseBtn.text = if (state.isPlaying) "⏸" else "▶"
        } else {
            titleView.text = "Nothing playing on TV"
            subtitleView.text = "Start a video or music app to control playback"
            playPauseBtn.text = "▶"
        }
        muteBtn.text = if (state.isMuted) "Muted" else "Vol"
        muteBtn.setTextColor(if (state.isMuted) dangerInk else accent)
        if (!userDraggingSlider) {
            if (seekBar.max != latestMax) seekBar.max = latestMax
            seekBar.progress = state.volumeCurrent.coerceIn(0, latestMax)
            volPct.text = if (state.isMuted) "0%" else "${state.volumePercent}%"
        }
    }

    return NowPlayingVolumeHolder(container, updater)
}
