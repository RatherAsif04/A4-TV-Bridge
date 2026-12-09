package dev.a4tvbridge.independent

import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.widget.LinearLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class QuickSnippet(
    val id: String = UUID.randomUUID().toString(),
    val label: String,
    val value: String,
    val isSensitive: Boolean = false
)

internal fun serializeQuickSnippets(snippets: List<QuickSnippet>): String {
    val arr = JSONArray()
    for (s in snippets) {
        arr.put(
            JSONObject()
                .put("id", s.id)
                .put("label", s.label)
                .put("value", s.value)
                .put("isSensitive", s.isSensitive)
        )
    }
    return arr.toString()
}

internal fun parseQuickSnippets(raw: String?): List<QuickSnippet> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val label = obj.optString("label").trim()
                val value = obj.optString("value")
                if (label.isEmpty() || value.isEmpty()) continue
                add(
                    QuickSnippet(
                        id = obj.optString("id").ifBlank { UUID.randomUUID().toString() },
                        label = label,
                        value = value,
                        isSensitive = obj.optBoolean("isSensitive", false)
                    )
                )
            }
        }
    }.getOrDefault(emptyList())
}

internal fun maskSensitiveSnippetValue(value: String): String {
    if (value.length <= 2) return "••••••"
    return "${value.first()}${"•".repeat(minOf(10, value.length - 2))}${value.last()}"
}

internal fun Context.loadQuickSnippets(): List<QuickSnippet> {
    val prefs = getSharedPreferences("bridge", Context.MODE_PRIVATE)
    val raw = prefs.getString("quick_snippets_v1", null)
    return parseQuickSnippets(raw)
}

internal fun Context.saveQuickSnippets(snippets: List<QuickSnippet>) {
    getSharedPreferences("bridge", Context.MODE_PRIVATE)
        .edit()
        .putString("quick_snippets_v1", serializeQuickSnippets(snippets))
        .apply()
}

internal object TvClipboardAutoWiper {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var wipeJob: Job? = null

    fun scheduleClipboardWipe(tv: TvConnection, delayMs: Long = 15_000L, onWiped: (() -> Unit)? = null) {
        wipeJob?.cancel()
        wipeJob = scope.launch {
            delay(delayMs)
            runCatching {
                tv.command("cmd clipboard set-text '' 2>/dev/null || service call clipboard 2 i32 1 i64 0 2>/dev/null || true")
            }
            onWiped?.invoke()
        }
    }
}

