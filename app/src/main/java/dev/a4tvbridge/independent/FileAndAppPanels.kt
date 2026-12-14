package dev.a4tvbridge.independent

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private const val APPS_INITIAL_RENDER_LIMIT = 60
internal const val BATCH_UNINSTALL_UNDO_SECONDS = 6

internal data class PendingBatchUninstall(
    val apps: List<InstalledPackage>,
    val remainingSeconds: Int = BATCH_UNINSTALL_UNDO_SECONDS,
    val onFinished: () -> Unit = {}
)

internal enum class AppInstallStatus {
    NOT_INSTALLED,
    INSTALLED,
    UPDATE_AVAILABLE
}

internal enum class AppCategory(val label: String, val badgeLabel: String) {
    ALL("All", "All"),
    MEDIA("Media & Video", "Media"),
    LAUNCHERS("Launchers", "Launcher"),
    TOOLS("Utilities & Tools", "Utility"),
    GAMES("Games", "Game"),
    SYSTEM("System & OEM", "System")
}

private val KNOWN_LAUNCHER_PACKAGES = setOf(
    "app.aura.home",
    "com.aura.tv",
    "com.aura.launcher",
    "com.cookedzera.auratv",
    "com.cookedzera.aura",
    "com.spocky.projengmenu",
    "me.efesser.flauncher",
    "ca.dstudio.atvlauncher",
    "ca.dstudio.atvlauncher.pro",
    "com.wolf.firelauncher",
    "com.google.android.tvlauncher",
    "com.google.android.apps.tv.launcherx",
    "com.google.android.leanbacklauncher",
    "com.amazon.tv.launcher",
    "com.sony.dtv.osat.tvlauncher",
    "com.mitv.tvhome",
    "com.hisense.tv.launcher",
    "com.tcl.tv.launcher"
)

private val KNOWN_GAME_PACKAGES = setOf(
    "com.nvidia.geforcenow",
    "com.valvesoftware.steamlink",
    "com.limelight",
    "com.retroarch",
    "com.retroarch.aarch64",
    "org.ppsspp.ppsspp",
    "org.ppsspp.ppssppgold",
    "org.dolphinemu.dolphinemu",
    "com.xbox.gamepass",
    "com.playstation.remoteplay",
    "com.google.android.play.games"
)

private val KNOWN_MEDIA_PACKAGES = setOf(
    "com.liskovsoft.smarttubetv",
    "com.liskovsoft.smarttubetv.beta",
    "org.jellyfin.androidtv",
    "org.xbmc.kodi",
    "com.edward.aerialviews",
    "com.netflix.ninja",
    "com.netflix.mediaclient",
    "com.google.android.youtube.tv",
    "com.google.android.youtube.tvmusic",
    "com.google.android.youtube.tvkids",
    "com.amazon.amazonvideo.livingroom",
    "com.amazon.avod",
    "com.disney.disneyplus",
    "com.plexapp.android",
    "org.videolan.vlc",
    "tv.twitch.android.app",
    "tv.twitch.android.viewer",
    "com.spotify.tv.android",
    "com.stremio.one",
    "ar.tvplayer.tv",
    "com.hbo.hbonow",
    "com.wbd.stream",
    "com.apple.atve.androidtv.appletv",
    "com.peacocktv.peacockandroid",
    "com.hulu.livingroomplus",
    "com.cbs.ott",
    "com.crunchyroll.crunchyroid",
    "com.soundcloud.android",
    "com.aspiro.tidal",
    "deezer.android.tv",
    "com.pandora.android.atv",
    "tunein.player",
    "com.dazn",
    "com.espn.score_center",
    "tv.emby.embyatv",
    "com.synology.dsvideo",
    "com.google.android.backdrop",
    "com.google.android.apps.mediashell",
    "app.netmirror.newtv",
    "com.amazon.minitv.androidtv.app",
    "com.community.mbox.tv",
    "com.cricfytv.sports",
    "in.startv.hotstar",
    "in.startv.hotstar.dplus",
    "in.startv.hotstar.tv",
    "com.jio.media.stb.ondemand",
    "com.jio.media.ondemand",
    "com.jiotv.tv",
    "com.sonyliv",
    "com.graymatrix.did",
    "com.mxtech.videoplayer.ad",
    "com.mxtech.videoplayer.pro"
)

private val KNOWN_TOOL_PACKAGES = setOf(
    "com.lonelycatgames.xplore",
    "pl.solidexplorer2",
    "com.ghisler.android.totalcommander",
    "com.cxinventor.file.explorer",
    "com.aftvnews.downloader",
    "com.esaba.downloader",
    "com.cybercat.acbridge",
    "com.ezviz.tv",
    "com.yablio.sendfilestotv",
    "com.wireguard.android",
    "com.tailscale.ipn",
    "com.nordvpn.android",
    "com.expressvpn.vpn",
    "com.surfshark.vpnclient.android",
    "ch.protonvpn.android",
    "net.mullvad.mullvadvpn",
    "org.zwanoo.android.speedtest",
    "com.analiti.fastest.android",
    "ru.andr7e.deviceinfohw",
    "com.finalwire.aida64",
    "moe.shizuku.privileged.api",
    "com.teamviewer.quicksupport.market",
    "com.anydesk.anydeskandroid",
    "org.mozilla.tv.firefox",
    "com.brave.browser",
    "com.cloudmosa.puffinTV",
    "flar2.homebutton"
)

internal fun categorizePackage(id: String, isSystem: Boolean = false): AppCategory {
    val clean = id.trim().lowercase()
    if (clean.isEmpty()) return if (isSystem) AppCategory.SYSTEM else AppCategory.TOOLS

    // 1. Exact known package catalogs first
    when (clean) {
        in KNOWN_LAUNCHER_PACKAGES -> return AppCategory.LAUNCHERS
        in KNOWN_TOOL_PACKAGES -> return AppCategory.TOOLS
        in KNOWN_MEDIA_PACKAGES -> return AppCategory.MEDIA
        in KNOWN_GAME_PACKAGES -> return AppCategory.GAMES
    }

    // 2. Launchers
    if (listOf("launcher", "tvhome", "leanbacklauncher", "homescreen", "trebuchet").any { it in clean }) {
        return AppCategory.LAUNCHERS
    }

    // 3. Media & Video
    if (listOf(
            "smarttube", "jellyfin", "kodi", "aerialviews", "video", "media", "music", "player",
            "stream", "iptv", "cinema", "movie", "movies", "radio", "podcast", "livechannels",
            "tuner", "dtv", "youtube", "plex", "vlc", "netflix", "disney", "hulu", "primevideo",
            "amazonvideo", "spotify", "twitch", "stremio", "tivimate", "emby", "screensaver",
            "backdrop", "mediashell", "chromecast", "airplay", "dlna", "cast"
        ).any { it in clean }
    ) {
        return AppCategory.MEDIA
    }

    // 4. Utilities & Tools
    if (listOf(
            "file", "explorer", "xplore", "browser", "vpn", "wireguard", "tailscale", "dns", "adguard",
            "downloader", "sideload", "backup", "ftp", "smb", "terminal", "shell", "adb",
            "speedtest", "analiti", "benchmark", "cleaner", "monitor", "buttonmapper",
            "keymapper", "mouse", "shizuku", "aida64"
        ).any { it in clean }
    ) {
        return AppCategory.TOOLS
    }

    // 5. Games
    val segments = clean.split('.', '_', '-')
    if (segments.any { it in setOf("game", "games", "gaming", "emulator", "arcade", "retroarch", "ppsspp", "dolphinemu", "steamlink", "geforcenow") } ||
        listOf("emulator", "arcade", "retroarch", "ppsspp", "dolphinemu", "steamlink", "geforcenow").any { it in clean }
    ) {
        return AppCategory.GAMES
    }

    val looksLikeCoreSystem = clean == "android" ||
        clean.startsWith("com.android.") ||
        clean.startsWith("android.") ||
        clean.startsWith("com.google.android.gms") ||
        clean.startsWith("com.google.android.gsf") ||
        clean.startsWith("com.google.android.ext.") ||
        clean.startsWith("com.google.android.tungsten") ||
        clean.startsWith("com.google.android.katniss") ||
        listOf("systemui", "settings", "bluetooth", "inputmethod", "keyboard", "vending", "packageinstaller", "provider", "overlay", "auto_generated_rro", "telemetry", "ota", "firmware").any { it in clean }

    return when {
        isSystem || looksLikeCoreSystem -> AppCategory.SYSTEM
        else -> AppCategory.TOOLS
    }
}

