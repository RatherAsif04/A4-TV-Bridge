package dev.a4tvbridge.independent

import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout

internal val SMARTTUBE_PACKAGES = listOf(
    "com.teamsmart.videomanager.tv",
    "com.liskovsoft.smarttubetv.beta",
    "org.smarttube.stable",
    "com.liskovsoft.smarttubetv"
)

internal data class OpenUrlPlan(
    val url: String,
    val isYouTube: Boolean,
    val smartTubePackage: String?,
    val useSmartTube: Boolean
) {
    val targetPackage: String? get() = if (useSmartTube) smartTubePackage else null
}

internal fun extractShareableUrl(rawText: String?): String? {
    if (rawText.isNullOrBlank()) return null
    val match = Regex("""https?://[^\s<>"()]+""", RegexOption.IGNORE_CASE).find(rawText) ?: return null
    val cleaned = match.value.trimEnd('.', ',', ';', ')', ']', '!', '?', '\'')
    if (cleaned.length > 2048 || cleaned.any { it.isISOControl() }) return null
    val scheme = runCatching { Uri.parse(cleaned).scheme?.lowercase() }.getOrNull()
    if (scheme != "http" && scheme != "https") return null
    val host = runCatching { Uri.parse(cleaned).host.orEmpty() }.getOrDefault("")
    if (host.isBlank()) return null
    return cleaned
}

internal fun isYouTubeUrl(url: String): Boolean {
    val host = runCatching { Uri.parse(url).host?.lowercase().orEmpty() }.getOrDefault("")
    return host == "youtu.be" ||
        host == "youtube.com" ||
        host.endsWith(".youtube.com") ||
        host == "youtube-nocookie.com" ||
        host.endsWith(".youtube-nocookie.com")
}

internal fun resolveOpenUrlPlan(
    url: String,
    installedPackages: Set<String>,
    preferSmartTube: Boolean = true
): OpenUrlPlan {
    val yt = isYouTubeUrl(url)
    val smartTube = if (yt) SMARTTUBE_PACKAGES.firstOrNull { it in installedPackages } else null
    return OpenUrlPlan(
        url = url,
        isYouTube = yt,
        smartTubePackage = smartTube,
        useSmartTube = yt && preferSmartTube && smartTube != null
    )
}

internal fun buildOpenUrlShellCommand(url: String, targetPackage: String? = null): String {
    val safeUrl = extractShareableUrl(url) ?: throw IllegalArgumentException("Enter a valid http:// or https:// URL.")
    val quotedUrl = shellText(safeUrl)
    return if (!targetPackage.isNullOrBlank()) {
        val pkg = packageId(targetPackage)
        "am start --user 0 -a android.intent.action.VIEW -d $quotedUrl -p $pkg || am start --user 0 -a android.intent.action.VIEW -d $quotedUrl"
    } else {
        "am start --user 0 -a android.intent.action.VIEW -d $quotedUrl"
    }
}

internal fun BridgeActivity.extractSharedUrlFromIntent(intent: Intent?): String? {
    if (intent == null) return null
    if (intent.action != Intent.ACTION_SEND) return null
    val raw = intent.getStringExtra(Intent.EXTRA_TEXT) ?: intent.getStringExtra(Intent.EXTRA_SUBJECT)
    return extractShareableUrl(raw)
}

internal fun BridgeActivity.handleIncomingShareIntent(intent: Intent?) {
    val url = extractSharedUrlFromIntent(intent) ?: return
    // Clear the action so rotation doesn't re-trigger the same share sheet
    intent?.action = Intent.ACTION_MAIN
    if (connection != null) {
        openLinkOnTvSheet(url)
    } else {
        pendingSharedUrl = url
        val lastSaved = TvDirectory(this).saved().firstOrNull()
        if (lastSaved != null) {
            report("Connecting to ${lastSaved.model} to open shared link…", NoticeTone.WORKING)
            connect(lastSaved.address, after = Panel.DASHBOARD)
        } else {
            report("Connect a TV to open the shared link.", NoticeTone.INFO)
            openScanner(Panel.DASHBOARD)
        }
    }
}

