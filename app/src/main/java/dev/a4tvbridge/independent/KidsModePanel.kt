package dev.a4tvbridge.independent

import android.content.Context
import android.graphics.Color
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.security.MessageDigest
import java.security.SecureRandom
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun generateKidsPinSalt(): String {
    val bytes = ByteArray(16)
    SecureRandom().nextBytes(bytes)
    return bytes.joinToString("") { "%02x".format(it) }
}

internal fun hashKidsPin(pin: String, saltHex: String): String {
    val digest = MessageDigest.getInstance("SHA-256")
    val bytes = digest.digest("$saltHex:$pin".toByteArray(Charsets.UTF_8))
    return bytes.joinToString("") { "%02x".format(it) }
}

internal fun verifyKidsPin(pin: String, storedHash: String?, storedSalt: String?): Boolean {
    if (storedHash.isNullOrBlank() || storedSalt.isNullOrBlank()) return false
    if (!pin.matches(Regex("\\d{4}"))) return false
    val candidate = hashKidsPin(pin, storedSalt)
    return MessageDigest.isEqual(candidate.toByteArray(Charsets.UTF_8), storedHash.toByteArray(Charsets.UTF_8))
}

internal fun Context.loadKidsFreezePackages(serial: String): Set<String> =
    getSharedPreferences("bridge", Context.MODE_PRIVATE)
        .getStringSet("kids-packages-$serial", emptySet()).orEmpty()

internal fun Context.saveKidsFreezePackages(serial: String, packages: Set<String>) {
    getSharedPreferences("bridge", Context.MODE_PRIVATE).edit()
        .putStringSet("kids-packages-$serial", packages)
        .apply()
}

internal fun Context.isKidsModeLocked(serial: String): Boolean =
    getSharedPreferences("bridge", Context.MODE_PRIVATE).getBoolean("kids-locked-$serial", false)

internal fun Context.setKidsModeLocked(serial: String, locked: Boolean) {
    getSharedPreferences("bridge", Context.MODE_PRIVATE).edit()
        .putBoolean("kids-locked-$serial", locked)
        .apply()
}

internal fun Context.hasKidsPin(serial: String): Boolean {
    val prefs = getSharedPreferences("bridge", Context.MODE_PRIVATE)
    return !prefs.getString("kids-pin-hash-$serial", null).isNullOrBlank() &&
        !prefs.getString("kids-pin-salt-$serial", null).isNullOrBlank()
}

internal fun Context.saveKidsPin(serial: String, pin: String) {
    require(pin.matches(Regex("\\d{4}"))) { "PIN must be 4 digits." }
    val salt = generateKidsPinSalt()
    val hash = hashKidsPin(pin, salt)
    getSharedPreferences("bridge", Context.MODE_PRIVATE).edit()
        .putString("kids-pin-salt-$serial", salt)
        .putString("kids-pin-hash-$serial", hash)
        .apply()
}

internal fun Context.clearKidsPin(serial: String) {
    getSharedPreferences("bridge", Context.MODE_PRIVATE).edit()
        .remove("kids-pin-salt-$serial")
        .remove("kids-pin-hash-$serial")
        .apply()
}

internal fun Context.checkKidsPin(serial: String, pin: String): Boolean {
    val prefs = getSharedPreferences("bridge", Context.MODE_PRIVATE)
    return verifyKidsPin(
        pin,
        prefs.getString("kids-pin-hash-$serial", null),
        prefs.getString("kids-pin-salt-$serial", null)
    )
}

internal val KIDS_VIDEO_PACKAGES = setOf(
    "com.google.android.youtube.tv",
    "org.smarttube.stable",
    "org.smarttube.beta",
    "com.teamsmart.videomanager.tv",
    "com.netflix.ninja",
    "com.amazon.amazonvideo.livingroom",
    "com.disney.disneyplus",
    "com.hbo.hbonow",
    "com.wbd.stream",
    "tv.twitch.android.app",
    "com.tiktok.tv"
)

internal val KIDS_STORE_PACKAGES = setOf(
    "com.android.vending",
    "com.aurora.store",
    "org.fdroid.fdroid",
    "cm.aptoidetv.pt"
)

internal fun isLikelyGamePackage(pkg: String): Boolean {
    val lower = pkg.lowercase()
    return lower.contains("game") || lower.contains("limelight") || lower.contains("geforcenow") ||
        lower.contains("steamlink") || lower.contains("retroarch") || lower.contains("xbox")
}