internal fun BridgeActivity.fileManager() {
    val current = folder
    enablePullToRefresh { refresh() }
    pageHeader("File Manager", "Browse TV storage, create folders, download, or upload files")
    val title = if (current == TvPath.root) "TV storage (/sdcard)" else "TV storage / ${current.removePrefix("/sdcard/").replace("/", " / ")}"
    val place = outlinedCard(field, radius = 18, stroke = 1)
    place.addView(text("CURRENT PATH", 10, dim, bold = true).apply { letterSpacing = 0.08f })
    place.addView(text(title, 14, ink, bold = true).apply {
        typeface = monoTypeface
        setPadding(0, px(4), 0, px(10))
    })

    val actionChips = row()
    fun addChip(label: String, accentStyle: Boolean = false, action: () -> Unit) {
        val chip = text(label, 12, if (accentStyle) accent else ink, bold = true).apply {
            background = interactiveBackground(
                card(if (accentStyle) tint else surfaceElevated, 12, outlined = !accentStyle).apply {
                    if (accentStyle) setStroke(px(1), if (dark) accentBright else edge)
                },
                radius = 12
            )
            minHeight = px(48)
            minimumHeight = px(48)
            gravity = Gravity.CENTER
            setPadding(px(13), 0, px(13), 0)
            isClickable = true
            isFocusable = true
            contentDescription = label
            setOnClickListener { action() }
        }
        actionChips.addView(chip, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
            if (actionChips.childCount > 0) marginStart = px(8)
        })
    }
    if (current != TvPath.root) addChip("Up", accentStyle = true) {
        val parent = current.substringBeforeLast('/')
        if (folders.getOrNull(folders.lastIndex - 1) == parent) handleBackNavigation() else visit(parent)
    }
    addChip("Send Files", accentStyle = true) { show(Panel.SEND) }
    addChip("USB Drives", accentStyle = true) { show(Panel.USB_STORAGE) }
    addChip("New folder") { ask("Folder name") { name -> tvTask({ createFolder(current, name) }) { refresh() } } }
    addChip("Refresh", action = ::refresh)
    addChip("Storage Tools ▾") {
        choose("File & Storage Tools", listOf(
            "Subtitle & M3U Playlist Pusher" to { show(Panel.SUBTITLE_PLAYLIST_PUSHER) },
            "Direct TV-Side URL & APK Downloader" to { show(Panel.TV_DOWNLOADER) },
            "LAN Media Servers (SMB / NAS / Plex)" to { show(Panel.LAN_SERVERS) },
            "Instant Local Media Caster" to { show(Panel.MEDIA_CAST) },
            "Orphaned .APK & Junk Sweeper" to { show(Panel.JUNK_SWEEPER) },
            "Kodi / SmartTube / Jellyfin Cache Optimizer" to { show(Panel.MEDIA_CACHE_OPT) },
            "Internal & USB Storage Speed Benchmark" to { show(Panel.STORAGE_BENCHMARK) },
            "Go to folder path…" to { ask("TV folder", current) { selected -> visit(selected) } }
        ))
    }

    place.addView(HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(actionChips)
    }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
    content.addView(place, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(16) })

    val list = column()
    content.addView(list)
    floatingAction("Upload", Mark.UPLOAD) { uploadFiles() }
    val owner = content
    tvTask({ entries(current) }) { files ->
        if (content !== owner) return@tvTask
        if (files.isEmpty()) {
            list.addView(outlinedCard(field, radius = 16, stroke = 1).apply {
                addView(text("This folder is empty.", 14, muted))
            })
        }
        val directories = files.filter { it.folder && !it.link }
        if (directories.isNotEmpty()) {
            list.addView(sectionLabel("Folders (${directories.size})"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        }
        for (pair in directories.chunked(2)) {
            val line = row()
            pair.forEachIndexed { index, child ->
                val tile = column().apply {
                    contentDescription = "Open folder ${child.name}"
                    isClickable = true
                    isFocusable = true
                    background = interactiveBackground(card(field, corner, outlined = true), radius = corner)
                    setPadding(px(12), px(6), px(4), px(12))
                    setOnClickListener { visit(TvPath.child(current, child.name)) }
                }
                val icons = row()
                icons.addView(Glyph(this, Mark.FOLDER, orange, 24), LinearLayout.LayoutParams(px(28), px(28)))
                icons.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                icons.addView(fileMore(child.name) { fileOptions(current, child) }, LinearLayout.LayoutParams(px(48), px(48)))
                tile.addView(icons)
                tile.addView(text(child.name, 14, bold = true).apply {
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, 0, px(8), 0)
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    topMargin = px(2)
                })
                line.addView(tile, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                    if (index > 0) marginStart = px(10)
                })
            }
            if (pair.size == 1) line.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = px(10) })
            list.addView(line, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
        }
        val documents = files.filter { !it.folder || it.link }
        if (documents.isNotEmpty()) {
            list.addView(sectionLabel("Files (${documents.size})"),
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(4); bottomMargin = px(8) })
        }
        for (child in documents) {
            val ext = child.name.substringAfterLast('.', "").uppercase().take(4)
            val entry = row().apply {
                setPadding(px(12), px(4), px(4), px(4))
                minimumHeight = px(58)
                background = interactiveBackground(card(field, corner, outlined = true), radius = corner)
                isClickable = true
                isFocusable = true
                contentDescription = "File options for ${child.name}"
                setOnClickListener { fileOptions(current, child) }
            }
            entry.addView(Glyph(this, Mark.DOCUMENT, accent, 20), LinearLayout.LayoutParams(px(24), px(24)))
            val nameCol = column().apply {
                addView(text(child.name, 14, ink, bold = true).apply {
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                if (ext.isNotBlank() && ext.length <= 4) {
                    addView(text(if (child.link) "LINK · $ext" else "$ext file", 11, muted).apply {
                        typeface = monoTypeface
                        setPadding(0, px(2), 0, 0)
                    })
                }
            }
            entry.addView(nameCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(11) })
            entry.addView(fileMore(child.name) { fileOptions(current, child) }, LinearLayout.LayoutParams(px(48), px(48)))
            list.addView(entry, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
        }
    }
}

private fun BridgeActivity.fileMore(label: String, action: () -> Unit) = Glyph(this, Mark.MORE, muted, 18).apply {
    contentDescription = "Options for $label"
    background = RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 24))
    isClickable = true
    isFocusable = true
    setOnClickListener { action() }
}

private fun BridgeActivity.visit(input: String) {
    val path = runCatching { TvPath.folder(input) }.getOrElse { report(it.message.orEmpty(), NoticeTone.ERROR); return }
    if (path == folder) return
    tvTask({ entries(path) }) {
        folders.add(path)
        refresh()
    }
}

internal fun BridgeActivity.uploadFiles(target: String = folder) {
    chooseDocuments("*/*", true) { selected ->
        tvTask({
            selected.forEach { uri ->
                val (name, temporary) = stage(uri)
                try {
                    if (target == "/sdcard/Download") prepareDownloads()
                    upload(target, name, temporary)
                } finally { temporary.delete() }
            }
            selected.size
        }) {
            refresh()
            report("Uploaded $it item(s).", NoticeTone.SUCCESS)
        }
    }
}

private fun BridgeActivity.fileOptions(current: String, item: RemoteFile) {
    val actions = mutableListOf<Pair<String, () -> Unit>>()
    if (!item.folder && !item.link) actions += "Download" to {
        tvTask({
            val temp = File.createTempFile("download", ".part", cacheDir)
            try { download(current, item.name, temp); temp }
            catch (error: Exception) { temp.delete(); throw error }
        }) { saveDocument(it, item.name, "application/octet-stream") }
    }
    actions += "Rename" to {
        ask("New name", item.name) { name -> tvTask({ rename(current, item.name, name) }) { refresh() } }
    }
    actions += "Delete" to {
        confirm("Delete ${item.name}?", if (item.folder) "Only an empty folder can be removed." else "This removes the file from the TV.") {
            tvTask({ delete(current, item) }) { refresh() }
        }
    }
    choose(item.name, actions)
}