internal fun BridgeActivity.showQuickSnippetsSheet(onFilledField: ((String) -> Unit)? = null) {
    showSheet("Quick Snippets & TV Login Vault") { popup, frame ->
        val body = column()

        // 1. Masked One-Time Password / Login Beamer Card
        val vaultCard = outlinedCard(field, radius = 18, stroke = 1)
        vaultCard.addView(text("Masked Login & Password Beamer", 15, bold = true))
        vaultCard.addView(text(
            "Types your password or token directly into the focused TV login box and automatically wipes the TV clipboard after 15 seconds.",
            12,
            muted
        ).apply { setPadding(0, px(3), 0, px(10)) })

        val secretInput = input("Enter password, PIN, or M3U token…").apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
            background = inputBackground(surfaceElevated, 14)
            setPadding(px(14), px(12), px(14), px(12))
        }
        vaultCard.addView(secretInput, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(8)
        })

        val vaultBtns = column()
        val beamBtn = button("Beam & Auto-Wipe (15s)", emphasis = true) {
            val secret = secretInput.text.toString()
            if (secret.isEmpty()) {
                secretInput.error = "Enter a password or login string first."
                return@button
            }
            val tv = connection
            if (tv == null) {
                if (BluetoothHidController.isReadyForFastInput(this)) {
                    val sent = BluetoothHidController.trySendAsciiText(this, secret)
                    if (sent) {
                        secretInput.setText("")
                        report("Typed login directly over Bluetooth HID (no clipboard used).", NoticeTone.SUCCESS)
                    } else {
                        report("Contains non-ASCII characters unsupported by Bluetooth keyboard.", NoticeTone.INFO)
                    }
                    return@button
                }
                popup.dismiss()
                connectionPicker()
                return@button
            }
            secretInput.setText("")
            tvTask({
                pasteClipboardText(secret)
                TvClipboardAutoWiper.scheduleClipboardWipe(this, 15_000L)
            }) {
                report("Typed login into TV · TV clipboard will auto-clear in 15s.", NoticeTone.SUCCESS)
            }
        }
        val saveVaultBtn = button("+ Save to Vault") {
            val secret = secretInput.text.toString()
            if (secret.isEmpty()) {
                secretInput.error = "Enter value to save."
                return@button
            }
            ask("Label for Saved Login", "Netflix Email / NAS Password") { label ->
                val cleanLabel = label.trim().ifBlank { "Saved Login" }
                val updated = loadQuickSnippets() + QuickSnippet(
                    label = cleanLabel,
                    value = secret,
                    isSensitive = true
                )
                saveQuickSnippets(updated)
                secretInput.setText("")
                popup.dismiss()
                showQuickSnippetsSheet(onFilledField)
            }
        }
        adaptiveGrid(vaultBtns, listOf(beamBtn, saveVaultBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 380)
        vaultCard.addView(vaultBtns)
        body.addView(vaultCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(14)
        })

        // 2. Saved Reusable Snippets Header + Add Button
        val headerRow = row().apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(sectionLabel("Saved Reusable Snippets (Email, IPTV URL, NAS IP)"),
                LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            addView(textButton("+ Add Snippet") {
                popup.dismiss()
                showAddQuickSnippetDialog(onFilledField)
            }.apply {
                textSize = 12f
                minHeight = px(44)
                minimumHeight = px(44)
            })
        }
        body.addView(headerRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(6)
        })

        val snippets = loadQuickSnippets()
        if (snippets.isEmpty()) {
            val emptyCard = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
            emptyCard.addView(text("No snippets saved yet", 14, bold = true))
            emptyCard.addView(text(
                "Save your email address, SMB/NAS server IP, or IPTV M3U URL so you can beam them to any TV app in one tap.",
                12,
                muted
            ).apply { setPadding(0, px(4), 0, px(8)) })
            emptyCard.addView(button("+ Add Your First Snippet") {
                popup.dismiss()
                showAddQuickSnippetDialog(onFilledField)
            })
            body.addView(emptyCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(10)
            })
        } else {
            snippets.forEach { item ->
                val card = outlinedCard(surfaceElevated, radius = 16, stroke = 1)
                val top = row().apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(text(item.label, 14, bold = true), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                    val badgeLabel = if (item.isSensitive) "MASKED · 15S WIPE" else "SNIPPET"
                    val badgeColor = if (item.isSensitive) orange else accent
                    addView(text(badgeLabel, 10, badgeColor, bold = true).apply {
                        background = card(if (item.isSensitive) warningBg else tint, 8, outlined = false)
                        setPadding(px(8), px(3), px(8), px(3))
                    })
                }
                card.addView(top)
                val preview = if (item.isSensitive) maskSensitiveSnippetValue(item.value) else item.value
                card.addView(text(preview, 12, muted).apply {
                    typeface = monoTypeface
                    setPadding(0, px(4), 0, px(10))
                })

                val actionHost = column()
                val typeBtn = button(if (connection == null) "Type via BT" else "Type on TV", emphasis = true) {
                    val tv = connection
                    if (tv == null) {
                        if (BluetoothHidController.isReadyForFastInput(this)) {
                            val sent = BluetoothHidController.trySendAsciiText(this, item.value)
                            if (sent) {
                                report("Typed ${item.label} over Bluetooth.", NoticeTone.SUCCESS)
                            } else {
                                report("${item.label} contains non-ASCII characters unsupported by Bluetooth keyboard.", NoticeTone.INFO)
                            }
                            return@button
                        }
                        popup.dismiss()
                        connectionPicker()
                        return@button
                    }
                    tvTask({
                        pasteClipboardText(item.value)
                        if (item.isSensitive) {
                            TvClipboardAutoWiper.scheduleClipboardWipe(this, 15_000L)
                        }
                    }) {
                        val msg = if (item.isSensitive) {
                            "Typed ${item.label} · TV clipboard will auto-clear in 15s."
                        } else {
                            "Typed ${item.label} on TV."
                        }
                        report(msg, NoticeTone.SUCCESS)
                    }
                }
                val snippetBtns = buildList {
                    add(typeBtn)
                    if (onFilledField != null && !item.isSensitive) {
                        add(button("Insert") {
                            onFilledField(item.value)
                            popup.dismiss()
                        })
                    }
                    add(button("Delete") {
                        saveQuickSnippets(loadQuickSnippets().filterNot { it.id == item.id })
                        popup.dismiss()
                        showQuickSnippetsSheet(onFilledField)
                    })
                }
                adaptiveGrid(actionHost, snippetBtns, compactCols = 1, wideCols = snippetBtns.size, gapDp = 6, rowGapDp = 6, compactThresholdDp = 380)
                card.addView(actionHost)
                body.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }

        attachSheetBody(frame, body)
        frame.addView(button("Close") { popup.dismiss() }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(6)
        })
    }
}

private fun BridgeActivity.showAddQuickSnippetDialog(onFilledField: ((String) -> Unit)?) {
    showSheet("Add Quick Snippet") { popup, frame ->
        val body = column()
        val labelField = input("Label (e.g., My Email, NAS Share, IPTV URL)").apply {
            setSingleLine()
            background = inputBackground(surfaceElevated, 14)
            setPadding(px(14), px(12), px(14), px(12))
        }
        val valueField = input("Text to type on TV…").apply {
            setSingleLine()
            background = inputBackground(surfaceElevated, 14)
            setPadding(px(14), px(12), px(14), px(12))
        }
        var maskAsSensitive = false
        val maskToggle = button("Sensitive / Password Mask: OFF") {}
        maskToggle.setOnClickListener {
            maskAsSensitive = !maskAsSensitive
            maskToggle.text = if (maskAsSensitive) "Sensitive / Password Mask: ON (15s Auto-Wipe)" else "Sensitive / Password Mask: OFF"
        }

        body.addView(text("SNIPPET LABEL", 10, dim, bold = true).apply { setPadding(px(2), 0, 0, px(4)) })
        body.addView(labelField, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
        body.addView(text("SNIPPET TEXT / LOGIN VALUE", 10, dim, bold = true).apply { setPadding(px(2), 0, 0, px(4)) })
        body.addView(valueField, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
        body.addView(maskToggle, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })

        attachSheetBody(frame, body)
        val footer = column()
        val cancelBtn = button("Cancel") {
            popup.dismiss()
            showQuickSnippetsSheet(onFilledField)
        }
        val saveSnippetBtn = button("Save Snippet", emphasis = true) {
            val l = labelField.text.toString().trim()
            val v = valueField.text.toString()
            if (l.isEmpty()) {
                labelField.error = "Enter a label."
                return@button
            }
            if (v.isEmpty()) {
                valueField.error = "Enter text or password."
                return@button
            }
            saveQuickSnippets(loadQuickSnippets() + QuickSnippet(label = l, value = v, isSensitive = maskAsSensitive))
            popup.dismiss()
            showQuickSnippetsSheet(onFilledField)
        }
        adaptiveGrid(footer, listOf(cancelBtn, saveSnippetBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 340)
        frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6) })
    }
}
