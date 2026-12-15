package dev.a4tvbridge.independent

import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class BridgeActivityTest {
    @Test fun launchesAndOffersFiveDestinationsAndControlPopup() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val welcome = flatten(app.window.decorView)
            assertTrue(welcome.any { it.contentDescription == "Connect Your TV" })
            val controls = flatten(app.dock(Panel.DASHBOARD, app::controls)).toList()
            for (expected in listOf("Dashboard", "Apps & Files", "Control", "ADB Shell / Terminal", "TV Care")) {
                assertTrue(controls.any { it.contentDescription == expected })
            }
            controls.first { it.contentDescription == "Control" }.performClick()
            val popup = ShadowDialog.getLatestDialog()
            assertNotNull(popup)
            val options = flatten(popup.window!!.decorView).map { it.contentDescription }.filterNotNull().toList()
            for (label in listOf("Remote", "Screen Mirror", "Screenshot", "Screen Record")) {
                assertTrue("$label should be in the Control sheet", label in options)
            }
        }
    }

    @Test fun opensAboutAndDisplaysIndependentLicense() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            flatten(app.window.decorView).first { it.contentDescription == "About A4 TV Bridge" }.performClick()
            val about = ShadowDialog.getLatestDialog()
            val aboutTexts = flatten(about.window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue("About A4 TV Bridge" in aboutTexts)
            assertTrue("v${BuildConfig.VERSION_NAME}" in aboutTexts)
            assertTrue("App source license" in aboutTexts)
            assertTrue(aboutTexts.none { it.contains("Build ", ignoreCase = true) })
            flatten(about.window!!.decorView).first { it.contentDescription == "App source license" }.performClick()
            val licenseSheet = ShadowDialog.getLatestDialog()
            val licenseTexts = flatten(licenseSheet.window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue(licenseTexts.any { it.contains("MIT License") && it.contains("A4 TV Bridge contributors") })
            flatten(licenseSheet.window!!.decorView).first { it.contentDescription == "Back to About" }.performClick()
            val reopenedAbout = ShadowDialog.getLatestDialog()
            flatten(reopenedAbout.window!!.decorView).first { it.contentDescription == "Open-source notices" }.performClick()
            val notices = ShadowDialog.getLatestDialog()
            assertTrue(flatten(notices.window!!.decorView).any { it.contentDescription == "App source license" })
            assertTrue(app.assets.open("licenses/a4-tv-bridge.txt").bufferedReader().use {
                it.readText().contains("A4 TV Bridge contributors")
            })
        }
    }

    @Test fun restoresTheOldDarkSelectionAndShowsTheOriginalOptions() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java)
        controller.use {
            val app = controller.get()
            app.getSharedPreferences("appearance", android.content.Context.MODE_PRIVATE)
                .edit().putString("theme", "DARK").commit()
            controller.setup()
            assertEquals(0xFF05070A.toInt(), app.surface)
            assertEquals(0xFF38BDF8.toInt(), app.accent)
            flatten(app.window.decorView).first { it.contentDescription == "App Settings" }.performClick()
            val options = flatten(app.window.decorView).toList()
            assertTrue(options.any { it.contentDescription == "Dark" && it.isSelected })
            assertTrue(options.any { it.contentDescription == "System Default" })
            options.first { it.contentDescription == "Light" }.performClick()
            assertEquals(0xFFF1F5F9.toInt(), app.surface)
            assertEquals(0xFF00587B.toInt(), app.accent)
        }
    }

    @Test fun offersLocalSearchAndManualAddressFromTheWelcomeScreen() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            flatten(app.window.decorView).first { it.contentDescription == "Connect Your TV" }.performClick()
            val scannerViews = flatten(app.window.decorView).toList()
            val names = scannerViews.mapNotNull { it.contentDescription }
            val texts = scannerViews.filterIsInstance<TextView>().map { it.text.toString() }
            assertTrue("Rescan" in names)
            assertTrue("Enter IP Manually" in names)
            assertTrue("Pair with Code" in names)
            assertTrue("Scan" in texts)
            assertTrue("Connect" in texts)
            assertTrue("Approve on TV" in texts)

            scannerViews.first { it.contentDescription?.toString()?.contains("ADB Debugging Guide") == true }.performClick()
            val guideTexts = flatten(app.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
            assertTrue("ADB Debugging Guide" in guideTexts)
            assertTrue("Google TV" in guideTexts)
            assertTrue("Fire TV" in guideTexts)
        }
    }

    @Test fun supportsDarkLightSystemAppearanceAndVersion1474() {
        assertEquals("1.4.7.4", BuildConfig.VERSION_NAME)
        assertEquals(23, BuildConfig.VERSION_CODE)
        assertEquals(Appearance.DARK, Appearance.read("AMOLED"))
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            flatten(app.window.decorView).first { it.contentDescription == "App Settings" }.performClick()
            val options = flatten(app.window.decorView).toList()
            assertTrue(options.none { it.contentDescription == "AMOLED Black" })
            assertTrue(options.any { it.contentDescription == "Dark" })
            options.first { it.contentDescription == "Dark" }.performClick()
            assertEquals(0xFF05070A.toInt(), app.surface)

            val backupJson = app.exportPhoneAppBackupJson()
            val summary = app.inspectPhoneAppBackupJson(backupJson)
            assertEquals("Dark", summary.themeMode)
            app.preferences.edit().putString("theme", "LIGHT").commit()
            app.restorePhoneAppBackupJson(backupJson, clearExisting = true)
            assertEquals(Appearance.DARK, app.appearanceChoice())
        }
    }

    @Test fun showsSavedTvsForOneTapReconnectOnWelcomeScreen() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java)
        controller.use {
            val app = controller.get()
            app.getSharedPreferences("bridge", android.content.Context.MODE_PRIVATE)
                .edit()
                .putStringSet("tv-addresses", setOf("192.168.1.50:5555"))
                .putString("tv-model-192.168.1.50:5555", "Living Room TV")
                .commit()
            controller.setup()
            val allViews = flatten(app.window.decorView).toList()
            val texts = allViews.filterIsInstance<TextView>().map { it.text.toString() }
            assertTrue("Living Room TV" in texts)
            assertTrue(texts.any { "192.168.1.50:5555" in it })
            assertTrue("Connect via Bluetooth" in texts)
            assertTrue(allViews.any { it.contentDescription == "Delete Living Room TV" })

            // Deleting saved TV via swipe-left delete action removes it cleanly
            allViews.first { it.contentDescription == "Delete Living Room TV" }.performClick()
            assertTrue(TvDirectory(app).saved().none { it.address.toString() == "192.168.1.50:5555" })
        }
    }

    @Test fun pushesAppUpdateImmediatelyWhenAppOpens() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java)
        controller.use {
            val app = controller.get()
            var fetchCount = 0
            app.updateFetcher = {
                fetchCount++
                AppUpdateInfo(
                    tagName = "v9.9.9",
                    version = "9.9.9",
                    title = "A4 TV Bridge 9.9.9",
                    notes = "Faster updates",
                    htmlUrl = "https://github.com/RatherAsif04/A4-TV-Bridge/releases/tag/v9.9.9",
                    apkAsset = ReleaseAssetInfo(
                        name = "A4-TV-Bridge-9.9.9-release.apk",
                        downloadUrl = "https://github.com/RatherAsif04/A4-TV-Bridge/releases/download/v9.9.9/A4-TV-Bridge-9.9.9-release.apk",
                        sizeBytes = 4_200_000L
                    ),
                    checksumsUrl = null
                )
            }
            controller.setup()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()

            if (BuildConfig.IS_PLAY_BUILD) {
                assertEquals(0, fetchCount)
                assertNull(ShadowDialog.getLatestDialog())
                return@use
            }

            assertEquals(1, fetchCount)
            val firstDialog = ShadowDialog.getLatestDialog()
            assertNotNull(firstDialog)
            assertTrue(firstDialog.isShowing)
            val firstTexts = flatten(firstDialog.window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue(firstTexts.any { it.contains("Update available · v9.9.9") })
            assertTrue(firstTexts.any { it.contains("Download & install v9.9.9") })
            assertTrue("Later" in firstTexts)

            // Dismissing with Later closes for now, and reopening the app immediately pushes again
            flatten(firstDialog.window!!.decorView).first { it is TextView && it.text.toString() == "Later" }.performClick()
            assertTrue(!firstDialog.isShowing)

            controller.stop().start()
            org.robolectric.shadows.ShadowLooper.idleMainLooper()

            assertEquals(2, fetchCount)
            val reopenedDialog = ShadowDialog.getLatestDialog()
            assertNotNull(reopenedDialog)
            assertTrue(reopenedDialog.isShowing)
        }
    }

    @Test fun inputFieldsNeverApplyAccentBackgroundTint() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            app.ask("Rename TV", "Android TV Box 1") {}
            val dialog = ShadowDialog.getLatestDialog()
            assertNotNull(dialog)
            val edit = flatten(dialog.window!!.decorView).filterIsInstance<android.widget.EditText>().first()
            assertEquals("Android TV Box 1", edit.text.toString())
            assertEquals(null, edit.backgroundTintList)
            assertEquals(app.ink, edit.currentTextColor)
        }
    }

    @Test fun opensScreenRecordSettingsSheetPersistsConfigAndBuildsActiveNotification() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            app.openScreenRecordSettings()
            val sheet = ShadowDialog.getLatestDialog()
            assertNotNull(sheet)
            val views = flatten(sheet.window!!.decorView).toList()
            val texts = views.filterIsInstance<TextView>().map { it.text.toString() }

            assertTrue("Screen Record" in texts)
            assertTrue("Start recording with one tap." in texts)
            assertTrue(texts.any { it.contains("Save to Phone") })
            assertTrue(texts.any { it.contains("Keep on TV") })
            assertTrue("Default" in texts)
            assertTrue("8 Mbps" in texts)
            assertTrue("Reset" in texts)
            assertTrue("Save" in texts)
            assertTrue("Start" in texts)

            // Toggle one-tap & switch to Keep on TV, then Save
            views.first { it.contentDescription == "Start recording with one tap." }.performClick()
            views.first { it is TextView && it.text.toString().contains("Keep on TV") }.performClick()
            views.first { it is TextView && it.text.toString() == "Save" }.performClick()

            val saved = app.loadScreenRecordSettings()
            assertTrue(saved.oneTapStart)
            assertEquals(ScreenRecordMode.SAVE_ON_TV, saved.mode)
            assertEquals(8, saved.bitrateMbps)

            // Reopen, tap Reset and Save -> defaults restored
            app.openScreenRecordSettings()
            val reopened = ShadowDialog.getLatestDialog()
            val reopenedViews = flatten(reopened.window!!.decorView).toList()
            reopenedViews.first { it is TextView && it.text.toString() == "Reset" }.performClick()
            reopenedViews.first { it is TextView && it.text.toString() == "Save" }.performClick()
            val reset = app.loadScreenRecordSettings()
            assertEquals(ScreenRecordSettings(), reset)

            // Verify ongoing notification has title, recording text, and Stop & Save action
            val notification = ScreenRecordNotifications.buildActiveNotification(
                context = app,
                detailText = "Recording… · Default · 8 Mbps",
                startedAtMs = 1_700_000_000_000L,
                saving = false
            )
            assertEquals("Screen Recording Active", notification.extras.getString(android.app.Notification.EXTRA_TITLE))
            assertEquals("Recording… · Default · 8 Mbps", notification.extras.getString(android.app.Notification.EXTRA_TEXT))
            assertTrue(notification.actions?.any { it.title.toString() == "Stop & Save" } == true)
        }
    }

    @Test fun pullToRefreshTriggersOnlyWhenPulledPastThresholdAndEnabled() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val scroll = android.widget.ScrollView(app)
            val pullLayout = PullToRefreshLayout(app) { scroll }
            pullLayout.addView(scroll)

            var refreshCount = 0
            fun swipeDown(distancePx: Float) {
                val now = android.os.SystemClock.uptimeMillis()
                val down = android.view.MotionEvent.obtain(now, now, android.view.MotionEvent.ACTION_DOWN, 100f, 100f, 0)
                val move1 = android.view.MotionEvent.obtain(now, now + 16, android.view.MotionEvent.ACTION_MOVE, 100f, 130f, 0)
                val move2 = android.view.MotionEvent.obtain(now, now + 32, android.view.MotionEvent.ACTION_MOVE, 100f, 130f + distancePx, 0)
                val up = android.view.MotionEvent.obtain(now, now + 48, android.view.MotionEvent.ACTION_UP, 100f, 130f + distancePx, 0)
                pullLayout.dispatchTouchEvent(down)
                pullLayout.dispatchTouchEvent(move1)
                pullLayout.dispatchTouchEvent(move2)
                pullLayout.dispatchTouchEvent(up)
                down.recycle()
                move1.recycle()
                move2.recycle()
                up.recycle()
            }

            // Disabled by default (onRefresh == null)
            swipeDown(400f)
            assertEquals(0, refreshCount)

            // Enabled: short swipe does not trigger
            pullLayout.onRefresh = { refreshCount++ }
            swipeDown(20f)
            assertEquals(0, refreshCount)

            // Enabled: full swipe past threshold triggers refresh once
            swipeDown(320f)
            assertEquals(1, refreshCount)
        }
    }

    @Test fun triggersTactileHapticsSafelyForConnectionEvents() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            // Direct invocation of both tactile patterns succeeds safely without throwing
            ConnectionHaptics.trigger(app, ConnectionHapticEvent.ESTABLISHED)
            ConnectionHaptics.trigger(app, ConnectionHapticEvent.LOST)

            val recorded = mutableListOf<ConnectionHapticEvent>()
            app.connectionHapticHandler = { recorded.add(it) }

            // Disconnecting while already disconnected must not emit a spurious LOST pulse
            app.disconnect()
            assertTrue(recorded.isEmpty())

            // Replacing null -> null must not emit a spurious pulse
            app.replaceConnection(null)
            assertTrue(recorded.isEmpty())

            // Explicit haptic triggers route through the handler cleanly
            app.triggerConnectionHaptic(ConnectionHapticEvent.ESTABLISHED)
            app.triggerConnectionHaptic(ConnectionHapticEvent.LOST)
            assertEquals(listOf(ConnectionHapticEvent.ESTABLISHED, ConnectionHapticEvent.LOST), recorded)
        }
    }

    @Test fun displaysCorrectInstallStatesForOneClickApps() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            // Provide fake remote version fetcher: SmartTube up-to-date (24.50), Projectivy has update (4.55 vs 4.54)
            app.releaseVersionFetcher = { release ->
                when (release) {
                    ReleaseApp.SMART_TUBE -> "24.50"
                    ReleaseApp.PROJECTIVY -> "4.55"
                    ReleaseApp.AURA_TV -> "1.0.0"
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
            app.installPage()

            val catalogApps = visibleReleaseApps()
            val totalReleases = catalogApps.size
            // Verify initial state renders "Install" for all visible apps, "Select All", and disabled batch button
            val initialViews = flatten(app.window.decorView).toList()
            val initialTexts = initialViews.filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertEquals(totalReleases, initialTexts.count { it == "Install" })
            assertTrue("Select All" in initialTexts)
            if (BuildConfig.IS_PLAY_BUILD) {
                assertFalse("SmartTube" in initialTexts)
                assertFalse("Tubular" in initialTexts)
            }
            val installSelectedBtn = initialViews.first { it.contentDescription == "Install Selected" } as TextView
            assertTrue(!installSelectedBtn.isEnabled)

            // Tap "Select All" -> selects all visible apps, button updates to "Install Selected (N)" and becomes enabled
            initialViews.first { it.contentDescription == "Select All" }.performClick()
            assertEquals("Install Selected ($totalReleases)", installSelectedBtn.text.toString())
            assertTrue(installSelectedBtn.isEnabled)
            val afterSelectAllTexts = flatten(app.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue("Deselect All" in afterSelectAllTexts)
            assertTrue("1-CLICK VERIFIED TV APPS ($totalReleases SELECTED)" in afterSelectAllTexts)

            // Tap a single row to deselect 1 app -> count drops by 1
            val afterOneDeselected = totalReleases - 1
            val firstTitle = catalogApps.first().title
            flatten(app.window.decorView).first { it.contentDescription == "$firstTitle, selected" }.performClick()
            assertEquals("Install Selected ($afterOneDeselected)", installSelectedBtn.text.toString())

            // Tap "Install Selected" -> opens confirmation sheet listing the selected apps
            installSelectedBtn.performClick()
            val confirmDialog = ShadowDialog.getLatestDialog()
            assertNotNull(confirmDialog)
            val confirmTexts = flatten(confirmDialog.window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue(confirmTexts.any { it.contains("Install $afterOneDeselected selected apps?") })
            assertTrue(confirmTexts.any { it.contains("Projectivy Launcher") && it.contains("Moonlight") })
        }
    }

    @Test fun serializesAndParsesTvBackupJsonAndRejectsInvalidInputs() {
        val original = TvBackupSnapshot(
            schemaVersion = TV_BACKUP_SCHEMA_VERSION,
            exportedAtIso = "2026-11-29T19:25:00Z",
            tv = TvBackupDeviceInfo(
                model = "Shield Android TV",
                manufacturer = "NVIDIA",
                brand = "NVIDIA",
                device = "mdarcy",
                board = "tegra",
                androidVersion = "11",
                customName = "Theater Shield",
                serial = "123456"
            ),
            userApps = listOf(
                BackedUpUserApp(
                    packageName = "org.jellyfin.androidtv",
                    displayName = "Jellyfin",
                    versionName = "0.17.6",
                    enabled = true,
                    installerPackage = "com.android.vending",
                    grantedPermissions = listOf("android.permission.POST_NOTIFICATIONS"),
                    deniedPermissions = listOf("android.permission.RECORD_AUDIO"),
                    pinnedToRemote = true
                )
            ),
            settings = TvBackupSettings(
                animationScales = listOf("0.5", "0.5", "0.5"),
                privateDnsMode = "hostname",
                privateDnsSpecifier = "dns.adguard.com",
                activeHomeLauncher = "com.spocky.projengmenu/.ui.home.HomeActivity",
                preferredHomeLauncher = "com.spocky.projengmenu/.ui.home.HomeActivity",
                disabledSystemPackages = listOf("com.vendor.demo", "com.vendor.telemetry")
            )
        )

        val json = serializeTvBackupJson(original)
        val parsed = parseTvBackupJson(json)
        assertEquals(original.schemaVersion, parsed.schemaVersion)
        assertEquals(original.tv.model, parsed.tv.model)
        assertEquals(original.tv.customName, parsed.tv.customName)
        assertEquals(original.userApps, parsed.userApps)
        assertEquals(original.settings, parsed.settings)

        // Malformed inputs must fail cleanly
        assertTrue(runCatching { parseTvBackupJson("not json") }.isFailure)
        assertTrue(runCatching { parseTvBackupJson("""{"schemaVersion":99,"userApps":[],"settings":{}}""") }.isFailure)
        assertTrue(runCatching {
            parseTvBackupJson("""{"schemaVersion":1,"userApps":[{"packageName":"bad;rm -rf"}],"settings":{}}""")
        }.isFailure)
    }

    @Test fun navigatesToBackupPanelAndReadsBackupFileFromUri() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            app.show(Panel.BACKUP)
            val texts = flatten(app.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue("Connect a TV" in texts)

            val sample = TvBackupSnapshot(
                exportedAtIso = "2026-11-29T19:25:00Z",
                tv = TvBackupDeviceInfo(model = "Sony Bravia"),
                userApps = listOf(BackedUpUserApp("org.smarttube.stable", "SmartTube")),
                settings = TvBackupSettings(animationScales = listOf("0", "0", "0"))
            )
            val tempFile = java.io.File.createTempFile("test-backup-", ".json", app.cacheDir)
            try {
                tempFile.writeText(serializeTvBackupJson(sample))
                val (name, loaded) = app.readBackupFromUri(android.net.Uri.fromFile(tempFile))
                assertTrue(name.isNotBlank())
                assertEquals("Sony Bravia", loaded.tv.model)
                assertEquals(1, loaded.userApps.size)
                assertEquals("org.smarttube.stable", loaded.userApps.first().packageName)
            } finally {
                tempFile.delete()
            }
        }
    }

    @Test fun supportsBatchSelectionAndBatchUninstallConfirmationForUserApps() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            app.apps()

            val initialViews = flatten(app.window.decorView).toList()
            val selectBtn = initialViews.first { it.contentDescription == "Select apps to uninstall" } as TextView
            assertEquals("Select", selectBtn.text.toString())

            // Entering selection mode reveals Select All and the batch Uninstall Selected button
            selectBtn.performClick()
            val selectionViews = flatten(app.window.decorView).toList()
            val cancelBtn = selectionViews.first { it.contentDescription == "Cancel selection" } as TextView
            assertEquals("Cancel", cancelBtn.text.toString())
            val batchUninstallBtn = selectionViews.first { it.contentDescription == "Uninstall Selected" } as TextView
            assertEquals(View.VISIBLE, batchUninstallBtn.visibility)
            assertTrue(!batchUninstallBtn.isEnabled)

            // Verify batch uninstall confirmation sheet lists all selected user-installed apps
            var finishedCalled = false
            app.uninstallUserAppsBatch(
                listOf(
                    InstalledPackage("org.smarttube.stable", system = false, enabled = true),
                    InstalledPackage("org.jellyfin.androidtv", system = false, enabled = true),
                    InstalledPackage("com.android.systemui", system = true, enabled = true)
                )
            ) { finishedCalled = true }

            val confirmDialog = ShadowDialog.getLatestDialog()
            assertNotNull(confirmDialog)
            val confirmViews = flatten(confirmDialog.window!!.decorView).filterIsInstance<TextView>().toList()
            val confirmTexts = confirmViews.map { it.text.toString() }
            assertTrue(confirmTexts.any { it.contains("Uninstall 2 selected apps?") })
            assertTrue(confirmTexts.any { it.contains("org.smarttube.stable") && it.contains("org.jellyfin.androidtv") && !it.contains("com.android.systemui") })
            assertTrue(!finishedCalled)

            // Confirming the dialog starts the Undo toast countdown timer instead of deleting immediately
            val confirmBtn = confirmViews.first { it.text.toString() == "Confirm" }
            confirmBtn.performClick()
            assertNotNull(app.pendingBatchUninstall)
            assertEquals(2, app.pendingBatchUninstall?.apps?.size)

            val afterConfirmViews = flatten(app.window.decorView).toList()
            val undoBanner = afterConfirmViews.first { it.contentDescription == "Batch uninstall undo toast" }
            assertEquals(View.VISIBLE, undoBanner.visibility)
            val undoBtn = afterConfirmViews.first { it.contentDescription == "Undo batch uninstall" } as TextView
            assertEquals("Undo (${BATCH_UNINSTALL_UNDO_SECONDS}s)", undoBtn.text.toString())

            // Tapping Undo cancels the queued batch uninstall, hides the toast, and invokes the refresh callback
            undoBtn.performClick()
            assertEquals(null, app.pendingBatchUninstall)
            assertEquals(View.GONE, undoBanner.visibility)
            assertTrue(finishedCalled)
            val afterUndoTexts = flatten(app.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue(afterUndoTexts.any { it.contains("Undo complete · Kept 2 app(s)") })
        }
    }

    @Test fun rendersAppCategoryFilterChipsAndScalesConfirmationSheetDynamically() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            app.apps()

            val views = flatten(app.window.decorView).toList()
            for (category in AppCategory.entries) {
                val chip = views.firstOrNull { it.contentDescription == "Filter by ${category.label}" } as? TextView
                assertNotNull("Expected chip for ${category.label}", chip)
            }

            val mediaChip = views.first { it.contentDescription == "Filter by Media & Video" } as TextView
            mediaChip.performClick()
            assertEquals(AppCategory.MEDIA, app.appsCategoryFilter)

            val updatedTexts = flatten(app.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue(updatedTexts.any { it.startsWith("MEDIA · APPS YOU INSTALLED") })
        }
    }

    @Test fun pinsAndRemovesIndividualFeaturesInHomeFavouritesSection() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            // Disconnected welcome screen should NOT show Favourites
            val welcomeTexts = flatten(app.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue("FAVOURITES" !in welcomeTexts)

            // Render the connected Home screen Favourites section
            app.content.removeAllViews()
            app.addFavouritesSection()
            val initialTexts = flatten(app.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue("FAVOURITES" in initialTexts)
            assertTrue("Pin your favourite features" in initialTexts)

            // Pin an individual feature and re-render Favourites section
            assertTrue(app.toggleFavouriteFeature("tool_guide"))
            app.content.removeAllViews()
            app.addFavouritesSection()
            val afterPinTexts = flatten(app.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue("ADB Debugging Setup Guide" in afterPinTexts)
            assertTrue("+ Add / Edit (1)" in afterPinTexts)
        }
    }

    @Test fun buildsPersistentDeviceConnectedAndReconnectingNotifications() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val connectedNotif = TvConnectionNotifications.buildStatusNotification(
                context = app,
                tvName = "Living Room TV",
                address = "192.168.1.42:5555",
                state = ConnectionNotifState.CONNECTED
            )
            assertEquals("Device connected", connectedNotif.extras.getString(android.app.Notification.EXTRA_TITLE))
            assertEquals("Living Room TV · 192.168.1.42:5555", connectedNotif.extras.getString(android.app.Notification.EXTRA_TEXT))
            assertTrue((connectedNotif.flags and android.app.Notification.FLAG_ONGOING_EVENT) != 0)
            assertTrue(connectedNotif.actions?.any { it.title.toString() == "Remote" } == true)
            assertTrue(connectedNotif.actions?.any { it.title.toString() == "Disconnect" } == true)

            val reconnectingNotif = TvConnectionNotifications.buildStatusNotification(
                context = app,
                tvName = "Living Room TV",
                address = "192.168.1.42:5555",
                state = ConnectionNotifState.RECONNECTING
            )
            assertEquals("Reconnecting to device…", reconnectingNotif.extras.getString(android.app.Notification.EXTRA_TITLE))
            assertTrue(reconnectingNotif.actions?.any { it.title.toString() == "Disconnect" } == true)
        }
    }

    @Test fun transparentlyRetriesTransientCommandDropAndSupportsKeepAlivePing() {
        var attempts = 0
        var reconnects = 0
        val tv = TvConnection.createForTest(
            address = TvAddress("192.168.1.42", 5555),
            model = "Living Room TV",
            reconnectOverride = {
                reconnects++
                true
            }
        ) { cmd ->
            if (cmd == "echo a4ok") {
                TerminalResult(0, "a4ok")
            } else {
                attempts++
                if (attempts == 1) throw java.net.SocketException("Connection reset")
                TerminalResult(0, "ok")
            }
        }
        try {
            val result = tv.command("echo hi")
            assertEquals(0, result.status)
            assertEquals("ok", result.text)
            assertEquals(2, attempts)
            assertEquals(1, reconnects)

            val pingMs = tv.keepAlivePing()
            assertTrue(pingMs >= 1L)
        } finally {
            tv.close()
        }
    }

    @Test fun batchesRapidKeyEventsByAndroidVersion() {
        val sentModern = mutableListOf<String>()
        val modernTv = TvConnection.createForTest(androidVersion = "12") { cmd ->
            sentModern += cmd
            TerminalResult(0, "")
        }
        val sentLegacy = mutableListOf<String>()
        val legacyTv = TvConnection.createForTest(androidVersion = "8.0.0") { cmd ->
            sentLegacy += cmd
            TerminalResult(0, "")
        }
        try {
            assertTrue(modernTv.supportsMultiKeyEvent)
            assertTrue(!legacyTv.supportsMultiKeyEvent)

            modernTv.keys(listOf(20, 20, 23))
            assertEquals(listOf("input keyevent 20 20 23"), sentModern)

            legacyTv.keys(listOf(20, 20))
            assertEquals(listOf("input keyevent 20; input keyevent 20"), sentLegacy)
        } finally {
            modernTv.close()
            legacyTv.close()
        }
    }

    @Test fun switchesBetweenAdvancedAndLiteModeInSettingsAndAdaptsUi() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            // Lite mode is selected by default
            assertEquals(AppMode.LITE, app.appModeChoice())
            assertTrue(app.isLiteMode())

            // Dock keeps original 5 destinations including ADB Shell in default Lite mode
            val liteDock = flatten(app.dock(Panel.DASHBOARD, app::controls)).mapNotNull { it.contentDescription }.toList()
            assertTrue("ADB Shell / Terminal" in liteDock)
            assertTrue("Apps & Files" in liteDock)

            // Shell in Lite mode hides only the 4-tools Developer/Logcat/ADB Diagnostics drawer;
            // Apps in Lite mode keeps 1-Click Install & File Manager and hides only App Tools
            val fakeTv = TvConnection.createForTest { TerminalResult(0, "") }
            try {
                app.replaceConnection(fakeTv)
                app.show(Panel.SHELL)
                val liteShellTexts = flatten(app.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertTrue(liteShellTexts.any { it.contains("ADB Shell / Terminal") })
                assertTrue(liteShellTexts.none { it.contains("Developer, Logcat & ADB Diagnostics") })

                app.show(Panel.APPS)
                val liteAppDescs = flatten(app.window.decorView).mapNotNull { it.contentDescription?.toString() }.toList()
                assertTrue("1-Click Install" in liteAppDescs)
                assertTrue("File Manager" in liteAppDescs)
                assertTrue("App Tools ▾" !in liteAppDescs)

                // Control sheet omits advanced collapsible drawer in Lite mode
                app.controls()
                val liteSheet = ShadowDialog.getLatestDialog()
                val liteSheetTexts = flatten(liteSheet.window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertTrue(liteSheetTexts.none { it.contains("More remote & capture modes") })
                liteSheet.dismiss()

                // Open App Settings and verify Lite is selected by default and Advanced is unselected
                flatten(app.window.decorView).first { it.contentDescription == "App Settings" }.performClick()
                val settingsViews = flatten(app.window.decorView).toList()
                assertTrue(settingsViews.any { it.contentDescription == "Lite" && it.isSelected })
                assertTrue(settingsViews.any { it.contentDescription == "Advanced" && !it.isSelected })

                // Switch to Advanced mode
                settingsViews.first { it.contentDescription == "Advanced" }.performClick()
                assertEquals(AppMode.ADVANCED, app.appModeChoice())
                assertTrue(!app.isLiteMode())
                val afterAdvSettings = flatten(app.window.decorView).toList()
                assertTrue(afterAdvSettings.any { it.contentDescription == "Advanced" && it.isSelected })

                // Verify 4-tools Diagnostics drawer returns in Shell and App Tools returns in Apps
                app.show(Panel.SHELL)
                val advShellTexts = flatten(app.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertTrue(advShellTexts.any { it.contains("Developer, Logcat & ADB Diagnostics") })

                app.show(Panel.APPS)
                val advAppDescs = flatten(app.window.decorView).mapNotNull { it.contentDescription?.toString() }.toList()
                assertTrue("App Tools ▾" in advAppDescs)

                // Phone app backup & restore preserves Advanced mode over the Lite default
                val backupJson = app.exportPhoneAppBackupJson()
                val summary = app.inspectPhoneAppBackupJson(backupJson)
                assertEquals("Advanced", summary.appMode)
                app.setAppMode(AppMode.LITE)
                assertEquals(AppMode.LITE, app.appModeChoice())
                app.restorePhoneAppBackupJson(backupJson, clearExisting = true)
                assertEquals(AppMode.ADVANCED, app.appModeChoice())
            } finally {
                app.replaceConnection(null)
                fakeTv.close()
            }
        }
    }

    @Test fun batchesQueriesAndCachesInstalledPackagesToReduceLatency() {
        var calls = 0
        val tv = TvConnection.createForTest { cmd ->
            calls++
            when {
                "__sys" in cmd && "__ps" in cmd -> TerminalResult(
                    0,
                    """
                    __sys
                    package:com.android.tv.settings
                    __dis
                    package:com.vendor.bloat
                    __all
                    package:com.android.tv.settings
                    package:com.vendor.bloat
                    package:com.liskovsoft.smarttubetv
                    __ps
                    u0_a55 1234 1 0 0 0 0 S com.liskovsoft.smarttubetv
                    """.trimIndent()
                )
                "__cpu" in cmd && "__media" in cmd -> TerminalResult(
                    0,
                    """
                    __cpu
                    cpu  100 0 50 850 0 0 0 0 0 0
                    __memory
                    MemTotal:        2048000 kB
                    MemAvailable:    1024000 kB
                    __disk
                    Filesystem 1024-blocks Used Available Capacity Mounted on
                    /data 8000000 2000000 6000000 25% /data
                    __network
                    wlan0: 1000 0 0 0 0 0 0 0 2000 0 0 0 0 0 0 0
                    __uptime
                    1234.56 4000.00
                    __end
                    __media
                    package=com.liskovsoft.smarttubetv active=true state=PlaybackState {state=3}
                    __volume
                    volume is 8 in range [0..15]
                    """.trimIndent()
                )
                "for entry in" in cmd -> TerminalResult(0, "d\u0000Download\u0000f\u0000movie.mp4\u0000")
                else -> TerminalResult(0, "")
            }
        }
        try {
            // 1. installedAndRunning executes in ONE batched command instead of 4
            val (apps, running) = tv.installedAndRunning()
            assertEquals(1, calls)
            assertEquals(3, apps.size)
            assertTrue(apps.first { it.id == "com.android.tv.settings" }.system)
            assertTrue(!apps.first { it.id == "com.vendor.bloat" }.enabled)
            assertTrue("com.liskovsoft.smarttubetv" in running)

            // 2. Subsequent installed() hits 15s TTL cache with 0 extra ADB calls
            val cached = tv.installed()
            assertEquals(1, calls)
            assertEquals(3, cached.size)

            // 3. Cache invalidation forces fresh read
            tv.invalidatePackageCache()
            assertEquals(null, tv.cachedInstalledPackages())

            // 4. entries() verifies path and lists files in ONE single round-trip
            val beforeEntries = calls
            val files = tv.entries("/sdcard")
            assertEquals(beforeEntries + 1, calls)
            assertEquals(listOf("Download", "movie.mp4"), files.map { it.name })

            // 5. detailsAndNowPlaying() fetches telemetry + media state in ONE single round-trip
            val beforeDash = calls
            val (details, media) = tv.detailsAndNowPlaying()
            assertEquals(beforeDash + 1, calls)
            assertEquals(25, details.diskUsage)
            assertEquals(8, media.volumeCurrent)
            assertEquals(15, media.volumeMax)
        } finally {
            tv.close()
        }
    }

    @Test fun uhidUsbMouseBuildsValidKernelPacketsAndLifecycle() {
        // 1. Verify exact UHID_CREATE2 packet layout (334 bytes, BUS_USB, 54-byte HID mouse descriptor)
        val createPkt = buildUhidCreate2Packet()
        assertEquals(UHID_CREATE2_PACKET_BYTES, createPkt.size)
        val createBuf = java.nio.ByteBuffer.wrap(createPkt).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(UHID_EVENT_CREATE2, createBuf.getInt(0))
        assertEquals(UHID_MOUSE_REPORT_DESCRIPTOR.size.toShort(), createBuf.getShort(260))
        assertEquals(UHID_BUS_USB.toShort(), createBuf.getShort(262))

        // 2. Verify exact 12-byte UHID_INPUT2 packet layout (buttons, signed 16-bit dx/dy, signed wheel)
        val inputPkt = buildUhidInput2Packet(buttons = UHID_MOUSE_BTN_LEFT, dx = -42, dy = 19, wheel = -3)
        assertEquals(UHID_INPUT2_PACKET_BYTES, inputPkt.size)
        val inBuf = java.nio.ByteBuffer.wrap(inputPkt).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        assertEquals(UHID_EVENT_INPUT2, inBuf.getInt(0))
        assertEquals(6.toShort(), inBuf.getShort(4))
        assertEquals(UHID_MOUSE_BTN_LEFT.toByte(), inBuf.get(6))
        assertEquals((-42).toShort(), inBuf.getShort(7))
        assertEquals(19.toShort(), inBuf.getShort(9))
        assertEquals((-3).toByte(), inBuf.get(11))

        // 3. Verify live session handshake, cursor reveal nudge, clicks, wheel & destroy
        val sent = mutableListOf<ByteArray>()
        var closed = false
        val lines = ArrayDeque(listOf(UHID_HANDSHAKE_OK, UHID_HANDSHAKE_READY))
        val fakeTransport = object : UhidByteTransport {
            override fun readLine(): String? = lines.removeFirstOrNull()
            override fun writePacket(bytes: ByteArray) { sent += bytes.copyOf() }
            override fun close() { closed = true }
        }
        val session = TvUhidMouseSession.start(fakeTransport)
        assertNotNull(session)
        session!!.nudgeToRevealCursor(settleMs = 0L)
        session.move(15, -8)
        session.clickLeft(holdMs = 0L)
        session.scroll(4)
        session.close()

        assertTrue(closed)
        assertTrue(session.isClosed)
        // Expected order: CREATE2, nudge(+2), nudge(-2), move(15,-8), leftDown, leftUp, scroll(4), DESTROY
        assertEquals(8, sent.size)
        assertEquals(UHID_CREATE2_PACKET_BYTES, sent[0].size)
        assertEquals(UHID_EVENT_DESTROY, java.nio.ByteBuffer.wrap(sent.last()).order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(0))

        // 4. Verify graceful null when TV ROM denies /dev/uhid
        val deniedTransport = object : UhidByteTransport {
            override fun readLine(): String? = UHID_HANDSHAKE_NO_UHID
            override fun writePacket(bytes: ByteArray) = Unit
            override fun close() = Unit
        }
        assertEquals(null, TvUhidMouseSession.start(deniedTransport))

        // 5. Verify 3D gravity-compensated yaw works both flat and upright
        assertEquals(1.5f, computeGravityCompensatedYaw(0f, 0f, 1.5f, 0f, 0f, 9.81f), 0.01f)
        assertEquals(1.5f, computeGravityCompensatedYaw(0f, 1.5f, 0f, 0f, 9.81f, 0f), 0.01f)
    }

    @Test fun showsAirMouseInLiteAndAdvancedModes() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val fakeTv = TvConnection.createForTest { TerminalResult(0, "") }
            try {
                // Default Lite mode: Air Mouse is available in Global Search and Remote top mode bar
                assertTrue(app.isLiteMode())
                assertTrue(app.buildGlobalSearchCatalog {}.any { it.id == "tool_air_mouse" })

                app.replaceConnection(fakeTv)
                app.show(Panel.REMOTE)
                val liteRemoteViews = flatten(app.window.decorView).toList()
                assertTrue(liteRemoteViews.any { it.contentDescription == "Open Air Mouse & Virtual Touchpad" })

                // Switch to Advanced mode: Air Mouse also remains available in Global Search and Remote mode bar
                app.setAppMode(AppMode.ADVANCED)
                assertTrue(app.buildGlobalSearchCatalog {}.any { it.id == "tool_air_mouse" })

                app.show(Panel.REMOTE)
                val advRemoteViews = flatten(app.window.decorView).toList()
                assertTrue(advRemoteViews.any { it.contentDescription == "Open Air Mouse & Virtual Touchpad" })

                // Air Mouse switches inline inside Remote Control (like D-Pad & Touchpad, NOT a pop-up dialog)
                org.robolectric.shadows.ShadowDialog.reset()
                app.showAirMouseSheet()
                org.junit.Assert.assertNull(org.robolectric.shadows.ShadowDialog.getLatestDialog())
                val inlineAirViews = flatten(app.window.decorView).toList()
                val airSurface = inlineAirViews.firstOrNull {
                    it.contentDescription?.toString()?.contains("Air Mouse laser surface") == true
                }
                assertNotNull(airSurface)
                assertEquals(android.view.View.VISIBLE, airSurface!!.visibility)
                assertTrue(inlineAirViews.any { it.contentDescription == "OK / Enter" })
                assertTrue(inlineAirViews.any { it.contentDescription == "Send OK / Enter to TV" })
                val airBtn = inlineAirViews.first { it.contentDescription == "Open Air Mouse & Virtual Touchpad" }
                assertTrue(airBtn.isSelected)

                // In-app Release Highlights sheet opens cleanly for Stable 1.4.7.4 and never mentions 1.4.7.1
                app.openReleaseHighlights()
                val highlightsDialog = ShadowDialog.getLatestDialog()
                assertNotNull(highlightsDialog)
                val highlightTexts = flatten(highlightsDialog.window!!.decorView)
                    .filterIsInstance<TextView>()
                    .map { it.text.toString() }
                    .toList()
                assertTrue(highlightTexts.any { it.contains("1.4.7.4") })
                assertTrue(highlightTexts.none { it.contains("1.4.7.1") })
            } finally {
                app.replaceConnection(null)
                fakeTv.close()
            }
        }
    }

    @Test fun openTvBluetoothSettingsValidatesAmStartOutputAndFallsBackCleanly() {
        assertTrue(isAmStartSuccessful("Starting: Intent { act=android.settings.BLUETOOTH_SETTINGS }"))
        assertTrue(!isAmStartSuccessful("Error: Activity not started, unable to resolve Intent { act=foo }"))
        assertTrue(!isAmStartSuccessful("Error type 3\nError: Activity class {com.android.tv.settings/.accessories.AddAccessoryActivity} does not exist."))
        assertTrue(!isAmStartSuccessful("java.lang.SecurityException: Permission Denial: starting Intent"))

        val executed = mutableListOf<String>()
        val mockTv = TvConnection.createForTest { cmd ->
            executed += cmd
            when {
                cmd.contains("BLUETOOTH_SETTINGS") -> TerminalResult(0, "Error: Activity not started, unable to resolve Intent")
                cmd.contains("AddAccessoryActivity") -> TerminalResult(0, "Starting: Intent { cmp=com.android.tv.settings/.accessories.AddAccessoryActivity }")
                else -> TerminalResult(0, "")
            }
        }
        try {
            assertTrue(mockTv.ensureBluetoothEnabledAndOpenPairing(openAccessoryScreen = true))
            assertTrue(executed.any { it.contains("svc bluetooth enable") })
            assertTrue(executed.any { it.contains("BLUETOOTH_SETTINGS") })
            assertTrue(executed.any { it.contains("AddAccessoryActivity") })
            // Stopped immediately once AddAccessoryActivity succeeded
            assertTrue(executed.none { it.contains("AccessoriesActivity") })
        } finally {
            mockTv.close()
        }
    }

    @Test fun dashboardSupportsQuickActionsManageAndLiveMetricsToggleInLiteAndAdvancedModes() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val fakeTv = TvConnection.createForTest { TerminalResult(0, "") }
            try {
                app.replaceConnection(fakeTv)
                // Default Lite mode: Dashboard shows both Quick Actions Add/Remove and Live TV Metrics toggle
                assertTrue(app.isLiteMode())
                assertTrue(app.liveMetricsEnabled())
                app.show(Panel.DASHBOARD)
                val liteViews = flatten(app.window.decorView).toList()
                assertTrue(liteViews.any { it.contentDescription == "Add or remove Quick Actions" })
                assertTrue(liteViews.any { it.contentDescription == "CPU live metric — open Device Info" && it.visibility == View.VISIBLE })

                // Turn Off Live TV Metrics via dropdown toggle pill
                liteViews.first { it.contentDescription == "Turn Off Live TV Metrics" }.performClick()
                assertTrue(!app.liveMetricsEnabled())
                val afterOffViews = flatten(app.window.decorView).toList()
                assertTrue(afterOffViews.any { it.contentDescription == "Turn On Live TV Metrics" })
                val cpuCardParent = afterOffViews.first { it.contentDescription == "CPU live metric — open Device Info" }.parent as View
                assertEquals(View.GONE, cpuCardParent.visibility)

                // Switch to Advanced mode: Off state persists, and turning back On restores visibility
                app.setAppMode(AppMode.ADVANCED)
                app.show(Panel.DASHBOARD)
                val advOffViews = flatten(app.window.decorView).toList()
                assertTrue(advOffViews.any { it.contentDescription == "Add or remove Quick Actions" })
                advOffViews.first { it.contentDescription == "Turn On Live TV Metrics" }.performClick()
                assertTrue(app.liveMetricsEnabled())
                val advOnViews = flatten(app.window.decorView).toList()
                val cpuCardParentOn = advOnViews.first { it.contentDescription == "CPU live metric — open Device Info" }.parent as View
                assertEquals(View.VISIBLE, cpuCardParentOn.visibility)
            } finally {
                app.replaceConnection(null)
                fakeTv.close()
            }
        }
    }

    @Test fun cornerMicButtonsTriggerTvAssistantAndUsePhoneMic() {
        val commands = mutableListOf<String>()
        val tv = TvConnection.createForTest { cmd ->
            commands += cmd
            if ("GLOBAL_SEARCH" in cmd) TerminalResult(0, "__ASSIST_OK__")
            else TerminalResult(0, "")
        }
        try {
            // 1. triggerTvAssistant emits KEYCODE_ASSIST (219)
            tv.triggerTvAssistant()
            assertTrue(commands.any { "input keyevent 219" in it })

            // 2. submitTvAssistantQuery dispatches GLOBAL_SEARCH / WEB_SEARCH intent with query
            tv.submitTvAssistantQuery("Play Stranger Things")
            assertTrue(commands.any { "GLOBAL_SEARCH" in it && "Play Stranger Things" in it })
        } finally {
            tv.close()
        }

        // 3. Fallback path types and presses Enter when TV reports __FALLBACK_TYPE__
        val fallbackCmds = mutableListOf<String>()
        val fallbackTv = TvConnection.createForTest { cmd ->
            fallbackCmds += cmd
            if ("GLOBAL_SEARCH" in cmd) TerminalResult(0, "__FALLBACK_TYPE__")
            else TerminalResult(0, "")
        }
        try {
            fallbackTv.submitTvAssistantQuery("Open YouTube")
            assertTrue(fallbackCmds.any { "input keyevent 66" in it })
        } finally {
            fallbackTv.close()
        }

        // 4. Both D-Pad corner Mic buttons on Remote screen trigger TV Assistant + Phone Mic
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val mockTv = TvConnection.createForTest { TerminalResult(0, "") }
            try {
                app.replaceConnection(mockTv)
                app.show(Panel.REMOTE)
                val micButtons = flatten(app.window.decorView)
                    .filter { it.contentDescription?.toString()?.startsWith("TV Assistant Mic") == true }
                    .toList()
                assertEquals(2, micButtons.size)
                micButtons.first().performClick()
                val launched = org.robolectric.Shadows.shadowOf(app).nextStartedActivityForResult
                assertNotNull(launched)
                assertEquals(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH, launched.intent.action)
                assertTrue(
                    launched.intent.getStringExtra(android.speech.RecognizerIntent.EXTRA_PROMPT)
                        .orEmpty().contains("TV Assistant")
                )
            } finally {
                app.replaceConnection(null)
                mockTv.close()
            }
        }
    }

    @Test fun bluetoothHidDescriptorAndReportEncodingAreValid() {
        // Composite descriptor declares Report IDs 1 (Keyboard), 2 (Consumer), and 3 (Mouse)
        assertTrue(BT_HID_COMPOSITE_DESCRIPTOR.size > 90)
        fun hasReportId(id: Int): Boolean {
            for (i in 0 until BT_HID_COMPOSITE_DESCRIPTOR.size - 1) {
                if (BT_HID_COMPOSITE_DESCRIPTOR[i] == 0x85.toByte() &&
                    BT_HID_COMPOSITE_DESCRIPTOR[i + 1] == id.toByte()
                ) return true
            }
            return false
        }
        assertTrue(hasReportId(BT_HID_REPORT_KEYBOARD))
        assertTrue(hasReportId(BT_HID_REPORT_CONSUMER))
        assertTrue(hasReportId(BT_HID_REPORT_MOUSE))

        // Keyboard 8-byte report
        val kb = buildBtKeyboardReport(usage = 0x04, modifier = 0x02) // Shift + 'a' -> 'A'
        assertEquals(8, kb.size)
        assertEquals(0x02.toByte(), kb[0])
        assertEquals(0x04.toByte(), kb[2])

        // Consumer 2-byte little-endian report (AC Home = 0x0223)
        val cons = buildBtConsumerReport(0x0223)
        assertEquals(2, cons.size)
        assertEquals(0x23.toByte(), cons[0])
        assertEquals(0x02.toByte(), cons[1])

        // Mouse 4-byte universal 8-bit signed report (buttons + dx + dy + wheel)
        val mouse = buildBtMouseReport(buttons = 0x01, dx = -80, dy = 64, wheel = -4)
        assertEquals(4, mouse.size)
        assertEquals(0x01.toByte(), mouse[0])
        assertEquals((-80).toByte(), mouse[1])
        assertEquals(64.toByte(), mouse[2])
        assertEquals((-4).toByte(), mouse[3])

        // Large deltas clamp cleanly to signed 8-bit [-127, 127] (chunked by controller)
        val clamped = buildBtMouseReport(buttons = 0x02, dx = -300, dy = 180, wheel = 200)
        assertEquals(4, clamped.size)
        assertEquals(0x02.toByte(), clamped[0])
        assertEquals((-127).toByte(), clamped[1])
        assertEquals(127.toByte(), clamped[2])
        assertEquals(127.toByte(), clamped[3])

        // GET_REPORT handshake zero-report lengths match descriptor report IDs
        assertEquals(8, zeroReportForHidId(BT_HID_REPORT_KEYBOARD).size)
        assertEquals(2, zeroReportForHidId(BT_HID_REPORT_CONSUMER).size)
        assertEquals(4, zeroReportForHidId(BT_HID_REPORT_MOUSE).size)

        // Strict USB HID 1.11 / Windows hidparse.sys descriptor bounds check (catches LogicalMax > ReportSize bugs)
        assertEquals(emptyList<String>(), validateHidDescriptorForWindows(BT_HID_COMPOSITE_DESCRIPTOR))
    }

    @Test fun bluetoothTvIdentityParsingAndHostMatchingWorkSeamlessly() {
        val raw = """
            __bt_addr
            02:00:00:00:00:00
            __bt_name
            Android TV Box
            __bt_dump
              enabled: true
              address: b8:59:ce:96:4f:85
              name: Living Room TV
        """.trimIndent()
        val parsed = parseTvBluetoothIdentity(raw)
        assertEquals("B8:59:CE:96:4F:85", parsed.address)
        assertEquals("Android TV Box", parsed.name)
        assertTrue(parsed.enabled)

        val disabledRaw = """
            __bt_addr
            null
            __bt_name
            null
            __bt_dump
              enabled: false
              address: 00:00:00:00:00:00
        """.trimIndent()
        val disabled = parseTvBluetoothIdentity(disabledRaw)
        org.junit.Assert.assertNull(disabled.address)
        org.junit.Assert.assertNull(disabled.name)
        assertTrue(!disabled.enabled)

        val hosts = listOf(
            BtPairedHost("Echo Dot-37H", "68:B6:91:2E:39:E2"),
            BtPairedHost("Android TV Box", "B8:59:CE:96:4F:85"),
            BtPairedHost("Bedroom Shield", "AA:BB:CC:DD:EE:FF")
        )
        // Live TV BT MAC takes precedence over saved address and name
        assertEquals(
            "B8:59:CE:96:4F:85",
            findMatchingPairedTvHost(hosts, "b8:59:ce:96:4f:85", "Bedroom Shield", "AA:BB:CC:DD:EE:FF")?.address
        )
        // Saved address is used when live MAC is unavailable
        assertEquals(
            "AA:BB:CC:DD:EE:FF",
            findMatchingPairedTvHost(hosts, null, "Android TV Box", "AA:BB:CC:DD:EE:FF")?.address
        )
        // Name fallback matches when neither MAC nor saved host is present
        assertEquals(
            "B8:59:CE:96:4F:85",
            findMatchingPairedTvHost(hosts, null, "Android TV Box", null)?.address
        )

        // TV device heuristic distinguishes TVs from speakers/headphones
        assertTrue(isLikelyTvBluetoothName("Android TV Box"))
        assertTrue(isLikelyTvBluetoothName("Chromecast"))
        assertTrue(isLikelyTvBluetoothName("BRAVIA 4K UR3"))
        assertTrue(!isLikelyTvBluetoothName("Echo Dot-37H"))
        assertTrue(!isLikelyTvBluetoothName("Echo Flex-8GL"))
        assertTrue(!isLikelyTvBluetoothName("AirPods Pro"))
    }

    @Test fun bluetoothDiscoverySortingAndPairingCodeFormattingWork() {
        // 6-digit passkey zero-padding & display grouping
        assertEquals("000042", formatBtPasskey(42))
        assertEquals("482915", formatBtPasskey(482915))
        org.junit.Assert.assertNull(formatBtPasskey(-1))
        org.junit.Assert.assertNull(formatBtPasskey(1_000_000))
        assertEquals("482 915", formatPasskeyForDisplay("482915"))
        assertEquals("000 042", formatPasskeyForDisplay("000042"))

        // Pairing variant mapping covers PIN, 6-digit passkey confirmation, display passkey & consent
        assertEquals(BtPairingVariant.PIN_INPUT, mapBluetoothPairingVariant(android.bluetooth.BluetoothDevice.PAIRING_VARIANT_PIN))
        assertEquals(BtPairingVariant.PASSKEY_CONFIRMATION, mapBluetoothPairingVariant(android.bluetooth.BluetoothDevice.PAIRING_VARIANT_PASSKEY_CONFIRMATION))
        assertEquals(BtPairingVariant.DISPLAY_PASSKEY, mapBluetoothPairingVariant(4))
        assertEquals(BtPairingVariant.CONSENT, mapBluetoothPairingVariant(3))

        // RSSI labels
        assertEquals("Strong signal", rssiStrengthLabel(-50))
        assertEquals("Good signal", rssiStrengthLabel(-68))
        assertEquals("Nearby", rssiStrengthLabel(-84))
        org.junit.Assert.assertNull(rssiStrengthLabel(null))

        // Discovered devices sort: exact TV MAC -> likely TV -> named device -> unnamed MAC
        val discovered = listOf(
            BtDiscoveredDevice("11:22:33:44:55:66", "11:22:33:44:55:66", rssi = -40, isTvLikely = false),
            BtDiscoveredDevice("Echo Dot-37H", "68:B6:91:2E:39:E2", rssi = -45, isTvLikely = false),
            BtDiscoveredDevice("Living Room Chromecast", "AA:BB:CC:DD:EE:FF", rssi = -65, isTvLikely = true),
            BtDiscoveredDevice("Android TV Box", "B8:59:CE:96:4F:85", rssi = -72, isTvLikely = true)
        )
        val sorted = sortDiscoveredBluetoothDevices(discovered, tvBtAddress = "b8:59:ce:96:4f:85", tvBtName = "Android TV Box")
        assertEquals("B8:59:CE:96:4F:85", sorted[0].address)
        assertEquals("AA:BB:CC:DD:EE:FF", sorted[1].address)
        assertEquals("68:B6:91:2E:39:E2", sorted[2].address)
        assertEquals("11:22:33:44:55:66", sorted[3].address)
    }

    @Test fun bluetoothHidKeyAndAsciiMappingSupportsFallback() {
        // Navigation, media, volume & assistant keys map cleanly
        assertEquals(BtHidKeyMapping.Keyboard(0x52), mapAndroidKeyCodeToBtHid(19)) // DPAD_UP
        assertEquals(BtHidKeyMapping.Keyboard(0x28), mapAndroidKeyCodeToBtHid(23)) // DPAD_CENTER
        assertEquals(BtHidKeyMapping.Consumer(0x0224), mapAndroidKeyCodeToBtHid(4)) // BACK
        assertEquals(BtHidKeyMapping.Consumer(0x0223), mapAndroidKeyCodeToBtHid(3)) // HOME
        assertEquals(BtHidKeyMapping.Consumer(0x00E9), mapAndroidKeyCodeToBtHid(24)) // VOLUME_UP
        assertEquals(BtHidKeyMapping.Consumer(0x00CF), mapAndroidKeyCodeToBtHid(219)) // ASSIST
        // Specialty TV keycode (e.g. HDMI input = 243) returns null so Wi-Fi ADB handles it
        org.junit.Assert.assertNull(mapAndroidKeyCodeToBtHid(243))

        // Printable ASCII maps with correct Shift modifiers; Unicode returns null for ADB fallback
        assertEquals(BtHidKeyMapping.Keyboard(0x04, 0), mapAsciiCharToBtHid('a'))
        assertEquals(BtHidKeyMapping.Keyboard(0x04, 0x02), mapAsciiCharToBtHid('A'))
        assertEquals(BtHidKeyMapping.Keyboard(0x1E, 0x02), mapAsciiCharToBtHid('!'))
        assertEquals(BtHidKeyMapping.Keyboard(0x2C, 0), mapAsciiCharToBtHid(' '))
        org.junit.Assert.assertNull(mapAsciiCharToBtHid('é'))
        org.junit.Assert.assertNull(mapAsciiCharToBtHid('\u2603'))

        // Universal device classification covers TVs (incl. Samsung/LG/Apple TV/Roku), PCs, Macs, Phones & excludes audio-only
        assertEquals(BtDeviceCategory.TV, classifyBtHidHostDevice("LG webOS TV OLED55C3"))
        assertEquals(BtDeviceCategory.TV, classifyBtHidHostDevice("Samsung QLED 65"))
        assertEquals(BtDeviceCategory.TV, classifyBtHidHostDevice("Apple TV 4K"))
        assertEquals(BtDeviceCategory.PC, classifyBtHidHostDevice("DESKTOP-9X4K2"))
        assertEquals(BtDeviceCategory.MAC, classifyBtHidHostDevice("Asif's MacBook Pro"))
        assertEquals(BtDeviceCategory.PHONE_TABLET, classifyBtHidHostDevice("Galaxy S24 Ultra"))
        assertEquals(BtDeviceCategory.PHONE_TABLET, classifyBtHidHostDevice("iPhone 16 Pro"))
        assertTrue(isLikelyAudioOnlyBluetoothDevice("AirPods Pro"))
        assertTrue(isLikelyAudioOnlyBluetoothDevice("Echo Dot-37H"))
        assertTrue(!isLikelyAudioOnlyBluetoothDevice("DESKTOP-9X4K2"))

        // Auto-detected host profiles adapt Back, Home, Menu, Power & Channels for every device type
        assertEquals(BtHostProfile.SMART_TV, inferBtHostProfile("LG webOS TV"))
        assertEquals(BtHostProfile.PC, inferBtHostProfile("DESKTOP-WORK"))
        assertEquals(BtHostProfile.MAC, inferBtHostProfile("MacBook Air"))
        assertEquals(BtHostProfile.IOS, inferBtHostProfile("iPad Pro"))
        assertEquals(BtHostProfile.ANDROID, inferBtHostProfile("Pixel 9 Pro"))
        assertEquals(BtHostProfile.ANDROID, inferBtHostProfile("Google TV Streamer"))

        // Smart TV: Back = Escape, Home = AC Home, Menu = Consumer Menu (0x0040)
        assertEquals(BtHidKeyMapping.Keyboard(0x29), mapAndroidKeyCodeToBtHid(4, BtHostProfile.SMART_TV))
        assertEquals(BtHidKeyMapping.Consumer(0x0223), mapAndroidKeyCodeToBtHid(3, BtHostProfile.SMART_TV))
        assertEquals(BtHidKeyMapping.Consumer(0x0040), mapAndroidKeyCodeToBtHid(82, BtHostProfile.SMART_TV))

        // PC (Windows/Linux): Back = Escape, Home = Win/Super key, CH+/CH- = PageUp/PageDown, Power = Sleep
        assertEquals(BtHidKeyMapping.Keyboard(0x29), mapAndroidKeyCodeToBtHid(4, BtHostProfile.PC))
        assertEquals(BtHidKeyMapping.Keyboard(0x00, 0x08), mapAndroidKeyCodeToBtHid(3, BtHostProfile.PC))
        assertEquals(BtHidKeyMapping.Keyboard(0x4B), mapAndroidKeyCodeToBtHid(166, BtHostProfile.PC))
        assertEquals(BtHidKeyMapping.Keyboard(0x4E), mapAndroidKeyCodeToBtHid(167, BtHostProfile.PC))
        assertEquals(BtHidKeyMapping.Consumer(0x0032), mapAndroidKeyCodeToBtHid(26, BtHostProfile.PC))

        // Mac & iOS profiles
        assertEquals(BtHidKeyMapping.Keyboard(0x2C, 0x08), mapAndroidKeyCodeToBtHid(3, BtHostProfile.MAC))
        assertEquals(BtHidKeyMapping.Consumer(0x0223), mapAndroidKeyCodeToBtHid(3, BtHostProfile.IOS))
        assertEquals(BtHidKeyMapping.Keyboard(0x2B, 0x08), mapAndroidKeyCodeToBtHid(82, BtHostProfile.IOS))

        // Smart ASCII normalization cleans curly quotes, dashes, ellipsis & CRLF for BT HID typing
        assertEquals("it's \"ok\" - yes...\nline2", normalizeAsciiForBtHid("it\u2019s \u201Cok\u201D \u2014 yes\u2026\r\nline2"))
    }

    @Test fun dualConnectivitySurfaceAndPreferencesWorkInLiteAndAdvanced() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val mockTv = TvConnection.createForTest { TerminalResult(0, "") }
            try {
                // Default Dual Mode enabled preference persists toggle cleanly
                assertTrue(BluetoothHidController.isDualModeEnabled(app))
                BluetoothHidController.setDualModeEnabled(app, false)
                assertTrue(!BluetoothHidController.isDualModeEnabled(app))
                BluetoothHidController.setDualModeEnabled(app, true)
                assertTrue(BluetoothHidController.isDualModeEnabled(app))

                // Global Search includes Dual Connectivity in both Lite and Advanced modes
                app.setAppMode(AppMode.LITE)
                assertTrue(app.buildGlobalSearchCatalog {}.any { it.id == "tool_dual_bt_hid" })
                app.setAppMode(AppMode.ADVANCED)
                assertTrue(app.buildGlobalSearchCatalog {}.any { it.id == "tool_dual_bt_hid" })

                // Dashboard displays "+Bluetooth Fast" next to ADB and About comes before Settings in header
                app.replaceConnection(mockTv)
                app.show(Panel.DASHBOARD)
                val dashViews = flatten(app.window.decorView).toList()
                val btBadge = dashViews.filterIsInstance<TextView>().first {
                    it.contentDescription == "Configure Hybrid Dual Connectivity (Bluetooth HID + Wi-Fi)"
                }
                assertEquals("+Bluetooth Fast", btBadge.text.toString())
                val aboutIdx = dashViews.indexOfFirst { it.contentDescription == "About A4 TV Bridge" }
                val settingsIdx = dashViews.indexOfFirst { it.contentDescription == "App Settings" }
                assertTrue(aboutIdx >= 0 && settingsIdx > aboutIdx)

                // Pressing Remote when BT is not connected shows the Connect Bluetooth notification
                app.show(Panel.REMOTE)
                val remoteViews = flatten(app.window.decorView).toList()
                assertTrue(
                    remoteViews.any {
                        it.contentDescription == "Open Hybrid Dual Connectivity (Bluetooth HID + Wi-Fi) settings"
                    }
                )
                assertTrue(
                    remoteViews.filterIsInstance<TextView>().any {
                        it.visibility == View.VISIBLE && it.text.toString().contains("Connect Bluetooth for ultra-fast Remote")
                    }
                )
                app.show(Panel.APPEARANCE)
                assertTrue(
                    flatten(app.window.decorView).any {
                        it.contentDescription == "Hybrid Dual Connectivity (Bluetooth HID + Wi-Fi)"
                    }
                )
                app.showBluetoothHidSheet()
            } finally {
                app.replaceConnection(null)
                mockTv.close()
            }
        }
    }

    @Test fun cleanYourTvDatabaseMatchesUpdatedCatalog() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val catalog = app.cleanupCatalog()
            assertEquals(CLEAN_YOUR_TV_LIST_COUNT, catalog.profiles.size)
            assertEquals(CLEAN_YOUR_TV_LIST_COUNT, catalog.meta.size)
            // Verify newly synced upstream CleanYourTV profiles & metadata
            for (slug in listOf("tcl-55c765", "dangbei-atom", "homatics-box-4k-v2", "xiaomi-mi-4k-laser-projector-150")) {
                assertTrue("Expected profile $slug", catalog.profiles.containsKey(slug))
                assertTrue("Expected metadata for $slug", catalog.meta[slug]?.tv?.isNotBlank() == true)
            }
        }
    }

    @Test fun resizableWidgetVisibilityRulesAdaptToWidthAndHeight() {
        // Quick Bar: compact 1-row hides header & extra row; tall expands extra navigation row
        val qbCompact = computeQuickBarVisibility(widthDp = 240, heightDp = 70)
        assertTrue(!qbCompact.showHeader && !qbCompact.showExtraNavRow)
        val qbDefault = computeQuickBarVisibility(widthDp = 250, heightDp = 110)
        assertTrue(qbDefault.showHeader && !qbDefault.showExtraNavRow)
        val qbTall = computeQuickBarVisibility(widthDp = 250, heightDp = 175)
        assertTrue(qbTall.showHeader && qbTall.showExtraNavRow)

        // Full Remote: narrow hides CH-/CH+; short hides header & media; tall reveals quick tools
        val frCompact = computeFullRemoteVisibility(widthDp = 200, heightDp = 190)
        assertTrue(!frCompact.showHeader && !frCompact.showChannels && !frCompact.showMediaRow && !frCompact.showToolsRow)
        val frStandard = computeFullRemoteVisibility(widthDp = 260, heightDp = 260)
        assertTrue(frStandard.showHeader && frStandard.showChannels && frStandard.showMediaRow && !frStandard.showToolsRow)
        val frTall = computeFullRemoteVisibility(widthDp = 260, heightDp = 340)
        assertTrue(frTall.showHeader && frTall.showChannels && frTall.showMediaRow && frTall.showToolsRow)

        // Mini D-Pad: compact hides header; tall reveals Mute / Play-Pause / Menu row
        val dpSmall = computeMiniDpadVisibility(widthDp = 130, heightDp = 130)
        assertTrue(!dpSmall.showHeader && !dpSmall.showExtraMediaRow)
        val dpTall = computeMiniDpadVisibility(widthDp = 180, heightDp = 240)
        assertTrue(dpTall.showHeader && dpTall.showExtraMediaRow)

        // Media & Tools: narrow hides seek buttons; short 1-row hides header & tools
        val mtStrip = computeMediaToolsVisibility(widthDp = 180, heightDp = 72)
        assertTrue(!mtStrip.showHeader && !mtStrip.showSeekButtons && !mtStrip.showToolsRow)
        val mtFull = computeMediaToolsVisibility(widthDp = 260, heightDp = 140)
        assertTrue(mtFull.showHeader && mtFull.showSeekButtons && mtFull.showToolsRow)
    }

    @Test fun allFourResizableWidgetsBuildAndWidgetsSheetOpensInLiteAndAdvanced() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            assertEquals(4, availableHomeWidgets().size)

            // Verify all 4 widget providers build RemoteViews cleanly at compact & expanded sizes
            assertNotNull(TvRemoteWidgetProvider.buildRemoteViews(app, widthDp = 240, heightDp = 70))
            assertNotNull(TvRemoteWidgetProvider.buildRemoteViews(app, widthDp = 260, heightDp = 180))
            assertNotNull(TvFullRemoteWidgetProvider.buildRemoteViews(app, widthDp = 200, heightDp = 190))
            assertNotNull(TvFullRemoteWidgetProvider.buildRemoteViews(app, widthDp = 280, heightDp = 340))
            assertNotNull(TvDpadWidgetProvider.buildRemoteViews(app, widthDp = 120, heightDp = 120))
            assertNotNull(TvDpadWidgetProvider.buildRemoteViews(app, widthDp = 200, heightDp = 240))
            assertNotNull(TvMediaActionsWidgetProvider.buildRemoteViews(app, widthDp = 180, heightDp = 70))
            assertNotNull(TvMediaActionsWidgetProvider.buildRemoteViews(app, widthDp = 260, heightDp = 150))

            // Verify panel deep-link intents carry the requested target panel
            for (panel in listOf(Panel.REMOTE, Panel.MIRROR, Panel.APPS, Panel.CLEAN)) {
                val intent = buildOpenPanelIntent(app, panel)
                assertEquals(panel.name, intent.getStringExtra(EXTRA_OPEN_PANEL))
            }

            // Global Search includes Home Screen Widgets in both Lite & Advanced modes
            app.setAppMode(AppMode.LITE)
            assertTrue(app.buildGlobalSearchCatalog {}.any { it.id == "tool_home_widgets" })
            app.setAppMode(AppMode.ADVANCED)
            assertTrue(app.buildGlobalSearchCatalog {}.any { it.id == "tool_home_widgets" })

            // App Settings displays Home Screen Widgets card and opens sheet cleanly
            app.show(Panel.APPEARANCE)
            assertTrue(
                flatten(app.window.decorView).any { it.contentDescription == "Home Screen Widgets" }
            )
            app.showHomeWidgetsSheet()
        }
    }

    @Test fun renamedTvPersistsAcrossDisconnectAndReconnect() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val dir = TvDirectory(app)
            val tv1 = TvConnection.createForTest { TerminalResult(0, "") }
            val tv2 = TvConnection.createForTest { TerminalResult(0, "") }
            try {
                dir.remember(tv1)
                app.replaceConnection(tv1)
                assertEquals(tv1.model, app.tvTitle())

                // Rename TV
                dir.setCustomName(tv1.address, "Living Room TV")
                assertEquals("Living Room TV", app.tvTitle())
                assertEquals("Living Room TV", dir.saved().first { it.address == tv1.address }.model)

                // Disconnect & reconnect — custom name must NOT be overwritten by tv.model
                app.replaceConnection(null)
                dir.remember(tv2)
                app.replaceConnection(tv2)
                assertEquals("Living Room TV", app.tvTitle())
                assertEquals("Living Room TV", dir.saved().first { it.address == tv2.address }.model)

                // Same host on a new wireless debugging port should also inherit the custom name
                assertEquals("Living Room TV", dir.displayNameFor(TvAddress(tv2.address.host, 41235), tv2.model))

                // Clearing custom name resets back to hardware model
                dir.clearCustomName(tv2.address, fallbackModel = tv2.model)
                assertEquals(tv2.model, app.tvTitle())
            } finally {
                app.replaceConnection(null)
                tv1.close()
                tv2.close()
            }
        }
    }

    @Test fun bluetoothHidPairingWindowAndForegroundKeepAliveNotificationWork() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            BluetoothHidController.exitPairingWindow()
            assertTrue(!BluetoothHidController.isInPairingWindow())

            BluetoothHidController.enterPairingWindow(60_000L)
            assertTrue(BluetoothHidController.isInPairingWindow())

            BluetoothHidController.exitPairingWindow()
            assertTrue(!BluetoothHidController.isInPairingWindow())

            val notif = TvConnectionNotifications.buildBluetoothHidNotification(
                context = app,
                title = "Bluetooth HID Ready for Pairing",
                detail = "Select this phone on Windows 11"
            )
            assertNotNull(notif)
            assertEquals(
                "Bluetooth HID Ready for Pairing",
                notif.extras.getCharSequence(android.app.Notification.EXTRA_TITLE)?.toString()
            )
            assertTrue(validateHidDescriptorForWindows(BT_HID_COMPOSITE_DESCRIPTOR).isEmpty())
        }
    }

    @Test fun liveKeyboardSyncDeltaAndRemoteControlsWork() {
        // Typing character-by-character
        assertEquals(LiveTextSyncDelta(0, "h"), computeLiveTextSyncDelta("", "h"))
        assertEquals(LiveTextSyncDelta(0, "i"), computeLiveTextSyncDelta("h", "hi"))
        // Backspace deletion
        assertEquals(LiveTextSyncDelta(1, ""), computeLiveTextSyncDelta("hi", "h"))
        assertEquals(LiveTextSyncDelta(5, ""), computeLiveTextSyncDelta("33333", ""))
        // Gboard autocorrect & word replacement
        assertEquals(LiveTextSyncDelta(1, "lo "), computeLiveTextSyncDelta("helo", "hello "))
        assertEquals(LiveTextSyncDelta(5, "youtube"), computeLiveTextSyncDelta("33333", "youtube"))
        // Mid-word edit
        assertEquals(LiveTextSyncDelta(4, "Xllo"), computeLiveTextSyncDelta("hello", "hXllo"))
        // Identical text is a no-op
        val noop = computeLiveTextSyncDelta("search", "search")
        assertTrue(noop.isEmpty)

        // Verify Remote screen renders Live Sync toggle, embedded Clear button, and clean EditText
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val fakeTv = TvConnection.createForTest { TerminalResult(0, "") }
            try {
                app.replaceConnection(fakeTv)
                app.show(Panel.REMOTE)
                val views = flatten(app.window.decorView).toList()
                val toggle = views.firstOrNull {
                    it.contentDescription?.toString() == "Toggle Live Keyboard Sync between phone and connected device"
                } as? android.widget.TextView
                val clearBtn = views.firstOrNull {
                    it.contentDescription?.toString() == "Clear synced text on phone and connected device (long press for Select All and Delete)"
                }
                val inputField = views.filterIsInstance<android.widget.EditText>().firstOrNull()
                assertNotNull("Expected Live Sync toggle on Remote screen", toggle)
                assertNotNull("Expected embedded Clear button on Remote screen", clearBtn)
                assertNotNull("Expected RemoteSyncEditText on Remote screen", inputField)
                assertEquals("Live Sync ●", toggle?.text?.toString())
                assertTrue(inputField?.backgroundTintList == null)
                toggle?.performClick()
                assertEquals("Draft Mode", toggle?.text?.toString())
                toggle?.performClick()
                assertEquals("Live Sync ●", toggle?.text?.toString())
            } finally {
                app.replaceConnection(null)
                fakeTv.close()
            }
        }
    }

    @Test fun setHomeLauncherHandlesLockedGoogleTvAndDevReleaseIsolation() {
        // 1. Verify developer / pre-release builds are NEVER pushed to public stable users
        assertTrue(isDevOrPrereleaseVersion("v1.4.7.1-dev1"))
        assertTrue(isDevOrPrereleaseVersion("1.4.7.1-dev1"))
        assertFalse(isDevOrPrereleaseVersion("1.4.7.3"))

        val devReleaseJson = """
            {
              "tag_name": "v1.4.7.1-dev1",
              "name": "A4 TV Bridge 1.4.7.1-dev1 — Developer Pre-Release",
              "draft": false,
              "prerelease": true,
              "body": "Dev build",
              "html_url": "https://github.com/RatherAsif04/A4-TV-Bridge/releases/tag/v1.4.7.1-dev1",
              "assets": []
            }
        """.trimIndent()
        assertEquals(null, parseLatestReleaseJson(devReleaseJson))

        val unflaggedDevTagJson = """
            {
              "tag_name": "v1.4.7.1-dev1",
              "name": "A4 TV Bridge 1.4.7.1-dev1",
              "draft": false,
              "prerelease": false,
              "body": "Dev build",
              "html_url": "https://github.com/RatherAsif04/A4-TV-Bridge/releases/tag/v1.4.7.1-dev1",
              "assets": []
            }
        """.trimIndent()
        assertEquals(null, parseLatestReleaseJson(unflaggedDevTagJson))

        // 2. Verify locked Android TV with BOTH Tvlauncher + Launcherx + Projectivy + Settings
        val disabledPkgs = mutableSetOf<String>()
        val commands = mutableListOf<String>()
        val fakeTv = TvConnection.createForTest { cmd ->
            commands += cmd
            when {
                cmd.startsWith("pm disable-user --user 0 ") -> {
                    val pkg = cmd.removePrefix("pm disable-user --user 0 ").substringBefore(' ')
                    disabledPkgs += pkg
                    TerminalResult(0, "Package $pkg new state: disabled-user")
                }
                cmd.startsWith("pm enable --user 0 ") -> {
                    val pkg = cmd.removePrefix("pm enable --user 0 ").substringBefore(' ')
                    disabledPkgs -= pkg
                    TerminalResult(0, "Package $pkg new state: enabled")
                }
                cmd.contains("pm list packages") && cmd.contains("-d") -> {
                    TerminalResult(0, disabledPkgs.joinToString("\n") { "package:$it" })
                }
                cmd.contains("query-activities") -> {
                    val all = listOf(
                        "com.google.android.tvlauncher/.MainActivity",
                        "com.google.android.apps.tv.launcherx/.home.HomeActivity",
                        "com.spocky.projengmenu/.MainActivity",
                        "com.android.tv.settings/.FallbackHome"
                    ).filter { it.substringBefore('/') !in disabledPkgs }
                    TerminalResult(0, all.joinToString("\n"))
                }
                cmd.contains("resolve-activity") -> {
                    val active = when {
                        "com.google.android.tvlauncher" !in disabledPkgs -> "com.google.android.tvlauncher/.MainActivity"
                        "com.google.android.apps.tv.launcherx" !in disabledPkgs -> "com.google.android.apps.tv.launcherx/.home.HomeActivity"
                        else -> "com.spocky.projengmenu/.MainActivity"
                    }
                    TerminalResult(0, "priority=0 preferredOrder=0\n$active")
                }
                cmd.contains("set-home-activity") -> {
                    // Simulate Android TV ROM rejecting standard set-home-activity
                    TerminalResult(0, "Failed to set default home.")
                }
                else -> TerminalResult(0, "")
            }
        }
        try {
            // Standard attempt detects both competing Google stock launchers (and NEVER Settings!)
            val firstTry = fakeTv.setHomeActivityDetailed("com.spocky.projengmenu/.MainActivity", disableCompetingStock = false)
            assertEquals(HomeSwitchStatus.NEEDS_STOCK_DISABLE, firstTry.status)
            assertTrue("com.google.android.tvlauncher" in firstTry.blockingPackages)
            assertTrue("com.google.android.apps.tv.launcherx" in firstTry.blockingPackages)
            assertFalse("com.android.tv.settings" in firstTry.blockingPackages)

            // Confirmed override disables both stock launchers and verifies Projectivy is now active
            val overrideResult = fakeTv.setHomeActivityDetailed("com.spocky.projengmenu/.MainActivity", disableCompetingStock = true)
            assertEquals(HomeSwitchStatus.APPLIED, overrideResult.status)
            assertEquals("com.spocky.projengmenu/.MainActivity", overrideResult.activeAfter)
            assertTrue("com.google.android.tvlauncher" in overrideResult.disabledPackages)
            assertTrue("com.google.android.apps.tv.launcherx" in overrideResult.disabledPackages)
            assertFalse("com.android.tv.settings" in disabledPkgs)

            // Disabled stock launchers still appear in homeLauncherEntries for 1-tap Restore
            val entries = fakeTv.homeLauncherEntries()
            val tvLauncherEntry = entries.firstOrNull { it.packageName == "com.google.android.tvlauncher" }
            assertNotNull(tvLauncherEntry)
            assertFalse(tvLauncherEntry!!.enabled)

            // Tapping Restore on Tvlauncher re-enables it and switches back cleanly
            val restoreResult = fakeTv.setHomeActivityDetailed("com.google.android.tvlauncher/.MainActivity", disableCompetingStock = false)
            assertEquals(HomeSwitchStatus.APPLIED, restoreResult.status)
            assertEquals("com.google.android.tvlauncher/.MainActivity", restoreResult.activeAfter)
            assertFalse("com.google.android.tvlauncher" in disabledPkgs)
        } finally {
            fakeTv.close()
        }
    }

    @Test fun auraTvAppearsInOneClickInstallAndHomeThemes() {
        assertEquals("cookedzera/aura-tv", ReleaseApp.AURA_TV.repository)
        val auraAssets = listOf(
            OfficialReleaseAsset("Aura-test.apk", "https://github.com/cookedzera/aura-tv/releases/download/v1.0/Aura-test.apk", 2_000_000L),
            OfficialReleaseAsset("Aura-debug.apk", "https://github.com/cookedzera/aura-tv/releases/download/v1.0/Aura-debug.apk", 2_000_000L),
            OfficialReleaseAsset("Aura.apk", "https://github.com/cookedzera/aura-tv/releases/download/v1.0/Aura.apk", 2_800_000L)
        )
        assertEquals("Aura.apk", pickOfficialReleaseAsset(ReleaseApp.AURA_TV, auraAssets, listOf("arm64-v8a"))?.name)

        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            assertTrue(verifyReleaseArchivePackage(app, ReleaseApp.AURA_TV, "com.cookedzera.auratv"))
            assertFalse(verifyReleaseArchivePackage(app, ReleaseApp.AURA_TV, "com.evil.unrelated"))
            assertEquals(
                "com.cookedzera.auratv",
                resolveInstalledReleasePackage(app, ReleaseApp.AURA_TV, setOf("com.cookedzera.auratv"))
            )

            // 1. Verify Aura TV appears in 1-Click Verified TV Apps
            app.installPage()
            val installTexts = flatten(app.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
            assertTrue("Aura TV" in installTexts)
            assertTrue("cookedzera/aura-tv" in installTexts)

            // 2. Verify Aura TV appears in Home & Themes alongside Projectivy Launcher
            val fakeTv = TvConnection.createForTest { TerminalResult(0, "") }
            try {
                app.replaceConnection(fakeTv)
                app.show(Panel.HOME)
                val homeViews = flatten(app.window.decorView).toList()
                val homeTexts = homeViews.filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertTrue("Aura TV" in homeTexts)
                assertTrue("Projectivy Launcher" in homeTexts)
                assertTrue(homeViews.any { it.contentDescription == "Install Aura TV" })
            } finally {
                app.replaceConnection(null)
                fakeTv.close()
            }
        }
    }

    @Test fun homeThemesRendersLauncherHomeScreenPreviewsAndLiveTvView() {
        assertEquals(ReleaseApp.PROJECTIVY, launcherVisualPreviewFor("com.spocky.projengmenu")?.app)
        assertEquals(ReleaseApp.AURA_TV, launcherVisualPreviewFor("com.aura.tv")?.app)
        assertEquals(ReleaseApp.AURA_TV, launcherVisualPreviewFor("com.cookedzera.auratv")?.app)
        assertEquals(ReleaseApp.FLAUNCHER, launcherVisualPreviewFor("me.efesser.flauncher")?.app)
        assertEquals(null, launcherVisualPreviewFor("com.example.unknown"))
        assertTrue(featuredLauncherPreviews.all { it.screenshotRes != 0 })

        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val fakeTv = TvConnection.createForTest { TerminalResult(0, "") }
            try {
                app.replaceConnection(fakeTv)
                app.show(Panel.HOME)
                val homeViews = flatten(app.window.decorView).toList()
                val homeTexts = homeViews.filterIsInstance<TextView>().map { it.text.toString() }.toList()

                assertTrue("Live TV View" in homeTexts)
                assertTrue("FLauncher" in homeTexts)
                assertTrue(homeViews.any { it.contentDescription == "Preview live TV home screen" })
                assertTrue(homeViews.any { it.contentDescription == "Preview Projectivy Launcher home screen" })
                assertTrue(homeViews.any { it.contentDescription == "Preview Aura TV home screen" })
                assertTrue(homeViews.any { it.contentDescription == "Preview FLauncher home screen" })

                val auraPreviewBanner = homeViews.first { it.contentDescription == "Preview Aura TV home screen" }
                auraPreviewBanner.performClick()
                val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
                assertNotNull("Expected launcher visual preview sheet dialog to open", dialog)
                assertTrue(dialog!!.isShowing)
                val dialogTexts = flatten(dialog.window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertTrue("Aura TV" in dialogTexts)
                assertTrue("Frosted Glass" in dialogTexts)
                assertTrue("Check Live TV Screen Now" in dialogTexts)
                dialog.dismiss()
            } finally {
                app.replaceConnection(null)
                fakeTv.close()
            }
        }
    }

    @Test fun launcherLayoutBackupBeforeThemeInstallAndRestoreWorks() {
        assertTrue(ReleaseApp.AURA_TV.isLauncherOrTheme())
        assertTrue(ReleaseApp.PROJECTIVY.isLauncherOrTheme())
        assertTrue(ReleaseApp.FLAUNCHER.isLauncherOrTheme())
        assertFalse(ReleaseApp.SMART_TUBE.isLauncherOrTheme())

        val commands = mutableListOf<String>()
        var currentActive = "com.spocky.projengmenu/.MainActivity"
        val disabledPkgs = mutableSetOf("com.google.android.tvlauncher")
        val fakeTv = TvConnection.createForTest { cmd ->
            commands += cmd
            when {
                cmd.startsWith("pm enable --user 0 ") -> {
                    disabledPkgs -= cmd.removePrefix("pm enable --user 0 ").substringBefore(' ')
                    TerminalResult(0, "enabled")
                }
                cmd.startsWith("pm disable-user --user 0 ") -> {
                    disabledPkgs += cmd.removePrefix("pm disable-user --user 0 ").substringBefore(' ')
                    TerminalResult(0, "disabled")
                }
                cmd.contains("pm list packages") && cmd.contains("-d") -> {
                    TerminalResult(0, disabledPkgs.joinToString("\n") { "package:$it" })
                }
                cmd.contains("query-activities") && cmd.contains("HOME") -> {
                    val enabled = listOf(
                        "com.spocky.projengmenu/.MainActivity",
                        "com.google.android.tvlauncher/.MainActivity",
                        "com.android.tv.settings/.FallbackHome"
                    ).filter { it.substringBefore('/') !in disabledPkgs }
                    TerminalResult(0, enabled.joinToString("\n"))
                }
                cmd.contains("query-activities") && cmd.contains("LEANBACK_LAUNCHER") -> {
                    TerminalResult(0, "org.smarttube.stable/.MainActivity\norg.jellyfin.androidtv/.StartupActivity")
                }
                cmd.contains("resolve-activity") -> {
                    TerminalResult(0, "priority=0\n$currentActive")
                }
                cmd.contains("set-home-activity") -> {
                    val target = cmd.substringAfter("set-home-activity ").trim()
                        .removePrefix("--user 0 ").substringBefore(' ').trim('\'')
                    if (target.contains('/')) currentActive = target
                    TerminalResult(0, "Success")
                }
                cmd.contains("settings get secure accessibility_enabled") -> TerminalResult(0, "1")
                cmd.contains("settings get secure enabled_accessibility_services") -> {
                    TerminalResult(0, "com.spocky.projengmenu/.MyAccessibilityService")
                }
                cmd.contains("settings get secure screensaver_enabled") -> TerminalResult(0, "1")
                cmd.contains("settings get secure screensaver_components") -> {
                    TerminalResult(0, "com.neilturner.aerialviews/.ui.screensaver.DreamActivity")
                }
                cmd.contains("settings get global") && cmd.contains("animation_scale") -> TerminalResult(0, "0.5")
                cmd.contains("settings get global animator_duration_scale") -> TerminalResult(0, "0.5")
                else -> TerminalResult(0, "")
            }
        }

        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            try {
                // 1. Capture and round-trip backup
                val (captured, _) = fakeTv.captureLauncherLayoutBackup(
                    tvName = "Living Room TV",
                    triggerReason = "Before Install Aura TV",
                    capturePreviewPng = false
                )
                assertEquals("com.spocky.projengmenu/.MainActivity", captured.activeHomeComponent)
                assertTrue("com.google.android.tvlauncher/.MainActivity" in captured.disabledHomeLaunchers)
                assertTrue("org.smarttube.stable" in captured.leanbackAppOrder)
                assertTrue(captured.accessibilityEnabled)
                assertEquals(listOf("com.spocky.projengmenu/.MyAccessibilityService"), captured.enabledAccessibilityServices)

                val roundTripped = parseLauncherBackupJson(serializeLauncherBackupJson(captured))
                assertEquals(captured, roundTripped)

                // Save and list via LauncherBackupStore
                LauncherBackupStore.save(app, captured, null)
                val listed = LauncherBackupStore.listForTv(app, fakeTv.serial)
                assertTrue(listed.any { it.id == captured.id })

                // 2. Simulate switching away, then restore from backup
                currentActive = "com.aura.tv/.MainActivity"
                commands.clear()
                val report = fakeTv.restoreLauncherLayoutBackup(roundTripped)
                assertEquals("com.spocky.projengmenu/.MainActivity", report.restoredHomeComponent)
                assertEquals(1, report.restoredAccessibilityCount)
                assertTrue(commands.any { it.contains("enabled_accessibility_services") && it.contains("MyAccessibilityService") })
                assertTrue(commands.any { it.contains("screensaver_components") && it.contains("aerialviews") })
                assertFalse(commands.any { it.contains("pm disable-user --user 0 com.android.tv.settings") })

                // 3. Verify Home & Themes renders backup card and Install Aura TV opens Pre-Install Safety Backup sheet
                app.replaceConnection(fakeTv)
                app.show(Panel.HOME)
                val homeViews = flatten(app.window.decorView).toList()
                val homeTexts = homeViews.filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertTrue("LAUNCHER LAYOUT BACKUP & RESTORE" in homeTexts)
                assertTrue(homeViews.any { it.contentDescription == "Back up current TV launcher layout and settings" })

                val installAuraBtn = homeViews.first { it.contentDescription == "Install Aura TV" }
                installAuraBtn.performClick()
                val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
                assertNotNull("Expected pre-install backup sheet before installing Aura TV", dialog)
                assertTrue(dialog!!.isShowing)
                val dialogTexts = flatten(dialog.window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertTrue("PRE-INSTALL SAFETY BACKUP" in dialogTexts)
                assertTrue("Back Up Current Layout & Install" in dialogTexts)
                assertTrue("Install Without Backup" in dialogTexts)
                dialog.dismiss()

                LauncherBackupStore.delete(app, captured.id)
            } finally {
                app.replaceConnection(null)
                fakeTv.close()
            }
        }
    }

    @Test fun remoteScreenRemovesExactDuplicatesWhileKeepingCornerMics() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val fakeTv = TvConnection.createForTest { TerminalResult(0, "") }
            try {
                app.replaceConnection(fakeTv)
                app.show(Panel.REMOTE)
                val views = flatten(app.window.decorView).toList()
                val texts = views.filterIsInstance<TextView>().map { it.text.toString() }.toList()

                // Both D-Pad corner Mic buttons remain untouched
                assertTrue(views.any { it.contentDescription?.toString()?.contains("Left-Handed, above Back") == true })
                assertTrue(views.any { it.contentDescription?.toString()?.contains("Right-Handed, above Menu") == true })

                // Primary single controls remain intact
                assertTrue("TV IME" in texts)
                assertTrue("Snippets" in texts)
                assertTrue("Scan TV" in texts)
                assertTrue("Instant Local Media Caster" in texts)

                // Exact duplicate bottom tiles are removed
                assertFalse("TV Virtual Keyboard (IME) & Auto-Hide" in texts)
                assertFalse("Quick Snippets & 15s Auto-Wipe Login Vault" in texts)
                assertFalse("Scan TV Screen (QR, URL & Activation Code Reader)" in texts)
                assertFalse("Physical Remote Button Remapper" in texts)
                assertFalse("TV Routines, Macros & Schedules" in texts)

                // More ▾ menu no longer repeats top-level Air Mouse or Touchpad tabs
                val moreBtn = views.first { it.contentDescription == "More remote modes, shortcuts & device tools" }
                moreBtn.performClick()
                val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
                assertNotNull(dialog)
                val dialogTexts = flatten(dialog!!.window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertFalse("Air Mouse · Gyroscope Laser Pointer" in dialogTexts)
                assertFalse("Touchpad · Virtual Mouse & 2-Finger Scroll" in dialogTexts)
                assertTrue("Physical Remote Button Remapper" in dialogTexts)
                dialog.dismiss()

                // Touchpad has no redundant Swipe D-Pad sub-toggle or Middle button
                assertFalse("Swipe D-Pad" in texts)
                assertFalse("Middle" in texts)

                // Air Mouse keeps Left Click, OK / Enter, Right Click, Scroll ▲/▼ and drops overlapping Hold/Tab
                assertTrue("Right Click" in texts)
                assertTrue("Scroll ▲" in texts)
                assertTrue("Scroll ▼" in texts)
                assertFalse("Right / Back" in texts)
                assertFalse("Hold" in texts)
                assertFalse("Tab" in texts)

                // Universal Shortcuts sheet omits keys already on the main Remote screen
                app.showUniversalBtKeysSheet()
                val scDialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
                assertNotNull(scDialog)
                val scTexts = flatten(scDialog!!.window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertTrue("Esc" in scTexts)
                assertTrue("Tab" in scTexts)
                assertTrue("Page Up" in scTexts)
                assertFalse("Backspace" in scTexts)
                assertFalse("Enter ↵" in scTexts)
                assertFalse("AC Back" in scTexts)
                assertFalse("AC Home" in scTexts)
                assertFalse("TV Menu" in scTexts)
                scDialog.dismiss()
            } finally {
                app.replaceConnection(null)
                fakeTv.close()
            }
        }
    }

    @Test fun screenMirrorSettingsPersistenceSheetAndLiveControlsWork() {
        assertEquals(33L, computeMirrorFrameIntervalMs(30))
        assertEquals(16L, computeMirrorFrameIntervalMs(60))
        assertEquals(200L, computeMirrorFrameIntervalMs(5))
        assertEquals("1.00x", formatMirrorScale(1.00f))
        assertEquals("0.75", formatMirrorOpacity(0.75f))

        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val fakeTv = TvConnection.createForTest { TerminalResult(0, "") }
            try {
                // Verify defaults & save/load/reset round-trip
                MirrorSettingsStore.reset(app)
                val defaults = MirrorSettingsStore.load(app)
                assertEquals(false, defaults.swapButtonPositions)
                assertEquals(1.00f, defaults.buttonSizeScale, 0.001f)
                assertEquals(0.75f, defaults.buttonBgOpacity, 0.001f)
                assertEquals(true, defaults.startVideoOnOpen)
                assertEquals(false, defaults.keepRemoteScreenOn)
                assertEquals(false, defaults.syncClipboard)
                assertEquals(false, defaults.syncRemoteRotation)
                assertEquals(MirrorResolutionLimit.P800, defaults.resolutionLimit)
                assertEquals(MirrorVideoCodec.H264, defaults.videoCodec)
                assertEquals(30, defaults.framerateLimitFps)
                assertEquals(2, defaults.videoBitrateMbps)

                val custom = MirrorSettings(
                    swapButtonPositions = true,
                    buttonSizeScale = 1.25f,
                    buttonBgOpacity = 0.50f,
                    startVideoOnOpen = false,
                    keepRemoteScreenOn = true,
                    syncClipboard = true,
                    syncRemoteRotation = true,
                    resolutionLimit = MirrorResolutionLimit.P1080,
                    videoCodec = MirrorVideoCodec.H265,
                    framerateLimitFps = 60,
                    videoBitrateMbps = 8
                )
                MirrorSettingsStore.save(app, custom)
                assertEquals(custom, MirrorSettingsStore.load(app))

                // Opening Mirror with startVideoOnOpen = false starts paused and swapped
                app.replaceConnection(fakeTv)
                app.show(Panel.MIRROR)
                val pausedViews = flatten(app.window.decorView).toList()
                val pausedTexts = pausedViews.filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertTrue("Paused" in pausedTexts)
                assertTrue("Resume" in pausedTexts)
                val topSlotSwapped = pausedViews.first { it.tag == "mirror_top_control_slot" } as ViewGroup
                val bottomSlotSwapped = pausedViews.first { it.tag == "mirror_bottom_control_slot" } as ViewGroup
                assertEquals("mirror_action_controls", topSlotSwapped.getChildAt(0).tag)
                assertEquals("mirror_dpad_controls", bottomSlotSwapped.getChildAt(0).tag)

                // Reset to defaults and re-open Mirror cleanly to verify live state + Mirroring Settings sheet UI
                MirrorSettingsStore.reset(app)
                app.show(Panel.DASHBOARD)
                app.show(Panel.MIRROR)
                val liveViews = flatten(app.window.decorView).toList()
                val liveTexts = liveViews.filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertTrue("Live view" in liveTexts)
                assertTrue("Pause" in liveTexts)
                assertTrue("Take Screenshot" in liveTexts)
                assertTrue("Record Video" in liveTexts)
                assertTrue("Inspect Pixel" in liveTexts)

                val topSlotDefault = liveViews.first { it.tag == "mirror_top_control_slot" } as ViewGroup
                val bottomSlotDefault = liveViews.first { it.tag == "mirror_bottom_control_slot" } as ViewGroup
                assertEquals("mirror_dpad_controls", topSlotDefault.getChildAt(0).tag)
                assertEquals("mirror_action_controls", bottomSlotDefault.getChildAt(0).tag)

                // Open Mirroring Settings sheet via gear button
                val settingsBtn = liveViews.first { it.contentDescription == "Mirroring Settings" }
                settingsBtn.performClick()
                val dialog = org.robolectric.shadows.ShadowDialog.getLatestDialog()
                assertNotNull("Expected Mirroring Settings sheet to open", dialog)
                assertTrue(dialog!!.isShowing)
                val sheetViews = flatten(dialog.window!!.decorView).toList()
                val sheetTexts = sheetViews.filterIsInstance<TextView>().map { it.text.toString() }.toList()

                for (expectedLabel in listOf(
                    "Mirroring Settings",
                    "CONTROL BUTTONS",
                    "Swap button positions",
                    "Button size",
                    "Button background opacity",
                    "VIDEO SETTINGS",
                    "Start video on open",
                    "Keep remote screen on",
                    "Synchronize Clipboard",
                    "Synchronize Remote Rotation",
                    "Resolution Limit",
                    "800p",
                    "Video Codec",
                    "h264",
                    "Framerate Limit",
                    "30 fps",
                    "Video Bitrate",
                    "2 Mbps",
                    "Cancel",
                    "Save"
                )) {
                    assertTrue("Missing Mirroring Settings label: $expectedLabel", expectedLabel in sheetTexts)
                }

                // Toggle Swap button positions and Save -> live Mirror slots swap immediately
                sheetViews.first { it.contentDescription == "Swap button positions" }.performClick()
                sheetViews.filterIsInstance<TextView>().first { it.text.toString() == "Save" }.performClick()
                assertTrue(MirrorSettingsStore.load(app).swapButtonPositions)
                assertEquals("mirror_action_controls", topSlotDefault.getChildAt(0).tag)
                assertEquals("mirror_dpad_controls", bottomSlotDefault.getChildAt(0).tag)

                MirrorSettingsStore.reset(app)
            } finally {
                app.replaceConnection(null)
                fakeTv.close()
            }
        }
    }

    @Test fun screenMirrorFullscreenOverlayRotationAndToolbarControlsWork() {
        val controller = Robolectric.buildActivity(BridgeActivity::class.java).setup()
        controller.use {
            val app = controller.get()
            val fakeTv = TvConnection.createForTest { TerminalResult(0, "") }
            try {
                MirrorSettingsStore.reset(app)
                app.replaceConnection(fakeTv)
                app.show(Panel.MIRROR)

                val initialViews = flatten(app.window.decorView).toList()
                val fullscreenBtn = initialViews.first { it.contentDescription == "Fullscreen Screen Mirror" }
                fullscreenBtn.performClick()

                // 1. Landscape Side-Bars Fit Mode (Screenshot 1)
                assertTrue(app.mirrorFullscreen)
                assertFalse(app.mirrorOverlayLayout)
                assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE, app.requestedOrientation)
                val sideBarsViews = flatten(app.window.decorView).toList()
                assertTrue(sideBarsViews.any { it.tag == "mirror_landscape_sidebars_layout" })
                assertTrue(sideBarsViews.any { it.tag == "mirror_left_rail" })
                assertTrue(sideBarsViews.any { it.tag == "mirror_right_rail" })
                assertTrue(sideBarsViews.any { it.tag == "mirror_fullscreen_top_toolbar" })
                assertTrue(sideBarsViews.any { it.tag == "mirror_fullscreen_bottom_toolbar" })

                // 2. Toggle Edge-to-Edge Fullscreen Overlay Mode (Screenshot 2: Cross D-Pad + Cross Action Pad)
                sideBarsViews.first { it.contentDescription == "Switch to Edge-to-Edge Overlay Layout" }.performClick()
                assertTrue(app.mirrorOverlayLayout)
                val overlayViews = flatten(app.window.decorView).toList()
                assertTrue(overlayViews.any { it.tag == "mirror_overlay_safe_area" })
                assertTrue(overlayViews.any { it.tag == "mirror_fs_dpad_cross" })
                assertTrue(overlayViews.any { it.tag == "mirror_fs_actions_cross" })

                // 3. Toggle Dark Backdrop, Lock Video Touch, Hide Toolbars, and Restore Toolbars
                overlayViews.first { it.contentDescription == "Toggle Dark Backdrop" }.performClick()
                assertTrue(app.mirrorDarkBackdrop)
                flatten(app.window.decorView).first { it.contentDescription == "Lock Video Touch Input" }.performClick()
                assertTrue(app.mirrorTouchLocked)
                flatten(app.window.decorView).first { it.contentDescription == "Hide Mirror Toolbars" }.performClick()
                assertTrue(app.mirrorToolbarsHidden)
                flatten(app.window.decorView).first { it.contentDescription == "Show Mirror Toolbars" }.performClick()
                assertFalse(app.mirrorToolbarsHidden)

                // 4. Rotate screen from Landscape to Portrait while in Fullscreen
                flatten(app.window.decorView).first { it.contentDescription == "Rotate Screen Mirror" }.performClick()
                assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT, app.requestedOrientation)

                // 5. Back navigation exits Fullscreen Mirror cleanly instead of leaving Mirror
                assertTrue(app.handleBackNavigation())
                assertFalse(app.mirrorFullscreen)
                assertEquals(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, app.requestedOrientation)
            } finally {
                app.replaceConnection(null)
                fakeTv.close()
            }
        }
    }

    @Test fun mirrorHighSpeedStreamPrimitivesWork() {
        // 1. wm size parsing (prefers Override over Physical)
        assertEquals(1920 to 1080, parseWmSizeOutput("Physical size: 1920x1080\n"))
        assertEquals(1280 to 720, parseWmSizeOutput("Physical size: 3840x2160\nOverride size: 1280x720\n"))
        assertEquals(null, parseWmSizeOutput("not a size"))

        // 2. 16-pixel-aligned hardware encoder target sizing
        assertEquals(null, computeStreamEncodeSize(1920, 1080, MirrorResolutionLimit.NATIVE))
        assertEquals(null, computeStreamEncodeSize(1920, 1080, MirrorResolutionLimit.P1080))
        val size800 = computeStreamEncodeSize(1920, 1080, MirrorResolutionLimit.P800)!!
        assertEquals(0, size800.first % 16)
        assertEquals(0, size800.second % 16)
        assertEquals(1424 to 800, size800)
        assertEquals(1280 to 720, computeStreamEncodeSize(1920, 1080, MirrorResolutionLimit.P720))

        // 3. H.264 screenrecord command builder respects bitrate & target size
        val cmd = buildScreenrecordH264Command(
            MirrorSettings(videoBitrateMbps = 4, resolutionLimit = MirrorResolutionLimit.P800),
            1424 to 800
        )
        assertEquals("screenrecord --output-format=h264 --bit-rate 4000000 --size 1424x800 --time-limit 180 -", cmd)

        // 4. Streaming Annex-B NAL splitter handles 3-byte & 4-byte start codes split across arbitrary chunks
        val rawAnnexB = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00, 0x1E, // SPS (type 7)
            0x00, 0x00, 0x01, 0x68, 0xCE.toByte(), 0x3C,     // PPS (type 8, 3-byte start code)
            0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte() // IDR (type 5)
        )
        val nals = mutableListOf<ByteArray>()
        val splitter = AnnexBNalSplitter()
        // Feed 2 bytes at a time to stress chunk-boundary splitting
        var pos = 0
        while (pos < rawAnnexB.size) {
            val len = minOf(2, rawAnnexB.size - pos)
            splitter.feed(rawAnnexB, pos, len) { nals += it }
            pos += len
        }
        splitter.flush { nals += it }
        assertEquals(3, nals.size)
        assertEquals(7, h264NalUnitType(nals[0]))
        assertEquals(8, h264NalUnitType(nals[1]))
        assertEquals(5, h264NalUnitType(nals[2]))

        // 5. Fast raw RGBA screencap decoder (16-byte Android 9+ header) preserves native dims
        val w = 160
        val h = 100
        val rawFrame = ByteArray(16 + w * h * 4)
        fun putLe(off: Int, v: Int) {
            rawFrame[off] = (v and 0xFF).toByte()
            rawFrame[off + 1] = ((v ushr 8) and 0xFF).toByte()
            rawFrame[off + 2] = ((v ushr 16) and 0xFF).toByte()
            rawFrame[off + 3] = ((v ushr 24) and 0xFF).toByte()
        }
        putLe(0, w)
        putLe(4, h)
        putLe(8, 1) // RGBA_8888
        putLe(12, 0) // colorspace
        val decoded = decodeRawScreencapFrame(rawFrame, MirrorResolutionLimit.NATIVE)
        assertNotNull(decoded)
        assertEquals(160, decoded!!.nativeWidth)
        assertEquals(100, decoded.nativeHeight)
        assertEquals(160, decoded.bitmap.width)
        assertEquals(100, decoded.bitmap.height)
    }

    private fun flatten(node: View): Sequence<View> = sequence {
        yield(node)
        if (node is ViewGroup) {
            for (index in 0 until node.childCount) yieldAll(flatten(node.getChildAt(index)))
        }
    }
}