internal fun BridgeActivity.apps() {
    enablePullToRefresh {
        connection?.invalidatePackageCache()
        TvAppIconLoader.clearSessionFailures()
        refresh()
    }
    pageHeader("Apps", "Tap an app to inspect, disable, export APK, or pin to Remote")

    // Quick-access A4 pill strip (full-width balanced row; pull down anywhere to refresh)
    val compactStrip = resources.configuration.screenWidthDp < 430
    val stripGap = if (compactStrip) px(6) else px(8)
    val chipPadH = if (compactStrip) px(5) else px(8)
    val chipIconSize = if (compactStrip) px(14) else px(16)
    val chipIconGap = if (compactStrip) px(3) else px(5)
    val chipTextSp = if (compactStrip) 11f else 12f
    val quickStrip = row()
    data class QuickActionPill(val label: String, val icon: Mark, val weight: Float, val onTap: () -> Unit)
    val quickItems = if (isLiteMode()) {
        listOf(
            QuickActionPill("1-Click Install", Mark.DOWNLOAD, 1.0f) { show(Panel.INSTALL) },
            QuickActionPill("File Manager", Mark.FOLDER, 1.0f) { show(Panel.FILES) }
        )
    } else {
        listOf(
            QuickActionPill("1-Click Install", Mark.DOWNLOAD, 1.08f) { show(Panel.INSTALL) },
            QuickActionPill("File Manager", Mark.FOLDER, 1.04f) { show(Panel.FILES) },
            QuickActionPill("App Tools ▾", Mark.TUNE, 0.94f) {
                choose("App & Sideloading Tools", listOf(
                    "Send APK / Files to TV" to { show(Panel.SEND) },
                    "Direct TV-Side URL & APK Downloader" to { show(Panel.TV_DOWNLOADER) },
                    "TV APK Extractor & Backup" to { show(Panel.APK_EXTRACTOR) },
                    "App Config & Profile Migrator" to { show(Panel.APP_MIGRATOR) },
                    "Play Store Auto-Update Blocker" to { show(Panel.AUTO_UPDATE_GUARD) },
                    "App Crash Loop Rescue Doctor" to { show(Panel.CRASH_DOCTOR) },
                    "Sideloaded App Force-Landscape (16:9)" to { showForceLandscapeRotatorSheet() },
                    "Installed App Permission Matrix" to { show(Panel.PERMISSION_MATRIX) },
                    "Auto-Start & Boot Manager" to { show(Panel.BOOT_MANAGER) },
                    "Per-App Doze & Standby Keep-Alive" to { show(Panel.DOZE_WHITELIST) },
                    "Adoptable Storage & Move Apps to USB" to { show(Panel.ADOPTABLE_STORAGE) },
                    "Split-Screen & Multi-Window Mode" to { show(Panel.MULTI_WINDOW) },
                    "Picture-in-Picture (PiP) Enabler" to { show(Panel.PIP_ENABLER) },
                    "App Freeze / Kids Mode" to { show(Panel.KIDS_MODE) },
                    "App Usage & Screen Time Charts" to { show(Panel.USAGE) }
                ))
            }
        )
    }
    quickItems.forEachIndexed { idx, item ->
        val isAccent = idx == 0
        val chip = row().apply {
            gravity = Gravity.CENTER
            background = interactiveBackground(
                card(if (isAccent) tint else field, 14, outlined = !isAccent).apply {
                    if (isAccent) setStroke(px(1), if (dark) accentBright else edge)
                },
                radius = 14
            )
            minimumHeight = px(48)
            setPadding(chipPadH, 0, chipPadH, 0)
            isClickable = true
            isFocusable = true
            contentDescription = item.label
            addView(
                Glyph(this@apps, item.icon, if (isAccent) accent else muted, if (compactStrip) 15 else 16),
                LinearLayout.LayoutParams(chipIconSize, chipIconSize).apply { marginEnd = chipIconGap }
            )
            addView(text(item.label, 12, if (isAccent) accent else ink, bold = true).apply {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, chipTextSp)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            setOnClickListener { item.onTap() }
        }
        quickStrip.addView(chip, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, item.weight).apply {
            if (idx > 0) marginStart = stripGap
        })
    }
    content.addView(quickStrip, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(10)
    })

    val query = input("Search apps or package name").apply {
        setSingleLine()
        setText(appsSearchQuery)
        setSelection(text.length)
        backgroundTintList = null
        background = card(field, 14, outlined = true)
        setPadding(px(14), px(12), px(14), px(12))
    }
    val categoryRow = row()
    val categoryScroll = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        addView(categoryRow)
    }

    val countLabel = text("", 12, dim, bold = true).apply {
        letterSpacing = 0.07f
    }
    val selectModeBtn = textButton("Select") {}.apply {
        textSize = 12f
        minHeight = px(48)
        minimumHeight = px(48)
        setPadding(px(10), 0, px(10), 0)
    }
    val selectAllAppsBtn = textButton("Select All") {}.apply {
        textSize = 12f
        minHeight = px(48)
        minimumHeight = px(48)
        setPadding(px(10), 0, px(6), 0)
        visibility = View.GONE
    }
    val headerRow = row().apply {
        setPadding(0, px(4), 0, px(2))
        addView(countLabel, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        addView(selectAllAppsBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
        addView(selectModeBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    }

    val batchUninstallBtn = button("Select apps to uninstall", emphasis = true) {}.apply {
        contentDescription = "Uninstall Selected"
        visibility = View.GONE
    }

    val list = column()
    val modes = arrayOf("Installed", "Built-in", "Running")
    var activeMode = appsFilterTab.coerceIn(0, 2)
    var activeCategory = appsCategoryFilter
    var showAllEntries = false
    var selectionMode = false
    val selectedPackageIds = LinkedHashSet<String>()
    var installedApps = connection?.cachedInstalledPackages().orEmpty()
    var running = emptySet<String>()

    fun styleBatchUninstallButton(count: Int) {
        batchUninstallBtn.text = if (count > 0) "Uninstall Selected ($count)" else "Select apps above to uninstall"
        batchUninstallBtn.isEnabled = count > 0
        batchUninstallBtn.alpha = if (count > 0) 1f else 0.55f
        batchUninstallBtn.setTextColor(if (count > 0) dangerInk else muted)
        batchUninstallBtn.background = interactiveBackground(
            card(if (count > 0) dangerBg else field, 15, outlined = false).apply {
                setStroke(px(1), if (count > 0) rose else edge)
            },
            radius = 15
        )
    }

    lateinit var display: () -> Unit

    fun appsMatchingModeAndQuery(): List<InstalledPackage> {
        val pattern = query.text.toString().trim()
        val pendingIds = pendingBatchUninstall?.apps?.mapTo(HashSet()) { it.id }.orEmpty()
        return installedApps.asSequence().filter { item ->
            if (item.id in pendingIds) return@filter false
            val cat = categorizePackage(item.id, item.system)
            val matchesText = pattern.isEmpty() ||
                item.id.contains(pattern, true) ||
                displayName(item.id).contains(pattern, true) ||
                cat.label.contains(pattern, true)
            matchesText && when (activeMode) {
                0 -> !item.system
                1 -> item.system
                else -> item.id in running
            }
        }.toList()
    }

    fun currentMatchingApps(): List<InstalledPackage> {
        val base = appsMatchingModeAndQuery()
        return if (activeCategory == AppCategory.ALL) {
            base
        } else {
            base.filter { categorizePackage(it.id, it.system) == activeCategory }
        }
    }

    fun renderCategoryChips(baseList: List<InstalledPackage>) {
        categoryRow.removeAllViews()
        val countsByCat = baseList.groupingBy { categorizePackage(it.id, it.system) }.eachCount()
        AppCategory.entries.forEachIndexed { idx, cat ->
            val count = if (cat == AppCategory.ALL) baseList.size else (countsByCat[cat] ?: 0)
            val activeCat = activeCategory == cat
            val chipLabel = if (installedApps.isNotEmpty()) "${cat.label} ($count)" else cat.label
            val chip = text(chipLabel, 12, if (activeCat) Color.WHITE else ink, bold = true).apply {
                background = interactiveBackground(
                    if (activeCat) {
                        card(accentPill, 12, outlined = false).apply {
                            if (dark) setStroke(px(1), accent)
                        }
                    } else {
                        card(field, 12, outlined = true)
                    },
                    focusFill = if (activeCat) accentPill else tint,
                    radius = 12
                )
                minHeight = px(40)
                minimumHeight = px(40)
                gravity = Gravity.CENTER
                setPadding(px(12), 0, px(12), 0)
                isClickable = true
                isFocusable = true
                isSelected = activeCat
                contentDescription = "Filter by ${cat.label}"
                setOnClickListener {
                    activeCategory = cat
                    appsCategoryFilter = cat
                    showAllEntries = false
                    display()
                }
            }
            categoryRow.addView(chip, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
                if (idx > 0) marginStart = px(7)
            })
        }
    }

    selectModeBtn.setOnClickListener {
        selectionMode = !selectionMode
        if (!selectionMode) selectedPackageIds.clear()
        display()
    }

    selectAllAppsBtn.setOnClickListener {
        val matchingUserIds = currentMatchingApps().filter { !it.system }.map { it.id }
        val allChecked = matchingUserIds.isNotEmpty() && matchingUserIds.all { it in selectedPackageIds }
        if (allChecked) {
            selectedPackageIds.removeAll(matchingUserIds.toSet())
        } else {
            selectedPackageIds.addAll(matchingUserIds)
        }
        display()
    }

    batchUninstallBtn.setOnClickListener {
        val userAppsById = installedApps.filter { !it.system }.associateBy { it.id }
        val chosen = selectedPackageIds.mapNotNull { userAppsById[it] }
        if (chosen.isEmpty()) return@setOnClickListener
        uninstallUserAppsBatch(chosen) {
            selectedPackageIds.clear()
            selectionMode = false
            refresh()
        }
    }

    display = {
        val pattern = query.text.toString().trim()
        appsSearchQuery = query.text.toString()
        list.removeAllViews()
        if (activeMode != 0) {
            selectionMode = false
            selectedPackageIds.clear()
        }
        val baseMatching = appsMatchingModeAndQuery()
        renderCategoryChips(baseMatching)
        val matching = if (activeCategory == AppCategory.ALL) {
            baseMatching
        } else {
            baseMatching.filter { categorizePackage(it.id, it.system) == activeCategory }
        }
        val userAppIds = installedApps.asSequence().filter { !it.system }.mapTo(HashSet()) { it.id }
        selectedPackageIds.retainAll(userAppIds)

        val selectedCount = selectedPackageIds.size
        val catPrefix = if (activeCategory == AppCategory.ALL) "" else "${activeCategory.badgeLabel.uppercase()} · "
        countLabel.text = when (activeMode) {
            0 -> if (selectionMode && selectedCount > 0) {
                "${catPrefix}APPS YOU INSTALLED ($selectedCount/${matching.size} SELECTED)"
            } else {
                "${catPrefix}APPS YOU INSTALLED (${matching.size})"
            }
            1 -> "${catPrefix}BUILT-IN TV APPS (${matching.size})"
            else -> "${catPrefix}RUNNING APPS (${matching.size})"
        }

        if (activeMode == 0) {
            selectModeBtn.visibility = View.VISIBLE
            selectModeBtn.text = if (selectionMode) "Cancel" else "Select"
            selectModeBtn.contentDescription = if (selectionMode) "Cancel selection" else "Select apps to uninstall"
            if (selectionMode) {
                val matchingIds = matching.map { it.id }
                val allMatchingSelected = matchingIds.isNotEmpty() && matchingIds.all { it in selectedPackageIds }
                selectAllAppsBtn.visibility = View.VISIBLE
                selectAllAppsBtn.text = if (allMatchingSelected) "Deselect All" else "Select All"
                selectAllAppsBtn.contentDescription = if (allMatchingSelected) "Deselect All" else "Select All"
                batchUninstallBtn.visibility = View.VISIBLE
                styleBatchUninstallButton(selectedCount)
            } else {
                selectAllAppsBtn.visibility = View.GONE
                batchUninstallBtn.visibility = View.GONE
            }
        } else {
            selectModeBtn.visibility = View.GONE
            selectAllAppsBtn.visibility = View.GONE
            batchUninstallBtn.visibility = View.GONE
        }

        if (matching.isEmpty()) {
            list.addView(outlinedCard(field, radius = 16, stroke = 1).apply {
                val emptyText = when {
                    pattern.isNotBlank() -> "No apps match \"$pattern\"."
                    activeCategory != AppCategory.ALL -> "No ${activeCategory.label.lowercase()} apps in this view."
                    else -> "No apps in this category."
                }
                addView(text(emptyText, 14, muted))
            })
        } else {
            val visible = if (showAllEntries || pattern.isNotBlank() || activeCategory != AppCategory.ALL || matching.size <= APPS_INITIAL_RENDER_LIMIT) {
                matching
            } else {
                matching.take(APPS_INITIAL_RENDER_LIMIT)
            }
            for (app in visible) {
                val status = if (!app.enabled) "Off" else if (app.id in running) "Running" else ""
                val nickname = displayName(app.id)
                val catBadge = categorizePackage(app.id, app.system).badgeLabel
                val detail = listOf(catBadge, app.id, status).filter(String::isNotEmpty).joinToString(" · ")
                val checked = selectionMode && !app.system && app.id in selectedPackageIds
                val rowBg = card(field, corner, outlined = false).apply {
                    setStroke(px(1), if (checked) accent else edge)
                }
                val entry = row().apply {
                    background = interactiveBackground(rowBg, radius = corner)
                    minimumHeight = px(64)
                    setPadding(px(12), px(10), px(12), px(10))
                    isFocusable = true
                    isClickable = true
                    contentDescription = if (selectionMode && !app.system) {
                        "$nickname, ${if (checked) "selected" else "not selected"}"
                    } else {
                        nickname
                    }
                    setOnClickListener {
                        if (selectionMode && !app.system) {
                            if (app.id in selectedPackageIds) selectedPackageIds.remove(app.id) else selectedPackageIds.add(app.id)
                            display()
                        } else {
                            packageOptions(app)
                        }
                    }
                    if (activeMode == 0 && !app.system) {
                        setOnLongClickListener {
                            if (!selectionMode) {
                                selectionMode = true
                                selectedPackageIds.add(app.id)
                                display()
                                true
                            } else false
                        }
                    }
                }
                if (selectionMode && !app.system) {
                    val checkbox = android.widget.FrameLayout(this).apply {
                        background = if (checked) {
                            card(accentStrong, 7, outlined = false).apply { setStroke(px(1), accent) }
                        } else {
                            card(Color.TRANSPARENT, 7, outlined = false).apply { setStroke(px(2), dim) }
                        }
                        if (checked) {
                            addView(
                                text("✓", 14, Color.WHITE, bold = true),
                                android.widget.FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.CENTER)
                            )
                        }
                    }
                    entry.addView(checkbox, LinearLayout.LayoutParams(px(24), px(24)).apply { marginEnd = px(11) })
                }
                entry.addView(appBadge(app.id), LinearLayout.LayoutParams(px(36), px(36)))
                val titleView = text(nickname, 15, bold = true).apply {
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                if (TvAppIconLoader.getCachedLabel(app.id) == null) {
                    titleView.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                        private var requested = false
                        override fun onViewAttachedToWindow(v: View) {
                            if (requested) return
                            requested = true
                            TvAppIconLoader.requestLabelFromTv(this@apps, app.id, v) { realLabel ->
                                titleView.text = realLabel
                                entry.contentDescription = if (selectionMode && !app.system) {
                                    "$realLabel, ${if (checked) "selected" else "not selected"}"
                                } else {
                                    realLabel
                                }
                            }
                        }
                        override fun onViewDetachedFromWindow(v: View) = Unit
                    })
                }
                val copy = column().apply {
                    addView(titleView)
                    addView(text(detail, 11, muted).apply {
                        typeface = monoTypeface
                        isSingleLine = true
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(0, px(3), 0, 0)
                    })
                }
                entry.addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginStart = px(12) })
                if (!selectionMode) {
                    entry.addView(text("›", 20, muted), LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginStart = px(6) })
                }
                list.addView(entry, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            }
            if (visible.size < matching.size) {
                list.addView(button("Show all ${matching.size} apps") {
                    showAllEntries = true
                    display()
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(4) })
            }
        }
    }

    val tabStrip = row().apply {
        background = card(field, 14, outlined = true)
        setPadding(px(4), px(4), px(4), px(4))
    }
    lateinit var styleTabs: () -> Unit
    val tabButtons = modes.mapIndexed { index, mode ->
        textButton(mode) {
            activeMode = index
            appsFilterTab = index
            showAllEntries = false
            styleTabs()
            display()
        }.apply {
            textSize = 13f
            minHeight = px(40)
            minimumHeight = px(40)
        }
    }
    styleTabs = {
        tabButtons.forEachIndexed { idx, btn ->
            val active = idx == activeMode
            btn.isSelected = active
            btn.background = if (active) {
                card(accentPill, 10, outlined = false).apply {
                    if (dark) setStroke(px(1), accent)
                }
            } else null
            btn.setTextColor(if (active) Color.WHITE else muted)
        }
    }
    tabButtons.forEach { tabStrip.addView(it, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f)) }
    styleTabs()
    content.addView(tabStrip, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
    content.addView(query, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
    content.addView(categoryScroll, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(2) })
    content.addView(headerRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
    content.addView(batchUninstallBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        bottomMargin = px(10)
    })
    content.addView(list)
    val owner = content
    display()
    val pendingSearchRender = Runnable { if (content === owner) display() }
    query.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
            query.removeCallbacks(pendingSearchRender)
            query.postDelayed(pendingSearchRender, 90L)
        }
        override fun afterTextChanged(s: Editable?) = Unit
    })
    tvTask({ installedAndRunning() }) { (all, current) ->
        if (content !== owner) return@tvTask
        installedApps = all
        running = current
        display()
    }
}