internal fun BridgeActivity.openLinkOnTvSheet(initialUrl: String = "") {
    val tv = connection ?: return run {
        if (initialUrl.isNotBlank()) pendingSharedUrl = initialUrl
        report("Connect a TV first.", NoticeTone.ERROR)
        connectionPicker()
    }
    showSheet("Open Link on TV") { popup, frame ->
        val body = column()
        val urlInput = input("https://youtu.be/… or any video / web URL").apply {
            setSingleLine(false)
            maxLines = 3
            setText(initialUrl)
            setSelection(text.length)
            typeface = monoTypeface
            textSize = 13f
            background = inputBackground(surfaceElevated, 14)
            setPadding(px(14), px(12), px(14), px(12))
            contentDescription = "URL to open on TV"
        }
        body.addView(text("LINK OR STREAM URL", 10, dim, bold = true).apply {
            letterSpacing = 0.08f
            setPadding(px(2), 0, 0, px(5))
        })
        body.addView(urlInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

        var smartTubePkg: String? = null
        var preferSmartTube = preferences.getBoolean("share_prefer_smarttube", true)

        val routeCard = row().apply {
            background = card(tint, 14, outlined = false).apply {
                setStroke(px(1), if (dark) accentBright else edge)
            }
            setPadding(px(13), px(11), px(13), px(11))
            minimumHeight = px(52)
            isClickable = true
            isFocusable = true
            contentDescription = "SmartTube routing toggle"
        }
        val routeTitle = text("Smart YouTube Routing", 13, ink, bold = true)
        val routeSub = text("Checking if SmartTube is installed on TV…", 11, muted).apply {
            setPadding(0, px(2), 0, 0)
        }
        val routeBadge = text(if (preferSmartTube) "SmartTube" else "Default", 11, onAccent, bold = true).apply {
            background = rounded(if (preferSmartTube) greenStroke else dim, 10)
            setPadding(px(10), px(5), px(10), px(5))
        }
        val routeTextCol = column().apply {
            addView(routeTitle)
            addView(routeSub)
        }
        routeCard.addView(routeTextCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(10) })
        routeCard.addView(routeBadge)

        fun updateRouteUi() {
            val currentUrl = extractShareableUrl(urlInput.text.toString())
            val yt = currentUrl != null && isYouTubeUrl(currentUrl)
            val found = smartTubePkg
            when {
                found != null -> {
                    routeSub.text = if (preferSmartTube) {
                        if (yt) "YouTube link detected · Will open ad-free in SmartTube ($found)"
                        else "SmartTube installed · YouTube links will open in SmartTube"
                    } else {
                        "Will use the TV's default link handler instead of SmartTube"
                    }
                    routeBadge.text = if (preferSmartTube) "SmartTube" else "Default"
                    routeBadge.background = rounded(if (preferSmartTube) greenStroke else dim, 10)
                    routeCard.visibility = View.VISIBLE
                }
                yt -> {
                    routeSub.text = "SmartTube not installed — will open with your TV's default YouTube app."
                    routeBadge.text = "Default"
                    routeBadge.background = rounded(dim, 10)
                    routeCard.visibility = View.VISIBLE
                }
                else -> {
                    routeSub.text = "Opens directly on your TV via Android VIEW intent (works with browser, media players & YouTube)."
                    routeBadge.text = "TV Intent"
                    routeBadge.background = rounded(accentStrong, 10)
                    routeCard.visibility = View.VISIBLE
                }
            }
        }

        routeCard.setOnClickListener {
            if (smartTubePkg != null) {
                preferSmartTube = !preferSmartTube
                preferences.edit().putBoolean("share_prefer_smarttube", preferSmartTube).apply()
                updateRouteUi()
            }
        }
        urlInput.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = updateRouteUi()
            override fun afterTextChanged(s: android.text.Editable?) = Unit
        })
        updateRouteUi()
        body.addView(routeCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

        // Quick paste button
        val pasteBtn = button("Paste from Clipboard") {
            val clipboard = getSystemService(android.content.ClipboardManager::class.java)
            val textClip = clipboard?.primaryClip?.getItemAt(0)?.coerceToText(this@openLinkOnTvSheet)?.toString().orEmpty()
            val extracted = extractShareableUrl(textClip) ?: textClip.trim()
            if (extracted.isNotBlank()) {
                urlInput.setText(extracted)
                urlInput.setSelection(extracted.length)
                updateRouteUi()
            } else {
                report("Clipboard has no link.", NoticeTone.INFO)
            }
        }
        body.addView(pasteBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        attachSheetBody(frame, body)

        val btnRow = column()
        val cancelBtn = button(getString(R.string.action_cancel)) { popup.dismiss() }
        val openBtn = button("Open on TV", emphasis = true) {
            val safeUrl = extractShareableUrl(urlInput.text.toString())
            if (safeUrl == null) {
                urlInput.error = "Enter a valid http:// or https:// URL."
                return@button
            }
            val pkg = if (isYouTubeUrl(safeUrl) && preferSmartTube) smartTubePkg else null
            popup.dismiss()
            tvTask({ openUrl(safeUrl, pkg) }) {
                val dest = if (pkg != null) "SmartTube" else "TV"
                report("Opened link on $dest.", NoticeTone.SUCCESS)
            }
        }
        adaptiveGrid(btnRow, listOf(cancelBtn, openBtn), compactCols = 1, wideCols = 2, gapDp = 10, rowGapDp = 8, compactThresholdDp = 340)
        frame.addView(btnRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(4) })

        // Probe installed SmartTube in the background while sheet is open
        launchSheetTask {
            val installed = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { tv.enabledPackages() }
            }.getOrDefault(emptySet())
            smartTubePkg = SMARTTUBE_PACKAGES.firstOrNull { it in installed }
            if (popup.isShowing) updateRouteUi()
        }
    }
}
