package dev.a4tvbridge.independent

import android.provider.OpenableColumns
import android.view.Gravity
import android.widget.LinearLayout
import java.io.File
import java.util.UUID

internal enum class SubtitlePlaylistDropTarget(
    val id: String,
    val title: String,
    val subtitle: String,
    val remoteFolderPath: String,
    val preferredPackage: String
) {
    SUBTITLES_DOWNLOAD(
        "subtitles_dl",
        "/sdcard/Download/Subtitles (VLC, Kodi & Nova Auto-Scan)",
        "Standard external subtitle directory for .SRT, .ASS, .SSA & .VTT files",
        "/sdcard/Download/Subtitles",
        "org.videolan.vlc"
    ),
    MOVIES_FOLDER(
        "movies_sub",
        "/sdcard/Movies (Side-by-Side Movie Subtitles)",
        "Places subtitle or media playlists directly inside /sdcard/Movies",
        "/sdcard/Movies",
        "org.courville.nova"
    ),
    PLAYLISTS_M3U(
        "playlists_m3u",
        "/sdcard/Download/Playlists (IPTV .M3U / .M3U8 & Kodi)",
        "Dedicated IPTV M3U/M3U8 playlist folder for TiviMate, Kodi & VLC",
        "/sdcard/Download/Playlists",
        "org.xbmc.kodi"
    )
}

internal data class PushedSubtitleOrPlaylistFile(
    val name: String,
    val fullPath: String,
    val sizeBytes: Long
) {
    val isSubtitle: Boolean
        get() = name.endsWith(".srt", true) || name.endsWith(".ass", true) ||
            name.endsWith(".ssa", true) || name.endsWith(".vtt", true) || name.endsWith(".sub", true)
    val isPlaylist: Boolean
        get() = name.endsWith(".m3u", true) || name.endsWith(".m3u8", true) || name.endsWith(".pls", true)
}

internal fun sanitizeSubtitleOrPlaylistFileName(rawName: String, fallbackExt: String = ".srt"): String {
    val trimmed = rawName.trim()
    val cleaned = trimmed.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_')
    if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
        return "tv_drop_${System.currentTimeMillis()}$fallbackExt"
    }
    return if (cleaned.contains('.')) cleaned.take(96) else "${cleaned.take(88)}$fallbackExt"
}

internal fun parsePushedSubtitlePlaylistFiles(rawOutput: String): List<PushedSubtitleOrPlaylistFile> {
    val list = mutableListOf<PushedSubtitleOrPlaylistFile>()
    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || !line.contains('|')) continue
        val parts = line.split('|', limit = 3)
        if (parts.size < 3) continue
        val size = parts[0].trim().toLongOrNull() ?: 0L
        val name = parts[1].trim()
        val path = parts[2].trim()
        if (name.isNotEmpty() && path.startsWith("/sdcard/")) {
            list += PushedSubtitleOrPlaylistFile(name, path, size)
        }
    }
    return list
}

internal fun TvConnection.readPushedSubtitlePlaylistFiles(): List<PushedSubtitleOrPlaylistFile> {
    val raw = command("""
        mkdir -p /sdcard/Download/Subtitles /sdcard/Download/Playlists 2>/dev/null || true
        for f in /sdcard/Download/Subtitles/* /sdcard/Download/Playlists/* /sdcard/Download/*.srt /sdcard/Download/*.ass /sdcard/Download/*.vtt /sdcard/Download/*.m3u /sdcard/Download/*.m3u8; do
            if [ -f "${'$'}f" ]; then
                SZ=${'$'}(stat -c %s "${'$'}f" 2>/dev/null || wc -c < "${'$'}f" 2>/dev/null || echo 0)
                NM=${'$'}(basename "${'$'}f")
                echo "${'$'}SZ|${'$'}NM|${'$'}f"
            fi
        done
    """.trimIndent()).text
    return parsePushedSubtitlePlaylistFiles(raw).distinctBy { it.fullPath }
}