internal fun BridgeActivity.uninstallUserAppsBatch(
    appsToRemove: List<InstalledPackage>,
    onFinished: () -> Unit
) {
    val userApps = appsToRemove.filter { !it.system }
    if (userApps.isEmpty()) return
    val count = userApps.size
    val title = if (count == 1) "Uninstall ${displayName(userApps.first().id)}?" else "Uninstall $count selected apps?"
    val preview = userApps.take(12).joinToString("\n") { "• ${displayName(it.id)} (${it.id})" } +
        if (count > 12) "\n• …and ${count - 12} more" else ""
    confirm(
        title,
        "This removes the selected user-installed app(s) and their data from the TV (you will have ${BATCH_UNINSTALL_UNDO_SECONDS}s to Undo):\n\n$preview"
    ) {
        scheduleBatchUninstallWithUndo(userApps, onFinished)
    }
}

internal fun BridgeActivity.scheduleBatchUninstallWithUndo(
    userApps: List<InstalledPackage>,
    onFinished: () -> Unit
) {
    val filtered = userApps.filter { !it.system }
    if (filtered.isEmpty()) return
    undoUninstallJob?.cancel()
    undoUninstallJob = null
    pendingBatchUninstall = PendingBatchUninstall(
        apps = filtered,
        remainingSeconds = BATCH_UNINSTALL_UNDO_SECONDS,
        onFinished = onFinished
    )
    syncUndoToastBanner()
    onFinished()

    undoUninstallJob = launchSheetTask {
        for (sec in BATCH_UNINSTALL_UNDO_SECONDS downTo 1) {
            val active = pendingBatchUninstall ?: return@launchSheetTask
            pendingBatchUninstall = active.copy(remainingSeconds = sec)
            syncUndoToastBanner()
            delay(1000)
        }
        val toCommit = pendingBatchUninstall ?: return@launchSheetTask
        pendingBatchUninstall = null
        undoUninstallJob = null
        syncUndoToastBanner()
        commitBatchUninstallNow(toCommit.apps, toCommit.onFinished)
    }
}

