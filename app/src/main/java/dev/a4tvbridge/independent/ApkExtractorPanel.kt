package dev.a4tvbridge.independent

import android.content.Intent
import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal data class ExtractableTvApp(
    val packageName: String,
    val system: Boolean,
    val enabled: Boolean,
    val apkPaths: List<String>,
    val totalBytes: Long
) {
    val splitCount: Int get() = apkPaths.size
    val isSplitBundle: Boolean get() = apkPaths.size > 1
}

internal fun parseExtractableApkInfo(raw: String, installed: List<InstalledPackage>): List<ExtractableTvApp> {
    val pathsByPkg = mutableMapOf<String, MutableList<String>>()
    val sizeByPkg = mutableMapOf<String, Long>()
    var currentPkg = ""
    for (line in raw.lineSequence()) {
        val t = line.trim()
        when {
            t.startsWith("__pkg:") -> currentPkg = t.removePrefix("__pkg:").trim()
            t.startsWith("__sz:") && currentPkg.isNotEmpty() -> {
                val bytes = t.removePrefix("__sz:").trim().toLongOrNull() ?: 0L
                sizeByPkg[currentPkg] = (sizeByPkg[currentPkg] ?: 0L) + bytes
            }
            t.startsWith("package:/") && currentPkg.isNotEmpty() -> {
                val path = t.removePrefix("package:").trim()
                if (path.endsWith(".apk")) pathsByPkg.getOrPut(currentPkg) { mutableListOf() }.add(path)
            }
        }
    }
    return installed.map { pkg ->
        ExtractableTvApp(
            packageName = pkg.id,
            system = pkg.system,
            enabled = pkg.enabled,
            apkPaths = pathsByPkg[pkg.id]?.distinct().orEmpty(),
            totalBytes = sizeByPkg[pkg.id] ?: 0L
        )
    }
}

