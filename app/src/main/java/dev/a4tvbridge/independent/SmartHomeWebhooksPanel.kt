package dev.a4tvbridge.independent

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

internal data class SmartHomeWebhookAction(
    val id: String,
    val name: String,
    val method: String = "POST",
    val url: String,
    val bearerToken: String = "",
    val jsonBody: String = ""
)

internal data class WebhookExecutionResult(
    val ok: Boolean,
    val statusCode: Int,
    val summary: String
)

internal fun serializeSmartHomeWebhooks(actions: List<SmartHomeWebhookAction>): String {
    val arr = JSONArray()
    for (a in actions) {
        arr.put(
            JSONObject()
                .put("id", a.id)
                .put("name", a.name)
                .put("method", a.method)
                .put("url", a.url)
                .put("bearerToken", a.bearerToken)
                .put("jsonBody", a.jsonBody)
        )
    }
    return arr.toString()
}

internal fun parseSmartHomeWebhooks(raw: String?): List<SmartHomeWebhookAction> {
    if (raw.isNullOrBlank()) return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val obj = arr.optJSONObject(i) ?: return@mapNotNull null
            val url = obj.optString("url", "").trim()
            val name = obj.optString("name", "").trim()
            if (url.isEmpty() || name.isEmpty()) return@mapNotNull null
            SmartHomeWebhookAction(
                id = obj.optString("id", UUID.randomUUID().toString()),
                name = name,
                method = obj.optString("method", "POST").uppercase(),
                url = url,
                bearerToken = obj.optString("bearerToken", ""),
                jsonBody = obj.optString("jsonBody", "")
            )
        }
    }.getOrDefault(emptyList())
}

internal fun Context.loadSmartHomeWebhooks(): List<SmartHomeWebhookAction> {
    val raw = getSharedPreferences("bridge", Context.MODE_PRIVATE)
        .getString("smart-home-webhooks-v1", null)
    return parseSmartHomeWebhooks(raw)
}

internal fun Context.saveSmartHomeWebhooks(actions: List<SmartHomeWebhookAction>) {
    getSharedPreferences("bridge", Context.MODE_PRIVATE)
        .edit()
        .putString("smart-home-webhooks-v1", serializeSmartHomeWebhooks(actions))
        .apply()
}

internal fun validateWebhookUrl(rawUrl: String): String {
    val clean = rawUrl.trim()
    require(clean.startsWith("http://", true) || clean.startsWith("https://", true)) {
        "Webhook URL must start with http:// or https://"
    }
    val parsed = URL(clean)
    require(parsed.host.isNotBlank()) { "Webhook URL must include a valid host or LAN IP." }
    return clean
}