internal fun BridgeActivity.undoPendingBatchUninstall() {
    val pending = pendingBatchUninstall ?: return
    undoUninstallJob?.cancel()
    undoUninstallJob = null
    pendingBatchUninstall = null
    syncUndoToastBanner()
    val count = pending.apps.size
    val names = pending.apps.take(3).joinToString(", ") { displayName(it.id) } +
        if (count > 3) " +${count - 3} more" else ""
    pending.onFinished()
    report("Undo complete · Kept $count app(s) ($names).", NoticeTone.SUCCESS)
}

internal fun BridgeActivity.commitBatchUninstallNow(
    userApps: List<InstalledPackage>,
    onFinished: () -> Unit
) {
    val count = userApps.size
    if (count == 0) return
    tvTask({
        val succeeded = mutableListOf<String>()
        val failed = mutableListOf<String>()
        for ((index, pkg) in userApps.withIndex()) {
            val id = packageId(pkg.id)
            val name = displayName(id)
            val step = index + 1
            runOnUiThread {
                report("Uninstalling $name ($step/$count)…", NoticeTone.WORKING)
            }
            if (protectForCleanup(id)) {
                failed += "$name: protected TV package"
                continue
            }
            val result = runCatching { command("pm uninstall --user 0 $id") }.getOrNull()
            if (result != null && result.status == 0 && result.text.lineSequence().any { it.trim() == "Success" }) {
                setPinned(this, id, false)
                succeeded += name
            } else {
                val reason = result?.text?.lineSequence()?.firstOrNull { it.isNotBlank() } ?: "rejected by TV"
                failed += "$name ($reason)"
            }
        }
        succeeded to failed
    }) { (succeeded, failed) ->
        onFinished()
        when {
            failed.isEmpty() -> report("Uninstalled ${succeeded.size} app(s): ${succeeded.joinToString(", ")}.", NoticeTone.SUCCESS)
            succeeded.isEmpty() -> report("Could not uninstall: ${failed.first()}", NoticeTone.ERROR)
            else -> report("Uninstalled ${succeeded.size}/$count app(s). Failed: ${failed.joinToString("; ")}", NoticeTone.INFO)
        }
    }
}

internal val KNOWN_TV_APP_NAMES = mapOf(
    "com.google.android.youtube.tv" to "YouTube",
    "com.google.android.youtube.tvmusic" to "YouTube Music",
    "com.google.android.youtube.tvkids" to "YouTube Kids",
    "com.netflix.ninja" to "Netflix",
    "com.netflix.mediaclient" to "Netflix",
    "com.amazon.amazonvideo.livingroom" to "Prime Video",
    "com.amazon.avod" to "Prime Video",
    "com.amazon.minitv.androidtv.app" to "Amazon miniTV",
    "com.disney.disneyplus" to "Disney+",
    "com.spotify.tv.android" to "Spotify",
    "com.plexapp.android" to "Plex",
    "org.xbmc.kodi" to "Kodi",
    "com.hbo.hbonow" to "Max",
    "com.wbd.stream" to "Max",
    "com.apple.atve.androidtv.appletv" to "Apple TV",
    "app.aura.home" to "Aura TV",
    "app.netmirror.newtv" to "NetMirror",
    "ar.tvplayer.tv" to "TiviMate",
    "com.community.mbox.tv" to "MovieBox",
    "com.cricfytv.sports" to "Cricfy TV",
    "com.cybercat.acbridge" to "AC Bridge",
    "com.esaba.downloader" to "Downloader",
    "com.aftvnews.downloader" to "Downloader",
    "com.ezviz.tv" to "EZVIZ",
    "com.finalwire.aida64" to "AIDA64",
    "com.google.android.apps.mediashell" to "Google Cast",
    "com.google.android.tvlauncher" to "Android TV Home",
    "com.google.android.apps.tv.launcherx" to "Google TV Home",
    "com.google.android.leanbacklauncher" to "Android TV Launcher",
    "com.google.android.katniss" to "Google Assistant",
    "com.google.android.backdrop" to "Ambient Mode",
    "com.android.vending" to "Google Play Store",
    "com.android.tv.settings" to "TV Settings",
    "com.liskovsoft.smarttubetv" to "SmartTube",
    "com.liskovsoft.smarttubetv.beta" to "SmartTube Beta",
    "com.teamsmart.videomanager.tv" to "SmartTube",
    "com.stremio.one" to "Stremio",
    "in.startv.hotstar" to "JioHotstar",
    "in.startv.hotstar.dplus" to "JioHotstar",
    "in.startv.hotstar.tv" to "JioHotstar",
    "com.jio.media.stb.ondemand" to "JioCinema",
    "com.jio.media.ondemand" to "JioCinema",
    "com.jiotv.tv" to "JioTV",
    "com.sonyliv" to "SonyLIV",
    "com.graymatrix.did" to "ZEE5",
    "tv.twitch.android.app" to "Twitch",
    "tv.twitch.android.viewer" to "Twitch",
    "com.hulu.livingroomplus" to "Hulu",
    "com.peacocktv.peacockandroid" to "Peacock",
    "com.crunchyroll.crunchyroid" to "Crunchyroll",
    "tv.emby.embyatv" to "Emby for Android TV",
    "com.lonelycatgames.xplore" to "X-plore File Manager",
    "com.cxinventor.file.explorer" to "Cx File Explorer",
    "com.yablio.sendfilestotv" to "Send Files to TV",
    "com.mxtech.videoplayer.ad" to "MX Player",
    "com.mxtech.videoplayer.pro" to "MX Player Pro",
    "com.wolf.firelauncher" to "Wolf Launcher",
    "ca.dstudio.atvlauncher" to "ATV Launcher",
    "ca.dstudio.atvlauncher.pro" to "ATV Launcher Pro",
    "com.nvidia.geforcenow" to "GeForce NOW",
    "com.valvesoftware.steamlink" to "Steam Link",
    "com.tailscale.ipn" to "Tailscale",
    "com.wireguard.android" to "WireGuard",
    "org.zwanoo.android.speedtest" to "Speedtest",
    "com.analiti.fastest.android" to "analiti Speed Test",
    "ru.andr7e.deviceinfohw" to "Device Info HW",
    "flar2.homebutton" to "Button Mapper"
)