internal fun BridgeActivity.kidsModePage() {
    val tv = connection ?: return
    val owner = content
    pageHeader(
        "App Freeze / Kids Mode",
        "Hide & lock selected TV apps in 1 tap and protect unlocking with an optional 4-digit PIN"
    )

    val host = column()
    content.addView(host, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

    fun showPinEntrySheet(title: String, helper: String, buttonLabel: String, onSubmit: (String) -> Boolean) {
        showSheet(title, icon = Mark.LOCK) { popup, frame ->
            val body = column()
            body.addView(text(helper, 13, muted).apply {
                setLineSpacing(px(3).toFloat(), 1f)
                setPadding(0, 0, 0, px(12))
            })
            val pinInput = input("Enter 4-digit PIN").apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
                filters = arrayOf(InputFilter.LengthFilter(4))
                textSize = 20f
                gravity = Gravity.CENTER
                typeface = monoTypeface
                setPadding(px(14), px(14), px(14), px(14))
            }
            body.addView(pinInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })
            attachSheetBody(frame, body)

            val footer = column()
            val cancelBtn = button(getString(R.string.action_cancel)) { popup.dismiss() }
            val submitBtn = button(buttonLabel, emphasis = true) {
                val entered = pinInput.text.toString().trim()
                if (!entered.matches(Regex("\\d{4}"))) {
                    pinInput.error = "Enter exactly 4 digits."
                    return@button
                }
                if (onSubmit(entered)) {
                    popup.dismiss()
                } else {
                    pinInput.error = "Incorrect PIN. Try again."
                    pinInput.setText("")
                }
            }
            adaptiveGrid(footer, listOf(cancelBtn, submitBtn), compactCols = 1, wideCols = 2, gapDp = 10, rowGapDp = 8, compactThresholdDp = 340)
            frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6) })
        }
    }

    fun loadApps() {
        host.removeAllViews()
        host.addView(text("Loading TV apps & safety guards…", 13, muted).apply {
            background = card(field, corner)
            setPadding(px(15), px(14), px(15), px(14))
        }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))

        tvTask({
            val all = installed()
            val userPkgs = runCatching { userPackages() }.getOrDefault(emptySet())
            val protection = runCatching { cleanupProtection() }.getOrDefault(CleanupProtection())
            Triple(all, userPkgs, protection)
        }) { (allApps, userPkgs, protection) ->
            if (content !== owner) return@tvTask

            val eligibleApps = allApps.filter { app ->
                val inKnownPreset = app.id in KIDS_VIDEO_PACKAGES || app.id in KIDS_STORE_PACKAGES || isLikelyGamePackage(app.id)
                val isUserOrPreset = app.id in userPkgs || inKnownPreset
                isUserOrPreset && !protection.isProtected(app.id, setOf(app.id))
            }.sortedWith(
                compareByDescending<InstalledPackage> { it.id in loadKidsFreezePackages(tv.serial) }
                    .thenBy { displayName(it.id).lowercase() }
            )

            var selected = loadKidsFreezePackages(tv.serial).toMutableSet()
            var query = ""

            fun renderUi() {
                host.removeAllViews()
                val locked = isKidsModeLocked(tv.serial)
                val pinEnabled = hasKidsPin(tv.serial)

                // 1. Hero Lock / Unlock Card
                val heroBg = if (locked) warningBg else greenBg
                val heroStroke = if (locked) orange else greenStroke
                val hero = column().apply {
                    background = card(heroBg, 20, outlined = false).apply { setStroke(px(2), heroStroke) }
                    setPadding(px(16), px(16), px(16), px(14))
                }
                val top = row()
                val badge = FrameLayout(this).apply {
                    background = rounded(heroStroke, 50)
                    addView(Glyph(this@kidsModePage, Mark.LOCK, Color.WHITE, 20),
                        FrameLayout.LayoutParams(px(22), px(22), Gravity.CENTER))
                }
                top.addView(badge, LinearLayout.LayoutParams(px(44), px(44)).apply { marginEnd = px(12) })
                val copy = column().apply {
                    val title = if (locked) "Kids Mode Active" else "Kids Mode Unlocked"
                    val sub = if (locked) {
                        "${selected.size} app(s) frozen & hidden on TV" + if (pinEnabled) " · PIN protected" else ""
                    } else {
                        if (selected.isEmpty()) "Pick apps below to hide with 1 tap"
                        else "${selected.size} app(s) ready to freeze" + if (pinEnabled) " · PIN set" else ""
                    }
                    addView(text(title, 19, ink, bold = true))
                    addView(text(sub, 12, muted).apply { setPadding(0, px(3), 0, 0) })
                }
                top.addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                hero.addView(top, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

                fun executeToggle(freeze: Boolean) {
                    val targets = selected.toList()
                    if (targets.isEmpty()) {
                        report("Select at least one TV app first.", NoticeTone.INFO)
                        return
                    }
                    launchSheetTask {
                        report(if (freeze) "Freezing ${targets.size} app(s) on TV…" else "Unlocking ${targets.size} app(s) on TV…", NoticeTone.WORKING)
                        val (succeeded, failed) = withContext(Dispatchers.IO) {
                            var ok = 0
                            var err = 0
                            for (pkg in targets) {
                                val run = runCatching {
                                    if (freeze) {
                                        runCatching { tv.forceStop(pkg) }
                                        tv.togglePackage(pkg, false)
                                    } else {
                                        tv.togglePackage(pkg, true)
                                    }
                                }
                                if (run.isSuccess) ok++ else err++
                            }
                            ok to err
                        }
                        if (content !== owner) return@launchSheetTask
                        setKidsModeLocked(tv.serial, freeze && succeeded > 0)
                        val summary = if (freeze) {
                            if (failed == 0) "Kids Mode locked: $succeeded app(s) hidden on TV."
                            else "Locked $succeeded app(s); $failed skipped by firmware."
                        } else {
                            if (failed == 0) "Kids Mode unlocked: $succeeded app(s) restored on TV."
                            else "Restored $succeeded app(s); $failed could not be re-enabled."
                        }
                        report(summary, if (succeeded > 0) NoticeTone.SUCCESS else NoticeTone.ERROR)
                        loadApps()
                    }
                }

                val btnHost = column()
                val primaryLabel = if (locked) "Unlock ${selected.size} App(s)" else "Freeze ${selected.size} App(s)"
                val primaryBtn = button(primaryLabel, emphasis = true) {
                    if (locked && pinEnabled) {
                        showPinEntrySheet(
                            title = "Unlock Kids Mode",
                            helper = "Enter your 4-digit PIN to unfreeze and restore the hidden TV apps.",
                            buttonLabel = "Unlock"
                        ) { pin ->
                            if (checkKidsPin(tv.serial, pin)) {
                                executeToggle(freeze = false)
                                true
                            } else false
                        }
                    } else {
                        executeToggle(freeze = !locked)
                    }
                }

                val pinBtnLabel = if (pinEnabled) "PIN: On" else "Set PIN"
                val pinBtn = button(pinBtnLabel) {
                    if (pinEnabled) {
                        choose("Kids Mode PIN", listOf(
                            "Change 4-digit PIN" to {
                                showPinEntrySheet("Verify Current PIN", "Enter your current 4-digit PIN first.", "Continue") { oldPin ->
                                    if (!checkKidsPin(tv.serial, oldPin)) return@showPinEntrySheet false
                                    showPinEntrySheet("Set New 4-Digit PIN", "Choose a new 4-digit PIN for unlocking Kids Mode.", "Save PIN") { newPin ->
                                        saveKidsPin(tv.serial, newPin)
                                        report("Kids Mode PIN updated.", NoticeTone.SUCCESS)
                                        renderUi()
                                        true
                                    }
                                    true
                                }
                            },
                            "Remove PIN" to {
                                showPinEntrySheet("Remove Kids Mode PIN", "Enter your current 4-digit PIN to remove PIN protection.", "Remove") { oldPin ->
                                    if (!checkKidsPin(tv.serial, oldPin)) return@showPinEntrySheet false
                                    clearKidsPin(tv.serial)
                                    report("Kids Mode PIN removed.", NoticeTone.INFO)
                                    renderUi()
                                    true
                                }
                            }
                        ))
                    } else {
                        showPinEntrySheet("Set 4-Digit PIN", "Require a 4-digit PIN before Kids Mode can be unlocked.", "Save PIN") { newPin ->
                            saveKidsPin(tv.serial, newPin)
                            report("4-digit Kids Mode PIN saved.", NoticeTone.SUCCESS)
                            renderUi()
                            true
                        }
                    }
                }
                adaptiveGrid(btnHost, listOf(primaryBtn, pinBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 360)
                hero.addView(btnHost)
                host.addView(hero, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

                // 2. Quick Presets Strip
                host.addView(sectionLabel("Quick selection presets"),
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

                val presetGrid = column()
                val presets = listOf(
                    "+ Video" to {
                        val matches = eligibleApps.filter { it.id in KIDS_VIDEO_PACKAGES }.map { it.id }
                        selected.addAll(matches)
                        saveKidsFreezePackages(tv.serial, selected)
                        report("Added ${matches.size} video app(s) to freeze group.", NoticeTone.INFO)
                        renderUi()
                    },
                    "+ Store" to {
                        val matches = eligibleApps.filter { it.id in KIDS_STORE_PACKAGES }.map { it.id }
                        selected.addAll(matches)
                        saveKidsFreezePackages(tv.serial, selected)
                        report("Added ${matches.size} app store(s) to freeze group.", NoticeTone.INFO)
                        renderUi()
                    },
                    "+ Games" to {
                        val matches = eligibleApps.filter { isLikelyGamePackage(it.id) }.map { it.id }
                        selected.addAll(matches)
                        saveKidsFreezePackages(tv.serial, selected)
                        report("Added ${matches.size} game/streaming app(s).", NoticeTone.INFO)
                        renderUi()
                    },
                    "Clear" to {
                        if (locked) {
                            report("Unlock Kids Mode first before clearing frozen apps.", NoticeTone.INFO)
                        } else {
                            selected.clear()
                            saveKidsFreezePackages(tv.serial, selected)
                            renderUi()
                        }
                    }
                )
                val presetChips = presets.mapIndexed { idx, (lbl, act) ->
                    text(lbl, 12, if (idx == 3) muted else accent, bold = true).apply {
                        gravity = Gravity.CENTER
                        minHeight = px(48)
                        minimumHeight = px(48)
                        setPadding(px(8), px(8), px(8), px(8))
                        background = interactiveBackground(card(field, 12, outlined = true), radius = 12)
                        isClickable = true
                        isFocusable = true
                        contentDescription = lbl
                        setOnClickListener { act() }
                    }
                }
                adaptiveGrid(presetGrid, presetChips, compactCols = 2, wideCols = 4, gapDp = 6, rowGapDp = 6, compactThresholdDp = 380)
                host.addView(presetGrid, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(12) })

                // 3. Search Box + Checklist
                val listHost = column()
                fun renderChecklist() {
                    listHost.removeAllViews()
                    val filtered = if (query.isBlank()) eligibleApps else eligibleApps.filter { app ->
                        displayName(app.id).contains(query, ignoreCase = true) ||
                            app.id.contains(query, ignoreCase = true)
                    }
                    if (filtered.isEmpty()) {
                        listHost.addView(text("No matching TV apps found.", 13, muted).apply {
                            background = card(field, corner)
                            setPadding(px(14), px(12), px(14), px(12))
                        })
                        return
                    }
                    for (app in filtered) {
                        val checked = app.id in selected
                        val rowView = row().apply {
                            val bg = card(if (checked) tint else field, 15, outlined = false).apply {
                                setStroke(px(1), if (checked) accent else edge)
                            }
                            background = interactiveBackground(bg, radius = 15)
                            minimumHeight = px(56)
                            setPadding(px(12), px(10), px(12), px(10))
                            isClickable = true
                            isFocusable = true
                            contentDescription = "${displayName(app.id)}, ${if (checked) "selected" else "not selected"}"
                            setOnClickListener {
                                if (isKidsModeLocked(tv.serial)) {
                                    report("Unlock Kids Mode before editing the app list.", NoticeTone.INFO)
                                    return@setOnClickListener
                                }
                                if (checked) selected.remove(app.id) else selected.add(app.id)
                                saveKidsFreezePackages(tv.serial, selected)
                                renderUi()
                            }
                        }
                        val cb = FrameLayout(this).apply {
                            background = if (checked) {
                                card(accentStrong, 7, outlined = false).apply { setStroke(px(1), accent) }
                            } else {
                                card(Color.TRANSPARENT, 7, outlined = false).apply { setStroke(px(2), dim) }
                            }
                            if (checked) {
                                addView(text("✓", 13, Color.WHITE, bold = true),
                                    FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.CENTER))
                            }
                        }
                        rowView.addView(cb, LinearLayout.LayoutParams(px(22), px(22)).apply { marginEnd = px(10) })
                        rowView.addView(appBadge(app.id), LinearLayout.LayoutParams(px(34), px(34)).apply { marginEnd = px(10) })
                        val info = column().apply {
                            addView(text(displayName(app.id), 14, ink, bold = true).apply {
                                isSingleLine = true
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            })
                            val stateNote = if (!app.enabled) "Frozen on TV · ${app.id}" else app.id
                            addView(text(stateNote, 11, if (!app.enabled) orange else muted).apply {
                                typeface = monoTypeface
                                setPadding(0, px(2), 0, 0)
                                isSingleLine = true
                                ellipsize = android.text.TextUtils.TruncateAt.END
                            })
                        }
                        rowView.addView(info, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                        listHost.addView(rowView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                            bottomMargin = px(8)
                        })
                    }
                }

                val searchBox = input("Filter installed TV apps…").apply {
                    setSingleLine()
                    setText(query)
                    setSelection(text.length)
                    setPadding(px(14), px(12), px(14), px(12))
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                            query = s?.toString().orEmpty()
                            renderChecklist()
                        }
                        override fun afterTextChanged(s: Editable?) = Unit
                    })
                }
                host.addView(searchBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
                host.addView(listHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
                renderChecklist()
            }

            renderUi()
        }
    }

    enablePullToRefresh { loadApps() }
    loadApps()
}