internal fun executeSmartHomeWebhook(action: SmartHomeWebhookAction): WebhookExecutionResult {
    val cleanUrl = validateWebhookUrl(action.url)
    val method = action.method.uppercase().takeIf { it in setOf("GET", "POST", "PUT") } ?: "POST"
    val conn = (URL(cleanUrl).openConnection() as HttpURLConnection).apply {
        requestMethod = method
        connectTimeout = 6000
        readTimeout = 8000
        setRequestProperty("Accept", "application/json, text/plain, */*")
        if (action.bearerToken.isNotBlank()) {
            setRequestProperty("Authorization", "Bearer ${action.bearerToken.trim()}")
        }
        if (method != "GET" && action.jsonBody.isNotBlank()) {
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
    }
    return try {
        if (method != "GET" && action.jsonBody.isNotBlank()) {
            conn.outputStream.use { it.write(action.jsonBody.toByteArray(Charsets.UTF_8)) }
        }
        val code = conn.responseCode
        val bodyStream = if (code in 200..399) conn.inputStream else conn.errorStream
        val snippet = bodyStream?.bufferedReader()?.use { it.readText() }?.trim()?.take(100).orEmpty()
        val ok = code in 200..299
        WebhookExecutionResult(
            ok = ok,
            statusCode = code,
            summary = if (snippet.isNotBlank()) "HTTP $code · $snippet" else "HTTP $code"
        )
    } finally {
        conn.disconnect()
    }
}

internal val SMART_HOME_WEBHOOK_TEMPLATES = listOf(
    SmartHomeWebhookAction(
        id = "tpl_ha_movie",
        name = "Home Assistant · Movie Lights Scene",
        method = "POST",
        url = "http://homeassistant.local:8123/api/webhook/tv_movie_night",
        jsonBody = """{"scene":"movie_night"}"""
    ),
    SmartHomeWebhookAction(
        id = "tpl_wled_on",
        name = "WLED TV Bias Lighting · Warm Cinema (40%)",
        method = "POST",
        url = "http://192.168.1.50/json/state",
        jsonBody = """{"on":true,"bri":102,"seg":[{"col":[[255,170,80]]}]}"""
    ),
    SmartHomeWebhookAction(
        id = "tpl_wled_off",
        name = "WLED TV Bias Lighting · Off",
        method = "POST",
        url = "http://192.168.1.50/json/state",
        jsonBody = """{"on":false}"""
    ),
    SmartHomeWebhookAction(
        id = "tpl_nodered",
        name = "Node-RED / Hue LAN Trigger (GET)",
        method = "GET",
        url = "http://192.168.1.20:1880/tv-lights-dim",
        jsonBody = ""
    )
)

internal fun BridgeActivity.smartHomeWebhooksPage() {
    val owner = content
    pageHeader(
        "Smart Home & LAN Webhook Triggers",
        "Trigger Home Assistant scenes, WLED bias lighting, Philips Hue or Node-RED endpoints in 1 tap over your local Wi-Fi"
    )

    val host = column()
    content.addView(host)

    fun showEditorSheet(existing: SmartHomeWebhookAction? = null, onSaved: () -> Unit) {
        showSheet(if (existing == null) "Add Smart Home Webhook" else "Edit Webhook") { popup, frame ->
            val body = column()

            val nameBox = input("Trigger name (e.g. Dim Living Room Lights)").apply {
                setSingleLine()
                setText(existing?.name.orEmpty())
                setPadding(px(12), px(10), px(12), px(10))
            }
            val urlBox = input("http://homeassistant.local:8123/api/webhook/...").apply {
                setSingleLine()
                typeface = monoTypeface
                setText(existing?.url.orEmpty())
                setPadding(px(12), px(10), px(12), px(10))
            }
            var method = existing?.method ?: "POST"
            val methodRow = row()
            val methodBtns = mutableListOf<android.widget.TextView>()
            fun syncMethods() {
                methodBtns.forEach { btn ->
                    val active = btn.text.toString() == method
                    btn.setTextColor(if (active) onAccent else ink)
                    btn.background = if (active) rounded(accentStrong, 10) else card(surfaceElevated, 10, outlined = true)
                }
            }
            listOf("POST", "GET", "PUT").forEachIndexed { idx, m ->
                val b = text(m, 12, ink, bold = true).apply {
                    gravity = Gravity.CENTER
                    minHeight = px(44)
                    minimumHeight = px(44)
                    setPadding(px(8), px(6), px(8), px(6))
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { method = m; syncMethods() }
                }
                methodBtns += b
                methodRow.addView(b, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                    if (idx > 0) marginStart = px(6)
                })
            }
            syncMethods()

            val tokenBox = input("Optional Bearer Token (for Home Assistant /api/services)").apply {
                setSingleLine()
                typeface = monoTypeface
                setText(existing?.bearerToken.orEmpty())
                setPadding(px(12), px(10), px(12), px(10))
            }
            val bodyBox = input("Optional JSON payload (e.g. {\"on\":true,\"bri\":100})").apply {
                minLines = 2
                maxLines = 4
                typeface = monoTypeface
                setText(existing?.jsonBody.orEmpty())
                setPadding(px(12), px(10), px(12), px(10))
            }

            body.addView(nameBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            body.addView(methodRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            body.addView(urlBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            body.addView(tokenBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            body.addView(bodyBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })

            attachSheetBody(frame, body)
            val footer = column()
            val cancelBtn = button("Cancel") { popup.dismiss() }
            val saveBtn = button("Save Trigger", emphasis = true) {
                val nm = nameBox.text.toString().trim()
                val rawUrl = urlBox.text.toString().trim()
                if (nm.isEmpty()) {
                    report("Enter a trigger name.", NoticeTone.ERROR)
                    return@button
                }
                val validUrl = runCatching { validateWebhookUrl(rawUrl) }.getOrElse {
                    report(it.message ?: "Enter a valid http:// or https:// URL.", NoticeTone.ERROR)
                    return@button
                }
                val list = loadSmartHomeWebhooks().toMutableList()
                val updated = SmartHomeWebhookAction(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    name = nm,
                    method = method,
                    url = validUrl,
                    bearerToken = tokenBox.text.toString().trim(),
                    jsonBody = bodyBox.text.toString().trim()
                )
                val idx = list.indexOfFirst { it.id == updated.id }
                if (idx >= 0) list[idx] = updated else list.add(0, updated)
                saveSmartHomeWebhooks(list)
                popup.dismiss()
                report("Saved Smart Home webhook \"$nm\".", NoticeTone.SUCCESS)
                onSaved()
            }
            adaptiveGrid(footer, listOf(cancelBtn, saveBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 360)
            frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6) })
        }
    }

    fun renderList() {
        if (content !== owner) return
        host.removeAllViews()
        val saved = loadSmartHomeWebhooks()

        // 1. Add / Template Actions
        val topRow = column()
        val newBtn = button("+ New Webhook", emphasis = true) {
            showEditorSheet(null) { renderList() }
        }
        val tplBtn = button("Use Template") {
            choose(
                "Smart Home Webhook Templates",
                SMART_HOME_WEBHOOK_TEMPLATES.map { tpl ->
                    tpl.name to { showEditorSheet(tpl.copy(id = UUID.randomUUID().toString())) { renderList() } }
                }
            )
        }
        adaptiveGrid(topRow, listOf(newBtn, tplBtn), compactCols = 1, wideCols = 2, gapDp = 8, rowGapDp = 8, compactThresholdDp = 360)
        host.addView(topRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })

        // 2. Saved Webhook Triggers
        host.addView(sectionLabel("Saved Smart Home Triggers (${saved.size})"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })

        if (saved.isEmpty()) {
            host.addView(outlinedCard(surfaceElevated, radius = 16, stroke = 1).apply {
                addView(text("No Smart Home webhooks added yet.", 14, ink, bold = true))
                addView(text(
                    "Tap 'Use Template' or '+ New Webhook' to connect Home Assistant, WLED TV backlight strips, Philips Hue, or Node-RED on your local Wi-Fi.",
                    12,
                    muted
                ).apply { setPadding(0, px(3), 0, 0) })
            })
        } else {
            for (action in saved) {
                val card = outlinedCard(field, radius = 16, stroke = 1)
                val r = row().apply { gravity = Gravity.CENTER_VERTICAL }
                val col = column().apply {
                    addView(text(action.name, 14, ink, bold = true))
                    addView(text("${action.method} · ${action.url}", 11, muted).apply {
                        typeface = monoTypeface
                        isSingleLine = true
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(0, px(2), 0, 0)
                    })
                }
                r.addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
                r.addView(button("Trigger", emphasis = true) {
                    report("Triggering \"${action.name}\"…", NoticeTone.WORKING)
                    backgroundTask({ executeSmartHomeWebhook(action) }) { res ->
                        report(
                            if (res.ok) "${action.name}: ${res.summary}" else "${action.name} failed (${res.summary})",
                            if (res.ok) NoticeTone.SUCCESS else NoticeTone.ERROR
                        )
                    }
                })
                card.addView(r)

                val subRow = row()
                subRow.addView(textButton("Edit") {
                    showEditorSheet(action) { renderList() }
                }, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { marginEnd = px(12) })
                subRow.addView(textButton("Delete") {
                    val remaining = loadSmartHomeWebhooks().filterNot { it.id == action.id }
                    saveSmartHomeWebhooks(remaining)
                    report("Deleted webhook \"${action.name}\".", NoticeTone.INFO)
                    renderList()
                }.apply { setTextColor(dangerInk) })
                card.addView(subRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(4) })

                host.addView(card, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                })
            }
        }
    }

    renderList()
}
