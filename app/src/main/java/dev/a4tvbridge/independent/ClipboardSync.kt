package dev.a4tvbridge.independent

import android.content.ClipData
import android.content.ClipboardManager

internal fun escapeForAdbInputText(chunk: String): String {
    val sb = StringBuilder(chunk.length * 2)
    for (ch in chunk) {
        when (ch) {
            ' ' -> sb.append("%s")
            '\t' -> sb.append("%s")
            '\\', '"', '\'', '&', ';', '|', '<', '>', '(', ')', '$', '`', '*', '?', '~', '!', '#', '^' -> {
                sb.append('\\').append(ch)
            }
            else -> sb.append(ch)
        }
    }
    return sb.toString()
}

internal fun buildSafeInputTextCommands(text: String): List<String> {
    val cleaned = text.replace("\r\n", "\n").replace('\r', '\n')
    if (cleaned.isEmpty()) return emptyList()
    val commands = mutableListOf<String>()
    val lines = cleaned.split('\n')
    lines.forEachIndexed { lineIdx, line ->
        if (line.isNotEmpty()) {
            // Chunk into <= 80-char slices so Android input text never drops long passwords or URLs
            var offset = 0
            while (offset < line.length) {
                val slice = line.substring(offset, (offset + 80).coerceAtMost(line.length))
                commands += "input text ${shellText(escapeForAdbInputText(slice))}"
                offset += 80
            }
        }
        if (lineIdx < lines.lastIndex) {
            commands += "input keyevent 66"
        }
    }
    return commands
}

internal fun parseTvClipboardOutput(raw: String): String? {
    val cleaned = raw.trim()
    if (cleaned.isEmpty()) return null
    if (cleaned.contains("No text in clipboard", ignoreCase = true) ||
        cleaned.contains("Unknown command", ignoreCase = true) ||
        cleaned.contains("Can't find service", ignoreCase = true) ||
        cleaned.startsWith("Error", ignoreCase = true)
    ) {
        return null
    }
    // `cmd clipboard get-text` prints raw clipboard content directly
    if (!cleaned.startsWith("Result: Parcel(")) {
        return cleaned
    }
    // Fallback parser for `service call clipboard ...` Parcel hex dump (`'...'` ASCII columns)
    val asciiParts = Regex("""'([^']*)'""").findAll(cleaned).map { it.groupValues[1] }.joinToString("")
    val extracted = asciiParts.replace(".", "").trim()
    return extracted.takeIf { it.isNotBlank() }
}

internal fun BridgeActivity.pastePhoneClipboardToTv() {
    val btReady = BluetoothHidController.isReadyForFastInput(this)
    if (connection == null && !btReady) return report("Connect a TV or Bluetooth device first.", NoticeTone.ERROR)
    val clipboard = getSystemService(ClipboardManager::class.java)
    val clipText = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
    if (clipText.isEmpty()) {
        report("Your phone clipboard is empty.", NoticeTone.INFO)
        return
    }
    if (clipText.length > 2000) {
        report("Clipboard text is too long (${clipText.length} chars). Copy under 2,000 characters.", NoticeTone.ERROR)
        return
    }
    if (connection == null && btReady) {
        val sent = BluetoothHidController.trySendAsciiText(this, clipText)
        if (sent) {
            val preview = clipText.replace('\n', ' ').take(36)
            report("Typed \"$preview\" over Bluetooth.", NoticeTone.SUCCESS)
        } else {
            report("Clipboard contains non-ASCII characters that cannot be typed over Bluetooth keyboard.", NoticeTone.INFO)
        }
        return
    }
    tvTask({ pasteClipboardText(clipText) }) { modeUsed ->
        val preview = clipText.replace('\n', ' ').take(36)
        report("Pasted \"$preview\" to TV ($modeUsed).", NoticeTone.SUCCESS)
    }
}

internal fun BridgeActivity.pullTvClipboardToPhone(onPulled: ((String) -> Unit)? = null) {
    if (connection == null) return report("Connect a TV first.", NoticeTone.ERROR)
    tvTask({ readTvClipboard() }) { text ->
        if (text.isNullOrBlank()) {
            report("TV clipboard is empty or restricted on this Android TV version.", NoticeTone.INFO)
            return@tvTask
        }
        val clipboard = getSystemService(ClipboardManager::class.java)
        clipboard?.setPrimaryClip(ClipData.newPlainText("TV Clipboard", text))
        onPulled?.invoke(text)
        report("Copied TV clipboard to phone (${text.length} chars).", NoticeTone.SUCCESS)
    }
}
