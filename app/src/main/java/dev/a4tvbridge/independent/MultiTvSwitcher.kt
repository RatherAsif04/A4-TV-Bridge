package dev.a4tvbridge.independent

import android.graphics.Color
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import java.net.InetSocketAddress
import java.net.Socket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

internal enum class TvProbeStatus { CHECKING, ONLINE, SLEEPING }

internal data class SavedTvReachability(
    val tv: SavedTv,
    val isCurrent: Boolean,
    val status: TvProbeStatus,
    val latencyMs: Long? = null
)

internal suspend fun probeTvReachability(address: TvAddress, timeoutMs: Int = 650): Pair<Boolean, Long?> =
    withContext(Dispatchers.IO) {
        val started = SystemClock.elapsedRealtime()
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(address.host, address.port), timeoutMs)
            }
            val elapsed = (SystemClock.elapsedRealtime() - started).coerceAtLeast(1L)
            true to elapsed
        } catch (_: Exception) {
            false to null
        }
    }

internal fun BridgeActivity.showMultiTvSwitcherSheet() {
    val activeTv = connection
    val directory = TvDirectory(this)
    val savedList = directory.saved()

    val entries = buildList {
        if (activeTv != null) {
            val activeModel = tvTitle() ?: activeTv.model
            add(
                SavedTvReachability(
                    tv = SavedTv(activeTv.address, activeModel, directory.macFor(activeTv.address)),
                    isCurrent = true,
                    status = TvProbeStatus.ONLINE,
                    latencyMs = null
                )
            )
        }
        for (saved in savedList) {
            if (activeTv != null && saved.address == activeTv.address) continue
            add(SavedTvReachability(tv = saved, isCurrent = false, status = TvProbeStatus.CHECKING))
        }
    }.toMutableList()

    showSheet("Your TVs & Room Controls", icon = Mark.TV) { popup, frame ->
        val body = column()
        val listHost = column()
        val roomActionsHost = column()
        body.addView(listHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        body.addView(roomActionsHost, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
        attachSheetBody(frame, body)

        fun renderEntries() {
            if (!popup.isShowing) return
            listHost.removeAllViews()
            roomActionsHost.removeAllViews()

            if (entries.isEmpty()) {
                listHost.addView(text("No saved TVs yet. Scan your network or enter a TV IP to connect.", 13, muted).apply {
                    background = card(surfaceElevated, 14, outlined = true)
                    setPadding(px(14), px(12), px(14), px(12))
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
            } else {
                var activeSwipeRow: SwipeDeleteRevealRow? = null
                entries.forEachIndexed { idx, entry ->
                    val dotColor = when (entry.status) {
                        TvProbeStatus.ONLINE -> greenStroke
                        TvProbeStatus.SLEEPING -> dim
                        TvProbeStatus.CHECKING -> orange
                    }
                    val statusLabel = when (entry.status) {
                        TvProbeStatus.ONLINE -> if (entry.isCurrent) "Connected" else {
                            entry.latencyMs?.let { "Online · ${it}ms" } ?: "Online"
                        }
                        TvProbeStatus.SLEEPING -> "Sleeping / Offline"
                        TvProbeStatus.CHECKING -> "Checking…"
                    }
                    val rowCard = row().apply {
                        val bg = card(if (entry.isCurrent) tint else surfaceElevated, 16, outlined = false).apply {
                            setStroke(px(if (entry.isCurrent) 2 else 1), if (entry.isCurrent) accent else edge)
                        }
                        background = interactiveBackground(bg, radius = 16)
                        minimumHeight = px(62)
                        setPadding(px(13), px(10), px(10), px(10))
                        isClickable = !entry.isCurrent
                        isFocusable = true
                        contentDescription = if (entry.isCurrent) "${entry.tv.model} currently connected" else "Switch to ${entry.tv.model}"
                        if (!entry.isCurrent) {
                            setOnClickListener {
                                popup.dismiss()
                                connect(entry.tv.address)
                            }
                        }
                    }

                    val iconBox = FrameLayout(this).apply {
                        background = rounded(if (entry.isCurrent) field else tint, 11)
                        addView(Glyph(this@showMultiTvSwitcherSheet, Mark.TV, if (entry.isCurrent) accent else muted, 18),
                            FrameLayout.LayoutParams(px(20), px(20), Gravity.CENTER))
                    }
                    rowCard.addView(iconBox, LinearLayout.LayoutParams(px(36), px(36)).apply { marginEnd = px(10) })

                    val infoCol = column().apply {
                        addView(text(entry.tv.model, 14, ink, bold = true).apply {
                            isSingleLine = true
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        })
                        val statusRow = row().apply { setPadding(0, px(3), 0, 0) }
                        if (entry.status == TvProbeStatus.ONLINE || entry.status == TvProbeStatus.CHECKING) {
                            val pulse = ConnectionPulseDot(this@showMultiTvSwitcherSheet).apply {
                                pulseColor = dotColor
                                pulseDurationMs = if (entry.status == TvProbeStatus.CHECKING) 950L else 1700L
                            }
                            statusRow.addView(pulse, LinearLayout.LayoutParams(px(14), px(14)).apply { marginEnd = px(5) })
                        } else {
                            statusRow.addView(View(this@showMultiTvSwitcherSheet).apply { background = rounded(dotColor, 8) },
                                LinearLayout.LayoutParams(px(7), px(7)).apply { marginStart = px(3); marginEnd = px(8) })
                        }
                        statusRow.addView(text("$statusLabel · ${entry.tv.address.host}", 11, if (entry.status == TvProbeStatus.ONLINE) successInk else muted).apply {
                            typeface = monoTypeface
                            isSingleLine = true
                            maxLines = 1
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                        addView(statusRow)
                    }
                    rowCard.addView(infoCol, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })

                    when {
                        entry.isCurrent -> {
                            rowCard.addView(text("Active", 11, Color.WHITE, bold = true).apply {
                                background = rounded(greenStroke, 10)
                                setPadding(px(10), px(5), px(10), px(5))
                            })
                        }
                        entry.status == TvProbeStatus.SLEEPING && entry.tv.mac != null -> {
                            rowCard.addView(text("Wake", 11, green, bold = true).apply {
                                gravity = Gravity.CENTER
                                minHeight = px(40)
                                minimumHeight = px(40)
                                background = interactiveBackground(
                                    card(greenBg, 10, outlined = false).apply { setStroke(px(1), greenStroke) },
                                    radius = 10
                                )
                                setPadding(px(11), px(6), px(11), px(6))
                                isClickable = true
                                isFocusable = true
                                isLongClickable = true
                                contentDescription = "Wake ${entry.tv.model} via Wake-on-LAN"
                                setOnClickListener { wakeSavedTv(entry.tv) }
                                setOnLongClickListener {
                                    showWakeMacSheet(entry.tv, sendAfterSave = false)
                                    true
                                }
                            })
                        }
                        else -> {
                            rowCard.addView(text("Switch", 11, onAccent, bold = true).apply {
                                gravity = Gravity.CENTER
                                minHeight = px(40)
                                minimumHeight = px(40)
                                background = rounded(accentStrong, 10)
                                setPadding(px(11), px(6), px(11), px(6))
                            })
                        }
                    }

                    val itemView: View = if (entry.isCurrent) {
                        rowCard
                    } else {
                        swipeToDeleteCard(
                            foreground = rowCard,
                            cornerRadiusDp = 16,
                            deleteDescription = "Delete ${entry.tv.model}",
                            onRevealStart = { opened ->
                                if (activeSwipeRow != null && activeSwipeRow !== opened) {
                                    activeSwipeRow?.close(animated = true)
                                }
                                activeSwipeRow = opened
                            }
                        ) {
                            directory.forget(entry.tv.address)
                            TvRemoteWidgetProvider.refreshAll(this)
                            entries.removeAll { !it.isCurrent && it.tv.address == entry.tv.address }
                            report("Removed ${entry.tv.model} from saved TVs.", NoticeTone.INFO)
                            renderEntries()
                        }
                    }

                    listHost.addView(itemView, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                        bottomMargin = px(if (idx == entries.lastIndex) 12 else 8)
                    })
                }
            }

            // Room Actions (Sleep All Online TVs)
            val onlineTvs = entries.filter { it.status == TvProbeStatus.ONLINE }
            if (onlineTvs.isNotEmpty()) {
                roomActionsHost.addView(sectionLabel("Room actions"),
                    LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(6) })
                val sleepAllLabel = if (onlineTvs.size == 1) {
                    "Sleep Connected TV"
                } else {
                    "Sleep All ${onlineTvs.size} Online TVs"
                }
                roomActionsHost.addView(button(sleepAllLabel) {
                    confirm(
                        "Put ${onlineTvs.size} TV(s) to sleep?",
                        "Sends Sleep (KEYCODE_SLEEP) to every online TV listed above."
                    ) {
                        popup.dismiss()
                        launchSheetTask {
                            report("Sending Sleep to ${onlineTvs.size} TV(s)…", NoticeTone.WORKING)
                            val slept = withContext(Dispatchers.IO) {
                                var count = 0
                                for (target in onlineTvs) {
                                    val ok = runCatching {
                                        if (activeTv != null && target.tv.address == activeTv.address) {
                                            activeTv.key(223)
                                        } else {
                                            TvConnection.connect(target.tv.address).use { transient ->
                                                transient.key(223)
                                            }
                                        }
                                    }.isSuccess
                                    if (ok) count++
                                }
                                count
                            }
                            report(
                                if (slept > 0) "Put $slept TV(s) to sleep." else "Could not reach any online TVs.",
                                if (slept > 0) NoticeTone.SUCCESS else NoticeTone.ERROR
                            )
                        }
                    }
                }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(8) })
            }
        }

        // Fixed footer: Scan / Add TV + Disconnect (if connected)
        val footer = column()
        val scanBtn = button("Scan / Add TV", emphasis = activeTv == null) {
            popup.dismiss()
            connectionPicker()
        }
        val footerButtons = buildList {
            add(scanBtn)
            if (activeTv != null) {
                add(button("Disconnect") {
                    popup.dismiss()
                    disconnect()
                })
            }
        }
        adaptiveGrid(footer, footerButtons, compactCols = 1, wideCols = footerButtons.size, gapDp = 10, rowGapDp = 8, compactThresholdDp = 340)
        frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6) })

        renderEntries()

        // Run parallel async reachability checks for non-active saved TVs
        if (entries.any { !it.isCurrent }) {
            launchSheetTask {
                val results = coroutineScope {
                    entries.mapIndexed { idx, item ->
                        if (item.isCurrent) async { idx to (true to null) }
                        else async { idx to probeTvReachability(item.tv.address) }
                    }.awaitAll()
                }
                for ((idx, res) in results) {
                    if (idx in entries.indices && !entries[idx].isCurrent) {
                        val (reachable, ms) = res
                        entries[idx] = entries[idx].copy(
                            status = if (reachable) TvProbeStatus.ONLINE else TvProbeStatus.SLEEPING,
                            latencyMs = ms
                        )
                    }
                }
                renderEntries()
            }
        }
    }
}
