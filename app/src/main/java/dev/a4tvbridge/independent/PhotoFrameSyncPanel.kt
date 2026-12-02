package dev.a4tvbridge.independent

import android.net.Uri
import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.LinearLayout
import java.io.File
import java.util.UUID

internal const val TV_SCREENSAVER_ALBUM_FOLDER = "/sdcard/Pictures/A4TVScreensaver"

internal fun sanitizePhotoFileName(rawName: String?, index: Int): String {
    val clean = rawName.orEmpty()
        .replace(Regex("""[^A-Za-z0-9._-]"""), "_")
        .trim('.', '_')
        .take(64)
    val base = if (clean.isBlank()) "photo_${index + 1}.jpg" else clean
    val lower = base.lowercase()
    return if (lower.endsWith(".jpg") || lower.endsWith(".jpeg") || lower.endsWith(".png") || lower.endsWith(".webp")) {
        base
    } else {
        "$base.jpg"
    }
}

internal fun BridgeActivity.photoFrameSyncPage() {
    val tv = connection ?: return
    val owner = content
    pageHeader(
        "TV Photo Frame Album Sync",
        "Push favorite phone photos into a dedicated TV screensaver album for Aerial Views or Photo Frame"
    )

    val heroCard = outlinedCard(field, radius = 18, stroke = 1)
    val albumTitle = text("Checking TV screensaver album…", 17, bold = true)
    val albumSub = text("Folder: $TV_SCREENSAVER_ALBUM_FOLDER", 12, accent).apply {
        typeface = monoTypeface
        setPadding(0, px(4), 0, 0)
    }
    heroCard.addView(albumTitle)
    heroCard.addView(albumSub)

    val primaryBtns = column()
    val pickBtn = button("Pick & Sync Photos", emphasis = true) {}
    val testSaverBtn = button("Start Screensaver") {
        tvTask({ startScreensaverNow() }) { report("Started TV screensaver.", NoticeTone.SUCCESS) }
    }
    adaptiveGrid(
        parent = primaryBtns,
        views = listOf(pickBtn, testSaverBtn),
        compactCols = 1,
        wideCols = 2,
        gapDp = 8,
        rowGapDp = 8,
        compactThresholdDp = 360
    )
    heroCard.addView(primaryBtns, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(12) })
    content.addView(heroCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    val secondaryBtns = column()
    val clearAlbumBtn = button("Clear Album") {}
    clearAlbumBtn.setTextColor(dangerInk)
    adaptiveGrid(
        parent = secondaryBtns,
        views = listOf(
            button("Screensaver Settings") { show(Panel.DISPLAY) },
            clearAlbumBtn
        ),
        compactCols = 1,
        wideCols = 2,
        gapDp = 8,
        rowGapDp = 8,
        compactThresholdDp = 360
    )
    content.addView(secondaryBtns, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

    content.addView(sectionLabel("Photos currently on TV"),
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
    val listHost = column()
    content.addView(listHost)

    var currentPhotos: List<RemoteFile> = emptyList()

    fun loadAlbum() {
        tvTask({
            ensureScreensaverAlbumFolder()
            entries(TV_SCREENSAVER_ALBUM_FOLDER).filter { !it.folder }
        }) { photos ->
            if (content !== owner) return@tvTask
            currentPhotos = photos
            albumTitle.text = if (photos.isEmpty()) "Album Empty (0 Photos)" else "${photos.size} Photo(s) Ready on TV"
            listHost.removeAllViews()
            if (photos.isEmpty()) {
                listHost.addView(text("No photos synced yet. Tap \"Pick & Sync Photos\" above to select photos from your phone using the zero-permission Photo Picker.", 13, muted).apply {
                    background = card(field, 16, outlined = true)
                    setPadding(px(14), px(14), px(14), px(14))
                })
                return@tvTask
            }
            photos.forEach { file ->
                val r = row().apply {
                    background = card(field, 15, outlined = true)
                    minimumHeight = px(52)
                    setPadding(px(12), px(9), px(12), px(9))
                }
                r.addView(Glyph(this, Mark.PHOTO, accent, 18), LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(10) })
                r.addView(text(file.name, 13, ink, bold = true).apply {
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                r.addView(text("Remove", 11, dangerInk, bold = true).apply {
                    background = interactiveBackground(card(dangerBg, 9, false).apply { setStroke(px(1), rose) }, radius = 9)
                    minHeight = px(36)
                    minimumHeight = px(36)
                    gravity = Gravity.CENTER
                    setPadding(px(10), px(4), px(10), px(4))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        tvTask({ delete(TV_SCREENSAVER_ALBUM_FOLDER, file) }) {
                            report("Removed ${file.name} from TV album.", NoticeTone.SUCCESS)
                            loadAlbum()
                        }
                    }
                })
                listHost.addView(r, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(7) })
            }
        }
    }

    fun syncSelectedPhotos(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val capped = uris.take(25)
        report("Syncing ${capped.size} photo(s) to ${tvTitle() ?: tv.model}…", NoticeTone.WORKING)
        tvTask({
            ensureScreensaverAlbumFolder()
            var uploaded = 0
            capped.forEachIndexed { idx, uri ->
                val displayName = runCatching {
                    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    }
                }.getOrNull()
                val safeName = sanitizePhotoFileName(displayName, idx)
                val tmp = File(cacheDir, "photo_${UUID.randomUUID().toString().take(8)}_$safeName")
                try {
                    contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { input.copyTo(it) }
                    }
                    if (tmp.isFile && tmp.length() > 0L) {
                        uploadOverwrite(TV_SCREENSAVER_ALBUM_FOLDER, safeName, tmp)
                        scanMediaFile("$TV_SCREENSAVER_ALBUM_FOLDER/$safeName")
                        uploaded++
                    }
                } finally {
                    tmp.delete()
                }
            }
            uploaded
        }) { count ->
            report("Synced $count photo(s) to TV screensaver album.", NoticeTone.SUCCESS)
            loadAlbum()
        }
    }

    pickBtn.setOnClickListener {
        chooseVisualOrDocument(mime = "image/*", preferPhotoPicker = true, multiple = true) { uris ->
            syncSelectedPhotos(uris)
        }
    }

    clearAlbumBtn.setOnClickListener {
        if (currentPhotos.isEmpty()) {
            report("TV screensaver album is already empty.", NoticeTone.INFO)
            return@setOnClickListener
        }
        confirm("Clear all ${currentPhotos.size} synced photo(s)?", "Deletes photos inside $TV_SCREENSAVER_ALBUM_FOLDER on your TV.") {
            tvTask({
                currentPhotos.forEach { runCatching { delete(TV_SCREENSAVER_ALBUM_FOLDER, it) } }
            }) {
                report("Cleared TV screensaver photo album.", NoticeTone.SUCCESS)
                loadAlbum()
            }
        }
    }

    loadAlbum()
}
