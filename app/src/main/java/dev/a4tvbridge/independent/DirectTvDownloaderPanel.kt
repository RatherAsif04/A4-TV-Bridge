package dev.a4tvbridge.independent

import android.view.Gravity
import android.widget.LinearLayout

internal data class DirectTvDownloadedFile(
    val fileName: String,
    val fullPath: String,
    val sizeBytes: Long
) {
    val isApk: Boolean get() = fileName.endsWith(".apk", ignoreCase = true)
    val sizeFormatted: String get() = formatBytes(sizeBytes)
}

internal fun sanitizeDirectDownloadFileName(url: String, customName: String = ""): String {
    val candidate = customName.trim().ifBlank {
        url.trim()
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('/')
    }
    val cleaned = candidate.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_')
    if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
        return "tv_download_${System.currentTimeMillis()}.apk"
    }
    return cleaned.take(96)
}

internal fun parseTvDownloadFolderFiles(rawOutput: String): List<DirectTvDownloadedFile> {
    val files = mutableListOf<DirectTvDownloadedFile>()
    for (rawLine in rawOutput.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || !line.contains('|')) continue
        val sizeStr = line.substringBefore('|').trim()
        val name = line.substringAfter('|').trim()
        val size = sizeStr.toLongOrNull() ?: continue
        if (name.isEmpty() || name == "." || name == "..") continue
        files.add(DirectTvDownloadedFile(name, "/sdcard/Download/$name", size))
    }
    return files.sortedWith(
        compareByDescending<DirectTvDownloadedFile> { it.isApk }
            .thenByDescending { it.sizeBytes }
    )
}

internal fun TvConnection.readTvDownloadFolderFiles(): List<DirectTvDownloadedFile> {
    prepareDownloads()
    val raw = command("""
        cd /sdcard/Download 2>/dev/null || exit 0
        for f in *; do
            if [ -f "${'$'}f" ]; then
                SZ=${'$'}(stat -c %s "${'$'}f" 2>/dev/null || wc -c < "${'$'}f" 2>/dev/null || echo 0)
                echo "${'$'}SZ|${'$'}f"
            fi
        done
    """.trimIndent()).text
    return parseTvDownloadFolderFiles(raw)
}

internal fun TvConnection.directDownloadUrlOnTv(
    url: String,
    fileName: String,
    autoInstallIfApk: Boolean
): DirectTvDownloadedFile {
    val cleanUrl = url.trim()
    require(cleanUrl.startsWith("http://", true) || cleanUrl.startsWith("https://", true)) {
        "Enter a valid http:// or https:// download URL."
    }
    val safeName = sanitizeDirectDownloadFileName(cleanUrl, fileName)
    val remotePath = "/sdcard/Download/$safeName"
    prepareDownloads()

    val script = """
        rm -f ${shellText(remotePath)}
        if command -v curl >/dev/null 2>&1; then
            curl -L -s -S --connect-timeout 15 --max-time 300 -o ${shellText(remotePath)} ${shellText(cleanUrl)}
        elif command -v wget >/dev/null 2>&1; then
            wget -q -T 20 -O ${shellText(remotePath)} ${shellText(cleanUrl)}
        elif toybox wget --help >/dev/null 2>&1; then
            toybox wget -O ${shellText(remotePath)} ${shellText(cleanUrl)}
        else
            exit 127
        fi
    """.trimIndent()
    val res = command(script)
    val size = remoteFileSize(remotePath)
    if (res.status == 127 || size <= 0L) {
        // Fallback: open URL in TV browser/downloader if TV ROM lacks curl/wget
        command("am start -a android.intent.action.VIEW -d ${shellText(cleanUrl)} >/dev/null 2>&1 || true")
        check(size > 0L) {
            "This TV ROM does not bundle curl/wget; opened the download URL directly on the TV screen instead."
        }
    }
    if (autoInstallIfApk && safeName.endsWith(".apk", ignoreCase = true)) {
        val installRes = installRemoteApkFile(remotePath, size)
        check(installRes.first) { "Downloaded $safeName, but APK install failed: ${installRes.second}" }
    }
    return DirectTvDownloadedFile(safeName, remotePath, size)
}

internal fun TvConnection.installRemoteApkFile(remotePath: String, knownSizeBytes: Long = 0L): Pair<Boolean, String> {
    val size = if (knownSizeBytes > 0L) knownSizeBytes else remoteFileSize(remotePath)
    val res = if (size > 0L) {
        command("pm install -r -S $size < ${shellText(remotePath)} 2>&1")
    } else {
        command("pm install -r ${shellText(remotePath)} 2>&1")
    }
    val ok = res.text.contains("Success", ignoreCase = true)
    if (ok) invalidatePackageCache()
    return ok to res.text.trim().take(160)
}