private val PACKAGE_LEADING_TLDS = setOf(
    "com", "org", "net", "io", "app", "tv", "in", "de", "ru", "uk", "ar", "me",
    "co", "dev", "ch", "pl", "ca", "jp", "kr", "cn", "fr", "es", "it", "br", "eu"
)

private val PACKAGE_GENERIC_SUFFIXES = setOf(
    "tv", "androidtv", "atv", "newtv", "firetv", "app", "apps", "android",
    "leanback", "home", "client", "mobile", "main", "stb", "livingroom",
    "viewer", "ondemand", "stable", "beta", "release", "debug", "free",
    "lite", "pro", "plus", "sports", "one", "ui"
)

private val UPPERCASE_ACRONYMS = setOf(
    "tv", "hd", "uhd", "hdr", "iptv", "vpn", "dns", "usb", "hdmi", "adb", "apk", "lan", "smb", "ftp", "dlna", "ssh", "ip", "ai"
)

internal fun humanizePackageFallback(id: String): String {
    val parts = id.split('.').filter(String::isNotBlank).toMutableList()
    while (parts.size > 1 && parts.first().lowercase() in PACKAGE_LEADING_TLDS) {
        parts.removeAt(0)
    }
    while (parts.size > 1 && parts.last().lowercase() in PACKAGE_GENERIC_SUFFIXES) {
        parts.removeAt(parts.lastIndex)
    }
    val chosen = parts.lastOrNull().orEmpty()
    val withSpaces = chosen
        .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
        .replace('_', ' ')
        .replace('-', ' ')
        .trim()
    if (withSpaces.isBlank()) return id
    return withSpaces.split(Regex("\\s+")).joinToString(" ") { word ->
        val lowerWord = word.lowercase()
        when {
            lowerWord in UPPERCASE_ACRONYMS -> lowerWord.uppercase()
            word.all { it.isUpperCase() || it.isDigit() } && word.length >= 2 -> word
            else -> word.replaceFirstChar(Char::uppercase)
        }
    }
}

internal fun displayName(id: String): String {
    // 1. Authentic APK label extracted from the TV (or phone PackageManager) & cached
    TvAppIconLoader.getCachedLabel(id)?.let { return it }
    // 2. Curated exact Android TV app dictionary (instant before async APK extraction finishes)
    val lower = id.lowercase()
    KNOWN_TV_APP_NAMES[lower]?.let { return it }
    if (lower == "com.aura.tv" || lower == "com.aura.launcher" || lower == "com.cookedzera.auratv" || lower == "com.cookedzera.aura") {
        return "Aura TV"
    }
    // 3. Verified 1-Click release catalog
    ReleaseApp.entries.firstOrNull { it.packageName.equals(id, ignoreCase = true) }?.let { return it.title }
    // 4. Smart package-segment fallback
    return humanizePackageFallback(id)
}

internal fun BridgeActivity.permissionsForPackage(id: String) {
    val record = Regex("""^\s+([A-Za-z0-9_.]+): granted=(true|false).*""")
    tvTask({
        val dump = command("dumpsys package $id")
        val user = dump.text.substringAfter("User 0:", "").substringBefore("\n    User ")
        user.substringAfter("runtime permissions:", "").lineSequence().mapNotNull { line ->
            record.matchEntire(line)?.let { it.groupValues[1] to it.groupValues[2].toBoolean() }
        }.distinctBy { it.first }.toList()
    }) { permissions ->
        if (permissions.isEmpty()) return@tvTask report("The TV did not list runtime permissions for this app.", NoticeTone.INFO)
        choose("Runtime permissions", permissions.map { (permission, granted) ->
            val verb = if (granted) "revoke" else "grant"
            "${permission.substringAfterLast('.')} · ${if (granted) "Allowed" else "Denied"}" to {
                confirm("${verb.replaceFirstChar(Char::uppercase)} permission?", permission) {
                    tvTask({ command("pm $verb --user 0 $id ${shellText(permission)}") }) { commandStatus(it, "Permission updated.") }
                }
            }
        })
    }
}

internal fun BridgeActivity.exportApks(id: String) {
    tvTask({
        val parts = mutableListOf<Pair<String, File>>()
        var bundle: File? = null
        try {
            exportPackage(id) { name, write ->
                val output = File.createTempFile("export", ".apk", cacheDir)
                parts.add(name to output)
                write(output)
            }
            if (parts.size == 1) parts.removeAt(0).second to "$id.apk"
            else {
                val zip = File.createTempFile("export", ".zip", cacheDir)
                bundle = zip
                ZipOutputStream(zip.outputStream()).use { out ->
                    for ((name, file) in parts) {
                        out.putNextEntry(ZipEntry(name))
                        file.inputStream().use { it.copyTo(out) }
                        out.closeEntry()
                    }
                }
                zip to "$id.zip"
            }
        } catch (error: Exception) {
            bundle?.delete()
            throw error
        } finally {
            parts.forEach { it.second.delete() }
        }
    }) { (file, name) ->
        saveDocument(file, name, if (name.endsWith(".zip")) "application/zip" else "application/vnd.android.package-archive")
    }
}