internal fun BridgeActivity.apkExtractorPage() {
    val tv = connection ?: return
    val owner = content
    pageHeader(
        "TV APK Extractor & Backup",
        "Pull installed APKs (including split bundles) from your TV to save on your phone or share to another TV"
    )

    var allApps: List<ExtractableTvApp> = emptyList()
    var showSystem = false
    var query = ""
    val selected = linkedSetOf<String>()

    val searchBox = input("Filter TV apps to extract…").apply {
        setSingleLine()
        setPadding(px(14), px(12), px(14), px(12))
    }
    content.addView(searchBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

    val filterRow = row()
    val userTab = text("User Apps", 12, Color.WHITE, bold = true)
    val allTab = text("All Apps", 12, muted, bold = true)
    fun styleTab(view: android.widget.TextView, active: Boolean) {
        view.gravity = Gravity.CENTER
        view.minHeight = px(42)
        view.minimumHeight = px(42)
        view.setTextColor(if (active) Color.WHITE else muted)
        view.background = interactiveBackground(
            if (active) card(accentStrong, 12, false) else card(field, 12, outlined = true),
            radius = 12
        )
        view.isClickable = true
        view.isFocusable = true
    }
    filterRow.addView(userTab, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
    filterRow.addView(allTab, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(8) })
    content.addView(filterRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

    val batchBar = row().apply { visibility = View.GONE }
    val batchSaveBtn = button("Save Selected ZIP", emphasis = true) {}
    val batchClearBtn = button("Clear") {}
    batchBar.addView(batchSaveBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1.5f))
    batchBar.addView(batchClearBtn, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 0.7f).apply { marginStart = px(8) })
    content.addView(batchBar, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

    val listHost = column()
    content.addView(listHost)

    fun shareExportedFile(file: File, mime: String, title: String) {
        val uri = FileProvider.getUriForFile(this, "${BuildConfig.APPLICATION_ID}.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(Intent.createChooser(intent, "Share $title")) }
            .onFailure { report("Could not open share sheet.", NoticeTone.ERROR) }
    }

    fun extractSingle(pkgId: String, shareInsteadOfSave: Boolean) {
        val label = displayName(pkgId)
        report("Pulling APK for $label from TV…", NoticeTone.WORKING)
        tvTask({
            val dir = File(cacheDir, "exports").apply { mkdirs() }
            val pulled = mutableListOf<File>()
            exportPackage(pkgId) { fileName, pullInto ->
                val out = File(dir, "${pkgId}_$fileName")
                pullInto(out)
                if (out.isFile && out.length() > 0L) pulled += out
            }
            if (pulled.size == 1) {
                Triple(pulled.single(), "${pkgId}.apk", "application/vnd.android.package-archive")
            } else {
                val zipFile = File(dir, "${pkgId}-bundle.zip")
                ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                    pulled.forEach { apk ->
                        zos.putNextEntry(ZipEntry(apk.name.removePrefix("${pkgId}_")))
                        apk.inputStream().use { it.copyTo(zos) }
                        zos.closeEntry()
                        apk.delete()
                    }
                }
                Triple(zipFile, "${pkgId}-bundle.zip", "application/zip")
            }
        }) { (file, fileName, mime) ->
            if (shareInsteadOfSave) {
                report("Pulled $fileName (${formatBytes(file.length())}).", NoticeTone.SUCCESS)
                shareExportedFile(file, mime, fileName)
            } else {
                report("Pulled $fileName (${formatBytes(file.length())}). Choose where to save.", NoticeTone.INFO)
                saveDocument(file, fileName, mime)
            }
        }
    }

    fun extractBatchZip() {
        val targets = selected.toList()
        if (targets.isEmpty()) return
        report("Pulling ${targets.size} TV app(s) into a ZIP archive…", NoticeTone.WORKING)
        tvTask({
            val dir = File(cacheDir, "exports").apply { mkdirs() }
            val zipFile = File(dir, "a4-tv-apks-${targets.size}.zip")
            ZipOutputStream(FileOutputStream(zipFile)).use { zos ->
                targets.forEach { pkgId ->
                    runCatching {
                        exportPackage(pkgId) { fileName, pullInto ->
                            val tmp = File(dir, "tmp_${pkgId}_$fileName")
                            try {
                                pullInto(tmp)
                                if (tmp.isFile && tmp.length() > 0L) {
                                    zos.putNextEntry(ZipEntry("$pkgId/$fileName"))
                                    tmp.inputStream().use { it.copyTo(zos) }
                                    zos.closeEntry()
                                }
                            } finally {
                                tmp.delete()
                            }
                        }
                    }
                }
            }
            zipFile
        }) { zipFile ->
            selected.clear()
            report("Bundled ${targets.size} app(s) (${formatBytes(zipFile.length())}). Choose where to save.", NoticeTone.SUCCESS)
            saveDocument(zipFile, zipFile.name, "application/zip")
        }
    }

    fun renderList() {
        styleTab(userTab, !showSystem)
        styleTab(allTab, showSystem)
        if (selected.isNotEmpty()) {
            batchBar.visibility = View.VISIBLE
            batchSaveBtn.text = "Save ${selected.size} App(s) as ZIP"
        } else {
            batchBar.visibility = View.GONE
        }
        listHost.removeAllViews()
        val q = query.trim().lowercase()
        val visible = allApps.filter { app ->
            (showSystem || !app.system) &&
                (q.isEmpty() || displayName(app.packageName).lowercase().contains(q) || app.packageName.lowercase().contains(q))
        }.take(80)

        if (visible.isEmpty()) {
            listHost.addView(text("No matching TV apps found.", 13, muted).apply {
                background = card(field, 16, outlined = true)
                setPadding(px(14), px(14), px(14), px(14))
            })
            return
        }

        visible.forEach { app ->
            val checked = app.packageName in selected
            val rowCard = column().apply {
                background = card(if (checked) tint else field, 16, outlined = false).apply {
                    setStroke(px(1), if (checked) accent else edge)
                }
                setPadding(px(12), px(11), px(12), px(11))
            }
            val top = row().apply {
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (checked) selected.remove(app.packageName) else selected.add(app.packageName)
                    renderList()
                }
            }
            top.addView(appBadge(app.packageName), LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })
            val copy = column().apply {
                addView(text(displayName(app.packageName), 15, bold = true).apply {
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                val meta = buildString {
                    append(app.packageName)
                    if (app.totalBytes > 0L) append(" · ${formatBytes(app.totalBytes)}")
                    if (app.isSplitBundle) append(" · ${app.splitCount} splits")
                }
                addView(text(meta, 11, muted).apply {
                    typeface = monoTypeface
                    setPadding(0, px(2), 0, 0)
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
            }
            top.addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
            top.addView(text(if (checked) "✓" else "+", 14, if (checked) Color.WHITE else accent, bold = true).apply {
                gravity = Gravity.CENTER
                background = if (checked) rounded(accentStrong, 10) else card(surfaceElevated, 10, outlined = true)
                minimumWidth = px(32)
                minimumHeight = px(32)
            }, LinearLayout.LayoutParams(px(32), px(32)))
            rowCard.addView(top)

            val btns = row()
            btns.addView(button("Save to Phone") { extractSingle(app.packageName, shareInsteadOfSave = false) }.apply {
                textSize = 12f
                minHeight = px(40)
                minimumHeight = px(40)
            }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            btns.addView(button("Share APK", emphasis = true) { extractSingle(app.packageName, shareInsteadOfSave = true) }.apply {
                textSize = 12f
                minHeight = px(40)
                minimumHeight = px(40)
            }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(8) })
            rowCard.addView(btns, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(9) })

            listHost.addView(rowCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        }
    }

    userTab.setOnClickListener { showSystem = false; renderList() }
    allTab.setOnClickListener { showSystem = true; renderList() }
    batchSaveBtn.setOnClickListener { extractBatchZip() }
    batchClearBtn.setOnClickListener { selected.clear(); renderList() }
    searchBox.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            query = s?.toString().orEmpty()
            renderList()
        }
        override fun afterTextChanged(s: Editable?) = Unit
    })

    listHost.addView(text("Scanning installed APKs on ${tvTitle() ?: tv.model}…", 13, muted).apply {
        background = card(field, 16, outlined = true)
        setPadding(px(14), px(14), px(14), px(14))
    })

    tvTask({
        val installedList = installed()
        val userOnly = installedList.filter { !it.system }.take(60)
        val raw = if (userOnly.isNotEmpty()) {
            val script = userOnly.joinToString("; ") { p ->
                val id = packageId(p.id)
                "echo '__pkg:$id'; for f in \$(pm path $id 2>/dev/null | sed 's/^package://'); do echo \"package:\$f\"; sz=\$(stat -c %s \"\$f\" 2>/dev/null || wc -c < \"\$f\" 2>/dev/null || echo 0); echo \"__sz:\$sz\"; done"
            }
            command(script).text
        } else ""
        parseExtractableApkInfo(raw, installedList)
    }) { loaded ->
        if (content !== owner) return@tvTask
        allApps = loaded.sortedWith(compareBy<ExtractableTvApp> { it.system }.thenByDescending { it.totalBytes }.thenBy { displayName(it.packageName).lowercase() })
        renderList()
    }
}
