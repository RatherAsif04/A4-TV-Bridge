package dev.a4tvbridge.independent

import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h914dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@ConscryptMode(ConscryptMode.Mode.OFF)
class ReadmeScreenshotsGeneratorTest {

    private fun createMockTv(): TvConnection {
        var tick = 0
        return TvConnection.createForTest(
            address = TvAddress("192.168.1.131", 5555),
            model = "Xiaomi Mi Box S",
            androidVersion = "12",
            serial = "192.168.1.131:5555",
            manufacturer = "Xiaomi",
            brand = "Xiaomi",
            device = "oneday",
            board = "oneday"
        ) { cmd ->
            tick++
            when {
                cmd.contains("echo __cpu") -> {
                    val user = 12000 + tick * 140
                    val sys = 6000 + tick * 60
                    val idle = 90000 + tick * 1600
                    val rx = 48_000_000L + tick * 24_500L
                    val tx = 14_000_000L + tick * 12_200L
                    TerminalResult(
                        0,
                        """
                        __cpu
                        cpu  $user 500 $sys $idle 400 100 100 0 0 0
                        cpu0 ${user / 4} 100 ${sys / 4} ${idle / 4} 100 20 20 0 0 0
                        cpu1 ${user / 4} 100 ${sys / 4} ${idle / 4} 100 20 20 0 0 0
                        cpu2 ${user / 4} 100 ${sys / 4} ${idle / 4} 100 20 20 0 0 0
                        cpu3 ${user / 4} 100 ${sys / 4} ${idle / 4} 100 20 20 0 0 0
                        __memory
                        MemTotal:        2097152 kB
                        MemFree:          312000 kB
                        MemAvailable:     964689 kB
                        Buffers:           48000 kB
                        Cached:           580000 kB
                        SwapTotal:        524288 kB
                        SwapFree:         412000 kB
                        __disk
                        Filesystem     1024-blocks    Used Available Capacity Mounted on
                        /dev/block/dm-0   26528972 6186598  20342374      24% /data
                        __network
                        Inter-|   Receive                                                |  Transmit
                         face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed
                            lo: 12000 100 0 0 0 0 0 0 12000 100 0 0 0 0 0 0
                         wlan0: $rx 42000 0 0 0 0 0 0 $tx 18000 0 0 0 0 0 0
                        __uptime
                        84210.45 210400.12
                        __end
                        """.trimIndent()
                    )
                }
                cmd.contains("echo __media") -> TerminalResult(
                    0,
                    """
                    __media
                    package=com.liskovsoft.smarttubetv.beta
                    active=true
                    state=PlaybackState {state=3, position=142000}
                    metadata: size=4, description=4K HDR Dolby Vision Nature Showcase, SmartTube
                    __volume
                    volume is 7 in range [0..25]
                    STREAM_MUSIC:
                       Muted: false
                       Min: 0
                       Max: 25
                       Current: 2 (speaker): 7, 40000000 (default): 7
                    """.trimIndent()
                )
                cmd.contains("echo __bt_bonded") -> TerminalResult(
                    0,
                    """
                    __bt_bonded
                    Bonded devices:
                      AA:BB:CC:11:22:33 [LE] Xiaomi Voice Remote (connected)
                      DD:EE:FF:44:55:66 [BR/EDR] Sony WH-1000XM5 (connected)
                      77:88:99:AA:BB:CC [BR/EDR] Xbox Wireless Controller
                    __bt_conn
                      AA:BB:CC:11:22:33 (connected)
                      DD:EE:FF:44:55:66 (connected)
                    __audio_music
                    STREAM_MUSIC:
                       Muted: false
                       Max: 25
                       Devices: bt_a2dp
                    __audio_out
                    Devices: bt_a2dp
                    AUDIO_DEVICE_OUT_BLUETOOTH_A2DP
                    """.trimIndent()
                )
                cmd.contains("pm list packages --user 0 -s") -> TerminalResult(
                    0,
                    """
                    package:android
                    package:com.android.systemui
                    package:com.android.settings
                    package:com.android.tv.settings
                    package:com.android.bluetooth
                    package:com.google.android.tvlauncher
                    package:com.google.android.apps.tv.launcherx
                    package:com.miui.tv.analytics
                    package:com.google.android.feedback
                    package:com.xiaomi.mitv.shop
                    package:com.xiaomi.mitv.upgrade
                    package:com.miui.tv.advertising
                    """.trimIndent()
                )
                cmd.contains("pm list packages --user 0 -d") -> TerminalResult(
                    0,
                    ""
                )
                cmd.contains("pm list packages --user 0") || cmd.contains("pm list packages -e --user 0") -> TerminalResult(
                    0,
                    """
                    package:android
                    package:com.android.systemui
                    package:com.android.settings
                    package:com.android.tv.settings
                    package:com.android.bluetooth
                    package:com.google.android.tvlauncher
                    package:com.google.android.apps.tv.launcherx
                    package:com.miui.tv.analytics
                    package:com.google.android.feedback
                    package:com.xiaomi.mitv.shop
                    package:com.xiaomi.mitv.upgrade
                    package:com.miui.tv.advertising
                    package:com.liskovsoft.smarttubetv.beta
                    package:org.jellyfin.androidtv
                    package:com.spocky.projengmenu
                    package:org.xbmc.kodi
                    package:org.videolan.vlc
                    package:com.limelight
                    package:com.edward.aerialviews
                    """.trimIndent()
                )
                cmd.contains("ps -A") -> TerminalResult(
                    0,
                    """
                    com.android.systemui
                    com.google.android.tvlauncher
                    com.liskovsoft.smarttubetv.beta
                    org.jellyfin.androidtv
                    com.android.bluetooth
                    """.trimIndent()
                )
                cmd.contains("query-activities") && cmd.contains("android.intent.category.HOME") -> TerminalResult(
                    0,
                    """
                    com.spocky.projengmenu/.ui.home.MainActivity
                    com.google.android.tvlauncher/.MainActivity
                    com.google.android.apps.tv.launcherx/.home.HomeActivity
                    """.trimIndent()
                )
                cmd.contains("resolve-activity") && cmd.contains("android.intent.category.HOME") -> TerminalResult(
                    0,
                    "com.spocky.projengmenu/.ui.home.MainActivity"
                )
                cmd.contains("window_animation_scale") -> TerminalResult(0, "0.5")
                cmd.contains("transition_animation_scale") -> TerminalResult(0, "0.5")
                cmd.contains("animator_duration_scale") -> TerminalResult(0, "0.5")
                cmd.contains("private_dns_mode") -> TerminalResult(0, "hostname")
                cmd.contains("private_dns_specifier") -> TerminalResult(0, "dns.adguard-dns.com")
                cmd.contains("ro.adb.secure") -> TerminalResult(0, "1")
                cmd.contains("__pkg:") -> TerminalResult(
                    0,
                    """
                    __pkg:com.liskovsoft.smarttubetv.beta
                    versionName=24.50
                    __pkg:com.spocky.projengmenu
                    versionName=4.54
                    __pkg:org.jellyfin.androidtv
                    versionName=0.17.6
                    """.trimIndent()
                )
                else -> TerminalResult(0, "")
            }
        }
    }