internal fun BridgeActivity.subtitlePlaylistPusherPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "1-Tap Kodi / VLC Subtitle & M3U Playlist Pusher",
        "Push external .SRT / .ASS / .VTT subtitles or .M3U / .M3U8 playlists directly into TV media folders and open in VLC, Kodi or Nova"
    )

    var selectedTarget = SubtitlePlaylistDropTarget.SUBTITLES_DOWNLOAD
    val host = column()
    content.addView(host)

    fun renderPage(existingFiles: List<PushedSubtitleOrPlaylistFile>) {
        if (content !== owner) return
        host.removeAllViews()

        // 1. Target Folder Selector + Pick File from Phone Card
        val dropCard = outlinedCard(field, radius = 18, stroke = 1)
        dropCard.addView(text("1. Choose TV Destination & Pick File", 15, bold = true))
        dropCard.addView(text(
            "Select where to drop your subtitle (.srt, .ass, .vtt) or playlist (.m3u, .m3u8) on the TV:",
            12,
            muted
        ).apply { setPadding(0, px(3), 0, px(8)) })

        for (target in SubtitlePlaylistDropTarget.entries) {
            val active = target == selectedTarget
            val rowBtn = row().apply {
                background = interactiveBackground(
                    card(if (active) tint else surfaceElevated, 13, outlined = !active).apply {
                        if (active) setStroke(px(1), accent)
                    },
                    radius = 13
                )
                setPadding(px(12), px(10), px(12), px(10))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedTarget = target
                    renderPage(existingFiles)
                }
            }
            val col = column().apply {
                addView(text(target.title, 13, if (active) accent else ink, bold = true))
                addView(text(target.subtitle, 11, muted).apply { setPadding(0, px(2), 0, 0) })
            }
            rowBtn.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            dropCard.addView(rowBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(6)
            })
        }

        dropCard.addView(button("Pick .SRT / .ASS / .VTT / .M3U File from Phone", emphasis = true) {
            chooseDocuments("*/*", multiple = true) { uris ->
                val destPath = selectedTarget.remoteFolderPath
                tvTask({
                    command("mkdir -p ${shellText(destPath)} 2>/dev/null || true")
                    var pushedCount = 0
                    for (uri in uris) {
                        val rawName = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                            ?: uri.lastPathSegment
                            ?: "subtitle.srt"
                        val safeName = sanitizeSubtitleOrPlaylistFileName(rawName)
                        val tmp = File(cacheDir, "sub_${UUID.randomUUID().toString().take(8)}_$safeName")
                        try {
                            contentResolver.openInputStream(uri)?.use { stream ->
                                tmp.outputStream().use { stream.copyTo(it) }
                            }
                            if (tmp.isFile && tmp.length() > 0L) {
                                uploadOverwrite(destPath, safeName, tmp)
                                pushedCount++
                            }
                        } finally {
                            tmp.delete()
                        }
                    }
                    pushedCount to readPushedSubtitlePlaylistFiles()
                }) { (count, updated) ->
                    report("Pushed $count subtitle/playlist file(s) to $destPath.", NoticeTone.SUCCESS)
                    renderPage(updated)
                }
            }
        }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6) })
        host.addView(dropCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(14)
        })

        // 2. Quick M3U Playlist Text / URL Generator
        val m3uCard = outlinedCard(field, radius = 16, stroke = 1)
        m3uCard.addView(text("2. Quick M3U Stream / Playlist Builder", 15, bold = true))
        m3uCard.addView(text(
            "Paste a direct stream URL or #EXTM3U playlist text to save it directly into /sdcard/Download/Playlists on your TV:",
            12,
            muted
        ).apply { setPadding(0, px(3), 0, px(8)) })

        val nameBox = input("Playlist filename (e.g. live_channels.m3u)").apply {
            setSingleLine()
            setText("my_channels.m3u")
            setPadding(px(12), px(10), px(12), px(10))
        }
        val contentBox = input("Paste http://.../playlist.m3u8 URL or #EXTM3U lines…").apply {
            minLines = 2
            maxLines = 4
            typeface = monoTypeface
            setPadding(px(12), px(10), px(12), px(10))
        }
        m3uCard.addView(nameBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        m3uCard.addView(contentBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

        m3uCard.addView(button("Save .M3U Playlist to TV") {
            val rawText = contentBox.text.toString().trim()
            if (rawText.isEmpty()) {
                report("Paste a stream URL or #EXTM3U content first.", NoticeTone.ERROR)
                return@button
            }
            val safeFile = sanitizeSubtitleOrPlaylistFileName(nameBox.text.toString(), ".m3u")
            val bodyText = if (rawText.startsWith("#EXTM3U", ignoreCase = true)) {
                rawText
            } else {
                "#EXTM3U\n#EXTINF:-1,A4 TV Stream\n$rawText\n"
            }
            val folderPath = SubtitlePlaylistDropTarget.PLAYLISTS_M3U.remoteFolderPath
            tvTask({
                command("mkdir -p ${shellText(folderPath)} 2>/dev/null || true")
                val tmp = File(cacheDir, "m3u_${UUID.randomUUID().toString().take(8)}_$safeFile")
                try {
                    tmp.writeText(bodyText, Charsets.UTF_8)
                    uploadOverwrite(folderPath, safeFile, tmp)
                } finally {
                    tmp.delete()
                }
                readPushedSubtitlePlaylistFiles()
            }) { updated ->
                contentBox.setText("")
                report("Saved $safeFile to $folderPath on TV.", NoticeTone.SUCCESS)
                renderPage(updated)
            }
        })
        host.addView(m3uCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(14)
        })

        // 3. Pushed Subtitles & Playlists on TV
        host.addView(
            sectionLabel("Subtitles & Playlists on TV (${existingFiles.size})", "Browse Files") {
                folders.clear()
                folders.add(TvPath.root)
                folders.add("/sdcard/Download")
                show(Panel.FILES)
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) }
        )

        if (existingFiles.isEmpty()) {
            host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                addView(text("No .srt, .ass, .vtt or .m3u files found in /sdcard/Download/Subtitles or /Playlists yet.", 12, muted))
            })
        } else {
            for (f in existingFiles) {
                val card = outlinedCard(field, radius = 15, stroke = 1)
                val r = row().apply { gravity = Gravity.CENTER_VERTICAL }
                val col = column().apply {
                    addView(text(f.name, 14, ink, bold = true))
                    val kind = when {
                        f.isSubtitle -> "Subtitle File"
                        f.isPlaylist -> "IPTV / Media Playlist"
                        else -> "Media Helper File"
                    }
                    addView(text("$kind · ${formatBytes(f.sizeBytes)} · ${f.fullPath}", 11, muted).apply {
                        setPadding(0, px(2), 0, 0)
                    })
                }
                r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                r.addView(button("Open on TV") {
                    choose("Open ${f.name} on TV", listOf(
                        "Launch VLC Media Player" to {
                            tvTask({
                                command("am start -a android.intent.action.VIEW -d ${shellText("file://${f.fullPath}")} -n org.videolan.vlc/.gui.video.VideoPlayerActivity >/dev/null 2>&1 || monkey -p org.videolan.vlc -c android.intent.category.LEANBACK_LAUNCHER 1 >/dev/null 2>&1 || true")
                            }) { report("Opened in VLC Player on TV.", NoticeTone.SUCCESS) }
                        },
                        "Launch Kodi Home Theater" to {
                            tvTask({ openApp("org.xbmc.kodi") }) { report("Opened Kodi on TV.", NoticeTone.SUCCESS) }
                        },
                        "Launch Nova Video Player" to {
                            tvTask({ openApp("org.courville.nova") }) { report("Opened Nova Video Player on TV.", NoticeTone.SUCCESS) }
                        },
                        "Delete from TV" to {
                            tvTask({
                                command("rm -f ${shellText(f.fullPath)} 2>/dev/null || true")
                                readPushedSubtitlePlaylistFiles()
                            }) { updated ->
                                report("Deleted ${f.name} from TV.", NoticeTone.INFO)
                                renderPage(updated)
                            }
                        }
                    ))
                })
                card.addView(r)
                host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }
    }

    tvTask({ readPushedSubtitlePlaylistFiles() }) { list ->
        renderPage(list)
    }
}
