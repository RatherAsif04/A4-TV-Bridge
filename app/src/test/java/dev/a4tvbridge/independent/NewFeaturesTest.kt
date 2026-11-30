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

        assertEquals("Moonlight", displayName("com.limelight"))
        assertEquals("Nova Video Player", displayName("org.courville.nova"))
        assertEquals("LocalSend", displayName("org.localsend.localsend_app"))
    }

    private fun flatten(node: View): Sequence<View> = sequence {
        yield(node)
        if (node is ViewGroup) {
            for (index in 0 until node.childCount) yieldAll(flatten(node.getChildAt(index)))
        }
    }
}
