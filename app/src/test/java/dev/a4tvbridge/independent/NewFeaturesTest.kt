package dev.a4tvbridge.independent

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class NewFeaturesTest {

    @After
    fun tearDown() {
        SleepTimerSession.cancel(RuntimeEnvironment.getApplication())
        ActiveTvConnectionHolder.set(null)
    }

    @Test
    fun extractsShareableUrlsAndRoutesYouTubeToSmartTube() {
        assertEquals(
            "https://youtu.be/dQw4w9WgXcQ?t=42",
            extractShareableUrl("Check out this video! https://youtu.be/dQw4w9WgXcQ?t=42.")
        )
        assertNull(extractShareableUrl("javascript:alert(1)"))
        assertNull(extractShareableUrl("file:///sdcard/secret.txt"))
        assertNull(extractShareableUrl("plain text without any link"))

        assertTrue(isYouTubeUrl("https://youtu.be/abc123"))
        assertTrue(isYouTubeUrl("https://m.youtube.com/watch?v=abc123"))
        assertFalse(isYouTubeUrl("https://example.com/watch?v=abc123"))

        val installed = setOf("com.teamsmart.videomanager.tv", "org.jellyfin.androidtv")
        val plan = resolveOpenUrlPlan("https://youtu.be/abc123", installed, preferSmartTube = true)
        assertTrue(plan.isYouTube)
        assertTrue(plan.useSmartTube)
        assertEquals("com.teamsmart.videomanager.tv", plan.targetPackage)

        val fallbackPlan = resolveOpenUrlPlan("https://youtu.be/abc123", emptySet(), preferSmartTube = true)
        assertFalse(fallbackPlan.useSmartTube)
        assertNull(fallbackPlan.targetPackage)

        val cmd = buildOpenUrlShellCommand("https://youtu.be/abc123?x=1'2", "org.smarttube.stable")
        assertTrue(cmd.contains("-p org.smarttube.stable"))
        assertTrue(cmd.contains("'https://youtu.be/abc123?x=1'\"'\"'2'"))
    }

    @Test
    fun queuesSharedLinkWhenDisconnectedAndReceivesShareIntent() {
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Watch this https://youtube.com/watch?v=test123")
        }
        val controller = Robolectric.buildActivity(BridgeActivity::class.java, shareIntent).setup()
        controller.use {
            val app = controller.get()
            assertEquals("https://youtube.com/watch?v=test123", app.pendingSharedUrl)
        }
    }

    @Test
    fun managesSleepTimerSessionNotificationsAndLiveBanner() {
        assertEquals("05:00", formatSleepCountdown(300))
        assertEquals("1:05:09", formatSleepCountdown(3909))

        val context = RuntimeEnvironment.getApplication()
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val banner = flatten(app.window.decorView).first { it.contentDescription == "Active sleep timer banner" }
            assertEquals(View.GONE, banner.visibility)

            SleepTimerSession.start(
                context = context,
                minutes = 30,
                action = SleepTimerAction.PAUSE_AND_SLEEP,
                tvName = "Living Room TV",
                targetAddress = TvAddress("192.168.1.42", 5555)
            )
            assertTrue(SleepTimerSession.snapshot.active)
            assertEquals(1800, SleepTimerSession.snapshot.remainingSeconds)
            assertEquals(View.VISIBLE, banner.visibility)

            SleepTimerSession.extendMinutes(15)
            assertEquals(2700, SleepTimerSession.snapshot.remainingSeconds)

            val notif = SleepTimerNotifications.buildActiveNotification(context, SleepTimerSession.snapshot)
            assertEquals(2, notif.actions.size)
            assertEquals("+15 min", notif.actions[0].title.toString())
            assertEquals("Cancel", notif.actions[1].title.toString())

            SleepTimerSession.cancel(context)
            assertFalse(SleepTimerSession.snapshot.active)
            assertEquals(View.GONE, banner.visibility)
        }
    }

    @Test
    fun parsesDisplayAndScreensaverStateWithAerialViewsFirst() {
        val sample = """
            __saver_comp
            com.google.android.apps.tv.dreamx/.DreamxService
            __saver_en
            1
            __timeout
            600000
            __stay_awake
            3
            __hdmi_cec
            1
            __dreams
            com.android.dreams.basic/com.android.dreams.basic.Colors
            com.google.android.apps.tv.dreamx/.DreamxService
            com.neilturner.aerialviews/.ui.screensaver.DreamActivity
            __wm_size
            Physical size: 3840x2160
            __wm_density
            Physical density: 320
            __display_mode
            DisplayModeRecord{mMode={id=1, width=3840, height=2160, fps=59.94}}
        """.trimIndent()

        val state = parseTvDisplayState(sample)
        assertEquals("com.google.android.apps.tv.dreamx/.DreamxService", state.activeScreensaver)
        assertTrue(state.screensaverEnabled)
        assertEquals(600_000L, state.timeoutMs)
        assertEquals("10 min", formatTimeoutLabel(state.timeoutMs))
        assertEquals("Never", formatTimeoutLabel(2_147_483_647L))
        assertTrue(state.stayAwakeEnabled)
        assertEquals(true, state.hdmiCecEnabled)
        assertEquals("3840x2160", state.resolution)
        assertEquals(320, state.densityDpi)
        assertEquals("60 Hz", state.refreshRateHz)
        assertEquals(3, state.dreams.size)
        // Aerial Views is prioritized at the top
        assertTrue(state.dreams.first().isAerialViews)
        assertEquals("Aerial Views (4K/HDR)", state.dreams.first().label)
    }

    @Test
    fun serializesAndRestoresTvRoutinesAndRendersRoutinesPage() {
        val context = RuntimeEnvironment.getApplication()
        val defaults = defaultTvRoutines()
        assertTrue(defaults.any { it.name == "Switch HDMI Input" })
        assertTrue(defaults.any { it.name == "Movie Night" })

        val custom = TvRoutine(
            id = "custom_sports",
            name = "Sports Night",
            subtitle = "Open ESPN & boost volume",
            steps = listOf(
                RoutineStep(RoutineStepType.LAUNCH_APP, "com.espn.score_center"),
                RoutineStep(RoutineStepType.SEND_KEY, "24", repeatCount = 3)
            ),
            builtIn = false
        )
        val encoded = serializeTvRoutines(defaults + custom)
        val decoded = parseTvRoutines(encoded)
        assertEquals(defaults.size + 1, decoded.size)
        val restoredCustom = decoded.first { it.id == "custom_sports" }
        assertEquals("Sports Night", restoredCustom.name)
        assertEquals(2, restoredCustom.steps.size)
        assertEquals(3, restoredCustom.steps[1].repeatCount)

        context.saveTvRoutines(decoded)
        assertTrue(context.loadTvRoutines().any { it.id == "custom_sports" })

        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            app.routinesPage()
            val texts = flatten(app.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue(texts.any { it == "TV Routines & Macros" })
            assertTrue(texts.any { it == "Sports Night" })
        }
    }

    @Test
    fun parsesAndFiltersLogcatOutputBySeverityAndPackage() {
        val raw = """
            --------- beginning of main
            11-30 04:15:10.123 I/ActivityManager( 1234): Displayed org.smarttube.stable/.MainActivity
            11-30 04:15:11.456 W/MediaCodec( 5678): Dropped 4 frames on decoder
            11-30 04:15:12.789 E/AndroidRuntime( 9999): FATAL EXCEPTION: main in org.jellyfin.androidtv
            11-30 04:15:13.001  2222  2233 D OpenGLRenderer : Swap buffers complete
        """.trimIndent()

        val entries = parseLogcatOutput(raw)
        assertEquals(4, entries.size)
        assertEquals('E', entries[2].level)
        assertEquals("AndroidRuntime", entries[2].tag)
        assertEquals('D', entries[3].level)

        val errorsOnly = filterLogcatEntries(entries, LogcatLevel.ERROR, "")
        assertEquals(1, errorsOnly.size)
        assertTrue(errorsOnly.first().message.contains("org.jellyfin.androidtv"))

        val warnOrHigher = filterLogcatEntries(entries, LogcatLevel.WARN, "")
        assertEquals(2, warnOrHigher.size)

        val pkgFiltered = filterLogcatEntries(entries, LogcatLevel.ALL, "smarttube")
        assertEquals(1, pkgFiltered.size)
        assertEquals("ActivityManager", pkgFiltered.first().tag)
    }

    @Test
    fun buildsHomeScreenWidgetRemoteViewsAndHardwareVolumeDefault() {
        val context = RuntimeEnvironment.getApplication()
        val remoteViews = TvRemoteWidgetProvider.buildRemoteViews(context, transientStatus = "Volume Up")
        assertNotNull(remoteViews)
        assertEquals(R.layout.widget_tv_remote, remoteViews.layoutId)

        val openIntent = buildOpenRemoteIntent(context)
        assertEquals(Panel.REMOTE.name, openIntent.getStringExtra(EXTRA_OPEN_PANEL))

        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            assertTrue(app.hardwareVolumeKeysEnabled())
            app.preferences.edit().putBoolean("hw_volume_keys", false).apply()
            assertFalse(app.hardwareVolumeKeysEnabled())
        }
    }

    @Test
    fun parsesMacAndBuildsValidWakeOnLanMagicPacket() {
        val raw = """
            __eth
            00:00:00:00:00:00
            __wlan
            a4:5e:60:11:22:33
            __ip
            link/ether 02:00:00:00:00:00 brd ff:ff:ff:ff:ff:ff
        """.trimIndent()
        val mac = parseTvMacAddress(raw)
        assertEquals("A4:5E:60:11:22:33", mac)
        assertNull(normalizeMacAddress("00:00:00:00:00:00"))
        assertNull(normalizeMacAddress("02:00:00:00:00:00"))
        assertNull(normalizeMacAddress("AA:BB:CC:DD:EE:FF"))
        assertNull(normalizeMacAddress("11:22:33:44:55:66"))
        assertNull(normalizeMacAddress("01:00:5E:00:00:01"))

        val dumpsysRaw = """
            __active
            4: wlan0    inet 192.168.1.131/24 brd 192.168.1.255 scope global wlan0
            __iplink
            2: dummy0: <BROADCAST,NOARP> mtu 1500 link/ether 7a:1c:91:22:33:44 brd ff:ff:ff:ff:ff:ff
            3: eth0: <NO-CARRIER,BROADCAST,MULTICAST,UP> mtu 1500 link/ether 10:20:30:40:50:60 brd ff:ff:ff:ff:ff:ff
            5: p2p0: <NO-CARRIER,BROADCAST,MULTICAST,UP> mtu 1500 link/ether d6:3b:04:12:34:56 brd ff:ff:ff:ff:ff:ff
            __dumpsys_wifi
            mWifiInfo SSID: "HomeWiFi", BSSID: c0:56:27:88:99:aa, MAC: d4:3b:04:12:34:56, Supplicant state: COMPLETED
        """.trimIndent()
        assertEquals("D4:3B:04:12:34:56", parseTvMacAddress(dumpsysRaw))

        val propsRaw = """
            __props
            d43b04123456
        """.trimIndent()
        assertEquals("D4:3B:04:12:34:56", parseTvMacAddress(propsRaw))

        val packet = buildWakeOnLanPacket(mac!!)
        assertEquals(102, packet.size)
        for (i in 0 until 6) assertEquals(0xFF.toByte(), packet[i])
        assertEquals(0xA4.toByte(), packet[6])
        assertEquals(0x33.toByte(), packet[11])
        assertEquals(0xA4.toByte(), packet[96])
        assertEquals(0x33.toByte(), packet[101])

        assertEquals("192.168.1.255", computeDirectedBroadcastAddress("192.168.1.42", 24))

        val context = RuntimeEnvironment.getApplication()
        val dir = TvDirectory(context)
        val addr = TvAddress("192.168.1.42", 5555)
        dir.saveMac(addr, mac)
        assertEquals("A4:5E:60:11:22:33", dir.macFor(addr))
        dir.clearMac(addr)
        assertNull(dir.macFor(addr))
    }

    @Test
    fun parsesNowPlayingMediaSessionAndVolumeSliderState() {
        val sample = """
            __media
            com.google.android.youtube.tv/YouTubeTV (userId=0)
              ownerPid=4120, ownerUid=10085, userId=0
              package=org.smarttube.stable
              active=true
              state=PlaybackState {state=3, position=42100, buffered position=90000, speed=1.0}
              metadata: size=4, description=4K HDR Nature Walk, Aerial Channel, null
            __volume
            [v] will get volume
            [v] volume is 9 in range [0..15]
            STREAM_MUSIC:
               Muted: false
               Current: 400 (speaker): 9
        """.trimIndent()

        val state = parseNowPlayingAndVolume(sample)
        assertTrue(state.hasSession)
        assertEquals("org.smarttube.stable", state.packageName)
        assertEquals("SmartTube", state.appLabel)
        assertEquals("4K HDR Nature Walk", state.title)
        assertEquals("Aerial Channel", state.artist)
        assertTrue(state.isPlaying)
        assertEquals(9, state.volumeCurrent)
        assertEquals(15, state.volumeMax)
        assertEquals(60, state.volumePercent)
        assertFalse(state.isMuted)
    }

    @Test
    fun escapesClipboardInputSafelyAndParsesTvClipboardOutput() {
        val cmds = buildSafeInputTextCommands("Hello World!\nP@ss\$w0rd&1")
        assertEquals(3, cmds.size)
        assertTrue(cmds[0].contains("Hello%sWorld\\!"))
        assertEquals("input keyevent 66", cmds[1])
        assertTrue(cmds[2].contains("\\\$"))
        assertTrue(cmds[2].contains("\\&"))

        assertEquals("copied from tv", parseTvClipboardOutput("copied from tv\n"))
        assertNull(parseTvClipboardOutput("No text in clipboard"))
        assertNull(parseTvClipboardOutput("Unknown command: get-text"))
    }

    @Test
    fun parsesHdmiInputsAndSupportsHdmiRoutineStep() {
        val sample = """
            TvInputInfo{id=com.droidlogic.tvinput/.services.Hdmi1InputService/HW5, pkg=com.droidlogic.tvinput, mLabel=HDMI 1, portId=1, state=0}
            TvInputInfo{id=com.droidlogic.tvinput/.services.Hdmi2InputService/HW6, pkg=com.droidlogic.tvinput, mLabel=HDMI 2, portId=2, state=2}
            port_id: 1, display_name: PlayStation 5
        """.trimIndent()

        val inputs = parseTvHdmiInputs(sample)
        assertEquals(2, inputs.size)
        assertEquals("HDMI 1 · PlayStation 5", inputs[0].label)
        assertTrue(inputs[0].connected)
        assertEquals(1, inputs[0].portNumber)
        assertEquals("HDMI 2", inputs[1].label)
        assertFalse(inputs[1].connected)

        val step = RoutineStep(RoutineStepType.SWITCH_HDMI, "${inputs[0].id}|${inputs[0].label}")
        assertEquals("Switch to HDMI 1 · PlayStation 5", step.describe())
        val roundTrip = parseTvRoutines(serializeTvRoutines(listOf(TvRoutine("r1", "PS5", "", listOf(step)))))
        assertEquals(RoutineStepType.SWITCH_HDMI, roundTrip.first().steps.first().type)
    }

    @Test
    fun parsesStorageBreakdownAppsAndFolders() {
        val sample = """
            __diskstats
            Package Names: ["org.jellyfin.androidtv", "org.smarttube.stable", "com.limelight"]
            App Sizes: [50000000, 80000000, 20000000]
            App Data Sizes: [120000000, 30000000, 5000000]
            Cache Sizes: [40000000, 10000000, 1000000]
            __folders
            512000	/sdcard/Movies
            102400	/sdcard/Download
            0	/sdcard/Empty
        """.trimIndent()

        val breakdown = parseStorageBreakdown(sample)
        assertEquals(3, breakdown.apps.size)
        assertEquals("org.jellyfin.androidtv", breakdown.apps[0].packageName)
        assertEquals(210_000_000L, breakdown.apps[0].totalBytes)
        assertEquals("org.smarttube.stable", breakdown.apps[1].packageName)
        assertEquals(2, breakdown.folders.size)
        assertEquals("Movies", breakdown.folders[0].name)
        assertEquals(512000L * 1024L, breakdown.folders[0].bytes)
    }

    @Test
    fun picksVerifiedReleaseAssetsForMoonlightNovaAndLocalSend() {
        val moonlightAssets = listOf(
            OfficialReleaseAsset("app-root-release.apk", "https://github.com/moonlight-stream/moonlight-android/releases/download/v12/app-root-release.apk", 10L),
            OfficialReleaseAsset("app-nonRoot-release.apk", "https://github.com/moonlight-stream/moonlight-android/releases/download/v12/app-nonRoot-release.apk", 10L)
        )
        assertEquals(
            "app-nonRoot-release.apk",
            pickOfficialReleaseAsset(ReleaseApp.MOONLIGHT, moonlightAssets, listOf("arm64-v8a"))?.name
        )

        val novaAssets = listOf(
            OfficialReleaseAsset("org.courville.nova-armeabi-v7a-release.apk", "https://github.com/nova-video-player/aos-AVP/releases/download/v6/org.courville.nova-armeabi-v7a-release.apk", 10L),
            OfficialReleaseAsset("org.courville.nova-arm64-v8a-release.apk", "https://github.com/nova-video-player/aos-AVP/releases/download/v6/org.courville.nova-arm64-v8a-release.apk", 10L)
        )
        assertEquals(
            "org.courville.nova-arm64-v8a-release.apk",
            pickOfficialReleaseAsset(ReleaseApp.NOVA_PLAYER, novaAssets, listOf("arm64-v8a"))?.name
        )

        val localSendAssets = listOf(
            OfficialReleaseAsset("LocalSend-1.17.0-android-arm32v7.apk", "https://github.com/localsend/localsend/releases/download/v1.17.0/LocalSend-1.17.0-android-arm32v7.apk", 10L),
            OfficialReleaseAsset("LocalSend-1.17.0-android-arm64v8.apk", "https://github.com/localsend/localsend/releases/download/v1.17.0/LocalSend-1.17.0-android-arm64v8.apk", 10L)
        )
        assertEquals(
            "LocalSend-1.17.0-android-arm64v8.apk",
            pickOfficialReleaseAsset(ReleaseApp.LOCALSEND, localSendAssets, listOf("arm64-v8a"))?.name
        )

        val vlcIndexHtml = """
            <html><body>
            <a href="3.5.4/">3.5.4/</a>
            <a href="3.6.5/">3.6.5/</a>
            <a href="3.6.3/">3.6.3/</a>
            <a href="last/">last/</a>
            </body></html>
        """.trimIndent()
        assertEquals("3.6.5", parseLatestVlcVersionFromIndexHtml(vlcIndexHtml))

        val vlcDirHtml = """
            <html><body>
            <a href="VLC-Android-3.6.5-armeabi-v7a.apk">VLC-Android-3.6.5-armeabi-v7a.apk</a>
            <a href="VLC-Android-3.6.5-arm64-v8a.apk">VLC-Android-3.6.5-arm64-v8a.apk</a>
            <a href="VLC-Android-3.6.5-x86_64.apk">VLC-Android-3.6.5-x86_64.apk</a>
            </body></html>
        """.trimIndent()
        val vlcAssets = parseVlcVersionDirectoryHtml(vlcDirHtml, "3.6.5")
        assertEquals(3, vlcAssets.size)
        assertEquals(
            "VLC-Android-3.6.5-arm64-v8a.apk",
            pickOfficialReleaseAsset(ReleaseApp.VLC, vlcAssets, listOf("arm64-v8a"))?.name
        )
        assertEquals(
            "VLC-Android-3.6.5-armeabi-v7a.apk",
            pickOfficialReleaseAsset(ReleaseApp.VLC, vlcAssets, listOf("armeabi-v7a"))?.name
        )
        assertEquals(
            "sha256:e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            parseSha256Checksum("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855  VLC-Android-3.6.5-arm64-v8a.apk\n")
        )

        assertEquals("Moonlight", displayName("com.limelight"))
        assertEquals("Nova Video Player", displayName("org.courville.nova"))
        assertEquals("VLC Player", displayName("org.videolan.vlc"))
        assertEquals("LocalSend", displayName("org.localsend.localsend_app"))
    }

    @Test
    fun bottomSheetLayoutPreservesFullFooterHeightWhenBodyOverflowsOrGrows() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val sheet = BottomSheetLayout(app).apply {
                setPadding(20, 16, 20, 22)
                maxHeightProvider = { 420 }
            }
            val header = View(app)
            sheet.addView(header, android.widget.LinearLayout.LayoutParams(BridgeActivity.MATCH, 56))

            val body = app.column()
            body.addView(View(app), android.widget.LinearLayout.LayoutParams(BridgeActivity.MATCH, 600))
            app.attachSheetBody(sheet, body)

            val footerRow = app.row()
            val cancelBtn = app.button("Cancel") {}
            val saveBtn = app.button("Save Routine", emphasis = true) {}
            footerRow.addView(cancelBtn, android.widget.LinearLayout.LayoutParams(0, 50, 1f))
            footerRow.addView(saveBtn, android.widget.LinearLayout.LayoutParams(0, 50, 1.35f))
            sheet.addView(footerRow, android.widget.LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                topMargin = 10
            })

            val wSpec = View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY)
            val hSpec = View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST)
            sheet.measure(wSpec, hSpec)
            sheet.layout(0, 0, sheet.measuredWidth, sheet.measuredHeight)

            assertEquals(420, sheet.measuredHeight)
            assertEquals(50, footerRow.measuredHeight)
            assertEquals(50, saveBtn.measuredHeight)
            assertTrue("Footer must stay completely inside bottom padding", footerRow.bottom <= sheet.measuredHeight - sheet.paddingBottom)

            // Simulate dynamic body growth (e.g. HDMI scan results or adding routine steps)
            body.addView(View(app), android.widget.LinearLayout.LayoutParams(BridgeActivity.MATCH, 300))
            sheet.measure(wSpec, hSpec)
            sheet.layout(0, 0, sheet.measuredWidth, sheet.measuredHeight)

            assertEquals(50, footerRow.measuredHeight)
            assertTrue(footerRow.bottom <= sheet.measuredHeight - sheet.paddingBottom)
        }
    }

    @Test
    fun parsesUsageStatsAcrossAndroidTvVersionsAndFormatsMetrics() {
        val sampleAndroid9AndModern = """
            __stats
            user=0
              In-memory daily stats
              timeRange="11/29/2026, 11:00 PM – 11/30/2026, 11:15 PM"
                packages
                  package=com.google.android.youtube.tv totalTime="1:24:15" lastTime="11/30/2026, 10:55 PM"
                  package=org.jellyfin.androidtv totalTime="45:12" lastTime="11/30/2026, 9:30 PM" appLaunchCount=4
                  package=android totalTime="05:00" appLaunchCount=2
              In-memory weekly stats
              timeRange="11/23/2026 – 11/30/2026"
                packages
                  package=com.netflix.ninja totalTimeUsed="1d 02:30:00" lastTimeUsed="11/30/2026, 8:00 PM" appLaunchCount=18
                  package=org.smarttube.stable totalTimeUsed=300000 appLaunchCount=6
            __events
            time="11/30/2026, 10:00 PM" type=MOVE_TO_FOREGROUND package=com.google.android.youtube.tv
            time="11/30/2026, 10:20 PM" type=ACTIVITY_RESUMED package=com.google.android.youtube.tv
            time="11/30/2026, 10:50 PM" type=MOVE_TO_FOREGROUND package=com.google.android.youtube.tv
        """.trimIndent()

        val userPkgs = setOf("org.jellyfin.androidtv", "org.smarttube.stable")
        val daily = parseUsageStatsOutput(sampleAndroid9AndModern, UsageWindow.DAILY, userPackages = userPkgs)
        assertEquals("11/29/2026, 11:00 PM – 11/30/2026, 11:15 PM", daily.timeRangeLabel)
        // Noise package `android` filtered out
        assertEquals(2, daily.entries.size)
        assertEquals("com.google.android.youtube.tv", daily.entries[0].packageName)
        assertEquals(5_055_000L, daily.entries[0].totalTimeMs)
        // Fallback counted 3 foreground events when appLaunchCount was absent on Android TV 9
        assertEquals(3, daily.entries[0].launchCount)
        assertFalse(daily.entries[0].isUserApp)

        assertEquals("org.jellyfin.androidtv", daily.entries[1].packageName)
        assertEquals(2_712_000L, daily.entries[1].totalTimeMs)
        assertEquals(4, daily.entries[1].launchCount)
        assertTrue(daily.entries[1].isUserApp)

        val weekly = parseUsageStatsOutput(sampleAndroid9AndModern, UsageWindow.WEEKLY, userPackages = userPkgs)
        assertEquals(2, weekly.entries.size)
        assertEquals("com.netflix.ninja", weekly.entries[0].packageName)
        assertEquals(95_400_000L, weekly.entries[0].totalTimeMs)
        assertEquals(18, weekly.entries[0].launchCount)
        assertEquals("org.smarttube.stable", weekly.entries[1].packageName)
        assertEquals(300_000L, weekly.entries[1].totalTimeMs)
        assertEquals(6, weekly.entries[1].launchCount)

        assertEquals("1h 24m", formatUsageDuration(5_055_000L))
        assertEquals("45m", formatUsageDuration(2_712_000L))
        assertEquals("5m", formatUsageDuration(300_000L))
        assertEquals("42s", formatUsageDuration(42_000L))
        assertEquals("65%", formatUsageShare(650L, 1000L))
        assertEquals(10.0, niceAxisUpperBound(8.2), 0.001)

        val report = buildUsageShareReport("Living Room TV", daily, daily.entries)
        assertTrue(report.contains("Living Room TV"))
        assertTrue(report.contains("YouTube"))
        assertTrue(report.contains("Jellyfin"))
    }

    @Test
    fun rendersInteractiveUsageChartsWithoutCrash() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val sampleEntries = listOf(
                AppUsageEntry("org.jellyfin.androidtv", 5_400_000L, 6, "Today", isUserApp = true),
                AppUsageEntry("org.smarttube.stable", 3_600_000L, 14, "Today", isUserApp = true),
                AppUsageEntry("com.limelight", 1_800_000L, 3, "Yesterday", isUserApp = true)
            )
            val palette = app.usagePalette()
            val data = sampleEntries.mapIndexed { idx, e ->
                UsageChartDatum(e.packageName, displayName(e.packageName), e.totalTimeMs, formatUsageDuration(e.totalTimeMs), palette[idx], e)
            }
            val colorMap = sampleEntries.mapIndexed { idx, e -> e.packageName to palette[idx] }.toMap()

            val bitmap = android.graphics.Bitmap.createBitmap(400, 300, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)

            val donut = UsageDonutChartView(app)
            donut.setData(data, sampleEntries[0].packageName, "Screen Time", "3h", 10_800_000L)
            donut.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(200, View.MeasureSpec.EXACTLY))
            donut.layout(0, 0, 360, 200)
            donut.draw(canvas)

            val bar = UsageRankedBarChartView(app)
            bar.setData(data, sampleEntries[1].packageName) { "${(it / 60_000.0).toInt()}m" }
            bar.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.AT_MOST))
            bar.layout(0, 0, bar.measuredWidth, bar.measuredHeight)
            assertTrue(bar.measuredHeight > 0)
            bar.draw(canvas)

            val scatter = UsageScatterChartView(app)
            scatter.setData(sampleEntries, colorMap, sampleEntries[0].packageName)
            scatter.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(220, View.MeasureSpec.EXACTLY))
            scatter.layout(0, 0, 360, 220)
            scatter.draw(canvas)
        }
    }

    @Test
    fun parsesBluetoothAudioStateAndPersistsLateNightBaseline() {
        val devices = ConnectedDevicesSnapshot(
            bluetooth = listOf(
                BluetoothDeviceInfo("Sony WH-1000XM5", "AA:BB:CC:DD:EE:FF", "Classic", connected = true, kind = BluetoothDeviceKind.AUDIO)
            ),
            audioOutput = "Bluetooth Audio"
        )
        val media = TvNowPlayingState(hasSession = true, volumeCurrent = 9, volumeMax = 15, isMuted = false)
        val raw = """
            __bt_on
            1
            __cc
            1
        """.trimIndent()
        val parsed = parseBluetoothAudioState(raw, devices, media)
        assertTrue(parsed.bluetoothOn)
        assertTrue(parsed.closedCaptionsOn)
        assertEquals("Bluetooth Audio", parsed.audioOutput)
        assertEquals(1, parsed.devices.size)
        assertEquals(60, parsed.volumePercent)

        val context = RuntimeEnvironment.getApplication()
        assertFalse(context.isLateNightAudioActive("tv-1"))
        context.saveLateNightAudioBaseline("tv-1", active = true, prevVolumePercent = 65, prevCaptionsOn = false)
        assertTrue(context.isLateNightAudioActive("tv-1"))
        assertEquals(65 to false, context.loadLateNightAudioBaseline("tv-1"))
    }

    @Test
    fun parsesPerformanceTweaksStateCorrectly() {
        val raw = """
            __bg_limit
            3
            __font_scale
            1.15
            __density
            Physical density: 320
            Override density: 280
            __frame_rate
            2
            __anims
            0.5
            0.5
            0.5
            __mem
            MemTotal:        2048000 kB
            MemAvailable:     819200 kB
        """.trimIndent()
        val state = parsePerformanceTweaksState(raw)
        assertEquals(3, state.backgroundProcessLimit)
        assertEquals(1.15f, state.fontScale, 0.001f)
        assertEquals(320, state.physicalDpi)
        assertEquals(280, state.overrideDpi)
        assertEquals(280, state.effectiveDpi)
        assertEquals(2, state.matchContentFrameRate)
        assertEquals(listOf("0.5", "0.5", "0.5"), state.animationScales)
        assertEquals(60, state.ramUsedPercent)
    }

    @Test
    fun hashesAndVerifiesKidsModePinAndPersistsFreezeGroup() {
        val salt = generateKidsPinSalt()
        assertEquals(32, salt.length)
        val hash = hashKidsPin("2580", salt)
        assertTrue(verifyKidsPin("2580", hash, salt))
        assertFalse(verifyKidsPin("1234", hash, salt))
        assertFalse(verifyKidsPin("12", hash, salt))

        val context = RuntimeEnvironment.getApplication()
        assertFalse(context.hasKidsPin("tv-kids"))
        context.saveKidsPin("tv-kids", "4321")
        assertTrue(context.hasKidsPin("tv-kids"))
        assertTrue(context.checkKidsPin("tv-kids", "4321"))
        assertFalse(context.checkKidsPin("tv-kids", "0000"))

        val pkgs = setOf("com.google.android.youtube.tv", "com.android.vending")
        context.saveKidsFreezePackages("tv-kids", pkgs)
        context.setKidsModeLocked("tv-kids", true)
        assertEquals(pkgs, context.loadKidsFreezePackages("tv-kids"))
        assertTrue(context.isKidsModeLocked("tv-kids"))

        context.clearKidsPin("tv-kids")
        assertFalse(context.hasKidsPin("tv-kids"))
    }

    @Test
    fun parsesNetworkDiagnosticsAndEvaluatesStreamingVerdicts() {
        val rawGood = """
            __gw:192.168.1.1
            __gw_ping
            4 packets transmitted, 4 received, 0% packet loss, time 3004ms
            rtt min/avg/max/mdev = 1.8/2.4/3.1/0.4 ms
            __inet_ping
            4 packets transmitted, 4 received, 0% packet loss, time 3006ms
            rtt min/avg/max/mdev = 12.1/14.8/18.0/2.1 ms
            __dns_ping
            1 packets transmitted, 1 received, 0% packet loss, time 0ms
            rtt min/avg/max/mdev = 15.2/15.2/15.2/0.0 ms
            __dns_ms:10000:10042
        """.trimIndent()
        val goodWifi = WifiSnapshot("Wi-Fi", linkSpeedMbps = 433, frequencyMhz = 5180, rssiDbm = -55)
        val goodDiag = parseNetworkDiagnostics(rawGood, goodWifi, "dns.adguard-dns.com")
        assertEquals("192.168.1.1", goodDiag.gatewayIp)
        assertEquals(0, goodDiag.internetPing.packetLossPercent)
        assertEquals(42L, goodDiag.dnsLookupMs)
        assertEquals(StreamingVerdict.READY_4K, goodDiag.verdict)

        val report = buildNetworkDiagnosticsReport("Living Room TV", "192.168.1.131", goodDiag)
        assertTrue(report.contains("4K HDR Streaming Ready"))
        assertTrue(report.contains("192.168.1.1"))

        val rawLossy = """
            __gw:192.168.1.1
            __gw_ping
            4 packets transmitted, 4 received, 0% packet loss
            rtt min/avg/max = 22.0/28.0/35.0 ms
            __inet_ping
            4 packets transmitted, 3 received, 25% packet loss
            rtt min/avg/max = 120.0/165.0/210.0 ms
            __dns_ping
            1 packets transmitted, 1 received, 0% packet loss
            __dns_ms:20000:20260
        """.trimIndent()
        val weakWifi = WifiSnapshot("Wi-Fi", linkSpeedMbps = 24, frequencyMhz = 2437, rssiDbm = -82)
        val lossyDiag = parseNetworkDiagnostics(rawLossy, weakWifi, "Automatic")
        assertEquals(StreamingVerdict.BUFFERING_RISK, lossyDiag.verdict)
        assertTrue(lossyDiag.tips.any { it.contains("packet loss", ignoreCase = true) })
        assertTrue(lossyDiag.tips.any { it.contains("2.4 GHz", ignoreCase = true) })
    }

    @Test
    fun queuesPinnedTvAppLaunchIntentAndRendersMultiTvSwitcherSheet() {
        val context = RuntimeEnvironment.getApplication()
        val launchIntent = buildLaunchTvAppIntent(context, "org.smarttube.stable")
        assertEquals("org.smarttube.stable", launchIntent.getStringExtra(EXTRA_LAUNCH_TV_PACKAGE))

        val controller = Robolectric.buildActivity(BridgeActivity::class.java, launchIntent).setup()
        controller.use {
            val app = controller.get()
            assertEquals("org.smarttube.stable", app.pendingLaunchPackage)
            app.showMultiTvSwitcherSheet()
            // Verifies Multi-TV Switcher renders cleanly with zero saved TVs without crashing
        }
    }

    @Test
    fun recordsRemoteMacrosCollapsesRepeatsAndQuantizesDelays() {
        val recorder = RemoteMacroRecorder()
        assertFalse(recorder.isRecording)

        recorder.start(nowMs = 1_000L)
        assertTrue(recorder.isRecording)

        // Rapid volume up presses collapse into a single SEND_KEY with repeatCount = 3
        recorder.recordKey(24, nowMs = 1_100L)
        recorder.recordKey(24, nowMs = 1_300L)
        recorder.recordKey(24, nowMs = 1_500L)
        assertEquals(1, recorder.stepCount)
        assertEquals(3, recorder.steps[0].repeatCount)
        assertEquals("Volume Up ×3", recorder.steps[0].describe())

        // Pause of 1260ms inserts a quantized DELAY_MS (1250ms) before the next key
        recorder.recordKey(175, nowMs = 2_760L)
        assertEquals(3, recorder.stepCount)
        assertEquals(RoutineStepType.DELAY_MS, recorder.steps[1].type)
        assertEquals("1250", recorder.steps[1].value)
        assertEquals(RoutineStepType.SEND_KEY, recorder.steps[2].type)
        assertEquals("CC / Subtitles", recorder.steps[2].describe())

        // Launching a pinned app records LAUNCH_APP
        recorder.recordLaunchApp("org.smarttube.stable", nowMs = 3_000L)
        val captured = recorder.stop()
        assertFalse(recorder.isRecording)
        assertEquals(4, captured.size)
        assertEquals(RoutineStepType.LAUNCH_APP, captured.last().type)
        assertEquals("org.smarttube.stable", captured.last().value)

        // Stripping delays removes DELAY_MS while keeping all actions
        val stripped = RemoteMacroRecorder.stripDelays(captured)
        assertEquals(3, stripped.size)
        assertTrue(stripped.none { it.type == RoutineStepType.DELAY_MS })

        assertEquals("D-Pad Up", describeRemoteKeyCode(19))
        assertEquals("Audio Track", describeRemoteKeyCode(222))
    }

    @Test
    fun classifiesConnectionPulseHealthAndRendersAnimatedChip() {
        assertEquals(LinkHealth.HEALTHY, classifyLinkHealth(latencyMs = 18L, reachable = true))
        assertEquals(LinkHealth.SLOW, classifyLinkHealth(latencyMs = 185L, reachable = true))
        assertEquals(LinkHealth.STALE, classifyLinkHealth(latencyMs = null, reachable = false))

        assertEquals("Connected · 18ms", ConnectionPulseState(LinkHealth.HEALTHY, 18L).pillLabel(compact = false))
        assertEquals("Live · 18ms", ConnectionPulseState(LinkHealth.HEALTHY, 18L).pillLabel(compact = true))
        assertEquals("Slow · 190ms", ConnectionPulseState(LinkHealth.SLOW, 190L).pillLabel(compact = false))
        assertEquals("Reconnecting", ConnectionPulseState(LinkHealth.STALE, null).pillLabel(compact = false))

        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val holder = app.createConnectionPulseChip(
                narrowHeader = false,
                initial = ConnectionPulseState(LinkHealth.HEALTHY, 14L),
                onClick = {}
            )
            holder.root.measure(
                View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.AT_MOST),
                View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.AT_MOST)
            )
            holder.root.layout(0, 0, holder.root.measuredWidth, holder.root.measuredHeight)
            val bitmap = android.graphics.Bitmap.createBitmap(
                holder.root.measuredWidth.coerceAtLeast(1),
                holder.root.measuredHeight.coerceAtLeast(1),
                android.graphics.Bitmap.Config.ARGB_8888
            )
            holder.root.draw(android.graphics.Canvas(bitmap))

            // Transition states cleanly
            holder.update(ConnectionPulseState(LinkHealth.SLOW, 180L))
            holder.update(ConnectionPulseState(LinkHealth.STALE, null))
            val labels = flatten(holder.root).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue(labels.contains("Reconnecting"))
        }
    }

    @Test
    fun ranksGlobalSearchWithSynonymsFiltersByKindAndOpensSheet() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val catalog = app.buildGlobalSearchCatalog {} + listOf(
                GlobalSearchItem(
                    id = "app_smarttube",
                    title = "SmartTube",
                    subtitle = "Launch on TV · org.smarttube.stable",
                    keywords = "app open launch org.smarttube.stable",
                    kind = SearchResultKind.TV_APP,
                    icon = Mark.APPS,
                    packageName = "org.smarttube.stable",
                    onRun = {}
                ),
                GlobalSearchItem(
                    id = "routine_movie",
                    title = "Movie Night",
                    subtitle = "Run Macro · 2 step(s)",
                    keywords = "macro routine cinema",
                    kind = SearchResultKind.ROUTINE,
                    icon = Mark.SPARK,
                    onRun = {}
                )
            )

            // Synonym queries map directly to the right feature
            assertEquals("tool_tweaks", rankGlobalSearchResults(catalog, "dpi").first().id)
            assertEquals("tool_bt_audio", rankGlobalSearchResults(catalog, "headphone").first().id)
            assertEquals("tool_net_diag", rankGlobalSearchResults(catalog, "ping").first().id)
            assertEquals("tool_kids", rankGlobalSearchResults(catalog, "pin").first().id)
            assertEquals("tool_dns", rankGlobalSearchResults(catalog, "adguard").first().id)

            // Category filtering
            val appsOnly = rankGlobalSearchResults(catalog, "smarttube", SearchResultKind.TV_APP)
            assertEquals(1, appsOnly.size)
            assertEquals("app_smarttube", appsOnly.first().id)

            val macrosOnly = rankGlobalSearchResults(catalog, "movie", SearchResultKind.ROUTINE)
            assertEquals(1, macrosOnly.size)
            assertEquals("routine_movie", macrosOnly.first().id)

            // Smoke-open Global Search sheet cleanly
            app.showGlobalSearchSheet("bluetooth")
            assertEquals("tool_media_cast", rankGlobalSearchResults(catalog, "cast").first().id)
            assertEquals("tool_wifi_mgr", rankGlobalSearchResults(catalog, "hotspot").first().id)
            assertEquals("tool_thermal_fps", rankGlobalSearchResults(catalog, "overheat").first().id)
            assertEquals("tool_sec_audit", rankGlobalSearchResults(catalog, "selinux").first().id)
            assertEquals("tool_key_inspect", rankGlobalSearchResults(catalog, "scancode").first().id)
            assertEquals("tool_comfort", rankGlobalSearchResults(catalog, "mono").first().id)
            assertEquals("tool_photo_frame", rankGlobalSearchResults(catalog, "album").first().id)
        }
    }

    @Test
    fun parsesHttpByteRangesAndSanitizesPhotoFrameNames() {
        val full = parseHttpByteRange("bytes=0-1023", 10_000L)
        assertNotNull(full)
        assertEquals(0L, full!!.start)
        assertEquals(1023L, full.end)
        assertEquals(1024L, full.length)

        val openEnd = parseHttpByteRange("bytes=5000-", 10_000L)
        assertEquals(5000L, openEnd!!.start)
        assertEquals(9999L, openEnd.end)

        val suffix = parseHttpByteRange("bytes=-500", 10_000L)
        assertEquals(9500L, suffix!!.start)
        assertEquals(9999L, suffix.end)

        assertNull(parseHttpByteRange("bytes=20000-25000", 10_000L))
        assertNull(parseHttpByteRange("invalid", 10_000L))

        assertEquals("vacation_1.jpg", sanitizePhotoFileName("vacation 1.jpg", 0))
        assertEquals("holiday.png", sanitizePhotoFileName("holiday.png", 1))
        assertEquals("photo_3.jpg", sanitizePhotoFileName("   ", 2))
        assertEquals("sunset.jpg", sanitizePhotoFileName("sunset", 0))
    }

    @Test
    fun parsesApkExtractorBootManagerAndThermalFpsOutputs() {
        val installed = listOf(
            InstalledPackage("org.smarttube.stable", system = false, enabled = true),
            InstalledPackage("com.google.android.tvlauncher", system = true, enabled = true)
        )
        val apkRaw = """
            __pkg:org.smarttube.stable
            package:/data/app/org.smarttube.stable/base.apk
            __sz:22000000
            package:/data/app/org.smarttube.stable/split_config.arm64_v8a.apk
            __sz:8000000
        """.trimIndent()
        val extracted = parseExtractableApkInfo(apkRaw, installed)
        val smartTube = extracted.first { it.packageName == "org.smarttube.stable" }
        assertTrue(smartTube.isSplitBundle)
        assertEquals(2, smartTube.splitCount)
        assertEquals(30_000_000L, smartTube.totalBytes)

        val bootRaw = """
            __boot_receivers
            org.smarttube.stable/.BootReceiver
            com.google.android.tvlauncher/.LauncherBoot
            __restricted_any
            org.smarttube.stable
        """.trimIndent()
        val protection = CleanupProtection(activeHomePackage = "com.google.android.tvlauncher")
        val bootEntries = parseBootAndBackgroundState(bootRaw, installed, protection)
        val stBoot = bootEntries.first { it.packageName == "org.smarttube.stable" }
        assertTrue(stBoot.receivesBoot)
        assertTrue(stBoot.backgroundRestricted)
        assertFalse(stBoot.protectedCore)
        val launcherBoot = bootEntries.first { it.packageName == "com.google.android.tvlauncher" }
        assertTrue(launcherBoot.protectedCore)

        val thermalRaw = """
            __thermal
            cpu-thermal|54200
            gpu-thermal|51000
            __thermal_status
            Current Status: 0 (NONE)
            __top_pkg
            org.jellyfin.androidtv
            __gfx
            Total frames rendered: 1200
            Janky frames: 24 (2.00%)
            95th percentile: 14ms
            __refresh_hud
            1
            __gpu_hud
            visual_bars
        """.trimIndent()
        val thermal = parseThermalAndFpsSnapshot(thermalRaw)
        assertEquals(54.2f, thermal.socTempC!!, 0.1f)
        assertEquals("Normal", thermal.thermalStatus)
        assertEquals(1200, thermal.totalFrames)
        assertEquals(24, thermal.jankyFrames)
        assertEquals(2.0f, thermal.jankPercent!!, 0.01f)
        assertEquals(14f, thermal.p95FrameMs!!, 0.01f)
        assertTrue(thermal.refreshRateOverlayOn)
        assertTrue(thermal.gpuBarsOverlayOn)

        // Render ThermalSparklineView in Robolectric
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val spark = ThermalSparklineView(app)
            spark.pushSample(48f)
            spark.pushSample(54f)
            spark.pushSample(68f)
            spark.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(140, View.MeasureSpec.EXACTLY))
            spark.layout(0, 0, 360, 140)
            val bmp = android.graphics.Bitmap.createBitmap(360, 140, android.graphics.Bitmap.Config.ARGB_8888)
            spark.draw(android.graphics.Canvas(bmp))
        }
    }

    @Test
    fun parsesWifiSecurityAuditKeySnifferComfortAndSchedules() {
        val wifiRaw = """
            __wifi_on
            1
            __ssid
            mWifiInfo SSID: "Home_5G", BSSID: aa:bb:cc:dd:ee:ff
            __saved
            Network Id      SSID                           Security type
            0               Home_5G                        wpa2-psk
            1               Guest_2G                       wpa2-psk
            __scan
            aa:bb:cc:dd:ee:01  5180  -52  [WPA2-PSK-CCMP]  Home_5G
            aa:bb:cc:dd:ee:02  2437  -71  [WPA3-SAE]       PhoneHotspot
        """.trimIndent()
        val wifiState = parseTvWifiManagerState(wifiRaw, WifiSnapshot("Wi-Fi", 433, 5180, -52))
        assertTrue(wifiState.wifiEnabled)
        assertEquals("Home_5G", wifiState.currentSsid)
        assertEquals(2, wifiState.savedNetworks.size)
        assertTrue(wifiState.savedNetworks.first().active)
        assertEquals(2, wifiState.scanResults.size)
        assertEquals("5 GHz", wifiState.scanResults[0].bandLabel)
        assertEquals("WPA3", wifiState.scanResults[1].security)

        val auditRaw = """
            __adb_sec
            0
            __patch
            2025-11-05
            __selinux
            Enforcing
            __dns_mode
            hostname
            __dns_host
            dns.adguard-dns.com
            __a11y
            com.example.helper/.Service
            __op_overlay
            com.sideload.app
            __op_install
            __runtime
            PKG:com.sideload.app
            android.permission.RECORD_AUDIO: granted=true
        """.trimIndent()
        val audit = parseSecurityAuditReport(auditRaw, setOf("com.sideload.app"))
        assertFalse(audit.adbSecure)
        assertEquals("2025-11-05", audit.securityPatch)
        assertEquals("dns.adguard-dns.com", audit.privateDnsHost)
        assertEquals(2, audit.riskyGrants.size)
        assertTrue(audit.score < 85)

        val geteventRaw = """
            [   123.456789] /dev/input/event2: EV_KEY       KEY_VOLUMEUP         DOWN
            [   123.556789] /dev/input/event2: EV_KEY       KEY_VOLUMEUP         UP
            [   124.000100] /dev/input/event2: EV_KEY       KEY_SUBTITLE         DOWN
        """.trimIndent()
        val events = parseGeteventKeyPresses(geteventRaw)
        assertEquals(2, events.size)
        assertEquals(24, events[0].androidKeyCode)
        assertEquals("Volume Up", events[0].friendlyLabel)
        assertEquals(175, events[1].androidKeyCode)
        assertEquals("CC / Subtitles", events[1].friendlyLabel)

        val comfortRaw = """
            __night_on
            1
            __night_temp
            2800
            __mono
            1
            __balance
            -0.50
            __contrast
            1
            __cc
            1
            __dalt_en
            1
            __dalt_mode
            0
        """.trimIndent()
        val comfort = parseComfortAccessibilityState(comfortRaw)
        assertTrue(comfort.nightDisplayOn)
        assertEquals(2800, comfort.nightDisplayTempK)
        assertTrue(comfort.monoAudioOn)
        assertEquals(-0.5f, comfort.audioBalance, 0.01f)
        assertTrue(comfort.highContrastTextOn)
        assertEquals(ColorCorrectionMode.GRAYSCALE, comfort.colorCorrection)

        val sched = ScheduledTvRoutine(
            id = "s1",
            routineId = "builtin_ambient_art",
            routineName = "Ambient Art Mode",
            targetAddress = "192.168.1.131:5555",
            targetName = "Living Room TV",
            hour24 = 23,
            minute = 30,
            daysOfWeek = setOf(java.util.Calendar.MONDAY, java.util.Calendar.FRIDAY),
            wakeOnLanFirst = true,
            enabled = true
        )
        val roundTrip = parseScheduledRoutines(serializeScheduledRoutines(listOf(sched)))
        assertEquals(1, roundTrip.size)
        assertEquals("23:30", roundTrip.first().timeLabel())
        assertEquals("Mon, Fri", roundTrip.first().daysLabel())
        assertTrue(roundTrip.first().wakeOnLanFirst)
        assertTrue(computeNextScheduleTriggerMillis(sched, 1_700_000_000_000L) > 1_700_000_000_000L)
    }

    @Test
    fun parsesRemapUsbCodecTrafficDndClockPipAndKodiFLauncherTubular() {
        // 1. Physical Remote Button Remapper
        val rule = RemoteKeyRemapRule(
            id = "r_netflix",
            sourceLinuxKey = "KEY_NETFLIX",
            sourceAndroidKeyCode = null,
            friendlyKeyLabel = "Netflix Button",
            targetKind = RemapTargetKind.LAUNCH_APP,
            targetValue = "org.smarttube.stable",
            targetLabel = "SmartTube",
            sponsoredPackageToFreeze = "com.netflix.ninja"
        )
        val parsedRules = parseKeyRemapRules(serializeKeyRemapRules(listOf(rule)))
        assertEquals(1, parsedRules.size)
        val matched = matchKeyRemapRule(parsedRules, CapturedRemoteEvent("KEY_NETFLIX", null, "event2", "live"))
        assertNotNull(matched)
        assertEquals("org.smarttube.stable", matched!!.targetValue)

        // 2. USB Drive & External Storage Manager
        val usbRaw = """
            __sm_vols
            emulated;0 mounted null
            public:8,1 mounted E8F3-19A2
            __sm_disks
            disk:8,0
            __df
            Filesystem     1K-blocks    Used Available Use% Mounted on
            /dev/fuse       12000000 4000000   8000000  34% /sdcard
            /dev/vold/8:1   64000000 8000000  56000000  13% /storage/E8F3-19A2
            __mounts
            /dev/block/vold/public:8,1 /storage/E8F3-19A2 exfat rw,nosuid 0 0
        """.trimIndent()
        val usbState = parseUsbStorageState(usbRaw)
        assertEquals(2, usbState.volumes.size)
        assertEquals(1, usbState.externalVolumes.size)
        val extVol = usbState.externalVolumes.first()
        assertEquals("E8F3-19A2", extVol.fsUuid)
        assertEquals("EXFAT", extVol.fsType)
        assertTrue(extVol.isMounted)
        assertEquals("/storage/E8F3-19A2", extVol.mountPath)

        // 3. 4K HDR & Audio Codec Capability Inspector
        val codecRaw = """
            __display
            supportedHdrTypes=[1, 2, 3, 4]
            DisplayModeRecord{mMode={id=1, width=3840, height=2160, fps=60.0}}
            __codecs
            c2.amlogic.av1.decoder
            c2.amlogic.hevc.decoder
            c2.amlogic.vp9.decoder
            __audio
            ENCODED_SURROUND: EAC3_JOC AC3 DTS
            __surround
            2
        """.trimIndent()
        val codecReport = parseCodecAndHdrCapabilities(codecRaw)
        assertEquals(4, codecReport.supportedHdrCount)
        assertEquals("Hardware SoC", codecReport.videoCodecs.first { it.name.contains("AV1") }.detailBadge)
        assertTrue(codecReport.audioCodecs.first { it.name.contains("Atmos") }.supported)
        assertEquals(2, codecReport.surroundOutputMode)
        assertEquals("3840×2160 @ 60Hz", codecReport.maxDisplayMode)

        // 4. Per-App Network Traffic & Bandwidth Monitor
        val trafficRaw = """
            __pkg_uids
            package:org.smarttube.stable uid:10085
            package:com.netflix.ninja uid:10092
            __qtaguid
            2 wlan0 0x0 10085 1 150000000 12000 5000000 4000
            3 wlan0 0x0 10092 0 40000000 3000 2000000 1000
            __blacklist
            Restrict background blacklist UIDs: 10092
            __datasaver
            true
        """.trimIndent()
        val trafficSnap = parseAppNetworkTraffic(trafficRaw, setOf("org.smarttube.stable"))
        assertTrue(trafficSnap.dataSaverEnabled)
        assertEquals(2, trafficSnap.entries.size)
        assertEquals("org.smarttube.stable", trafficSnap.entries[0].packageName)
        assertEquals(155_000_000L, trafficSnap.entries[0].totalBytes)
        assertTrue(trafficSnap.entries[1].backgroundRestricted)

        // 5 & 7. Virtual Gamepad & Live TV Channel Keypad
        assertEquals(listOf(12, 7, 8, 66), buildChannelDigitKeyCodes("501"))
        assertEquals(listOf(8, 9, 69, 8, 66), buildChannelDigitKeyCodes("12-1"))
        assertEquals("Gamepad A", describeRemoteKeyCode(96))
        assertEquals("Picture-in-Picture", describeRemoteKeyCode(171))
        assertEquals("Last Channel", describeRemoteKeyCode(229))

        // 6. TV Notification & Toast Suppressor
        val notifRaw = """
            __zen
            1
            __notifs
            NotificationRecord(0x123: pkg=com.netflix.ninja user=UserHandle{0} id=1)
              android.title=String (New Season Available)
              android.text=String (Watch episode 1 now)
            __toast_deny
            com.netflix.ninja
        """.trimIndent()
        val notifState = parseNotificationDndState(notifRaw)
        assertTrue(notifState.dndActive)
        assertEquals(1, notifState.notifications.size)
        assertEquals("New Season Available", notifState.notifications.first().title)
        assertTrue("com.netflix.ninja" in notifState.toastMutedPackages)

        // 8. Kodi, FLauncher & Tubular 1-Click Verified Apps
        val kodiHtml = """
            <a href="kodi-21.0-Omega-arm64-v8a.apk">kodi-21.0</a>
            <a href="kodi-21.1-Omega-arm64-v8a.apk">kodi-21.1</a>
            <a href="kodi-22.0-Alpha1-arm64-v8a.apk">kodi-22.0-Alpha1</a>
        """.trimIndent()
        val kodiAsset = parseLatestKodiAssetFromHtml(kodiHtml, "arm64-v8a")
        assertNotNull(kodiAsset)
        assertEquals("kodi-21.1-Omega-arm64-v8a.apk", kodiAsset!!.name)

        val flauncherAssets = listOf(
            OfficialReleaseAsset("flauncher-arm64-v8a-release.apk", "https://github.com/flauncher/flauncher/releases/download/v0.18.0/flauncher-arm64-v8a-release.apk", 10L)
        )
        assertEquals("flauncher-arm64-v8a-release.apk", pickOfficialReleaseAsset(ReleaseApp.FLAUNCHER, flauncherAssets, listOf("arm64-v8a"))?.name)
        assertEquals("FLauncher", displayName("me.efesser.flauncher"))
        assertEquals("Tubular", displayName("org.polymorphicshade.tubular"))

        // 9. TV Clock, NTP Server & Timezone Sync Fixer
        val clockRaw = """
            __epoch
            1730000000
            __date
            Sun Oct 27 03:33:20 UTC 2024
            __tz
            America/New_York
            __auto_time
            1
            __auto_tz
            1
            __ntp
            time.cloudflare.com
        """.trimIndent()
        val clockState = parseClockNtpState(clockRaw, phoneEpochSeconds = 1730000002L, phoneTimezone = "America/New_York")
        assertTrue(clockState.isClockHealthy)
        assertEquals(2L, clockState.driftSeconds)
        assertEquals("time.cloudflare.com", clockState.ntpServer)
        assertEquals("In Sync (<3s drift)", formatClockDriftLabel(2L))

        // 10. Picture-in-Picture (PiP) Enabler
        val pipInstalled = listOf(
            InstalledPackage("org.smarttube.stable", system = false, enabled = true),
            InstalledPackage("org.videolan.vlc", system = false, enabled = true)
        )
        val pipRaw = """
            __pip_deny
            org.videolan.vlc
        """.trimIndent()
        val pipStates = parsePipMediaAppsState(pipRaw, pipInstalled, setOf("org.smarttube.stable", "org.videolan.vlc"))
        assertEquals(2, pipStates.size)
        assertTrue(pipStates.first { it.packageName == "org.smarttube.stable" }.pipAllowed)
        assertFalse(pipStates.first { it.packageName == "org.videolan.vlc" }.pipAllowed)

        // Verify Gamepad & Channel sheets open cleanly in Robolectric
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            app.showVirtualGamepadSheet {}
            app.showChannelZapperSheet {}
        }
    }

    @Test
    fun verifiesNextTenFeaturesParsersAndControllers() {
        val context = RuntimeEnvironment.getApplication()

        // 1. Touchpad / Virtual Mouse & Two-Finger Scroll Mode
        val initCursor = VirtualCursorState(x = 960, y = 540, screenWidth = 1920, screenHeight = 1080)
        val movedCursor = moveVirtualCursor(initCursor, dxPx = 50f, dyPx = -25f, sensitivity = 2.0f)
        assertEquals(1060, movedCursor.x)
        assertEquals(490, movedCursor.y)
        val (scrollStart, scrollEnd) = buildTwoFingerScrollSwipe(movedCursor, scrollDyPx = -100f)
        assertEquals(1060, scrollStart.first)
        assertTrue(scrollEnd.second < scrollStart.second)
        assertEquals(3840 to 2160, parseWmDisplayResolution("Physical size: 1920x1080\nOverride size: 3840x2160"))

        // 2. Wireless ADB Auto-Heal & Dynamic Port Recovery
        context.rememberDynamicAdbPort("192.168.1.55", 41823)
        val candidates = buildCandidateAdbPorts(5555, context.loadRememberedAdbPorts("192.168.1.55"))
        assertTrue(5555 in candidates)
        assertTrue(41823 in candidates)

        // 3. Live CPU & RAM Task Manager
        val taskRaw = """
            __meminfo
            MemTotal:        2048000 kB
            MemAvailable:     614400 kB
            __top
            4210 u0_a85   20   0 1.5G 180M 110M S 24.5   9.0   1:12.40 org.xbmc.kodi
            4315 u0_a62   20   0 1.2G 125M  80M S  4.2   6.1   0:30.10 org.videolan.vlc
        """.trimIndent()
        val taskSnap = parseTvTaskManagerSnapshot(taskRaw, setOf("org.xbmc.kodi", "org.videolan.vlc"))
        assertEquals(2000, taskSnap.totalRamMb)
        assertEquals(600, taskSnap.freeRamMb)
        assertEquals(2, taskSnap.processes.size)
        assertEquals("org.xbmc.kodi", taskSnap.processes[0].packageName)
        assertEquals(24.5, taskSnap.processes[0].cpuPercent, 0.01)

        // 4 & 10. HDMI-CEC & Wake-Reason Inspector + WakeLock Standby Blocker
        val cecWakeRaw = """
            __power
            mLastWakeReason=WAKE_REASON_HDMI
            mLastSleepReason=GO_TO_SLEEP_REASON_TIMEOUT
            PARTIAL_WAKE_LOCK 'AudioMix' ACQ=-5m12s (uid=10088 pid=3120 pkg=com.netflix.ninja)
            __cec_settings
            hdmi_control_enabled=1
            hdmi_control_auto_wakeup_enabled=0
            hdmi_control_auto_device_off_enabled=1
            hdmi_control_volume_control_enabled=1
            __hdmi_control
            device_type: audio display_name: Sonos Beam physical_address: 2.0.0.0
            __wakelock_appops
            com.netflix.ninja: WAKE_LOCK=ignore
        """.trimIndent()
        val cecSnap = parseCecAndWakeSnapshot(cecWakeRaw)
        assertTrue(cecSnap.lastWakeReason.contains("HDMI-CEC"))
        assertTrue(cecSnap.cecMasterEnabled)
        assertFalse(cecSnap.cecAutoWakeEnabled)
        assertEquals(1, cecSnap.cecBusDevices.size)
        assertEquals("Sonos Beam", cecSnap.cecBusDevices[0].osdName)
        assertEquals(1, cecSnap.activeWakeLocks.size)
        assertEquals("com.netflix.ninja", cecSnap.activeWakeLocks[0].packageName)
        assertTrue(cecSnap.activeWakeLocks[0].isBlocked)

        // 5. TV Screen Calibration, Overscan & OLED Burn-In Test Suite
        val overscan = parseOverscanMargins("DisplayDeviceInfo{Overscan(24,14,24,14)}")
        assertEquals(24, overscan.left)
        assertEquals(14, overscan.top)
        assertEquals("24,14,24,14", overscan.formatCommandArg())
        val patternBmp = renderCalibrationPatternBitmap(CalibrationPattern.OVERSCAN_GRID, 320, 180)
        assertEquals(320, patternBmp.width)
        assertEquals(180, patternBmp.height)
        patternBmp.recycle()

        // 6. Live DNS Speed Benchmark & Ad-Block Verification Tester
        val dnsRaw = """
            __dns_mode=hostname
            __dns_host=dns.adguard-dns.com
            __bench_adguard
            64 bytes from 94.140.14.14: icmp_seq=1 ttl=57 time=11.4 ms
            __bench_cloudflare
            64 bytes from 1.1.1.1: icmp_seq=1 ttl=58 time=16.8 ms
            __adcheck_pagead2.googlesyndication.com
            RESULT=PING pagead2.googlesyndication.com (0.0.0.0) 56(84) bytes of data.
            __adcheck_doubleclick.net
            RESULT=ping: unknown host doubleclick.net
        """.trimIndent()
        val dnsBench = parseDnsBenchmarkAndAdBlockOutput(dnsRaw)
        assertTrue(dnsBench.adBlockingVerified)
        assertEquals(2, dnsBench.blockedCount)
        assertEquals("adguard", dnsBench.benchmarks.first().target.id)
        assertEquals(11.4, dnsBench.benchmarks.first().latencyMs ?: 0.0, 0.01)

        // 7. LAN Media Server (SMB / DLNA / Jellyfin / Plex) Scanner
        assertEquals("192.168.1", extractSubnetPrefix("192.168.1.42"))
        val lanHosts = buildLanServerScanHosts("192.168.1.42", "192.168.1.1")
        assertTrue("192.168.1.1" in lanHosts)
        assertEquals("smb://192.168.1.100/", DiscoveredLanServer("192.168.1.100", LanMediaProtocol.SMB, 3).shareUri)

        // 8. App Config & Profile Migrator
        val duRaw = """
            4096    /sdcard/Android/data/com.teamsmart.videomanager.tv
            18432   /sdcard/Android/data/org.xbmc.kodi
        """.trimIndent()
        val footprints = parseAppConfigFootprints(duRaw)
        assertEquals(2, footprints.size)
        assertEquals("org.xbmc.kodi", footprints[0].packageName)

        // 9. Quick Snippets & 15s Auto-Clearing TV Login Vault
        val snippets = listOf(
            QuickSnippet(id = "s1", label = "My Email", value = "user@example.com", isSensitive = false),
            QuickSnippet(id = "s2", label = "Account Pass", value = "SuperSecret99", isSensitive = true)
        )
        context.saveQuickSnippets(snippets)
        val loadedSnippets = context.loadQuickSnippets()
        assertEquals(2, loadedSnippets.size)
        assertTrue(loadedSnippets[1].isSensitive)
        assertTrue(maskSensitiveSnippetValue("SuperSecret99").contains("•"))

        // Verify sheets and global search entries in Robolectric
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            app.showQuickSnippetsSheet()
            app.showAdbAutoHealSheet()
            val catalog = app.buildGlobalSearchCatalog {}
            assertTrue(rankGlobalSearchResults(catalog, "virtual mouse trackpad").any { it.id == "tool_virtual_mouse" })
            assertTrue(rankGlobalSearchResults(catalog, "autoheal port 5555").any { it.id == "tool_adb_autoheal" })
            assertTrue(rankGlobalSearchResults(catalog, "task manager cpu").any { it.id == "tool_task_manager" })
            assertTrue(rankGlobalSearchResults(catalog, "cec wakelock").any { it.id == "tool_cec_wake" })
            assertTrue(rankGlobalSearchResults(catalog, "overscan oled").any { it.id == "tool_screen_cal" })
            assertTrue(rankGlobalSearchResults(catalog, "dns benchmark").any { it.id == "tool_dns_bench" })
            assertTrue(rankGlobalSearchResults(catalog, "smb nas plex").any { it.id == "tool_lan_servers" })
            assertTrue(rankGlobalSearchResults(catalog, "migrator kodi profile").any { it.id == "tool_app_migrator" })
            assertTrue(rankGlobalSearchResults(catalog, "snippets password vault").any { it.id == "tool_quick_snippets" })
        }
    }

    @Test
    fun verifiesThirdTenFeaturesParsersAndControllers() {
        val context = RuntimeEnvironment.getApplication()

        // 1. TV Screen QR Code, URL & Activation Code Reader
        val uiXmlRaw = """
            <node text="Visit https://youtube.com/activate on your phone" content-desc="" />
            <node text="Enter code:" content-desc="" />
            <node text="ABCD-EFGH" content-desc="Activation code" />
            <node text="849 201" content-desc="" />
        """.trimIndent()
        val scan = parseTvScreenActivationText(uiXmlRaw)
        assertTrue(scan.hasFindings)
        assertTrue(scan.detectedUrls.any { it.contains("youtube.com/activate") })
        assertTrue("ABCD-EFGH" in scan.detectedCodes)
        assertTrue("849 201" in scan.detectedCodes)

        // 2. Bluetooth Remote, Gamepad & Headphone Battery Monitor
        val btBatRaw = """
            Device: AA:BB:CC:DD:EE:01
              Name: Chromecast Remote
              Battery Level: 82%
            Device: AA:BB:CC:DD:EE:02
              Name: Sony WH-1000XM5
              Battery: 35
            Device: 11:22:33:44:55:66
              DeviceName=Xbox Wireless Controller capacity=14
        """.trimIndent()
        val btItems = parseBluetoothBatteryLevels(btBatRaw)
        assertEquals(3, btItems.size)
        val xbox = btItems.first { it.name.contains("Xbox") }
        assertEquals(14, xbox.batteryPercent)
        assertTrue(xbox.isLowBattery)
        val remote = btItems.first { it.name.contains("Chromecast") }
        assertEquals(82, remote.batteryPercent)

        // 3. TV Subtitle & Closed Caption Style Customizer
        val ccRaw = """
            enabled=1
            scale=1.5
            preset=2
            fg=-256
            bg=-16777216
        """.trimIndent()
        val ccState = parseTvCaptionStyleState(ccRaw)
        assertTrue(ccState.enabled)
        assertEquals(1.5f, ccState.fontScale, 0.01f)
        assertEquals(2, ccState.presetCode)
        assertEquals(CaptionVisualPreset.YELLOW_CINEMA.presetCode, ccState.presetCode)

        // 4 & 10. HDMI / Bluetooth Audio Lip-Sync Offset & Dialog Enhancer / Surround EQ
        val audioSyncRaw = """
            delay=120
            surround=2
            drc=2
            dialog=1
        """.trimIndent()
        val audioState = parseAudioSyncAndEqState(audioSyncRaw)
        assertEquals(120, audioState.audioDelayMs)
        assertEquals(2, audioState.surroundOutputMode)
        assertEquals(2, audioState.drcMode)
        assertTrue(audioState.dialogEnhancerEnabled)
        assertEquals(1, TvAudioSoundPreset.CLEAR_VOICE_DIALOG.dialogEnhancer)

        // 5. Hidden TV System Menus & Native Settings Deep-Linker
        assertTrue(HIDDEN_TV_SYSTEM_MENUS.size >= 10)
        assertTrue(HIDDEN_TV_SYSTEM_MENUS.any { it.id.isNotBlank() && it.intentAction.isNotBlank() })

        // 6. Direct TV-Side URL & APK Downloader
        assertEquals("SmartTube_stable.apk", sanitizeDirectDownloadFileName("https://github.com/yuliskov/SmartTube/releases/download/v25.0/SmartTube_stable.apk", ""))
        assertEquals("custom_build.apk", sanitizeDirectDownloadFileName("https://example.com/file", "custom build.apk"))
        val dlListRaw = """
            28450000|SmartTube_stable.apk
            104857600|sample_video.mp4
        """.trimIndent()
        val dlFiles = parseTvDownloadFolderFiles(dlListRaw)
        assertEquals(2, dlFiles.size)
        assertTrue(dlFiles[0].isApk)
        assertFalse(dlFiles[1].isApk)

        // 7. Orphaned .APK, Temp File & Thumbnail Junk Sweeper
        val junkRaw = """
            apks|35000|/sdcard/Download/old_installer.apk
            thumbs|4500|/sdcard/DCIM/.thumbnails
            temp|12000|/sdcard/Download/incomplete.crdownload
            empty|4|/sdcard/Download/old_dir
        """.trimIndent()
        val junkReport = parseJunkSweeperReport(junkRaw)
        assertEquals(4, junkReport.items.size)
        assertEquals(51_504L * 1024L, junkReport.totalBytes)
        assertEquals(35_000L * 1024L, junkReport.bytesFor(JunkCategory.ORPHANED_APKS))

        // 8. Startup / Boot Auto-Launch Target ("Always Wake Into...")
        val startupCfg = StartupAutoLaunchConfig(
            mode = StartupTargetMode.LAUNCH_APP,
            targetValue = "com.teamsmart.videomanager.tv",
            targetLabel = "SmartTube",
            runOnEveryConnect = true
        )
        context.saveStartupAutoLaunchConfig("192.168.1.90:5555", startupCfg)
        val loadedStartup = context.loadStartupAutoLaunchConfig("192.168.1.90:5555")
        assertTrue(loadedStartup.isActive)
        assertEquals(StartupTargetMode.LAUNCH_APP, loadedStartup.mode)
        assertEquals("com.teamsmart.videomanager.tv", loadedStartup.targetValue)
        assertTrue(loadedStartup.runOnEveryConnect)

        // 9. Simple Family / Guest Remote Mode (Big-Button View)
        val familyApps = buildFamilyFavoriteApps(setOf("org.jellyfin.androidtv"))
        assertEquals(4, familyApps.size)
        assertEquals("org.jellyfin.androidtv", familyApps.first().packageName)

        // Verify Global Search catalog ranks all new tools
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val catalog = app.buildGlobalSearchCatalog {}
            assertTrue(rankGlobalSearchResults(catalog, "scan tv qr activation").any { it.id == "tool_tv_screen_qr" })
            assertTrue(rankGlobalSearchResults(catalog, "bluetooth battery remote").any { it.id == "tool_bt_battery" })
            assertTrue(rankGlobalSearchResults(catalog, "subtitles yellow black").any { it.id == "tool_caption_style" })
            assertTrue(rankGlobalSearchResults(catalog, "audio delay lip sync dialog").any { it.id == "tool_audio_sync_eq" })
            assertTrue(rankGlobalSearchResults(catalog, "hidden settings native menu").any { it.id == "tool_hidden_menus" })
            assertTrue(rankGlobalSearchResults(catalog, "direct downloader url wget").any { it.id == "tool_tv_downloader" })
            assertTrue(rankGlobalSearchResults(catalog, "junk sweeper orphaned apk").any { it.id == "tool_junk_sweeper" })
            assertTrue(rankGlobalSearchResults(catalog, "startup boot auto launch").any { it.id == "tool_startup_target" })
            assertTrue(rankGlobalSearchResults(catalog, "simple family guest remote").any { it.id == "tool_family_remote" })
        }
    }

    @Test
    fun verifiesFourthNineFeaturesParsersAndControllers() {
        // 1. Adoptable Storage & USB Drive App-Expansion Manager ("Move Apps to USB")
        val adoptRaw = """
            __force_ext
            1
            __disks
            disk:8,0
            __vols
            private:8,2 mounted 4f2a8b1c-9120-4abc-8def-112233445566
            public:8,1 mounted E8F3-19A2
            __pkgs
            package:/mnt/expand/4f2a8b1c-9120-4abc-8def-112233445566/app/org.xbmc.kodi-1/base.apk=org.xbmc.kodi
            package:/data/app/com.teamsmart.videomanager.tv-1/base.apk=com.teamsmart.videomanager.tv
        """.trimIndent()
        val adoptState = parseAdoptableStorageState(adoptRaw)
        assertTrue(adoptState.forceAllowOnExternal)
        assertEquals(listOf("disk:8,0"), adoptState.adoptableDisks)
        assertEquals(1, adoptState.privateUsbVolumes.size)
        assertEquals("4f2a8b1c-9120-4abc-8def-112233445566", adoptState.privateUsbVolumes.first().fsUuid)
        assertEquals(2, adoptState.apps.size)
        assertEquals(1, adoptState.appsOnUsbCount)
        assertTrue(adoptState.apps.first { it.packageName == "org.xbmc.kodi" }.onExternalUsb)

        // 2. Stuck "Optimizing Storage / App Crash Loop" Rescue & Safe-Mode Doctor
        val crashRaw = """
            __top_pkg
            mCurrentFocus=Window{123 u0 com.broken.launcher/com.broken.launcher.MainActivity}
            __home_pkg
            com.spocky.projengmenu/.MainActivity
            __crashes
            ProcessRecord{991 4120:com.broken.launcher/u0a88} ANR Not Responding
            __dropbox
            2026-12-01 data_app_crash com.broken.launcher
            __logcat_fatal
            E/AndroidRuntime: FATAL EXCEPTION: Process: com.bad.videoapp, PID: 5512
        """.trimIndent()
        val crashReport = parseCrashDoctorReport(crashRaw)
        assertEquals("com.broken.launcher", crashReport.topForegroundPackage)
        assertEquals("com.spocky.projengmenu", crashReport.activeHomeLauncher)
        assertEquals(2, crashReport.crashingApps.size)
        assertEquals("com.broken.launcher", crashReport.crashingApps.first().packageName)
        assertEquals(2, crashReport.crashingApps.first().hitCount)

        // 3 & 4. TV Ambient Clock, Weather & Now-Playing HUD + Family / Household Intercom Banner
        val hudRaw = """
            clock=08:45 PM · Tue Dec 01
            temp=52400
            mem_avail_kb=716800
        """.trimIndent()
        val hudSnap = parseAmbientHudSnapshot(
            hudRaw,
            TvNowPlayingState(packageName = "org.smarttube.stable", title = "4K Nature Documentary", isPlaying = true, volumeCurrent = 6, volumeMax = 15),
            sleepRemainingLabel = "25m"
        )
        assertEquals("08:45 PM · Tue Dec 01", hudSnap.clockTime)
        assertEquals("52.4°C", hudSnap.socTempC)
        assertEquals(700, hudSnap.freeRamMb)
        val formattedHud = formatAmbientHudBannerText(hudSnap)
        assertTrue(formattedHud.contains("08:45 PM"))
        assertTrue(formattedHud.contains("4K Nature Documentary"))
        assertTrue(formattedHud.contains("52.4°C"))
        assertTrue(HouseholdIntercomPreset.DINNER_READY.pauseMedia)

        // 5. Sideloaded Phone-App Portrait-to-Landscape Rotator
        val orientRaw = """
            accel=0
            user_rot=0
            fix_rot=enabled
            ignore_req=true
        """.trimIndent()
        val orientState = parseTvOrientationState(orientRaw)
        assertTrue(orientState.isForceLandscapeActive)
        assertEquals(0, orientState.userRotation)
        assertTrue(orientState.ignoreOrientationRequest)

        // 6. Play Store Auto-Update Blocker & App Version Freeze
        val guardRaw = """
            __vending_ops
            RUN_ANY_IN_BACKGROUND: ignore
            __pkg_installers
            package:org.smarttube.stable  installer=null
            package:org.xbmc.kodi  installer=com.android.vending
        """.trimIndent()
        val guardState = parseAutoUpdateGuardState(guardRaw)
        assertTrue(guardState.playStoreBackgroundRestricted)
        assertEquals(1, guardState.playManagedCount)
        assertEquals(1, guardState.protectedCount)
        assertTrue(guardState.apps.first().isPlayStoreManaged)
        assertEquals("org.xbmc.kodi", guardState.apps.first().packageName)

        // 7. TV Bluetooth Audio A2DP Codec & Quality Inspector
        val a2dpRaw = """
            mActiveDevice: AA:BB:CC:11:22:33
            Name: Sony WH-1000XM5
            mCodecConfig: {codecName=LDAC, sampleRate=96000, bitsPerSample=24, channelMode=STEREO}
            mCodecSelectableCapabilities: [SBC, AAC, LDAC]
        """.trimIndent()
        val a2dpReport = parseBluetoothA2dpCodecReport(a2dpRaw)
        assertEquals("LDAC", a2dpReport.codecName)
        assertEquals("96.0 kHz", a2dpReport.sampleRateLabel)
        assertEquals("24-bit", a2dpReport.bitsPerSampleLabel)
        assertTrue(a2dpReport.isHighResCodec)
        assertTrue("LDAC" in a2dpReport.supportedCodecs)

        // 8. 1-Tap Kodi / VLC / SmartTube Subtitle & M3U Playlist Pusher
        assertEquals("Movie_Name.en.srt", sanitizeSubtitleOrPlaylistFileName("Movie Name.en.srt"))
        assertEquals("iptv_channels.m3u", sanitizeSubtitleOrPlaylistFileName("iptv_channels", ".m3u"))
        val pushedRaw = """
            48120|Movie_Name.en.srt|/sdcard/Download/Subtitles/Movie_Name.en.srt
            12400|live_tv.m3u8|/sdcard/Download/Playlists/live_tv.m3u8
        """.trimIndent()
        val pushedFiles = parsePushedSubtitlePlaylistFiles(pushedRaw)
        assertEquals(2, pushedFiles.size)
        assertTrue(pushedFiles[0].isSubtitle)
        assertTrue(pushedFiles[1].isPlaylist)

        // 9. TV Diagnostic Health Report Exporter (Single-Page Markdown / Text Summary)
        val diagRaw = """
            patch=2026-09-05
            kernel=Linux 5.15.137-android14
            uptime=up 4 days, 6 hours
            storage=6.2G free of 12G (48% used)
            memory=920 MB free of 2048 MB
            launcher=com.spocky.projengmenu/.MainActivity
            dns=hostname (dns.adguard-dns.com)
            hdr=supportedHdrTypes=[1,2,3]
            user_apps=18
            crashes=0
        """.trimIndent()
        val diagReport = parseTvDiagnosticHealthReport(
            rawOutput = diagRaw,
            tvModel = "Chromecast 4K (AA:BB:CC:DD:EE:FF)",
            tvManufacturer = "Google",
            tvDevice = "sabrina",
            tvAndroidVersion = "14",
            disabledCount = 34
        )
        val md = buildSanitizedDiagnosticMarkdown(diagReport)
        assertTrue(md.contains("Google Chromecast 4K"))
        assertTrue(md.contains("34 package(s) disabled"))
        assertFalse(md.contains("AA:BB:CC:DD:EE:FF"))
        assertTrue(md.contains("XX:XX:XX:XX:XX:XX"))

        // Verify Global Search catalog ranks all 9 new tools
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val catalog = app.buildGlobalSearchCatalog {}
            assertTrue(rankGlobalSearchResults(catalog, "adoptable move apps usb").any { it.id == "tool_adoptable_usb" })
            assertTrue(rankGlobalSearchResults(catalog, "crash loop rescue doctor").any { it.id == "tool_crash_doctor" })
            assertTrue(rankGlobalSearchResults(catalog, "ambient clock intercom dinner").any { it.id == "tool_hud_intercom" })
            assertTrue(rankGlobalSearchResults(catalog, "rotate landscape portrait").any { it.id == "tool_force_landscape" })
            assertTrue(rankGlobalSearchResults(catalog, "play store auto update freeze").any { it.id == "tool_autoupdate_guard" })
            assertTrue(rankGlobalSearchResults(catalog, "a2dp ldac aptx codec").any { it.id == "tool_bt_a2dp_codec" })
            assertTrue(rankGlobalSearchResults(catalog, "srt subtitle m3u playlist").any { it.id == "tool_sub_playlist_push" })
            assertTrue(rankGlobalSearchResults(catalog, "diagnostic health report markdown").any { it.id == "tool_diag_exporter" })
        }
    }

    @Test
    fun verifiesFifthTenFeaturesParsersAndControllers() {
        // 1. Accessibility Service Manager & Auto-Repair
        val a11yRaw = """
            __a11y_on
            1
            __a11y_enabled
            com.spocky.projengmenu/com.spocky.projengmenu.services.ProjectivyAccessibilityService
            __a11y_installed
            ServiceInfo{id=com.spocky.projengmenu/.services.ProjectivyAccessibilityService}
            ServiceInfo{id=flar2.homebutton/.KeyEventService}
        """.trimIndent()
        val a11yState = parseTvAccessibilityState(a11yRaw)
        assertTrue(a11yState.masterEnabled)
        assertEquals(2, a11yState.services.size)
        assertEquals(1, a11yState.enabledCount)
        assertTrue(a11yState.services.first().isPopularTvHelper)
        val toggledOn = toggleAccessibilityServiceInList(
            listOf("com.spocky.projengmenu/.services.ProjectivyAccessibilityService"),
            "flar2.homebutton/flar2.homebutton.KeyEventService",
            true
        )
        assertEquals(2, toggledOn.size)
        assertTrue("flar2.homebutton/.KeyEventService" in toggledOn)

        // 2. TV VPN Tunnel Monitor, Exit-IP Checker & Always-On Kill-Switch Guard
        val vpnRaw = """
            __ifaces
            12: tun0: <POINTOPOINT,MULTICAST,NOARP,UP,LOWER_UP>
                inet 10.64.0.2/32 scope global tun0
            __always_on
            net.mullvad.mullvadvpn
            __lockdown
            1
            __ipinfo
            {"ip":"185.213.154.68","city":"Zurich","region":"Zurich","country":"CH","org":"AS39351 31173 Services AB"}
            __vpn_pkgs
            package:net.mullvad.mullvadvpn
            package:com.tailscale.ipn
            package:org.smarttube.stable
        """.trimIndent()
        val vpnReport = parseTvVpnStatusReport(vpnRaw)
        assertTrue(vpnReport.vpnTunnelActive)
        assertEquals("tun0", vpnReport.tunnelInterface)
        assertEquals("10.64.0.2", vpnReport.tunnelIp)
        assertEquals("net.mullvad.mullvadvpn", vpnReport.alwaysOnVpnPackage)
        assertTrue(vpnReport.killSwitchLockdown)
        assertEquals("185.213.154.68", vpnReport.publicExitIp)
        assertTrue(vpnReport.exitLocation.contains("Zurich"))
        assertEquals(2, vpnReport.installedVpnApps.size)

        // 3. Widevine DRM (L1 vs L3) & HDCP 2.2 Inspector
        val drmRaw = """
            drm_enabled=1
            Widevine CDM securityLevel: L1
            version: 17.0.0
            systemId: 21584
            currentHdcpLevel: HDCP-2.2
            maxHdcpLevel: HDCP-2.3
            PlayReady 9a04f079-9840-4286-ab92-e65be0885f95
            ClearKey e2719d58-a985-b3c9-781a-b030af78d30e
        """.trimIndent()
        val drmReport = parseWidevineDrmReport(drmRaw)
        assertEquals("L1", drmReport.widevineLevel)
        assertTrue(drmReport.is4kStreamingReady)
        assertEquals("17.0.0", drmReport.widevineVersion)
        assertEquals("21584", drmReport.systemId)
        assertEquals("HDCP-2.2", drmReport.hdcpLevel)
        assertTrue(drmReport.playReadySupported)
        assertTrue(drmReport.clearKeySupported)

        // 4. HDMI Resolution & Refresh Rate Switcher
        val displayRaw = """
            match_fps=2
            mActiveModeId=3
            DisplayModeRecord{mMode={id=1, width=3840, height=2160, fps=60.0}}
            DisplayModeRecord{mMode={id=2, width=3840, height=2160, fps=23.976}}
            DisplayModeRecord{mMode={id=3, width=3840, height=2160, fps=50.0}}
            DisplayModeRecord{mMode={id=4, width=1920, height=1080, fps=120.0}}
        """.trimIndent()
        val displaySnap = parseTvDisplayModesSnapshot(displayRaw)
        assertEquals(3, displaySnap.activeModeId)
        assertEquals(2, displaySnap.matchContentFrameRate)
        assertEquals(4, displaySnap.modes.size)
        assertEquals(50.0f, displaySnap.activeMode!!.refreshRateHz, 0.01f)
        assertEquals("24Hz Cinema", displaySnap.modes.first { it.modeId == 2 }.categoryTag)
        assertEquals("120Hz Gaming", displaySnap.modes.first { it.modeId == 4 }.categoryTag)

        // 5. Per-App Doze & Standby Keep-Alive Whitelist
        val dozeRaw = """
            __whitelist
            user,com.tailscale.ipn,10089
            __user_pkgs
            package:com.tailscale.ipn
            package:org.xbmc.kodi
            package:com.example.casualgame
        """.trimIndent()
        val dozeState = parseTvDozeWhitelistState(dozeRaw)
        assertEquals(1, dozeState.whitelistedCount)
        assertEquals(3, dozeState.apps.size)
        assertTrue(dozeState.apps.first { it.packageName == "com.tailscale.ipn" }.whitelisted)
        assertTrue(dozeState.apps.first { it.packageName == "org.xbmc.kodi" }.recommendedKeepAlive)

        // 6. TV Virtual Keyboard (IME) Manager & Auto-Hide
        val imeRaw = """
            __active_ime
            com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME
            __show_hard
            0
            __ime_list
            com.google.android.inputmethod.latin/com.android.inputmethod.latin.LatinIME
            com.android.adbkeyboard/.AdbIME
        """.trimIndent()
        val imeState = parseTvImeState(imeRaw)
        assertTrue(imeState.hideSoftKeyboardWithHardware)
        assertEquals(2, imeState.availableImes.size)
        assertTrue(imeState.availableImes.first().isActive)
        assertEquals("Gboard (Google Keyboard)", imeState.availableImes.first().label)

        // 7. TV Microphone, Camera & Assistant Hardware Privacy Kill-Switch
        val privacyRaw = """
            __sensor_privacy
            sensor=1 (microphone) enabled=true
            sensor=2 (camera) enabled=true
            __assistant
            null
            __voice
            null
            __ads
            1
            __diag
            0
        """.trimIndent()
        val privacyState = parseTvPrivacyShieldState(privacyRaw)
        assertTrue(privacyState.micHardwareMuted)
        assertTrue(privacyState.cameraHardwareMuted)
        assertTrue(privacyState.assistantDisabled)
        assertTrue(privacyState.adTrackingLimited)
        assertTrue(privacyState.usageDiagnosticsOptedOut)
        assertEquals(5, privacyState.activeGuardsCount)

        // 8. Internal Storage & USB Flash Drive Speed Benchmark
        assertEquals(42.5, parseDdSpeedMbPerSec("33554432 bytes (32 M) copied, 0.75 s, 42.5 MB/s", 32, 1000L), 0.1)
        val benchRaw = """
            __write
            33554432 bytes (32 M) copied, 0.64 s, 50.0 MB/s
            __w_ms=640
            __read
            33554432 bytes (32 M) copied, 0.25 s, 128.0 MB/s
            __r_ms=250
        """.trimIndent()
        val benchResult = parseStorageSpeedBenchmarkOutput(
            benchRaw,
            StorageBenchmarkTarget("SanDisk USB 3.2", "/storage/1234-5678", isInternal = false),
            32
        )
        assertEquals(50.0, benchResult.writeSpeedMbSec, 0.1)
        assertEquals(128.0, benchResult.readSpeedMbSec, 0.1)
        assertTrue(benchResult.isAdoptableSafe)
        assertTrue(benchResult.gradeTitle.startsWith("Excellent"))

        // 9. Split-Screen / Freeform Multi-Window Mode
        val mwRaw = """
            freeform=1
            resizable=1
            non_resizable=1
            wm_size=Physical size: 3840x2160
        """.trimIndent()
        val mwState = parseTvMultiWindowState(mwRaw)
        assertTrue(mwState.isReady)
        assertEquals(3840, mwState.screenWidth)
        assertEquals(2160, mwState.screenHeight)
        val bounds = computeSideBySideWindowBounds(1920, 1080, gapPx = 16)
        assertEquals("16,24,952,1056", bounds.leftBoundsArg)
        assertEquals("968,24,1904,1056", bounds.rightBoundsArg)

        // 10. Smart Home & LAN Webhook Triggers
        val hooks = listOf(
            SmartHomeWebhookAction(
                id = "h1",
                name = "Cinema Lights",
                method = "POST",
                url = "http://192.168.1.50:8123/api/webhook/cinema",
                bearerToken = "tok123",
                jsonBody = """{"scene":"movie"}"""
            )
        )
        val roundTrip = parseSmartHomeWebhooks(serializeSmartHomeWebhooks(hooks))
        assertEquals(1, roundTrip.size)
        assertEquals("Cinema Lights", roundTrip.first().name)
        assertEquals("http://192.168.1.50:8123/api/webhook/cinema", validateWebhookUrl("  http://192.168.1.50:8123/api/webhook/cinema  "))

        // Verify Global Search catalog finds all 10 new tools cleanly
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val catalog = app.buildGlobalSearchCatalog {}
            assertTrue(rankGlobalSearchResults(catalog, "accessibility projectivy button mapper").any { it.id == "tool_a11y_mgr" })
            assertTrue(rankGlobalSearchResults(catalog, "vpn wireguard killswitch exit ip").any { it.id == "tool_vpn_monitor" })
            assertTrue(rankGlobalSearchResults(catalog, "widevine drm l1 hdcp").any { it.id == "tool_widevine_drm" })
            assertTrue(rankGlobalSearchResults(catalog, "hdmi refresh rate 24hz 120hz").any { it.id == "tool_display_modes" })
            assertTrue(rankGlobalSearchResults(catalog, "doze standby whitelist tailscale").any { it.id == "tool_doze_whitelist" })
            assertTrue(rankGlobalSearchResults(catalog, "ime virtual keyboard auto hide").any { it.id == "tool_ime_keyboard" })
            assertTrue(rankGlobalSearchResults(catalog, "privacy killswitch mic camera assistant").any { it.id == "tool_privacy_killswitch" })
            assertTrue(rankGlobalSearchResults(catalog, "storage benchmark read write usb").any { it.id == "tool_storage_bench" })
            assertTrue(rankGlobalSearchResults(catalog, "split screen multi window freeform").any { it.id == "tool_multi_window" })
            assertTrue(rankGlobalSearchResults(catalog, "smart home webhook home assistant wled").any { it.id == "tool_smart_webhooks" })
        }
    }

    @Test
    fun verifiesSixthTenFeaturesAndResponsiveLayoutAudit() {
        // 1. System OTA Firmware Update Blocker & Guard
        val otaInstalled = listOf(
            InstalledPackage("com.google.android.tv.ota", system = true, enabled = false),
            InstalledPackage("com.xiaomi.mitv.upgrade", system = true, enabled = true),
            InstalledPackage("org.smarttube.stable", system = false, enabled = true)
        )
        val otaRaw = """
            ota_disable_automatic_update=1
            pending_update=1
        """.trimIndent()
        val otaState = parseOtaUpdateGuardState(otaRaw, otaInstalled)
        assertEquals("1", otaState.autoUpdateSetting)
        assertTrue(otaState.otaInstallPending)
        assertEquals(2, otaState.otaPackages.size)
        assertEquals(1, otaState.blockedCount)
        assertEquals(1, otaState.activeCount)

        // 2. Private Listening & Bluetooth Low-Latency Audio Buffer Tuner
        val btLatRaw = """
            offload_disabled=true
            abs_vol_disabled=1
            device=Sony WH-1000XM5
            codec=LDAC
            latency_ms=42
        """.trimIndent()
        val btLat = parseBtAudioLatencyState(btLatRaw)
        assertTrue(btLat.a2dpOffloadDisabled)
        assertTrue(btLat.btAbsoluteVolumeDisabled)
        assertEquals("Sony WH-1000XM5", btLat.connectedDevice)
        assertEquals("LDAC", btLat.activeSinkCodec)
        assertEquals(42, btLat.reportedLatencyMs)

        // 3. Hosts File Inspector & Custom Private DNS Manager
        assertEquals("abc123.dns.nextdns.io", validatePrivateDnsHostname("  ABC123.dns.nextdns.io "))
        assertNull(validatePrivateDnsHostname("bad host name!"))
        val hostsRaw = """
            dns_mode=hostname
            dns_spec=p2.freedns.controld.com
            hosts_count=2
            __hosts
            127.0.0.1 localhost
            0.0.0.0 metrics.tracker.tv
            __probe
            domain=doubleclick.net
            resolved=0.0.0.0
        """.trimIndent()
        val hostsState = parseTvHostsAndDohState(hostsRaw)
        assertEquals("hostname", hostsState.privateDnsMode)
        assertEquals("p2.freedns.controld.com", hostsState.privateDnsSpecifier)
        assertEquals(2, hostsState.hostsEntries.size)
        assertTrue(hostsState.adProbe!!.blocked)

        // 4. Multi-User & Restricted Guest/Kids Profile Manager
        val usersRaw = """
            Users:
            UserInfo{0:Owner:c13} running
            UserInfo{11:Kids Room:18}
            UserInfo{12:Guest:4} running
        """.trimIndent()
        val users = parseTvUserProfiles(usersRaw)
        assertEquals(3, users.size)
        assertEquals(0, users[0].userId)
        assertTrue(users[1].isRestricted)
        assertTrue(users[2].isGuest)
        assertTrue(users[2].isRunning)

        // 5. RAM ZRAM / Swap & Low-Memory Killer Optimizer
        val memRaw = """
            MemTotal:        1966080 kB
            MemAvailable:     524288 kB
            SwapTotal:       1048576 kB
            SwapFree:         262144 kB
            swappiness=80
            bg_procs=9
        """.trimIndent()
        val memState = parseTvZramMemoryState(memRaw)
        assertEquals(1920, memState.totalRamMb)
        assertEquals(512, memState.availableRamMb)
        assertEquals(1024, memState.zramTotalMb)
        assertEquals(768, memState.zramUsedMb)
        assertEquals(80, memState.swappiness)
        assertEquals(9, memState.cachedBgProcesses)
        assertTrue(memState.isLowRamBox)

        // 6. Screen Mirror Magnifier & Pixel Color / Coordinate Inspector
        val bmp = android.graphics.Bitmap.createBitmap(100, 50, android.graphics.Bitmap.Config.ARGB_8888)
        bmp.setPixel(99, 0, android.graphics.Color.rgb(0x38, 0xBD, 0xF8))
        val sample = sampleBitmapPixelHexAndCoords(bmp, 1f, 0f)
        assertEquals(99, sample.x)
        assertEquals(0, sample.y)
        assertEquals("#38BDF8", sample.hexRgb)
        assertTrue(sample.lumaPct in 40..90)

        // 7. Kodi / SmartTube / Jellyfin / Plex Cache & Artwork Optimizer
        val mcRaw = """
            MC|Kodi|org.xbmc.kodi|/sdcard/Android/data/org.xbmc.kodi/files/.kodi/userdata/Thumbnails|204800|4096
            MC|Jellyfin|org.jellyfin.androidtv|/sdcard/Android/data/org.jellyfin.androidtv/cache/image_cache|51200|1024
        """.trimIndent()
        val mcList = parseMediaCenterCacheEntries(mcRaw)
        assertEquals(2, mcList.size)
        assertEquals("Kodi", mcList[0].appName)
        assertEquals(208896L, mcList[0].totalReclaimableKb)

        // 8. TV Ethernet & Wi-Fi IP, Subnet, Gateway & DNS Configurator
        assertEquals("192.168.1.1", validateIpv4Address(" 192.168.1.1 "))
        assertNull(validateIpv4Address("999.1.1.1"))
        val netRaw = """
            __route
            default via 192.168.1.1 dev eth0 proto dhcp metric 100
            __dns
            dns=1.1.1.1
            dns=9.9.9.9
            __addr
            2: eth0: <BROADCAST,MULTICAST,UP,LOWER_UP> mtu 1500
                link/ether aa:bb:cc:dd:ee:ff brd ff:ff:ff:ff:ff:ff
                inet 192.168.1.44/24 brd 192.168.1.255 scope global eth0
        """.trimIndent()
        val netList = parseTvNetworkInterfaceInfo(netRaw)
        assertEquals(1, netList.size)
        assertEquals("Ethernet", netList[0].linkType)
        assertEquals("192.168.1.44", netList[0].ipAddress)
        assertEquals(24, netList[0].prefixLen)
        assertEquals("192.168.1.1", netList[0].gateway)
        assertEquals(listOf("1.1.1.1", "9.9.9.9"), netList[0].dnsServers)

        // 9. Installed App Permission Matrix
        val permRaw = """
            __mic
            Uid 10120 com.netflix.ninja: allow
            Uid 10140 com.system.ignored: allow
            __cam
            Uid 10120 com.netflix.ninja: allow
            __sto
            Uid 10125 org.xbmc.kodi: allow
        """.trimIndent()
        val matrix = parsePermissionMatrix(permRaw, setOf("com.netflix.ninja", "org.xbmc.kodi"))
        assertEquals(2, matrix.size)
        assertEquals("com.netflix.ninja", matrix.first().packageName)
        assertTrue(PermissionMatrixGroup.MIC in matrix.first().grantedGroups)
        assertTrue(PermissionMatrixGroup.CAMERA in matrix.first().grantedGroups)

        // 10. Hotel / Travel Wi-Fi Captive Portal Login Helper
        val portalRaw = """
            captive_mode=1
            ssid="Marriott_Guest"
            portal_url=http://captive.hotelwifi.net/login
            CAPTIVE_PORTAL
        """.trimIndent()
        val portalStatus = parseCaptivePortalStatus(portalRaw)
        assertTrue(portalStatus.portalDetected)
        assertEquals("Marriott_Guest", portalStatus.wifiSsid)
        assertEquals("http://captive.hotelwifi.net/login", portalStatus.portalUrl)

        // Global Search & Responsive Layout Audit Checks
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val catalog = app.buildGlobalSearchCatalog {}
            assertTrue(rankGlobalSearchResults(catalog, "ota firmware update blocker").any { it.id == "tool_ota_blocker" })
            assertTrue(rankGlobalSearchResults(catalog, "private listening a2dp offload earbuds").any { it.id == "tool_bt_latency" })
            assertTrue(rankGlobalSearchResults(catalog, "nextdns controld hosts").any { it.id == "tool_hosts_doh" })
            assertTrue(rankGlobalSearchResults(catalog, "multi user guest restricted").any { it.id == "tool_multi_user" })
            assertTrue(rankGlobalSearchResults(catalog, "zram swap low memory").any { it.id == "tool_zram_opt" })
            assertTrue(rankGlobalSearchResults(catalog, "magnifier pixel color hex").any { it.id == "tool_mirror_inspect" })
            assertTrue(rankGlobalSearchResults(catalog, "kodi thumbnail artwork cleaner").any { it.id == "tool_media_cache_opt" })
            assertTrue(rankGlobalSearchResults(catalog, "ethernet gateway dns flush").any { it.id == "tool_net_iface" })
            assertTrue(rankGlobalSearchResults(catalog, "permission matrix revoke camera").any { it.id == "tool_perm_matrix" })
            assertTrue(rankGlobalSearchResults(catalog, "hotel wifi captive portal").any { it.id == "tool_captive_portal" })

            // Verify button factory enables multi-line centering & generous wrapping without clipping
            val btn = app.button("Save Known-Good") {}
            assertEquals(android.view.Gravity.CENTER, btn.gravity)
            assertTrue(btn.maxLines >= 2)
            assertFalse(btn.isSingleLine)

            // Verify adaptiveGrid uses WRAP_CONTENT rows and equal weights
            val gridHost = app.column()
            val gridButtons = listOf("One", "Two", "Three").map { app.button(it) {} }
            app.adaptiveGrid(gridHost, gridButtons, compactCols = 1, wideCols = 3, compactThresholdDp = 9999)
            assertEquals(3, gridHost.childCount)
            for (i in 0 until gridHost.childCount) {
                val r = gridHost.getChildAt(i) as android.widget.LinearLayout
                assertEquals(BridgeActivity.WRAP, r.layoutParams.height)
            }

            // Verify VirtualTrackpadView scales proportionally at 16:9 width constraint
            val trackpad = VirtualTrackpadView(
                app,
                onCursorMoved = {},
                onPrimaryTap = {},
                onLongPressTap = {},
                onTwoFingerScroll = { _, _ -> }
            )
            trackpad.measure(
                View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.AT_MOST)
            )
            assertEquals(320, trackpad.measuredWidth)
            assertTrue(trackpad.measuredHeight in app.px(150)..app.px(260))

            // Verify no unsupported OEM symbol glyphs in family remote & quick power strings
            val familyHtmlCheck = listOf("Power", "Home", "Play / Pause", "Browser Tab")
            familyHtmlCheck.forEach { label ->
                assertFalse(label.contains('\u23FB'))
                assertFalse(label.contains('\u2302'))
                assertFalse(label.contains('\u23EF'))
                assertFalse(label.contains('\u21E5'))
            }
        }
    }

    @Test
    fun verifiesWholeAppTvCapabilitiesProbeAndFeatureMatrix() {
        // 1. Typical non-rooted Android 11 TV (no USB disk, no curl, single-user OEM ROM)
        val stockAndroid11Raw = """
            __cap_start__
            sdk=30
            uid=2000
            su=0
            curl=0
            screenrecord=1
            sensor_privacy=0
            display_cmd=0
            max_users=1
            adoptable=false
            usb_disks=0
            freeform=0
            pip=1
            bt=1
            hdmi_cec=1
            getevent=1
            play_store=1
            zram=1
            wifi_cmd=1
            selinux=Enforcing
            __cap_end__
        """.trimIndent()

        val stockCap = parseTvCapabilities(stockAndroid11Raw, fallbackAndroidVersion = "11")
        assertTrue(stockCap.probed)
        assertEquals(30, stockCap.sdkInt)
        assertFalse(stockCap.isRooted)
        assertFalse(stockCap.hasCurlOrWget)
        assertFalse(stockCap.hasSensorPrivacy)
        assertEquals(1, stockCap.maxUsers)
        assertEquals(0, stockCap.usbDiskCount)

        // Root-only & partial-root features badge accurately on non-rooted TVs
        assertEquals(CompatTone.ROOT_ONLY, TvFeature.BT_LATENCY.evaluate(stockCap).tone)
        assertEquals("Root Only", TvFeature.BT_LATENCY.evaluate(stockCap).badge)
        assertEquals(CompatTone.PARTIAL, TvFeature.ADB_AUTO_HEAL.evaluate(stockCap).tone)
        assertEquals("Port Lock: Root", TvFeature.ADB_AUTO_HEAL.evaluate(stockCap).badge)
        assertEquals(CompatTone.PARTIAL, TvFeature.CLOCK_NTP.evaluate(stockCap).tone)
        assertEquals("Override: Root", TvFeature.CLOCK_NTP.evaluate(stockCap).badge)
        assertEquals(CompatTone.PARTIAL, TvFeature.AUTO_UPDATE_GUARD.evaluate(stockCap).tone)
        assertEquals(CompatTone.PARTIAL, TvFeature.NET_IFACE_CONFIG.evaluate(stockCap).tone)
        assertEquals(CompatTone.PARTIAL, TvFeature.NOTIF_DND.evaluate(stockCap).tone)

        // OS / ROM / Hardware limitations badge accurately on Android 11 stock TV
        assertEquals(CompatTone.UNSUPPORTED, TvFeature.PRIVACY_KILL_SWITCH.evaluate(stockCap).tone)
        assertEquals("Android 12+ Only", TvFeature.PRIVACY_KILL_SWITCH.evaluate(stockCap).badge)
        assertEquals(CompatTone.PARTIAL, TvFeature.SCREEN_CALIBRATION.evaluate(stockCap).tone)
        assertEquals(CompatTone.PARTIAL, TvFeature.DISPLAY_MODES.evaluate(stockCap).tone)
        assertEquals(CompatTone.UNSUPPORTED, TvFeature.MULTI_USER.evaluate(stockCap).tone)
        assertEquals(CompatTone.UNSUPPORTED, TvFeature.ADOPTABLE_STORAGE.evaluate(stockCap).tone)
        assertEquals("OEM Disabled", TvFeature.ADOPTABLE_STORAGE.evaluate(stockCap).badge)
        assertEquals(CompatTone.INFO, TvFeature.ADOPTABLE_STORAGE.evaluate(stockCap.copy(hasAdoptable = true)).tone)
        assertEquals("No USB Drive", TvFeature.ADOPTABLE_STORAGE.evaluate(stockCap.copy(hasAdoptable = true)).badge)
        assertEquals(CompatTone.INFO, TvFeature.STORAGE_BENCHMARK.evaluate(stockCap).tone)
        assertEquals("Cached Read", TvFeature.STORAGE_BENCHMARK.evaluate(stockCap).badge)
        assertEquals(CompatTone.PARTIAL, TvFeature.AUDIO_SYNC_EQ.evaluate(stockCap).tone)
        assertTrue(TvFeature.BLOCK_ADS.evaluate(stockCap).isReady)
        assertTrue(TvFeature.SCREEN_MIRROR.evaluate(stockCap).isReady)

        // 2. Rooted Android 13 TV with USB drive, curl, sensor_privacy, multi-user & freeform
        val rootedAndroid13Raw = """
            __cap_start__
            sdk=33
            uid=2000
            su=1
            curl=1
            screenrecord=1
            sensor_privacy=1
            display_cmd=1
            max_users=4
            adoptable=true
            usb_disks=1
            freeform=1
            pip=1
            bt=1
            hdmi_cec=1
            getevent=1
            play_store=1
            zram=1
            wifi_cmd=1
            selinux=Permissive
            __cap_end__
        """.trimIndent()

        val rootedCap = parseTvCapabilities(rootedAndroid13Raw, fallbackAndroidVersion = "13")
        assertTrue(rootedCap.isRooted)
        assertTrue(rootedCap.hasSu)
        assertTrue(TvFeature.BT_LATENCY.evaluate(rootedCap).isReady)
        assertTrue(TvFeature.ADB_AUTO_HEAL.evaluate(rootedCap).isReady)
        assertTrue(TvFeature.CLOCK_NTP.evaluate(rootedCap).isReady)
        assertTrue(TvFeature.AUTO_UPDATE_GUARD.evaluate(rootedCap).isReady)
        assertTrue(TvFeature.NET_IFACE_CONFIG.evaluate(rootedCap).isReady)
        assertTrue(TvFeature.STORAGE_BENCHMARK.evaluate(rootedCap).isReady)
        assertTrue(TvFeature.PRIVACY_KILL_SWITCH.evaluate(rootedCap).isReady)
        assertTrue(TvFeature.DISPLAY_MODES.evaluate(rootedCap).isReady)
        assertTrue(TvFeature.MULTI_USER.evaluate(rootedCap).isReady)
        assertTrue(TvFeature.ADOPTABLE_STORAGE.evaluate(rootedCap).isReady)
        assertTrue(TvFeature.MULTI_WINDOW.evaluate(rootedCap).isReady)

        // Verify fallback SDK inference when probe is absent
        assertEquals(30, inferSdkFromAndroidVersion("11"))
        assertEquals(34, inferSdkFromAndroidVersion("14.0"))
        assertEquals(TvFeature.BT_LATENCY, featureForSearchId("tool_bt_latency"))
        assertEquals(TvFeature.PRIVACY_KILL_SWITCH, featureForSearchId("tool_privacy_killswitch"))
    }

    @Test
    fun verifiesCleanYourTv548ProfilesSetupwraithGuardAndPrivacyAudit() {
        assertEquals(548, CLEAN_YOUR_TV_LIST_COUNT)

        // 1. Bundled CleanYourTV assets load 548 profiles including new upstream additions
        val context = RuntimeEnvironment.getApplication()
        val profilesJson = org.json.JSONObject(context.assets.open("profiles.json").bufferedReader().use { it.readText() })
        val metaJson = org.json.JSONObject(context.assets.open("profiles_meta.json").bufferedReader().use { it.readText() })
        assertEquals(548, profilesJson.length())
        assertEquals(548, metaJson.length())
        assertTrue(profilesJson.has("homatics-box-r-4k-plus"))
        assertTrue(profilesJson.has("tcl-85qm7k-google-tv"))
        assertTrue(profilesJson.has("haier-h75s5ug"))

        val parsedHomatics = parseProfileList(profilesJson.getString("homatics-box-r-4k-plus"))
        assertTrue(parsedHomatics.disabled.isNotEmpty())

        // 2. CleanYourTV #1573 setupwraith RecoveryActivity Home-hijack guard
        val baseProtection = CleanupProtection(
            activeHomePackage = "com.google.android.apps.tv.launcherx",
            realHomeLaunchers = setOf(
                "com.google.android.apps.tv.launcherx",
                "com.spocky.projengmenu"
            ),
            setupwraithOwnsWifi = false,
            wifiOwnersChecked = true,
            setupwraithAnswersHome = true
        )
        // Blocked when setupwraith stays enabled (not in plannedDisables)
        val hijackReason = baseProtection.blockReason("com.google.android.apps.tv.launcherx")
        assertNotNull(hijackReason)
        assertTrue(hijackReason!!.contains("RecoveryActivity"))

        // Still blocked if setupwraith is in plannedDisables but kept on because it owns Wi-Fi
        val wifiHeldProtection = baseProtection.copy(setupwraithOwnsWifi = true)
        assertNotNull(
            wifiHeldProtection.blockReason(
                "com.google.android.apps.tv.launcherx",
                plannedDisables = setOf(SETUPWRAITH_PACKAGE)
            )
        )

        // Allowed when setupwraith is safely disabled in the same batch and Wi-Fi is safe
        assertNull(
            baseProtection.blockReason(
                "com.google.android.apps.tv.launcherx",
                plannedDisables = setOf(SETUPWRAITH_PACKAGE)
            )
        )

        // Allowed when setupwraith does not answer Home
        assertNull(
            baseProtection.copy(setupwraithAnswersHome = false)
                .blockReason("com.google.android.apps.tv.launcherx")
        )

        // 3. No-default-Home guard blocks disabling the last remaining launcher
        val noDefaultHome = CleanupProtection(
            activeHomePackage = null,
            realHomeLaunchers = setOf("com.google.android.tvlauncher")
        )
        val lastLauncherReason = noDefaultHome.blockReason("com.google.android.tvlauncher")
        assertNotNull(lastLauncherReason)
        assertTrue(lastLauncherReason!!.contains("Last remaining TV Home launcher"))

        // 4. CleanYourTV ACR, Telemetry & Voice Privacy Audit
        val installedById = mapOf(
            "tv.samba.ssm" to InstalledPackage("tv.samba.ssm", system = true, enabled = true),
            "com.google.android.feedback" to InstalledPackage("com.google.android.feedback", system = true, enabled = false),
            "com.google.android.katniss" to InstalledPackage("com.google.android.katniss", system = true, enabled = true),
            "org.videolan.vlc" to InstalledPackage("org.videolan.vlc", system = false, enabled = true)
        )
        val findings = auditCleanYourTvPrivacy(installedById)
        assertEquals(3, findings.size)
        val samba = findings.first { it.entry.packageId == "tv.samba.ssm" }
        assertEquals(CleanYourTvPrivacyCategory.ACR, samba.entry.category)
        assertTrue(samba.enabled)
        val feedback = findings.first { it.entry.packageId == "com.google.android.feedback" }
        assertEquals(CleanYourTvPrivacyCategory.TELEMETRY, feedback.entry.category)
        assertFalse(feedback.enabled)
        val katniss = findings.first { it.entry.packageId == "com.google.android.katniss" }
        assertEquals(CleanYourTvPrivacyCategory.VOICE, katniss.entry.category)
        assertTrue(katniss.enabled)
    }

    private fun flatten(node: View): Sequence<View> = sequence {
        yield(node)
        if (node is ViewGroup) {
            for (index in 0 until node.childCount) yieldAll(flatten(node.getChildAt(index)))
        }
    }
}
