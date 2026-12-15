package dev.a4tvbridge.independent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ParsersTest {
    @Test fun localSearchStaysOnItsPrivateNetworkAndSkipsLocalAndBroadcastAddresses() {
        fun ip(value: String) = java.net.InetAddress.getByName(value) as java.net.Inet4Address
        val smallNetwork = localTvCandidates(ip("192.168.24.6"), 29)
        assertEquals(listOf("192.168.24.1", "192.168.24.2", "192.168.24.3", "192.168.24.4", "192.168.24.5"), smallNetwork)
        assertEquals(253, localTvCandidates(ip("10.1.31.2"), 16).size)
        assertTrue(localTvCandidates(ip("203.0.113.10"), 24).isEmpty())
        assertTrue(localTvCandidates(ip("127.0.0.1"), 24).isEmpty())
    }

    @Test fun acceptsPortInAddressAndIpv6() {
        assertEquals(TvAddress("192.0.2.31", 5555), TvAddress.parse(" 192.0.2.31 "))
        assertEquals(TvAddress("192.0.2.31", 8844), TvAddress.parse("192.0.2.31:8844"))
        assertEquals(TvAddress("2001:db8::1", 8844), TvAddress.parse("[2001:db8::1]:8844"))
        assertEquals(TvAddress("2001:db8::1", 5555), TvAddress.parse("2001:db8::1"))
        assertNull(TvAddress.parse("192.0.2.31:99999"))
        assertNull(TvAddress.parse("http://192.0.2.31"))
    }
    @Test fun readsDeviceCountersAndComputesDelta() {
        val sample = DeviceReading.parse("""
            __cpu
            cpu 25 1 10 60 4 0 0 0
            __memory
            MemTotal:       2048 kB
            MemAvailable:   1024 kB
            __disk
            /dev/block/dm-0 10000 7000 3000 70% /data
            __network
                lo: 9999 0 0 0 0 0 0 0 9999 0
              eth0: 120 0 0 0 0 0 0 0 340 0
             wlan0: 20 0 0 0 0 0 0 0 60 0
            __uptime
            5412.42 50.00
        """.trimIndent())
        assertEquals(50, sample.ramUsage)
        assertEquals(70, sample.diskUsage)
        assertEquals(140L, sample.received)
        assertEquals(400L, sample.transmitted)
        assertEquals(5412L, sample.uptimeSeconds)
        assertEquals(50, sample.cpuUsage(DeviceReading(cpuTotal = 80, cpuIdle = 54)))
        assertNull(sample.cpuUsage(null))
        assertNull(sample.cpuUsage(DeviceReading(cpuTotal = 900, cpuIdle = 500)))
    }

    @Test fun distinguishesUnavailableCountersFromZero() {
        val sample = DeviceReading.parse("__cpu\ncpu broken\n__network\nPermission denied")
        assertNull(sample.ramUsage)
        assertNull(sample.diskUsage)
        assertNull(sample.received)
        assertNull(sample.cpuUsage(sample))
    }

    @Test fun groupsMemoryForAndroidPssAndRssFormats() {
        val pss = parseProcessMemory("""
            Total PSS by process:
               124,078K: com.example.tv (pid 1111 / activities)
                25,000K: com.example.tv:player (pid 2222)
                12,340K: system (pid 3333)

            Total PSS by OOM adjustment:
                999,999K: example.not_a_process (pid 4444)
        """.trimIndent())
        assertEquals(listOf(ProcessMemory("com.example.tv", 149078, 2),
            ProcessMemory("system", 12340, 1)), pss)
        assertEquals(listOf(ProcessMemory("com.example.tv", 111, 2)),
            parseProcessRss("RSS NAME\n0 kernel_thread\n100 com.example.tv\n11 com.example.tv:player"))
    }

    @Test fun readsPackageRowsAndCorrespondingRemarks() {
        assertEquals(listOf(CleanupItem("com.example.suggested", "Vendor recommendations")),
            cleanupEntries("# supported model\ncom.example.suggested # Vendor recommendations\n" +
                "com.example.suggested\nthis is not a package"))
    }

    @Test fun confinesFilesToSharedStorage() {
        assertEquals("/sdcard/Movies/holiday.mkv", TvPath.child("/sdcard/Movies", "holiday.mkv"))
        assertThrows(IllegalArgumentException::class.java) { TvPath.folder("/sdcard/../data") }
        assertThrows(IllegalArgumentException::class.java) { TvPath.folder("/sdcard-other") }
        assertFalse(TvPath.validName("side/path"))
        assertEquals("'name'\"'\"'s video'", shellText("name's video"))
    }

    @Test fun parsesWifiSnapshotAndAppTrafficFormats() {
        val wifi = parseWifiSnapshot("mWifiInfo SSID: \"HomeNet\", RSSI: -54, Link speed: 866Mbps, Frequency: 5180MHz")
        assertEquals("Wi-Fi", wifi.transport)
        assertEquals(866, wifi.linkSpeedMbps)
        assertEquals(5180, wifi.frequencyMhz)
        assertEquals(-54, wifi.rssiDbm)
        assertEquals("5 GHz (5180 MHz)", wifi.bandLabel)

        val eth = parseWifiSnapshot("2: eth0: <BROADCAST,MULTICAST,UP,LOWER_UP> mtu 1500")
        assertEquals("Ethernet", eth.transport)

        val uids = parseUidPackages("package:org.smarttube.stable uid:10123\npackage:com.google.android.youtube.tv uid:10124")
        val qtaguid = parseQtaguidTraffic(
            "idx iface acct_tag_hex uid_tag_int cnt_set rx_bytes rx_packets tx_bytes tx_packets\n" +
                "1 lo 0x0 10123 0 99999 10 99999 10\n" +
                "2 wlan0 0x0 10123 0 5000 5 1000 2\n" +
                "3 wlan0 0x0 10124 0 2000 2 500 1",
            uids
        )
        assertEquals(2, qtaguid.size)
        assertEquals("SmartTube", qtaguid[0].label)
        assertEquals(6000L, qtaguid[0].totalBytes)

        val netstats = parseNetstatsUidTraffic(
            "ident=[{type=WIFI}] uid=10124 set=DEFAULT\n  st=1700000 rb=8000 rp=4 tb=2000 tp=2",
            uids
        )
        assertEquals(1, netstats.size)
        assertEquals("YouTube", netstats[0].label)
        assertEquals(10000L, netstats[0].totalBytes)
    }

    @Test fun resolvesAppBadgesAndThemeConfigs() {
        assertEquals("ST", AppBrandRegistry.resolve("org.smarttube.stable").monogram)
        assertEquals("JF", AppBrandRegistry.resolve("org.jellyfin.androidtv").monogram)
        assertEquals("YT", AppBrandRegistry.resolve("com.google.android.youtube.tv").monogram)
        val json = themeConfigJson(HomeThemePreset.NORDIC_SLATE)
        assertTrue(json.contains("\"nordic-slate\""))
        assertTrue(json.contains("RatherAsif04"))
    }

    @Test fun autoMatchesProfilesAndCleanYourTvSafetyGuards() {
        val profiles = mapOf(
            "xiaomi-mitv-mooq0" to parseProfileList("""
                # Xiaomi Mi TV header sentence
                com.miui.tv.analytics # Xiaomi telemetry
                com.google.android.feedback # Crash feedback
                # com.mitv.tvhome.atv # Keep PatchWall if no replacement launcher
            """.trimIndent()),
            "tcl-c755-google-tv" to parseProfileList("""
                com.google.android.feedback # Crash feedback
                com.tcl.esticker # Store demo overlay
            """.trimIndent()),
            "sony-bravia-4k-vh2" to parseProfileList("""
                com.google.android.feedback # Crash feedback
                com.sony.dtv.demosystem # Retail demo
            """.trimIndent())
        )
        val meta = mapOf(
            "xiaomi-mitv-mooq0" to ProfileMeta(
                tv = "Xiaomi Mi TV (MiTV-MOOQ0, croods; includes P1 43\" EU variant)",
                os = "Android TV 10 and 11",
                brand = "Xiaomi"
            )
        )
        val catalog = CleanupCatalog(profiles, meta)

        // Verify parseProfileList separates active vs commented packages
        assertEquals(listOf("com.miui.tv.analytics", "com.google.android.feedback"), profiles["xiaomi-mitv-mooq0"]!!.disabled.map { it.id })
        assertEquals(listOf("com.mitv.tvhome.atv"), profiles["xiaomi-mitv-mooq0"]!!.kept.map { it.id })

        // Verify tv.json codename matching ("croods") + community tally enrichment
        val exact = autoMatchCleanup(
            TvIdentity(manufacturer = "Xiaomi", brand = "Xiaomi", model = "MiTV-MOOQ0", device = "croods"),
            setOf("com.miui.tv.analytics", "com.google.android.feedback", "com.android.settings"),
            catalog
        )
        assertEquals(ProfileMatchKind.EXACT_MODEL, exact.kind)
        assertEquals("xiaomi-mitv-mooq0", exact.profileName)
        assertEquals("Android TV 10 and 11", exact.profileOs)
        assertEquals(2, exact.items.size)
        assertEquals(3, exact.items.first { it.id == "com.google.android.feedback" }.disabledCount)

        // Verify CleanYourTV match.py consensus fallback on unlisted TV
        val unknownTv = autoMatchCleanup(
            TvIdentity(manufacturer = "NewBrand", brand = "NewBrand", model = "SmartTV-9000"),
            setOf("com.google.android.feedback", "com.android.settings"),
            catalog
        )
        assertEquals(ProfileMatchKind.AUTO_DETECTED, unknownTv.kind)
        assertEquals(listOf("com.google.android.feedback"), unknownTv.items.map { it.id })

        // Verify manual profile override
        val manual = autoMatchCleanup(
            TvIdentity(manufacturer = "Xiaomi", brand = "Xiaomi", model = "MiTV-MOOQ0"),
            setOf("com.google.android.feedback", "com.tcl.esticker"),
            catalog,
            savedProfile = "tcl-c755-google-tv"
        )
        assertEquals(ProfileMatchKind.MANUAL, manual.kind)
        assertEquals("tcl-c755-google-tv", manual.profileName)
        assertEquals(2, manual.items.size)

        // Verify CleanYourTV CORE_RE + CORE_OK boot-loop guard
        assertTrue(isCoreProtectedPackage("android"))
        assertTrue(isCoreProtectedPackage("com.android.location.fused"))
        assertTrue(isCoreProtectedPackage("com.cltv.mal"))
        assertTrue(isCoreProtectedPackage("com.mediatek.tis"))
        assertTrue(isCoreProtectedPackage("com.android.providers.settings"))
        assertFalse(isCoreProtectedPackage("com.android.providers.calendar"))
        assertFalse(isCoreProtectedPackage("com.google.android.feedback"))

        // Verify CleanYourTV launcher filter
        assertFalse(isRealLauncherComponent("com.tcl.keycustomfunctionservice/.FallbackHome"))
        assertFalse(isRealLauncherComponent("com.duokan.factorytest/.FactoryLauncher"))
        assertFalse(isRealLauncherComponent("com.google.android.tungsten.setupwraith/.RecoveryActivity"))
        assertTrue(isRealLauncherComponent("com.google.android.tvlauncher/.MainActivity"))

        // Verify full CleanupProtection guards (Wi-Fi setupwraith, HDMI, Settings, Home, ro.adb.secure)
        val protection = CleanupProtection(
            activeHomePackage = "com.google.android.tvlauncher",
            realHomeLaunchers = setOf("com.google.android.tvlauncher"),
            activeKeyboardPackage = "com.google.android.inputmethod.latin",
            setupwraithOwnsWifi = true,
            wifiOwnersChecked = true,
            inputHardwarePackages = setOf("com.vendor.hdmiinput"),
            settingsHandlerPackages = setOf("com.android.tv.settings"),
            adbSecureRaw = "0"
        )
        assertTrue(protection.adbInsecureWarning)
        assertTrue(protection.isProtected(SETUPWRAITH_PACKAGE))
        assertTrue(protection.isProtected("com.google.android.tvlauncher"))
        assertTrue(protection.isProtected("com.vendor.hdmiinput"))
        assertTrue(protection.isProtected("com.android.tv.settings"))
        assertTrue(protection.isProtected("com.google.android.inputmethod.latin"))
        assertFalse(protection.isProtected("com.google.android.feedback"))

        // If a second real launcher is installed and staying enabled, disabling stock home is allowed
        val withAltLauncher = protection.copy(
            realHomeLaunchers = setOf("com.google.android.tvlauncher", "com.custom.launcher")
        )
        assertFalse(withAltLauncher.isProtected("com.google.android.tvlauncher", setOf("com.google.android.tvlauncher")))
    }

    @Test fun checksAppUpdateVersionsChecksumsAndAssetSelection() {
        assertTrue(isNewerVersion("v1.4.2", "1.4.1"))
        assertTrue(isNewerVersion("1.10.0", "1.4.1"))
        assertTrue(isNewerVersion("v2.0", "1.9.9"))
        assertFalse(isNewerVersion("v1.4.1", "1.4.1"))
        assertFalse(isNewerVersion("1.4.0", "1.4.1"))

        val sums = """
            aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa  A4-TV-Bridge-1.4.2-debug.apk
            bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb  A4-TV-Bridge-1.4.2-release.apk
        """.trimIndent()
        assertEquals(
            "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
            parseSha256Sums(sums, "A4-TV-Bridge-1.4.2-release.apk")
        )
        assertNull(parseSha256Sums(sums, "missing.apk"))

        val base = "https://github.com/$APP_GITHUB_REPO/releases/download/v1.4.2"
        val picked = pickReleaseApkAsset(listOf(
            ReleaseAssetInfo("A4-TV-Bridge-1.4.2-release-unsigned.apk", "$base/A4-TV-Bridge-1.4.2-release-unsigned.apk", 5_000_000),
            ReleaseAssetInfo("A4-TV-Bridge-1.4.2-debug.apk", "$base/A4-TV-Bridge-1.4.2-debug.apk", 6_000_000),
            ReleaseAssetInfo("A4-TV-Bridge-1.4.2-release.apk", "$base/A4-TV-Bridge-1.4.2-release.apk", 5_200_000),
            ReleaseAssetInfo("evil.apk", "https://evil.example.com/evil.apk", 1_000_000)
        ))
        assertEquals("A4-TV-Bridge-1.4.2-release.apk", picked?.name)
    }

    @Test fun selectsOfficialProjectivyLauncherReleaseAndFormatsBranding() {
        assertEquals("spocky/miproja1", ReleaseApp.PROJECTIVY.repository)
        assertEquals("com.spocky.projengmenu", ReleaseApp.PROJECTIVY.packageName)
        assertEquals("Projectivy Launcher", displayName("com.spocky.projengmenu"))
        assertEquals("PL", AppBrandRegistry.resolve("com.spocky.projengmenu").monogram)

        val base = "https://github.com/spocky/miproja1/releases/download/4.63"
        val xdaRelease = pickOfficialReleaseAsset(
            ReleaseApp.PROJECTIVY,
            listOf(
                OfficialReleaseAsset("ProjectivyLauncher-4.63-c463-debug.apk", "$base/ProjectivyLauncher-4.63-c463-debug.apk", 12_000_000),
                OfficialReleaseAsset("ProjectivyLauncher-4.63-c463-xda-release.apk", "$base/ProjectivyLauncher-4.63-c463-xda-release.apk", 11_500_000)
            ),
            listOf("arm64-v8a", "armeabi-v7a")
        )
        assertEquals("ProjectivyLauncher-4.63-c463-xda-release.apk", xdaRelease?.name)

        val githubPreferred = pickOfficialReleaseAsset(
            ReleaseApp.PROJECTIVY,
            listOf(
                OfficialReleaseAsset("ProjectivyLauncher-4.68-c468-xda-release.apk", "$base/ProjectivyLauncher-4.68-c468-xda-release.apk", 11_500_000),
                OfficialReleaseAsset("ProjectivyLauncher-4.68-c468-github-release.apk", "$base/ProjectivyLauncher-4.68-c468-github-release.apk", 11_600_000)
            ),
            listOf("arm64-v8a")
        )
        assertEquals("ProjectivyLauncher-4.68-c468-github-release.apk", githubPreferred?.name)
    }

    @Test fun providesFourOrderedAdbGuideStepsForEveryTvBrand() {
        assertEquals(4, TvGuideBrand.entries.size)
        for (brand in TvGuideBrand.entries) {
            assertEquals(listOf(1, 2, 3, 4), brand.steps.map(AdbGuideStep::number))
            assertTrue(brand.steps.first().pathChip?.isNotBlank() == true)
            assertTrue(brand.steps[2].showToggle)
            assertTrue(brand.steps.last().finalStep)
        }
    }

    @Test fun mapsConnectionPhasesToOrderedScannerSteps() {
        assertEquals(1, activeConnectionStep(ConnectionPhase.IDLE))
        assertEquals(1, activeConnectionStep(ConnectionPhase.SCANNING))
        assertEquals(2, activeConnectionStep(ConnectionPhase.CONNECTING))
        assertEquals(3, activeConnectionStep(ConnectionPhase.AWAITING_APPROVAL))
        assertEquals(4, activeConnectionStep(ConnectionPhase.CONNECTED))
        assertEquals(2, activeConnectionStep(ConnectionPhase.ERROR))
    }

    @Test fun buildsSafetyGuidanceForBuiltInAndUserInstalledApps() {
        val voice = describeAppForSheet(InstalledPackage("com.google.android.speech.pumpkin", system = true, enabled = true))
        assertFalse(voice.riskyUninstall)
        assertTrue(voice.summary.contains("voice", ignoreCase = true))
        assertTrue(voice.warning.contains("Think first", ignoreCase = true))

        val kodi = describeAppForSheet(InstalledPackage("org.xbmc.kodi", system = false, enabled = true))
        assertTrue(kodi.riskyUninstall)
        assertTrue(kodi.summary.contains("permanent", ignoreCase = true))
        assertTrue(kodi.warning.contains("You installed this app", ignoreCase = true))

        val noted = describeAppForSheet(
            InstalledPackage("com.vendor.demo", system = true, enabled = true),
            catalogNote = "Store demo overlay"
        )
        assertEquals("Store demo overlay.", noted.summary)
    }

    @Test fun parsesProcessCpuInfoAndTopFormats() {
        val cpuInfo = parseProcessCpuInfo("""
            Load: 1.45 / 1.32 / 1.18
            CPU usage from 301234ms to 1234ms ago:
              14% 1234/com.google.android.youtube.tv: 9.2% user + 4.8% kernel
              1.5% 2345/com.google.android.youtube.tv:media: 1.0% user + 0.5% kernel
              +5.2% 567/system_server: 3.1% user + 2.1% kernel
              0% 456/adbd: 0% user + 0% kernel
            21% TOTAL: 13% user + 7.4% kernel + 0.6% iowait
        """.trimIndent())
        assertEquals(2, cpuInfo.size)
        assertEquals("com.google.android.youtube.tv", cpuInfo[0].name)
        assertEquals(15.5, cpuInfo[0].percent, 0.01)
        assertEquals(2, cpuInfo[0].processes)
        assertEquals("system_server", cpuInfo[1].name)
        assertEquals(5.2, cpuInfo[1].percent, 0.01)

        val topRows = parseTopCpu("""
            Tasks: 184 total, 1 running, 183 sleeping
             PID USER   PR NI  VIRT  RES  SHR S[%CPU] %MEM   TIME+ ARGS
            1234 u0_a55 20  0  1.2G 120M  45M S 12.5   5.8 1:23.45 com.google.android.youtube.tv
             567 system 18 -2  1.8G 180M  60M S  3.2   8.7 5:12.10 system_server
             999 shell  20  0   12M   4M   2M R  4.0   0.2 0:00.01 top
        """.trimIndent())
        assertEquals(2, topRows.size)
        assertEquals("com.google.android.youtube.tv", topRows[0].name)
        assertEquals(12.5, topRows[0].percent, 0.01)
        assertEquals("system_server", topRows[1].name)
    }

    @Test fun parsesConnectedBluetoothDevicesAndAudioOutputAcrossAndroidVersions() {
        val snapshot = parseConnectedDevices(
            btBonded = """
                Bonded devices:
                  AA:BB:CC:DD:EE:01 [ LE ] JIO BLE Remote
                  11:22:33:44:55:02 [BR/EDR] Mi 10
                  77:88:99:AA:BB:03 [ DUAL ] Galaxy Buds Pro (E803)

                Scan Mode: SCAN_MODE_CONNECTABLE
            """.trimIndent(),
            btConn = """
                mInputDevices:
                  AA:BB:CC:DD:EE:01: 2
                mConnectionState: 0
            """.trimIndent(),
            audioMusic = """
                - STREAM_MUSIC:
                   Muted: false
                   Devices: speaker
            """.trimIndent(),
            audioOut = ""
        )
        assertEquals("TV speakers", snapshot.audioOutput)
        assertEquals(3, snapshot.bluetooth.size)
        assertEquals("JIO BLE Remote", snapshot.bluetooth[0].name)
        assertTrue(snapshot.bluetooth[0].connected)
        assertEquals("BLE", snapshot.bluetooth[0].transport)
        assertEquals(BluetoothDeviceKind.REMOTE, snapshot.bluetooth[0].kind)

        val mi10 = snapshot.bluetooth.first { it.name == "Mi 10" }
        assertFalse(mi10.connected)
        assertEquals(BluetoothDeviceKind.PHONE, mi10.kind)

        val buds = snapshot.bluetooth.first { it.name.contains("Galaxy Buds") }
        assertFalse(buds.connected)
        assertEquals(BluetoothDeviceKind.AUDIO, buds.kind)

        val arcAndA14 = parseConnectedDevices(
            btBonded = """
                Bonded devices:
                  XX:XX:XX:XX:EE:FF [ LE ] Sony TV Remote (connected)
            """.trimIndent(),
            btConn = "",
            audioMusic = "- STREAM_MUSIC:\n  Devices: hdmi_arc",
            audioOut = ""
        )
        assertEquals("HDMI ARC", arcAndA14.audioOutput)
        assertEquals(1, arcAndA14.bluetooth.size)
        assertTrue(arcAndA14.bluetooth[0].connected)
        assertEquals("Sony TV Remote", arcAndA14.bluetooth[0].name)

        val btAudio = parseConnectedDevices(
            btBonded = "",
            btConn = "",
            audioMusic = "- STREAM_MUSIC:\n  Devices: bt_a2dp, speaker",
            audioOut = ""
        )
        assertEquals("Bluetooth audio", btAudio.audioOutput)
    }

    @Test fun classifiesConnectedDeviceCategoriesForDistinctIcons() {
        assertEquals(BluetoothDeviceKind.TV, classifyBluetoothDevice("Sony BRAVIA 4K TV"))
        assertEquals(BluetoothDeviceKind.TV, classifyBluetoothDevice("LG OLED C3"))
        assertEquals(BluetoothDeviceKind.STREAMING_STICK, classifyBluetoothDevice("Fire TV Stick 4K"))
        assertEquals(BluetoothDeviceKind.STREAMING_STICK, classifyBluetoothDevice("Chromecast with Google TV"))
        assertEquals(BluetoothDeviceKind.STREAMING_STICK, classifyBluetoothDevice("Mi TV Stick"))
        assertEquals(BluetoothDeviceKind.PHONE, classifyBluetoothDevice("Mi 10"))
        assertEquals(BluetoothDeviceKind.PHONE, classifyBluetoothDevice("Pixel 9 Pro"))
        assertEquals(BluetoothDeviceKind.PHONE, classifyBluetoothDevice("iPhone 16"))
        assertEquals(BluetoothDeviceKind.REMOTE, classifyBluetoothDevice("Fire TV Remote"))
        assertEquals(BluetoothDeviceKind.REMOTE, classifyBluetoothDevice("JIO BLE Remote"))
        assertEquals(BluetoothDeviceKind.GAMEPAD, classifyBluetoothDevice("Xbox Wireless Controller"))
        assertEquals(BluetoothDeviceKind.AUDIO, classifyBluetoothDevice("Galaxy Buds Pro (E803)"))
        assertEquals(BluetoothDeviceKind.SPEAKER, classifyBluetoothDevice("JBL Bar 500 Soundbar"))
        assertEquals(BluetoothDeviceKind.KEYBOARD, classifyBluetoothDevice("Logitech K400 Keyboard"))
        assertEquals(BluetoothDeviceKind.LAPTOP, classifyBluetoothDevice("MacBook Pro"))
        assertEquals(BluetoothDeviceKind.GENERIC, classifyBluetoothDevice("HC-05 Module"))
    }

    @Test fun identifiesKillableNonSystemUserProcessesOnly() {
        val userApps = setOf(
            "org.smarttube.stable",
            "org.jellyfin.androidtv",
            "com.android.providers.settings" // even if spoofed, core guard blocks it
        )
        assertTrue(isKillableUserProcess("org.smarttube.stable", userApps))
        assertTrue(isKillableUserProcess("org.smarttube.stable:player", userApps))
        assertTrue(isKillableUserProcess("org.jellyfin.androidtv", userApps))
        assertFalse(isKillableUserProcess("com.android.systemui", userApps))
        assertFalse(isKillableUserProcess("com.google.android.tvlauncher", userApps))
        assertFalse(isKillableUserProcess("system_server", userApps))
        assertFalse(isKillableUserProcess("surfaceflinger", userApps))
        assertFalse(isKillableUserProcess("com.android.providers.settings", userApps))
    }

    @Test fun parsesApkPathsAndExtractsOriginalIconFromRemoteZipApk() {
        val paths = parsePackageApkPaths("""
            package:/data/app/~~abc==/app.netmirror.newtv-xyz==/base.apk=app.netmirror.newtv
            package:/data/app/~~def==/com.amazon.amazonvideo.livingroom-123==/base.apk=com.amazon.amazonvideo.livingroom
            package:/system/priv-app/TvSettings/TvSettings.apk=com.android.tv.settings
        """.trimIndent())
        assertEquals(3, paths.size)
        assertEquals("/data/app/~~abc==/app.netmirror.newtv-xyz==/base.apk", paths["app.netmirror.newtv"])
        assertEquals("/system/priv-app/TvSettings/TvSettings.apk", paths["com.android.tv.settings"])

        // Build a genuine in-memory ZIP archive mimicking an Android TV APK
        val fakeIconPayload = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + ByteArray(640) { (it % 251).toByte() }
        val fakeSmallNotif = ByteArray(400) { 0x11 }
        val fakeBanner = ByteArray(500) { 0x22 }
        val zipBytes = java.io.ByteArrayOutputStream().apply {
            java.util.zip.ZipOutputStream(this).use { zos ->
                zos.putNextEntry(java.util.zip.ZipEntry("res/drawable-xhdpi-v4/ic_stat_notification.png"))
                zos.write(fakeSmallNotif)
                zos.closeEntry()
                zos.putNextEntry(java.util.zip.ZipEntry("res/drawable-xhdpi-v4/tv_banner.png"))
                zos.write(fakeBanner)
                zos.closeEntry()
                zos.putNextEntry(java.util.zip.ZipEntry("res/mipmap-xxhdpi-v4/ic_launcher.png"))
                zos.write(fakeIconPayload)
                zos.closeEntry()
            }
        }.toByteArray()

        val eocd = parseZipEocd(zipBytes)!!
        assertEquals(3, eocd.entryCount)
        val cdOffset = findEocdOffset(zipBytes) - eocd.centralDirSize.toInt()
        val entries = parseZipCentralDirectory(zipBytes, cdOffset, eocd.centralDirSize)
        assertEquals(3, entries.size)

        val picked = pickIconEntryByName(entries)!!
        assertEquals("res/mipmap-xxhdpi-v4/ic_launcher.png", picked.name)

        val slice = zipBytes.copyOfRange(picked.localHeaderOffset.toInt(), zipBytes.size)
        val extracted = extractZipEntryPayload(slice, picked)!!
        assertTrue(fakeIconPayload.contentEquals(extracted))
    }

    @Test fun buildsScreenRecordCommandsAndFormatsDurations() {
        val defaultCmd = buildScreenRecordCommand("/data/local/tmp/rec.mp4", ScreenRecordSettings())
        assertEquals(
            "screenrecord --bit-rate 8000000 --time-limit 180 '/data/local/tmp/rec.mp4'",
            defaultCmd
        )

        val customCmd = buildScreenRecordCommand(
            "/sdcard/Movies/A4TVBridge/clip.mp4",
            ScreenRecordSettings(
                oneTapStart = true,
                mode = ScreenRecordMode.SAVE_ON_TV,
                resolution = ScreenRecordResolution.P1080,
                bitrateMbps = 12,
                timeLimitSeconds = 60
            )
        )
        assertEquals(
            "screenrecord --size 1920x1080 --bit-rate 12000000 --time-limit 60 '/sdcard/Movies/A4TVBridge/clip.mp4'",
            customCmd
        )

        val clamped = buildScreenRecordCommand(
            "/data/local/tmp/a.mp4",
            ScreenRecordSettings(resolution = ScreenRecordResolution.P720, bitrateMbps = 99, timeLimitSeconds = 999)
        )
        assertEquals(
            "screenrecord --size 1280x720 --bit-rate 20000000 --time-limit 180 '/data/local/tmp/a.mp4'",
            clamped
        )

        assertEquals("00:00", formatDurationMmSs(0))
        assertEquals("00:09", formatDurationMmSs(9))
        assertEquals("02:05", formatDurationMmSs(125))
    }

    @Test fun scalesRemoteLayoutMetricsAcrossDisplayRatios() {
        val compact16x9 = computeRemoteLayoutMetrics(availWidthDp = 360, availHeightDp = 520)
        assertTrue(compact16x9.compact)
        assertFalse(compact16x9.showTextHelper)
        assertTrue(compact16x9.initialPadHeightDp in 136..190)
        assertEquals(48, compact16x9.navHeightDp)
        assertEquals(48, compact16x9.splitBtnHeightDp)

        val standard19x9 = computeRemoteLayoutMetrics(availWidthDp = 360, availHeightDp = 640)
        assertFalse(standard19x9.compact)
        assertTrue(standard19x9.showTextHelper)
        assertTrue(standard19x9.initialPadHeightDp in 190..250)

        val tall20x9 = computeRemoteLayoutMetrics(availWidthDp = 390, availHeightDp = 760)
        assertFalse(tall20x9.compact)
        assertTrue(tall20x9.initialPadHeightDp > standard19x9.initialPadHeightDp)
        assertTrue(tall20x9.initialPadHeightDp <= tall20x9.maxPadHeightDp)

        val narrow = computeRemoteLayoutMetrics(availWidthDp = 320, availHeightDp = 500)
        assertEquals(10, narrow.captureLabelSp)
        assertTrue(narrow.maxPadHeightDp <= 308)
    }

    @Test fun classifiesConnectionLostErrorsAccurately() {
        assertTrue(isConnectionLostError(java.net.SocketException("Broken pipe")))
        assertTrue(isConnectionLostError(java.io.EOFException("Unexpected end of stream")))
        assertTrue(isConnectionLostError(java.net.ConnectException("Connection refused")))
        assertTrue(isConnectionLostError(java.nio.channels.ClosedChannelException()))
        assertTrue(isConnectionLostError(javax.net.ssl.SSLException("Read error: ssl=0x0: I/O error during system call")))
        assertTrue(isConnectionLostError(java.io.IOException("The TV connection ended before reporting the command status.")))
        assertTrue(isConnectionLostError(RuntimeException("Wrapper", java.net.SocketException("Connection reset"))))

        assertFalse(isConnectionLostError(null))
        assertFalse(isConnectionLostError(java.io.IOException("The TV rejected this operation.")))
        assertFalse(isConnectionLostError(java.io.IOException("File already exists on the TV.")))
        assertFalse(isConnectionLostError(IllegalArgumentException("Invalid package name.")))
        assertFalse(isConnectionLostError(IllegalStateException("The TV did not apply the requested package state.")))
    }

    @Test fun parsesPackageVersionNamesAndComparesReleases() {
        val raw = """
            __pkg:org.smarttube.stable
                versionName=24.50
            __pkg:org.jellyfin.androidtv
                versionName=0.17.6 versionCode=170600
            __pkg:com.neilturner.aerialviews
            __pkg:com.spocky.projengmenu
                versionName='4.54'
        """.trimIndent()
        val parsed = parsePackageVersionNames(raw)
        assertEquals(3, parsed.size)
        assertEquals("24.50", parsed["org.smarttube.stable"])
        assertEquals("0.17.6", parsed["org.jellyfin.androidtv"])
        assertEquals("4.54", parsed["com.spocky.projengmenu"])
        assertEquals(null, parsed["com.neilturner.aerialviews"])

        // When remote is newer than installed -> Update
        assertTrue(isNewerVersion("24.51", "24.50"))
        assertTrue(isNewerVersion("0.17.7", "0.17.6"))
        assertTrue(isNewerVersion("v4.55", "4.54"))

        // When remote is same as installed -> Installed (NOT Update)
        assertFalse(isNewerVersion("24.50", "24.50"))
        assertFalse(isNewerVersion("v24.50", "24.50"))
        assertFalse(isNewerVersion("0.17.6", "0.17.6"))
        assertFalse(isNewerVersion("4.54", "4.54"))

        // When remote is older than installed -> Installed (NOT Update)
        assertFalse(isNewerVersion("24.49", "24.50"))
        assertFalse(isNewerVersion("0.16.0", "0.17.6"))
    }

    @Test fun parsesUserAppBackupDetailsAndIgnoresSecondaryUsers() {
        val raw = """
            __pkg:org.smarttube.stable
                versionName=24.50
                installerPackageName=com.android.vending
                User 0: ceDataInode=1234 installed=true
                  runtime permissions:
                    android.permission.POST_NOTIFICATIONS: granted=true, flags=[ USER_SET ]
                    android.permission.RECORD_AUDIO: granted=false, flags=[ USER_SET ]
                User 10: ceDataInode=5678 installed=false
                  runtime permissions:
                    android.permission.CAMERA: granted=true
            __pkg:com.example.sideload
                versionName='1.2.0'
                installerPackageName=null
                User 0: ceDataInode=999
                  runtime permissions:
                    android.permission.READ_EXTERNAL_STORAGE: granted=true
        """.trimIndent()
        val parsed = parseUserAppBackupDetails(raw)
        assertEquals(2, parsed.size)
        val smartTube = parsed["org.smarttube.stable"]!!
        assertEquals("24.50", smartTube.versionName)
        assertEquals("com.android.vending", smartTube.installerPackage)
        assertEquals(listOf("android.permission.POST_NOTIFICATIONS"), smartTube.grantedPermissions)
        assertEquals(listOf("android.permission.RECORD_AUDIO"), smartTube.deniedPermissions)

        val sideload = parsed["com.example.sideload"]!!
        assertEquals("1.2.0", sideload.versionName)
        assertNull(sideload.installerPackage)
        assertEquals(listOf("android.permission.READ_EXTERNAL_STORAGE"), sideload.grantedPermissions)
    }

    @Test fun buildsRestorePlanWithSafetyGuardsAndMissingAppClassification() {
        val snapshot = TvBackupSnapshot(
            exportedAtIso = "2026-11-29T19:25:00Z",
            tv = TvBackupDeviceInfo(
                model = "MiBOX4",
                androidVersion = "12",
                customName = "Living Room TV"
            ),
            userApps = listOf(
                BackedUpUserApp(
                    packageName = "org.smarttube.stable",
                    displayName = "SmartTube",
                    versionName = "24.50",
                    enabled = true,
                    installerPackage = null,
                    grantedPermissions = listOf("android.permission.POST_NOTIFICATIONS"),
                    pinnedToRemote = true
                ),
                BackedUpUserApp(
                    packageName = "com.netflix.ninja",
                    displayName = "Netflix",
                    versionName = "10.0",
                    enabled = true,
                    installerPackage = "com.android.vending"
                ),
                BackedUpUserApp(
                    packageName = "com.example.custom",
                    displayName = "Custom",
                    enabled = true,
                    installerPackage = null,
                    grantedPermissions = listOf("android.permission.RECORD_AUDIO")
                )
            ),
            settings = TvBackupSettings(
                animationScales = listOf("0.5", "0.5", "0.5"),
                privateDnsMode = "hostname",
                privateDnsSpecifier = "dns.adguard.com",
                activeHomeLauncher = "com.spocky.projengmenu/.ui.home.HomeActivity",
                preferredHomeLauncher = "com.spocky.projengmenu/.ui.home.HomeActivity",
                disabledSystemPackages = listOf(
                    "com.xiaomi.bloat",
                    "com.android.tv.settings",
                    "com.already.off"
                )
            )
        )

        assertEquals("a4-tv-backup-living-room-tv-2026-11-29.json", suggestedBackupFilename(snapshot))

        val installedOnResetTv = listOf(
            InstalledPackage("com.example.custom", system = false, enabled = true),
            InstalledPackage("com.spocky.projengmenu", system = false, enabled = true),
            InstalledPackage("com.xiaomi.bloat", system = true, enabled = true),
            InstalledPackage("com.android.tv.settings", system = true, enabled = true),
            InstalledPackage("com.already.off", system = true, enabled = false)
        )
        val protection = CleanupProtection(
            activeHomePackage = "com.google.android.tvlauncher",
            settingsHandlerPackages = setOf("com.android.tv.settings")
        )
        val plan = buildBackupRestorePlan(
            snapshot = snapshot,
            installedPackages = installedOnResetTv,
            protection = protection,
            installedHomeOptions = listOf("com.spocky.projengmenu/.ui.home.HomeActivity")
        )

        assertEquals(listOf("com.xiaomi.bloat"), plan.restorableDisabledSystemApps)
        assertEquals(1, plan.alreadyDisabledSystemAppsCount)
        assertEquals(1, plan.protectedSystemAppsSkipped.size)
        assertEquals("com.android.tv.settings", plan.protectedSystemAppsSkipped.first().first)
        assertEquals(1, plan.installedUserApps.size)
        assertEquals("com.example.custom", plan.installedUserApps.first().backup.packageName)
        assertEquals(2, plan.missingUserApps.size)
        if (BuildConfig.IS_PLAY_BUILD) {
            assertEquals(MissingAppInstallKind.SIDELOAD_OR_MANUAL, plan.missingUserApps[0].installKind)
            assertNull(plan.missingUserApps[0].releaseApp)
        } else {
            assertEquals(MissingAppInstallKind.ONE_CLICK_RELEASE, plan.missingUserApps[0].installKind)
            assertEquals(ReleaseApp.SMART_TUBE, plan.missingUserApps[0].releaseApp)
        }
        assertEquals(MissingAppInstallKind.PLAY_STORE, plan.missingUserApps[1].installKind)
        assertTrue(plan.targetHomeLauncherInstalled)
        assertTrue(plan.hasAnySettingsToRestore)
    }

    @Test fun categorizesInstalledAndSystemPackagesAccurately() {
        // Media & Video
        assertEquals(AppCategory.MEDIA, categorizePackage("com.liskovsoft.smarttubetv.beta", isSystem = false))
        assertEquals(AppCategory.MEDIA, categorizePackage("org.jellyfin.androidtv", isSystem = false))
        assertEquals(AppCategory.MEDIA, categorizePackage("org.xbmc.kodi", isSystem = false))
        assertEquals(AppCategory.MEDIA, categorizePackage("com.edward.aerialviews", isSystem = false))
        assertEquals(AppCategory.MEDIA, categorizePackage("com.netflix.ninja", isSystem = true))
        assertEquals(AppCategory.MEDIA, categorizePackage("com.google.android.youtube.tv", isSystem = true))
        assertEquals(AppCategory.MEDIA, categorizePackage("com.google.android.apps.mediashell", isSystem = true))

        // Launchers
        assertEquals(AppCategory.LAUNCHERS, categorizePackage("com.spocky.projengmenu", isSystem = false))
        assertEquals(AppCategory.LAUNCHERS, categorizePackage("me.efesser.flauncher", isSystem = false))
        assertEquals(AppCategory.LAUNCHERS, categorizePackage("com.google.android.tvlauncher", isSystem = true))
        assertEquals(AppCategory.LAUNCHERS, categorizePackage("com.google.android.apps.tv.launcherx", isSystem = true))

        // Games
        assertEquals(AppCategory.GAMES, categorizePackage("com.nvidia.geforcenow", isSystem = false))
        assertEquals(AppCategory.GAMES, categorizePackage("com.retroarch.aarch64", isSystem = false))
        assertEquals(AppCategory.GAMES, categorizePackage("com.studio.arcade.game", isSystem = false))

        // Utilities & Tools
        assertEquals(AppCategory.TOOLS, categorizePackage("com.lonelycatgames.xplore", isSystem = false))
        assertEquals(AppCategory.TOOLS, categorizePackage("com.aftvnews.downloader", isSystem = false))
        assertEquals(AppCategory.TOOLS, categorizePackage("com.wireguard.android", isSystem = false))
        assertEquals(AppCategory.TOOLS, categorizePackage("com.custom.userutility", isSystem = false))

        // System & OEM
        assertEquals(AppCategory.SYSTEM, categorizePackage("com.android.systemui", isSystem = true))
        assertEquals(AppCategory.SYSTEM, categorizePackage("com.android.tv.settings", isSystem = true))
        assertEquals(AppCategory.SYSTEM, categorizePackage("com.google.android.gms", isSystem = true))
        assertEquals(AppCategory.SYSTEM, categorizePackage("com.xiaomi.mitv.service", isSystem = true))

        // Newly added real TV apps
        assertEquals(AppCategory.LAUNCHERS, categorizePackage("app.aura.home", isSystem = false))
        assertEquals(AppCategory.MEDIA, categorizePackage("app.netmirror.newtv", isSystem = false))
        assertEquals(AppCategory.MEDIA, categorizePackage("com.amazon.minitv.androidtv.app", isSystem = false))
        assertEquals(AppCategory.MEDIA, categorizePackage("com.community.mbox.tv", isSystem = false))
        assertEquals(AppCategory.MEDIA, categorizePackage("com.cricfytv.sports", isSystem = false))
    }

    @Test fun resolvesAccurateInstalledTvAppNamesAndFallbackFormatting() {
        TvAppIconLoader.clearLabelCacheForTests()
        try {
            assertEquals("Aura TV", displayName("app.aura.home"))
            assertEquals("NetMirror", displayName("app.netmirror.newtv"))
            assertEquals("TiviMate", displayName("ar.tvplayer.tv"))
            assertEquals("Prime Video", displayName("com.amazon.amazonvideo.livingroom"))
            assertEquals("Amazon miniTV", displayName("com.amazon.minitv.androidtv.app"))
            assertEquals("MovieBox", displayName("com.community.mbox.tv"))
            assertEquals("Cricfy TV", displayName("com.cricfytv.sports"))
            assertEquals("AC Bridge", displayName("com.cybercat.acbridge"))
            assertEquals("Downloader", displayName("com.esaba.downloader"))
            assertEquals("EZVIZ", displayName("com.ezviz.tv"))
            assertEquals("AIDA64", displayName("com.finalwire.aida64"))
            assertEquals("Google Cast", displayName("com.google.android.apps.mediashell"))

            // Smart fallback strips leading TLDs and generic suffixes & splits camelCase/acronyms
            assertEquals("Example", humanizePackageFallback("app.example.home"))
            assertEquals("My Cool Player", humanizePackageFallback("com.vendor.myCoolPlayer.androidtv"))
            assertEquals("IPTV Pro", humanizePackageFallback("com.demo.iptv_pro.tv"))
            assertEquals("Stremio", humanizePackageFallback("com.stremio.one"))

            // Authentic extracted APK label takes #1 priority in displayName()
            assertEquals("Chromecast built-in", TvAppIconLoader.putCachedLabel(null, "com.google.android.apps.mediashell", "Chromecast built-in"))
            assertEquals("Chromecast built-in", displayName("com.google.android.apps.mediashell"))

            // Sanitizer accepts valid brand names & rejects raw resource refs / package / class names
            assertEquals("1.1.1.1", sanitizeResolvedAppLabel("1.1.1.1", "com.cloudflare.onedotonedotonedotone"))
            assertEquals("Dr.Web", sanitizeResolvedAppLabel("Dr.Web", "com.drweb"))
            assertEquals(null, sanitizeResolvedAppLabel("@string/app_name", "com.example.demo"))
            assertEquals(null, sanitizeResolvedAppLabel("com.example.demo", "com.example.demo"))
            assertEquals(null, sanitizeResolvedAppLabel("com.example.demo.MainActivity", "com.example.demo"))
        } finally {
            TvAppIconLoader.clearLabelCacheForTests()
        }
    }

    @Test fun parsesManifestLabelsForLiteralResourceRefAndLauncherActivityFallback() {
        fun u16(out: java.io.ByteArrayOutputStream, v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
        }
        fun i32(out: java.io.ByteArrayOutputStream, v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }
        fun buildStringPool(strings: List<String>): ByteArray {
            val offsets = IntArray(strings.size)
            val data = java.io.ByteArrayOutputStream()
            strings.forEachIndexed { idx, s ->
                offsets[idx] = data.size()
                val utf8 = s.toByteArray(Charsets.UTF_8)
                data.write(s.length and 0x7F)
                data.write(utf8.size and 0x7F)
                data.write(utf8)
                data.write(0)
            }
            while (data.size() % 4 != 0) data.write(0)
            val headerSize = 28
            val offsetsSize = strings.size * 4
            val stringsStart = headerSize + offsetsSize
            val chunkSize = stringsStart + data.size()
            val out = java.io.ByteArrayOutputStream()
            u16(out, 0x0001)
            u16(out, headerSize)
            i32(out, chunkSize)
            i32(out, strings.size)
            i32(out, 0) // styleCount
            i32(out, 0x100) // UTF-8
            i32(out, stringsStart)
            i32(out, 0)
            offsets.forEach { i32(out, it) }
            out.write(data.toByteArray())
            return out.toByteArray()
        }
        fun buildResMap(ids: IntArray): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            u16(out, 0x0180)
            u16(out, 8)
            i32(out, 8 + ids.size * 4)
            ids.forEach { i32(out, it) }
            return out.toByteArray()
        }
        fun buildStartElem(tagIdx: Int, attrs: List<Triple<Int, Int, Pair<Int, Int>>>): ByteArray {
            // Triple(nameIdx, rawValIdx, valueType to valueData)
            val out = java.io.ByteArrayOutputStream()
            val size = 36 + attrs.size * 20
            u16(out, 0x0102)
            u16(out, 16)
            i32(out, size)
            i32(out, 1) // line
            i32(out, -1) // comment
            i32(out, -1) // ns
            i32(out, tagIdx)
            u16(out, 20) // attrStart
            u16(out, 20) // attrSize
            u16(out, attrs.size)
            u16(out, 0); u16(out, 0); u16(out, 0)
            for ((nameIdx, rawValIdx, typed) in attrs) {
                i32(out, -1) // ns
                i32(out, nameIdx)
                i32(out, rawValIdx)
                u16(out, 8) // valueSize
                out.write(0) // res0
                out.write(typed.first and 0xFF)
                i32(out, typed.second)
            }
            return out.toByteArray()
        }
        fun buildEndElem(tagIdx: Int): ByteArray {
            val out = java.io.ByteArrayOutputStream()
            u16(out, 0x0103)
            u16(out, 16)
            i32(out, 24)
            i32(out, 1)
            i32(out, -1)
            i32(out, -1)
            i32(out, tagIdx)
            return out.toByteArray()
        }
        fun wrapAxml(vararg chunks: ByteArray): ByteArray {
            val total = 8 + chunks.sumOf { it.size }
            val out = java.io.ByteArrayOutputStream()
            u16(out, 0x0003)
            u16(out, 8)
            i32(out, total)
            chunks.forEach { out.write(it) }
            return out.toByteArray()
        }

        // Case 1: <application android:label="NetMirror"> (literal string)
        val strings1 = listOf("label", "application", "NetMirror")
        val axml1 = wrapAxml(
            buildStringPool(strings1),
            buildResMap(intArrayOf(0x01010001)),
            buildStartElem(1, listOf(Triple(0, 2, 0x03 to 2))),
            buildEndElem(1)
        )
        assertEquals(listOf(ManifestLabelValue.Literal("NetMirror")), parseManifestAppLabels(axml1))

        // Case 2: <application android:label="@0x7f110001"> (resource ref)
        val strings2 = listOf("label", "application")
        val axml2 = wrapAxml(
            buildStringPool(strings2),
            buildResMap(intArrayOf(0x01010001)),
            buildStartElem(1, listOf(Triple(0, -1, 0x01 to 0x7f110001))),
            buildEndElem(1)
        )
        assertEquals(listOf(ManifestLabelValue.ResourceRef(0x7f110001)), parseManifestAppLabels(axml2))

        // Case 3: <application> has no label; launcher <activity> has android:label="Aura TV"
        val strings3 = listOf("label", "name", "application", "activity", "category", "android.intent.category.LEANBACK_LAUNCHER", "Aura TV", "Settings")
        val axml3 = wrapAxml(
            buildStringPool(strings3),
            buildResMap(intArrayOf(0x01010001, 0x01010003)),
            buildStartElem(2, emptyList()),
            buildStartElem(3, listOf(Triple(0, 7, 0x03 to 7))), // non-launcher activity first
            buildEndElem(3),
            buildStartElem(3, listOf(Triple(0, 6, 0x03 to 6))), // launcher activity second
            buildStartElem(4, listOf(Triple(1, 5, 0x03 to 5))),
            buildEndElem(4),
            buildEndElem(3),
            buildEndElem(2)
        )
        assertEquals(
            listOf(ManifestLabelValue.Literal("Aura TV"), ManifestLabelValue.Literal("Settings")),
            parseManifestAppLabels(axml3)
        )
    }

    @Test fun resolvesLocalizedAndCompactStringsFromBinaryArsc() {
        fun u16(out: java.io.ByteArrayOutputStream, v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
        }
        fun i32(out: java.io.ByteArrayOutputStream, v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF)
            out.write((v ushr 24) and 0xFF)
        }
        fun buildStringPool(strings: List<String>): ByteArray {
            val offsets = IntArray(strings.size)
            val data = java.io.ByteArrayOutputStream()
            strings.forEachIndexed { idx, s ->
                offsets[idx] = data.size()
                val utf8 = s.toByteArray(Charsets.UTF_8)
                data.write(s.length and 0x7F)
                data.write(utf8.size and 0x7F)
                data.write(utf8)
                data.write(0)
            }
            while (data.size() % 4 != 0) data.write(0)
            val headerSize = 28
            val stringsStart = headerSize + strings.size * 4
            val chunkSize = stringsStart + data.size()
            val out = java.io.ByteArrayOutputStream()
            u16(out, 0x0001)
            u16(out, headerSize)
            i32(out, chunkSize)
            i32(out, strings.size)
            i32(out, 0)
            i32(out, 0x100) // UTF-8
            i32(out, stringsStart)
            i32(out, 0)
            offsets.forEach { i32(out, it) }
            out.write(data.toByteArray())
            return out.toByteArray()
        }
        fun buildTypeChunk(
            typeId: Int,
            lang: String,
            country: String,
            entries: List<Triple<Int, Int, Boolean>> // (valType, valData, isCompact)
        ): ByteArray {
            val headerSize = 20 + 36 // ResTable_type header + 36-byte ResTable_config
            val entryBytes = java.io.ByteArrayOutputStream()
            val offsets = IntArray(entries.size)
            entries.forEachIndexed { idx, (valType, valData, compact) ->
                offsets[idx] = entryBytes.size()
                if (compact) {
                    u16(entryBytes, idx) // key
                    u16(entryBytes, 0x08 or ((valType and 0xFF) shl 8)) // FLAG_COMPACT + dataType
                    i32(entryBytes, valData)
                } else {
                    u16(entryBytes, 8) // entry size
                    u16(entryBytes, 0) // flags
                    i32(entryBytes, idx) // key
                    u16(entryBytes, 8) // Res_value size
                    entryBytes.write(0) // res0
                    entryBytes.write(valType and 0xFF)
                    i32(entryBytes, valData)
                }
            }
            val entriesStart = headerSize + entries.size * 4
            val chunkSize = entriesStart + entryBytes.size()
            val out = java.io.ByteArrayOutputStream()
            u16(out, 0x0201)
            u16(out, headerSize)
            i32(out, chunkSize)
            out.write(typeId and 0xFF)
            out.write(0) // flags
            u16(out, 0)
            i32(out, entries.size)
            i32(out, entriesStart)
            // ResTable_config (36 bytes)
            i32(out, 36)
            u16(out, 0); u16(out, 0) // mcc, mnc
            out.write(if (lang.length == 2) lang[0].code else 0)
            out.write(if (lang.length == 2) lang[1].code else 0)
            out.write(if (country.length == 2) country[0].code else 0)
            out.write(if (country.length == 2) country[1].code else 0)
            repeat(24) { out.write(0) }
            offsets.forEach { i32(out, it) }
            out.write(entryBytes.toByteArray())
            return out.toByteArray()
        }

        // Global strings: 0="العربية", 1="TiviMate", 2="TiviMate ES"
        val pool = buildStringPool(listOf("ArabicLabel", "TiviMate", "TiviMate ES"))
        // Put Arabic config FIRST to verify locale scoring does NOT blindly take the first entry!
        val arChunk = buildTypeChunk(typeId = 0x0e, lang = "ar", country = "", entries = listOf(Triple(0x03, 0, false)))
        // Default config has entry 0 = "TiviMate" (compact) and entry 1 = reference alias -> 0x7f0e0000
        val defaultChunk = buildTypeChunk(
            typeId = 0x0e,
            lang = "",
            country = "",
            entries = listOf(Triple(0x03, 1, true), Triple(0x01, 0x7f0e0000, false))
        )
        val esChunk = buildTypeChunk(typeId = 0x0e, lang = "es", country = "", entries = listOf(Triple(0x03, 2, false)))

        val pkgHeaderSize = 288
        val pkgSize = pkgHeaderSize + arChunk.size + defaultChunk.size + esChunk.size
        val pkg = java.io.ByteArrayOutputStream()
        u16(pkg, 0x0200)
        u16(pkg, pkgHeaderSize)
        i32(pkg, pkgSize)
        i32(pkg, 0x7f) // pkgId
        repeat(pkgHeaderSize - 12) { pkg.write(0) }
        pkg.write(arChunk)
        pkg.write(defaultChunk)
        pkg.write(esChunk)
        val pkgBytes = pkg.toByteArray()

        val arsc = java.io.ByteArrayOutputStream()
        u16(arsc, 0x0002) // RES_TABLE_TYPE
        u16(arsc, 12)
        i32(arsc, 12 + pool.size + pkgBytes.size)
        i32(arsc, 1) // packageCount
        arsc.write(pool)
        arsc.write(pkgBytes)
        val arscBytes = arsc.toByteArray()

        // English device selects default "TiviMate" over earlier Arabic chunk
        assertEquals("TiviMate", resolveStringFromArsc(arscBytes, 0x7f0e0000, preferredLang = "en", preferredCountry = "US"))
        // Reference-alias entry 0x7f0e0001 follows indirection to 0x7f0e0000 -> "TiviMate"
        assertEquals("TiviMate", resolveStringFromArsc(arscBytes, 0x7f0e0001, preferredLang = "en", preferredCountry = "US"))
        // Spanish device selects localized Spanish string
        assertEquals("TiviMate ES", resolveStringFromArsc(arscBytes, 0x7f0e0000, preferredLang = "es", preferredCountry = "ES"))
    }

    @Test fun playStoreCatalogFiltersOnlyDisallowedYouTubeClients() {
        val fullCatalog = visibleReleaseApps(isPlayBuild = false)
        assertEquals(12, fullCatalog.size)
        assertTrue(ReleaseApp.SMART_TUBE in fullCatalog)
        assertTrue(ReleaseApp.TUBULAR in fullCatalog)

        val playCatalog = visibleReleaseApps(isPlayBuild = true)
        assertEquals(10, playCatalog.size)
        assertFalse(ReleaseApp.SMART_TUBE in playCatalog)
        assertFalse(ReleaseApp.TUBULAR in playCatalog)
        assertTrue(ReleaseApp.JELLYFIN in playCatalog)
        assertTrue(ReleaseApp.PROJECTIVY in playCatalog)
        assertTrue(ReleaseApp.AURA_TV in playCatalog)
        assertTrue(ReleaseApp.KODI in playCatalog)
        assertTrue(ReleaseApp.VLC in playCatalog)
        assertTrue(ReleaseApp.LOCALSEND in playCatalog)

        assertEquals(
            "https://play.google.com/store/apps/details?id=dev.a4tvbridge.app",
            playStoreListingUrl("dev.a4tvbridge.app")
        )
        assertEquals("https://ratherasif04.github.io/A4-TV-Bridge/privacy.html", PRIVACY_POLICY_URL)
    }
}