    private fun flatten(node: View): Sequence<View> = sequence {
        yield(node)
        if (node is ViewGroup) {
            for (index in 0 until node.childCount) yieldAll(flatten(node.getChildAt(index)))
        }
    }

    private fun hideVersionStrings(root: View) {
        val ver = "v${BuildConfig.VERSION_NAME}"
        for (v in flatten(root)) {
            if (v is TextView) {
                val txt = v.text?.toString().orEmpty()
                if (txt == ver) {
                    v.visibility = View.GONE
                } else if (txt.contains(" · $ver")) {
                    v.text = txt.replace(" · $ver", "")
                }
            }
        }
    }

    private fun renderToJpg(app: BridgeActivity, dialog: Dialog? = null, outFile: File) {
        val width = 1080
        val height = 2400
        val decor = app.window.decorView
        val root = (decor as? ViewGroup)?.getChildAt(0) ?: decor
        val statusBarH = app.px(28)
        val navBarH = app.px(14)
        val sidePad = app.px(18)
        decor.setPadding(0, 0, 0, 0)
        root.setPadding(sidePad, statusBarH + app.px(10), sidePad, navBarH)

        hideVersionStrings(decor)

        val wSpec = View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY)
        val hSpec = View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY)
        decor.measure(wSpec, hSpec)
        decor.layout(0, 0, width, height)

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(app.surface)
        decor.draw(canvas)

        if (dialog != null && dialog.isShowing) {
            val scrimPaint = Paint().apply { color = Color.argb(150, 0, 0, 0) }
            canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)

            val dDecor = dialog.window!!.decorView
            hideVersionStrings(dDecor)
            dDecor.measure(
                View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(height - statusBarH, View.MeasureSpec.AT_MOST)
            )
            val dh = dDecor.measuredHeight.coerceAtMost(height - statusBarH)
            dDecor.layout(0, 0, width, dh)
            canvas.save()
            canvas.translate(0f, (height - dh).toFloat())
            dDecor.draw(canvas)
            canvas.restore()
        }

        drawStatusBar(canvas, width, statusBarH, app.dark)

        outFile.parentFile?.mkdirs()
        FileOutputStream(outFile).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 92, fos)
        }
    }

    private fun drawStatusBar(canvas: Canvas, width: Int, statusBarH: Int, dark: Boolean) {
        val fg = if (dark) Color.parseColor("#E2E8F0") else Color.parseColor("#0F172A")
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fg
            textSize = 33f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
        val cy = statusBarH * 0.70f
        canvas.drawText("9:41", 52f, cy, textPaint)

        val batteryRect = RectF(width - 130f, cy - 23f, width - 54f, cy + 4f)
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fg
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }
        canvas.drawRoundRect(batteryRect, 8f, 8f, strokePaint)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fg
            style = Paint.Style.FILL
        }
        canvas.drawRoundRect(
            RectF(batteryRect.left + 5f, batteryRect.top + 5f, batteryRect.right - 12f, batteryRect.bottom - 5f),
            4f,
            4f,
            fillPaint
        )
        canvas.drawText("5G", width - 200f, cy - 1f, textPaint.apply { textSize = 27f })
    }

    @Test
    fun generateAllCurrentAppScreenshots() {
        val rootDir = File(System.getProperty("user.dir") ?: ".").let {
            if (it.name == "app") it.parentFile else it
        }
        val outDir = File(rootDir, "docs/screenshots")
        File(outDir, "preview-01.jpg").delete()
        File(outDir, "preview-02.jpg").delete()

        val controller = Robolectric.buildActivity(BridgeActivity::class.java)
        val app = controller.get()
        app.updateFetcher = { null }
        app.releaseVersionFetcher = { release ->
            when (release) {
                ReleaseApp.SMART_TUBE -> "24.50"
                ReleaseApp.PROJECTIVY -> "4.55"
                ReleaseApp.JELLYFIN -> "0.17.6"
                ReleaseApp.AERIAL -> "1.7.0"
                ReleaseApp.MOONLIGHT -> "12.1"
                ReleaseApp.NOVA_PLAYER -> "6.2.80"
                ReleaseApp.VLC -> "3.6.5"
                ReleaseApp.KODI -> "21.1"
                ReleaseApp.FLAUNCHER -> "0.18.0"
                ReleaseApp.TUBULAR -> "0.27.2"
                ReleaseApp.LOCALSEND -> "1.17.0"
            }
        }
        app.getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE)
            .edit().putString("theme", "DARK").commit()
        controller.setup()

        val tv = createMockTv()
        app.preferences.edit()
            .putString("tv-title-${tv.serial}", "Living Room TV")
            .putStringSet("fav_feature_ids", linkedSetOf("tool_remote", "tool_cleanup"))
            .commit()
        app.replaceConnection(tv)

        // 01. Dashboard (Dark Mode)
        app.show(Panel.DASHBOARD, rememberPage = false)
        ShadowLooper.idleMainLooper()
        Thread.sleep(60)
        ShadowLooper.idleMainLooper()
        renderToJpg(app, null, File(outDir, "01-dashboard-dark.jpg"))

        // 02. Adaptive Remote Control (Dark Mode)
        app.show(Panel.REMOTE, rememberPage = false)
        ShadowLooper.idleMainLooper()
        renderToJpg(app, null, File(outDir, "02-control-remote.jpg"))

        // 12. Air Mouse & Virtual Touchpad Sheet (over Remote Control)
        app.showAirMouseSheet()
        ShadowLooper.idleMainLooper()
        val airMouseDialog = ShadowDialog.getLatestDialog()
        renderToJpg(app, airMouseDialog, File(outDir, "12-air-mouse-touchpad.jpg"))
        airMouseDialog?.dismiss()

        // 03. Apps Manager (Light Mode)
        app.getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE)
            .edit().putString("theme", "LIGHT").commit()
        app.show(Panel.APPS, rememberPage = false)
        ShadowLooper.idleMainLooper()
        renderToJpg(app, null, File(outDir, "03-apps-manager-light.jpg"))

        // Switch back to Dark Mode for remaining screens
        app.getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE)
            .edit().putString("theme", "DARK").commit()
        app.show(Panel.APPS, rememberPage = false)
        ShadowLooper.idleMainLooper()

        // 04. Screen Record Studio Sheet (Dark Mode)
        app.openScreenRecordSettings()
        ShadowLooper.idleMainLooper()
        val recordDialog = ShadowDialog.getLatestDialog()
        renderToJpg(app, recordDialog, File(outDir, "04-screen-record-dark.jpg"))
        recordDialog?.dismiss()

        // 05. Clean Up TV (518 CleanYourTV Lists)
        app.show(Panel.CLEAN, rememberPage = false)
        ShadowLooper.idleMainLooper()
        renderToJpg(app, null, File(outDir, "05-cleanup-tv.jpg"))

        // 06. Device Info (Live Telemetry & Connected Devices)
        app.show(Panel.INFO, rememberPage = false)
        ShadowLooper.idleMainLooper()
        Thread.sleep(60)
        ShadowLooper.idleMainLooper()
        renderToJpg(app, null, File(outDir, "06-device-info.jpg"))

        // 07. Check my TV
        app.show(Panel.CHECK, rememberPage = false)
        ShadowLooper.idleMainLooper()
        renderToJpg(app, null, File(outDir, "07-check-my-tv.jpg"))

        // 08. Home & Themes
        app.show(Panel.HOME, rememberPage = false)
        ShadowLooper.idleMainLooper()
        renderToJpg(app, null, File(outDir, "08-home-themes.jpg"))

        // 09. 1-Click Verified App Installer
        app.show(Panel.INSTALL, rememberPage = false)
        ShadowLooper.idleMainLooper()
        renderToJpg(app, null, File(outDir, "09-install-apps.jpg"))

        // 10. ADB Shell / Terminal & Logcat Inspector
        app.show(Panel.SHELL, rememberPage = false)
        ShadowLooper.idleMainLooper()
        renderToJpg(app, null, File(outDir, "10-adb-shell.jpg"))

        // 11. TV Care & Specialized Toolboxes
        app.show(Panel.CARE, rememberPage = false)
        ShadowLooper.idleMainLooper()
        renderToJpg(app, null, File(outDir, "11-tv-care-toolbox.jpg"))
    }
}