internal fun BridgeActivity.installPage() {
    val owner = content
    pageHeader("Install Apps", "1-tap verified GitHub releases or sideload local APK / split APKs")

    fun pickApks() {
        chooseDocuments("*/*", true) { uris ->
            confirm("Install on TV?", "Send ${uris.size} selected package file(s) to the connected TV.") {
                tvTask({
                    val apks = mutableListOf<File>()
                    try {
                        for (uri in uris) {
                            val (name, file) = stage(uri)
                            apks.add(file)
                            require(name.endsWith(".apk", true)) { "Select APK files only." }
                        }
                        install(apks)
                    } finally {
                        apks.forEach(File::delete)
                    }
                }) { report("Installed on the TV.", NoticeTone.SUCCESS) }
            }
        }
    }
    floatingAction("Choose APKs", Mark.ADD, ::pickApks)

    val selectedReleases = LinkedHashSet<ReleaseApp>()
    val rowCards = mutableMapOf<ReleaseApp, LinearLayout>()
    val checkboxes = mutableMapOf<ReleaseApp, android.widget.FrameLayout>()
    val actionButtons = mutableMapOf<ReleaseApp, TextView>()
    val statusSubtitles = mutableMapOf<ReleaseApp, TextView>()
    val appStatusMap = mutableMapOf<ReleaseApp, AppInstallStatus>()

    val sectionTitle = text("1-CLICK VERIFIED TV APPS", 11, dim, bold = true).apply {
        letterSpacing = 0.08f
    }
    val selectAllBtn = textButton("Select All") {}.apply {
        textSize = 12f
        minHeight = px(48)
        minimumHeight = px(48)
        setPadding(px(12), 0, px(6), 0)
    }
    val headerRow = row().apply {
        addView(sectionTitle, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        addView(selectAllBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))
    }
    content.addView(headerRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

    val installSelectedBtn = button("Select apps above to install", emphasis = true) {}.apply {
        contentDescription = "Install Selected"
    }

    val catalogApps = visibleReleaseApps()

    fun updateSelectionUi() {
        val count = selectedReleases.size
        val allSelected = catalogApps.isNotEmpty() && count == catalogApps.size
        sectionTitle.text = if (count > 0) {
            "1-CLICK VERIFIED TV APPS ($count SELECTED)"
        } else {
            "1-CLICK VERIFIED TV APPS"
        }
        selectAllBtn.text = if (allSelected) "Deselect All" else "Select All"
        selectAllBtn.contentDescription = if (allSelected) "Deselect All" else "Select All"

        installSelectedBtn.text = if (count > 0) {
            "Install Selected ($count)"
        } else {
            "Select apps to batch install"
        }
        installSelectedBtn.isEnabled = count > 0
        installSelectedBtn.alpha = if (count > 0) 1f else 0.55f

        for (release in catalogApps) {
            val checked = release in selectedReleases
            val rowCard = rowCards[release]
            if (rowCard != null) {
                val rowBg = card(field, 18, outlined = false).apply {
                    setStroke(px(1), if (checked) accent else edge)
                }
                rowCard.background = interactiveBackground(rowBg, radius = 18)
                rowCard.contentDescription = "${release.title}, ${if (checked) "selected" else "not selected"}"
            }
            val box = checkboxes[release]
            if (box != null) {
                box.removeAllViews()
                box.background = if (checked) {
                    card(accentStrong, 7, outlined = false).apply { setStroke(px(1), accent) }
                } else {
                    card(Color.TRANSPARENT, 7, outlined = false).apply { setStroke(px(2), dim) }
                }
                if (checked) {
                    box.addView(
                        text("✓", 14, Color.WHITE, bold = true),
                        android.widget.FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.CENTER)
                    )
                }
            }
        }
    }

    selectAllBtn.setOnClickListener {
        if (selectedReleases.size == catalogApps.size) {
            selectedReleases.clear()
        } else {
            selectedReleases.addAll(catalogApps)
        }
        updateSelectionUi()
    }

    installSelectedBtn.setOnClickListener {
        val chosen = catalogApps.filter { it in selectedReleases }
        if (chosen.isEmpty()) return@setOnClickListener
        installOfficialReleasesBatch(chosen) {
            selectedReleases.clear()
            refresh()
        }
    }

    fun applyAppStatus(
        release: ReleaseApp,
        status: AppInstallStatus,
        installedVer: String? = null,
        remoteVer: String? = null
    ) {
        appStatusMap[release] = status
        val pill = actionButtons[release] ?: return
        val repoLine = statusSubtitles[release] ?: return
        when (status) {
            AppInstallStatus.NOT_INSTALLED -> {
                pill.text = "Install"
                pill.setTextColor(accent)
                pill.background = card(tint, 14, outlined = false).apply {
                    setStroke(px(1), if (dark) accentBright else edge)
                }
                pill.contentDescription = "Install ${release.title}"
                repoLine.text = release.repository
                repoLine.setTextColor(dim)
            }
            AppInstallStatus.INSTALLED -> {
                pill.text = "Installed"
                pill.setTextColor(successInk)
                pill.background = card(greenBg, 14, outlined = false).apply {
                    setStroke(px(1), greenStroke)
                }
                pill.contentDescription = "${release.title} Installed"
                val verLabel = if (!installedVer.isNullOrBlank()) " (v$installedVer)" else ""
                repoLine.text = "Installed$verLabel · ${release.repository}"
                repoLine.setTextColor(successInk)
            }
            AppInstallStatus.UPDATE_AVAILABLE -> {
                pill.text = "Update"
                pill.setTextColor(orange)
                pill.background = card(warningBg, 14, outlined = false).apply {
                    setStroke(px(1), orange)
                }
                pill.contentDescription = "Update ${release.title}"
                val verLabel = if (!remoteVer.isNullOrBlank()) " (v$remoteVer)" else ""
                repoLine.text = "Update available$verLabel · ${release.repository}"
                repoLine.setTextColor(orange)
            }
        }
    }

    for (release in catalogApps) {
        appStatusMap[release] = AppInstallStatus.NOT_INSTALLED
        val rowCard = row().apply {
            background = interactiveBackground(card(field, 18, outlined = true), radius = 18)
            setPadding(px(13), px(12), px(12), px(12))
            isClickable = true
            isFocusable = true
            contentDescription = "${release.title}, not selected"
        }
        rowCards[release] = rowCard

        val checkbox = android.widget.FrameLayout(this).apply {
            background = card(Color.TRANSPARENT, 7, outlined = false).apply { setStroke(px(2), dim) }
        }
        checkboxes[release] = checkbox
        rowCard.addView(checkbox, LinearLayout.LayoutParams(px(24), px(24)).apply { marginEnd = px(11) })

        rowCard.addView(appBadge(release.packageName), LinearLayout.LayoutParams(px(40), px(40)).apply { marginEnd = px(12) })
        val copy = column()
        copy.addView(text(release.title, 15, bold = true))
        copy.addView(text(release.summary, 12, muted).apply {
            setPadding(0, px(2), 0, 0)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        })
        val repoLine = text(release.repository, 11, dim).apply {
            typeface = monoTypeface
            setPadding(0, px(3), 0, 0)
            isSingleLine = true
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        copy.addView(repoLine)
        statusSubtitles[release] = repoLine
        rowCard.addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(10) })

        val triggerSingleInstall = {
            when (appStatusMap[release] ?: AppInstallStatus.NOT_INSTALLED) {
                AppInstallStatus.NOT_INSTALLED -> {
                    installOfficialRelease(release, actionVerb = "Install") {
                        report("Installed ${release.title}.", NoticeTone.SUCCESS)
                        refresh()
                    }
                }
                AppInstallStatus.UPDATE_AVAILABLE -> {
                    installOfficialRelease(release, actionVerb = "Update") {
                        report("Updated ${release.title}.", NoticeTone.SUCCESS)
                        refresh()
                    }
                }
                AppInstallStatus.INSTALLED -> {
                    choose(
                        "${release.title} is already installed",
                        listOf(
                            "Open on TV" to {
                                tvTask({ openApp(release.packageName) }) {
                                    report("Opened ${release.title} on TV.", NoticeTone.SUCCESS)
                                }
                            },
                            "Reinstall ${release.title}" to {
                                installOfficialRelease(release, actionVerb = "Reinstall") {
                                    report("Reinstalled ${release.title}.", NoticeTone.SUCCESS)
                                    refresh()
                                }
                            }
                        )
                    )
                }
            }
        }

        val pill = text("Install", 12, accent, bold = true).apply {
            background = card(tint, 14, outlined = false).apply {
                setStroke(px(1), if (dark) accentBright else edge)
            }
            minHeight = px(48)
            minimumHeight = px(48)
            gravity = Gravity.CENTER
            setPadding(px(15), 0, px(15), 0)
            isClickable = true
            isFocusable = true
            contentDescription = "Install ${release.title}"
            setOnClickListener { triggerSingleInstall() }
        }
        actionButtons[release] = pill
        rowCard.addView(pill, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP))

        rowCard.setOnClickListener {
            if (release in selectedReleases) selectedReleases.remove(release) else selectedReleases.add(release)
            updateSelectionUi()
        }
        content.addView(rowCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
    }

    updateSelectionUi()
    content.addView(installSelectedBtn, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
        topMargin = px(4)
        bottomMargin = px(12)
    })

    val autoUpdateGuardSubtitle = if (BuildConfig.IS_PLAY_BUILD) {
        "Stop Google Play from overwriting sideloaded Kodi, custom launchers or APKs"
    } else {
        "Stop Google Play from overwriting sideloaded Kodi, SmartTube or custom APKs"
    }
    addCollapsibleToolbox(
        content,
        "Advanced sideloading & APK tools",
        "TV-side URL downloader, version freeze, APK extractor & rotator",
        Mark.DOWNLOAD,
        columns = 1,
        Tile("Direct TV-Side URL & APK Downloader", Mark.DOWNLOAD, "Download APKs & media directly onto TV from URLs without double Wi-Fi hop") { show(Panel.TV_DOWNLOADER) },
        Tile("Play Store Auto-Update Blocker & Version Freeze", Mark.LOCK, autoUpdateGuardSubtitle) { show(Panel.AUTO_UPDATE_GUARD) },
        Tile("TV APK Extractor & Backup", Mark.DOWNLOAD, "Pull & share installed TV APKs or batch-zip backups") { show(Panel.APK_EXTRACTOR) },
        Tile("Sideloaded App Force-Landscape Rotator", Mark.DISPLAY, "Force portrait phone APKs into 16:9 widescreen landscape on TV") { showForceLandscapeRotatorSheet() }
    )

    // Check which 1-Click apps are installed and query their versions
    tvTask<Pair<Map<ReleaseApp, String>, Map<String, String>>>({
        val installedPkgs = installed().mapTo(HashSet()) { it.id.lowercase() }
        val resolvedMap = mutableMapOf<ReleaseApp, String>()
        for (release in catalogApps) {
            resolveInstalledReleasePackage(this@installPage, release, installedPkgs)?.let {
                resolvedMap[release] = it
            }
        }
        val versions = packageVersions(resolvedMap.values.toList())
        resolvedMap to versions
    }) { pair ->
        if (content !== owner) return@tvTask
        val resolvedMap: Map<ReleaseApp, String> = pair.first
        val versions: Map<String, String> = pair.second
        for (release in catalogApps) {
            val pkg = resolvedMap[release]
            if (pkg != null) {
                val installedVer: String? = versions[pkg]
                applyAppStatus(release, AppInstallStatus.INSTALLED, installedVer = installedVer)
            } else {
                applyAppStatus(release, AppInstallStatus.NOT_INSTALLED)
            }
        }

        // Asynchronously check if newer releases are available on GitHub
        launchSheetTask {
            for (release in catalogApps) {
                if (content !== owner) break
                val pkg = resolvedMap[release] ?: continue
                val installedVer: String? = versions[pkg]
                val remoteVer: String? = withContext(Dispatchers.IO) {
                    runCatching { releaseVersionFetcher(release) }.getOrNull()
                }
                if (content !== owner) break
                if (remoteVer != null && installedVer != null && isNewerVersion(remoteVer, installedVer)) {
                    applyAppStatus(release, AppInstallStatus.UPDATE_AVAILABLE, installedVer = installedVer, remoteVer = remoteVer)
                } else {
                    applyAppStatus(release, AppInstallStatus.INSTALLED, installedVer = installedVer)
                }
            }
        }
    }
}