internal fun BridgeActivity.directTvDownloaderPage() {
    val owner = content
    enablePullToRefresh { refresh() }
    pageHeader(
        "Direct TV-Side URL & APK Downloader",
        "Download APKs or media URLs straight to /sdcard/Download on your TV at full LAN speed (no double Wi-Fi hop)"
    )

    var autoInstallApk = true
    val host = column()
    content.addView(host)

    fun loadDownloadedFiles() {
        tvTask({ readTvDownloadFolderFiles() }) { files ->
            if (content !== owner) return@tvTask
            host.removeAllViews()

            // 1. Direct URL Input Card
            val formCard = outlinedCard(field, radius = 18, stroke = 1)
            formCard.addView(text("Fetch Direct URL on TV", 16, bold = true))
            formCard.addView(text(
                "Paste any direct .apk or media file URL. Your TV will download it directly into /sdcard/Download without routing through your phone.",
                12,
                muted
            ).apply { setPadding(0, px(3), 0, px(10)) })

            val urlField = input("https://example.com/app-release.apk").apply {
                setSingleLine()
                typeface = monoTypeface
                background = inputBackground(surfaceElevated, 14)
                setPadding(px(14), px(12), px(14), px(12))
            }
            val nameField = input("Optional filename (e.g., custom-app.apk)").apply {
                setSingleLine()
                typeface = monoTypeface
                background = inputBackground(surfaceElevated, 14)
                setPadding(px(14), px(11), px(14), px(11))
            }
            formCard.addView(urlField, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })
            formCard.addView(nameField, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })

            val autoBtn = button(if (autoInstallApk) "Auto-Install .APK After Download: ON" else "Auto-Install .APK After Download: OFF") {}
            autoBtn.setOnClickListener {
                autoInstallApk = !autoInstallApk
                autoBtn.text = if (autoInstallApk) "Auto-Install .APK After Download: ON" else "Auto-Install .APK After Download: OFF"
            }
            formCard.addView(autoBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })

            formCard.addView(button("Download Directly on TV", emphasis = true) {
                val u = urlField.text.toString().trim()
                if (!u.startsWith("http://", true) && !u.startsWith("https://", true)) {
                    urlField.error = "Enter a valid http:// or https:// URL."
                    return@button
                }
                val customName = nameField.text.toString().trim()
                report("TV is downloading ${sanitizeDirectDownloadFileName(u, customName)}…", NoticeTone.WORKING)
                tvTask({ directDownloadUrlOnTv(u, customName, autoInstallApk) }) { downloaded ->
                    val suffix = if (autoInstallApk && downloaded.isApk) " & installed on TV." else "."
                    report("Downloaded ${downloaded.fileName} (${downloaded.sizeFormatted})$suffix", NoticeTone.SUCCESS)
                    loadDownloadedFiles()
                }
            })
            host.addView(formCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(14)
            })

            // 2. Files in /sdcard/Download
            host.addView(sectionLabel("TV /sdcard/Download Files (${files.size})"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

            if (files.isEmpty()) {
                host.addView(outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
                    addView(text("No files currently in /sdcard/Download on this TV.", 12, muted))
                })
            } else {
                files.take(25).forEach { file ->
                    val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                    val top = row().apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(text(file.fileName, 14, bold = true),
                            LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                        addView(text(file.sizeFormatted, 11, accent, bold = true).apply {
                            typeface = monoTypeface
                            background = card(tint, 8, outlined = false)
                            setPadding(px(8), px(3), px(8), px(3))
                        })
                    }
                    card.addView(top)
                    card.addView(text(file.fullPath, 11, muted).apply {
                        typeface = monoTypeface
                        setPadding(0, px(3), 0, px(8))
                    })

                    val btns = row()
                    if (file.isApk) {
                        btns.addView(button("Install APK", emphasis = true) {
                            tvTask({ installRemoteApkFile(file.fullPath, file.sizeBytes) }) { (ok, msg) ->
                                report(
                                    if (ok) "Installed ${file.fileName} on TV."
                                    else "Install failed: ${msg.ifBlank { "Unknown pm error" }}",
                                    if (ok) NoticeTone.SUCCESS else NoticeTone.ERROR
                                )
                            }
                        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.2f).apply { marginEnd = px(6) })
                    }
                    btns.addView(button("Delete") {
                        tvTask({ command("rm -f ${shellText(file.fullPath)}") }) {
                            report("Deleted ${file.fileName} from TV.", NoticeTone.SUCCESS)
                            loadDownloadedFiles()
                        }
                    }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 0.8f))
                    card.addView(btns)
                    host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(8)
                    })
                }
            }
        }
    }

    loadDownloadedFiles()
}