internal fun BridgeActivity.installOfficialRelease(
    release: ReleaseApp,
    actionVerb: String = "Install",
    onInstalled: () -> Unit
) {
    if (release.isLauncherOrTheme()) {
        showPreInstallLauncherBackupSheet(release, actionVerb, onInstalled)
        return
    }
    confirm(
        "$actionVerb ${release.title}?",
        "Download the latest verified release from ${release.repository} and send it to the TV."
    ) {
        tvTask({
            val abis = command("getprop ro.product.cpu.abilist").text
                .split(',').map(String::trim).filter(String::isNotEmpty)
            val file = downloadOfficialRelease(this@installOfficialRelease, release, abis)
            try { install(listOf(file)) } finally { file.delete() }
        }) { onInstalled() }
    }
}

internal fun BridgeActivity.installOfficialReleasesBatch(
    releases: List<ReleaseApp>,
    onFinished: () -> Unit
) {
    if (releases.isEmpty()) return
    if (releases.size == 1) {
        val single = releases.first()
        installOfficialRelease(single, actionVerb = "Install") {
            report("Installed ${single.title}.", NoticeTone.SUCCESS)
            onFinished()
        }
        return
    }
    val hasLauncher = releases.any { it.isLauncherOrTheme() }
    val names = releases.joinToString("\n") { "• ${it.title} (${it.repository})" }
    val backupNote = if (hasLauncher) {
        "\n\nYour current TV launcher layout & settings will be backed up automatically before installing."
    } else ""
    confirm(
        "Install ${releases.size} selected apps?",
        "Download and install the latest verified GitHub releases onto the connected TV:\n\n$names$backupNote"
    ) {
        val tvSerial = connection?.serial.orEmpty()
        val remembered = preferences.getStringSet("disabled-home-launchers-$tvSerial", emptySet()).orEmpty()
        val currentTvName = tvTitle()
        tvTask({
            if (hasLauncher) {
                runCatching {
                    val (snapshot, png) = captureLauncherLayoutBackup(
                        tvName = currentTvName,
                        rememberedDisabled = remembered,
                        triggerReason = "Before batch launcher install",
                        capturePreviewPng = true
                    )
                    LauncherBackupStore.save(this@installOfficialReleasesBatch, snapshot, png)
                }
            }
            val abis = command("getprop ro.product.cpu.abilist").text
                .split(',').map(String::trim).filter(String::isNotEmpty)
            val succeeded = mutableListOf<String>()
            val failed = mutableListOf<String>()
            for ((index, release) in releases.withIndex()) {
                val step = index + 1
                runOnUiThread {
                    report("Installing ${release.title} ($step/${releases.size})…", NoticeTone.WORKING)
                }
                val file = runCatching {
                    downloadOfficialRelease(this@installOfficialReleasesBatch, release, abis)
                }.getOrElse { err ->
                    failed += "${release.title}: ${err.message ?: "download failed"}"
                    null
                } ?: continue
                try {
                    install(listOf(file))
                    succeeded += release.title
                } catch (err: Exception) {
                    failed += "${release.title}: ${err.message ?: "install failed"}"
                } finally {
                    file.delete()
                }
            }
            succeeded to failed
        }) { (succeeded, failed) ->
            when {
                failed.isEmpty() -> report("Installed ${succeeded.size} app(s): ${succeeded.joinToString(", ")}.", NoticeTone.SUCCESS)
                succeeded.isEmpty() -> report("Batch install failed: ${failed.first()}", NoticeTone.ERROR)
                else -> report("Installed ${succeeded.size}/${releases.size} app(s). Failed: ${failed.joinToString("; ")}", NoticeTone.INFO)
            }
            onFinished()
        }
    }
}

internal fun BridgeActivity.stage(uri: Uri): Pair<String, File> {
    val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { result ->
        if (result.moveToFirst()) result.getString(0) else null
    } ?: "file"
    val temp = File.createTempFile("document", ".data", cacheDir)
    try {
        val source = contentResolver.openInputStream(uri) ?: error("Could not read the selected file.")
        source.use { input -> temp.outputStream().use { input.copyTo(it) } }
        return name to temp
    } catch (error: Exception) {
        temp.delete()
        throw error
    }
}

internal fun BridgeActivity.choose(title: String, actions: List<Pair<String, () -> Unit>>) {
    showSheet(title) { popup, sheet ->
        val list = column()
        for ((index, entry) in actions.withIndex()) {
            val (label, action) = entry
            val item = row().apply {
                minimumHeight = px(52)
                setPadding(px(16), px(12), px(16), px(12))
                background = interactiveBackground(card(field, corner, outlined = true), radius = corner)
                contentDescription = label
                isFocusable = true
                isClickable = true
                addView(text(label, 15, ink, bold = true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                addView(text("›", 21, muted), LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginStart = px(8) })
                setOnClickListener {
                    popup.dismiss()
                    action()
                }
            }
            list.addView(item, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                if (index < actions.lastIndex) bottomMargin = px(8)
            })
        }
        attachSheetBody(sheet, list)
    }
}

internal fun BridgeActivity.commandStatus(result: TerminalResult, message: String) {
    if (result.status == 0) report(message, NoticeTone.SUCCESS)
    else report(result.text.ifBlank { "The TV rejected this command." }, NoticeTone.ERROR)
}
