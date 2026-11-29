package dev.a4tvbridge.independent

import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

internal fun BridgeActivity.openScreenRecordSettings() {
    var draft = loadScreenRecordSettings()
    val recordingNow = ScreenRecordSession.snapshot.phase == ScreenRecordPhase.RECORDING

    showSheet(getString(R.string.screen_record_title), closeIcon = true, icon = Mark.VIDEO) { popup, frame ->
        val body = column()

        // 1. One-Tap Start Toggle Card
        val oneTapToggle = BridgeToggle(this, draft.oneTapStart) { enabled ->
            draft = draft.copy(oneTapStart = enabled)
        }.apply {
            contentDescription = getString(R.string.screen_record_one_tap_title)
        }
        val oneTapCard = row().apply {
            background = interactiveBackground(card(surfaceElevated, 15, outlined = true), radius = 15)
            minimumHeight = px(64)
            setPadding(px(14), px(10), px(10), px(10))
            val labels = column().apply {
                addView(text(getString(R.string.screen_record_one_tap_title), 14, ink, bold = true))
                addView(text(getString(R.string.screen_record_one_tap_subtitle), 12, muted).apply {
                    setPadding(0, px(2), 0, 0)
                })
            }
            addView(labels, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(10) })
            addView(oneTapToggle, LinearLayout.LayoutParams(px(56), px(48)))
            isClickable = true
            isFocusable = true
            contentDescription = getString(R.string.screen_record_one_tap_title)
            setOnClickListener { oneTapToggle.toggle() }
        }
        body.addView(oneTapCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(14)
        })

        // 2. Mode Segmented Pill Bar (Save to Phone | Keep on TV)
        val infoText = text("", 12, ink).apply {
            setLineSpacing(px(3).toFloat(), 1f)
        }
        val modeBar = row().apply {
            background = card(surfaceElevated, 15, outlined = true)
            setPadding(px(4), px(4), px(4), px(4))
        }
        lateinit var phoneBtn: Button
        lateinit var tvBtn: Button

        fun styleModeSegment(btn: Button, mode: ScreenRecordMode, active: Boolean) {
            btn.isSelected = active
            btn.text = if (active) "✓  ${mode.label}" else mode.label
            btn.background = if (active) {
                card(accentPill, 11, outlined = false).apply {
                    if (dark) setStroke(px(1), accent)
                }
            } else {
                RippleDrawable(ColorStateList.valueOf(ripple), null, card(radius = 11))
            }
            btn.setTextColor(if (active) Color.WHITE else muted)
        }

        fun updateModeUi() {
            styleModeSegment(phoneBtn, ScreenRecordMode.SAVE_TO_PHONE, draft.mode == ScreenRecordMode.SAVE_TO_PHONE)
            styleModeSegment(tvBtn, ScreenRecordMode.SAVE_ON_TV, draft.mode == ScreenRecordMode.SAVE_ON_TV)
            infoText.text = if (draft.mode == ScreenRecordMode.SAVE_TO_PHONE) {
                getString(R.string.screen_record_info_phone)
            } else {
                getString(R.string.screen_record_info_tv)
            }
        }

        phoneBtn = textButton(getString(R.string.screen_record_mode_phone)) {
            draft = draft.copy(mode = ScreenRecordMode.SAVE_TO_PHONE)
            updateModeUi()
        }.apply {
            textSize = 13f
            minHeight = px(42)
            minimumHeight = px(42)
            isSingleLine = true
        }
        tvBtn = textButton(getString(R.string.screen_record_mode_tv)) {
            draft = draft.copy(mode = ScreenRecordMode.SAVE_ON_TV)
            updateModeUi()
        }.apply {
            textSize = 13f
            minHeight = px(42)
            minimumHeight = px(42)
            isSingleLine = true
        }
        modeBar.addView(phoneBtn, LinearLayout.LayoutParams(0, px(42), 1f))
        modeBar.addView(tvBtn, LinearLayout.LayoutParams(0, px(42), 1f).apply { marginStart = px(4) })
        body.addView(modeBar, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(50)).apply {
            bottomMargin = px(12)
        })

        // 3. Info Callout Banner (A4 cyan/slate tint matching app theme)
        val infoCard = row().apply {
            gravity = Gravity.TOP
            background = card(tint, 14, outlined = false).apply {
                setStroke(px(1), if (dark) accent else edge)
            }
            setPadding(px(13), px(11), px(13), px(11))
            addView(
                Glyph(this@openScreenRecordSettings, Mark.INFO, accent, 18),
                LinearLayout.LayoutParams(px(20), px(20)).apply {
                    topMargin = px(1)
                    marginEnd = px(10)
                }
            )
            addView(infoText, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        }
        body.addView(infoCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(14)
        })

        // 4. Outlined Selector Helper
        fun outlinedSelector(
            label: String,
            initialValue: String,
            initialHint: String = "",
            onTap: () -> Unit
        ): Triple<View, TextView, TextView> {
            val valueView = text(initialValue, 15, ink, bold = true)
            val hintView = text(initialHint, 12, muted).apply {
                visibility = if (initialHint.isBlank()) View.GONE else View.VISIBLE
            }
            val box = row().apply {
                background = interactiveBackground(card(surfaceElevated, 14, outlined = true), radius = 14)
                minimumHeight = px(58)
                setPadding(px(14), px(9), px(12), px(9))
                val col = column().apply {
                    addView(text(label.uppercase(), 10, accent, bold = true).apply {
                        letterSpacing = 0.08f
                    })
                    val valRow = row().apply {
                        setPadding(0, px(3), 0, 0)
                        addView(valueView)
                        addView(hintView, LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply {
                            marginStart = px(8)
                        })
                    }
                    addView(valRow)
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                addView(
                    Glyph(this@openScreenRecordSettings, Mark.DOWN, muted, 18),
                    LinearLayout.LayoutParams(px(22), px(22))
                )
                isClickable = true
                isFocusable = true
                contentDescription = label
                setOnClickListener { onTap() }
            }
            return Triple(box, valueView, hintView)
        }

        // Resolution Limit Selector
        lateinit var resValueView: TextView
        lateinit var resHintView: TextView
        val (resBox, rVal, rHint) = outlinedSelector(
            getString(R.string.screen_record_resolution_label),
            draft.resolution.label,
            draft.resolution.subtitle
        ) {
            showScreenRecordPicker(
                title = getString(R.string.screen_record_resolution_label),
                options = ScreenRecordResolution.entries.map {
                    Triple(it.label, it.subtitle, it == draft.resolution)
                }
            ) { index ->
                val picked = ScreenRecordResolution.entries[index]
                draft = draft.copy(resolution = picked)
                resValueView.text = picked.label
                resHintView.text = picked.subtitle
                resHintView.visibility = View.VISIBLE
            }
        }
        resValueView = rVal
        resHintView = rHint
        body.addView(resBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        // Time Limit Selector
        lateinit var limitValueView: TextView
        val (limitBox, lVal, _) = outlinedSelector(
            getString(R.string.screen_record_time_limit_label),
            formatTimeLimitLabel(draft.timeLimitSeconds)
        ) {
            showScreenRecordPicker(
                title = getString(R.string.screen_record_time_limit_label),
                options = SCREEN_RECORD_TIME_LIMITS.map { sec ->
                    val note = if (sec == 180) "Android TV native maximum" else "Auto-stops after $sec seconds"
                    Triple(formatTimeLimitLabel(sec), note, sec == draft.timeLimitSeconds)
                }
            ) { index ->
                val picked = SCREEN_RECORD_TIME_LIMITS[index]
                draft = draft.copy(timeLimitSeconds = picked)
                limitValueView.text = formatTimeLimitLabel(picked)
            }
        }
        limitValueView = lVal
        body.addView(limitBox, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(16)
        })

        // 5. Video Bitrate Slider (thick A4-themed expressive slider)
        val bitrateHeader = row()
        bitrateHeader.addView(
            text(getString(R.string.screen_record_bitrate_label), 14, ink, bold = true),
            LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f)
        )
        val bitrateValueText = text("${draft.bitrateMbps} Mbps", 14, accent, bold = true).apply {
            typeface = monoTypeface
        }
        bitrateHeader.addView(bitrateValueText)
        body.addView(bitrateHeader, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(4)
        })

        val bitrateSlider = BridgeSlider(
            activity = this,
            min = SCREEN_RECORD_MIN_BITRATE_MBPS,
            max = SCREEN_RECORD_MAX_BITRATE_MBPS,
            initial = draft.bitrateMbps
        ) { mbps ->
            draft = draft.copy(bitrateMbps = mbps)
            bitrateValueText.text = "$mbps Mbps"
        }.apply {
            contentDescription = getString(R.string.screen_record_bitrate_label)
        }
        body.addView(bitrateSlider, LinearLayout.LayoutParams(BridgeActivity.MATCH, px(48)))

        val bitrateScaleRow = row()
        bitrateScaleRow.addView(text("2 Mbps · Compact", 11, dim), LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
        bitrateScaleRow.addView(text("20 Mbps · Sharpest", 11, dim))
        body.addView(bitrateScaleRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        updateModeUi()
        attachSheetBody(frame, body)

        // Divider + Footer (Reset | Save | Start)
        frame.addView(rule(), LinearLayout.LayoutParams(BridgeActivity.MATCH, px(1)).apply {
            topMargin = px(4)
            bottomMargin = px(12)
        })
        val footer = row()
        footer.addView(
            textButton(getString(R.string.screen_record_reset)) {
                draft = ScreenRecordSettings()
                oneTapToggle.checked = draft.oneTapStart
                resValueView.text = draft.resolution.label
                resHintView.text = draft.resolution.subtitle
                limitValueView.text = formatTimeLimitLabel(draft.timeLimitSeconds)
                bitrateSlider.value = draft.bitrateMbps
                bitrateValueText.text = "${draft.bitrateMbps} Mbps"
                updateModeUi()
            }.apply {
                setTextColor(muted)
                minHeight = px(48)
                minimumHeight = px(48)
                setPadding(px(10), 0, px(10), 0)
            },
            LinearLayout.LayoutParams(BridgeActivity.WRAP, px(48))
        )
        footer.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        footer.addView(
            textButton(getString(R.string.screen_record_save)) {
                saveScreenRecordSettings(draft)
                popup.dismiss()
                report("Screen record settings saved.", NoticeTone.SUCCESS)
            }.apply {
                minHeight = px(48)
                minimumHeight = px(48)
                setPadding(px(14), 0, px(14), 0)
            },
            LinearLayout.LayoutParams(BridgeActivity.WRAP, px(48)).apply { marginEnd = px(8) }
        )

        val primaryLabel = if (recordingNow) getString(R.string.screen_record_stop) else getString(R.string.screen_record_start)
        val primaryBtn = button(primaryLabel, emphasis = true) {
            saveScreenRecordSettings(draft)
            popup.dismiss()
            if (recordingNow) {
                ScreenRecordSession.requestStop()
            } else {
                startScreenRecordWithNotificationCheck(draft)
            }
        }.apply {
            if (recordingNow) {
                background = interactiveBackground(
                    card(rose, 15, outlined = false),
                    focusFill = rose,
                    radius = 15
                )
            }
            minWidth = px(98)
            minHeight = px(48)
            minimumHeight = px(48)
            setPadding(px(22), 0, px(22), 0)
        }
        footer.addView(primaryBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, px(48)))
        frame.addView(footer, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP))
    }
}

private fun BridgeActivity.showScreenRecordPicker(
    title: String,
    options: List<Triple<String, String, Boolean>>,
    onPick: (Int) -> Unit
) {
    showSheet(title) { popup, frame ->
        val body = column()
        options.forEachIndexed { index, (label, subtitle, selected) ->
            val item = row().apply {
                val bg = card(if (selected) tint else surfaceElevated, 14, outlined = false).apply {
                    setStroke(px(1), if (selected) accent else edge)
                }
                background = interactiveBackground(bg, radius = 14)
                minimumHeight = px(56)
                setPadding(px(14), px(11), px(14), px(11))
                val col = column().apply {
                    addView(text(label, 15, if (selected) accent else ink, bold = true))
                    if (subtitle.isNotBlank()) {
                        addView(text(subtitle, 12, muted).apply { setPadding(0, px(2), 0, 0) })
                    }
                }
                addView(col, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
                if (selected) {
                    addView(
                        Glyph(this@showScreenRecordPicker, Mark.CHECK, accent, 18),
                        LinearLayout.LayoutParams(px(20), px(20)).apply { marginStart = px(10) }
                    )
                }
                isClickable = true
                isFocusable = true
                contentDescription = label
                setOnClickListener {
                    popup.dismiss()
                    onPick(index)
                }
            }
            body.addView(item, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            })
        }
        attachSheetBody(frame, body)
    }
}

internal fun BridgeActivity.createScreenRecordBanner(): Pair<LinearLayout, (ScreenRecordSnapshot) -> Unit> {
    val dot = View(this).apply { background = rounded(rose, 8) }
    val titleText = text(getString(R.string.screen_record_notif_active_title), 13, dangerInk, bold = true)
    val subText = text("", 11, muted).apply {
        typeface = monoTypeface
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    val stopBtn = button("Stop", getString(R.string.screen_record_stop)) {
        ScreenRecordSession.requestStop()
    }.apply {
        background = interactiveBackground(card(rose, 12, outlined = false), focusFill = rose, radius = 12)
        setTextColor(Color.WHITE)
        textSize = 12f
        minHeight = px(40)
        minimumHeight = px(40)
        setPadding(px(14), 0, px(14), 0)
    }

    val banner = row().apply {
        background = card(dangerBg, 14, outlined = false).apply {
            setStroke(px(1), rose)
        }
        setPadding(px(13), px(9), px(10), px(9))
        visibility = View.GONE
        addView(dot, LinearLayout.LayoutParams(px(9), px(9)).apply { marginEnd = px(10) })
        val copy = column().apply {
            addView(titleText)
            addView(subText, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                topMargin = px(2)
            })
        }
        addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(8) })
        addView(stopBtn, LinearLayout.LayoutParams(BridgeActivity.WRAP, px(40)))
        isClickable = true
        isFocusable = true
        contentDescription = getString(R.string.screen_record_notif_active_title)
        setOnClickListener { openScreenRecordSettings() }
    }

    val render: (ScreenRecordSnapshot) -> Unit = { snap ->
        when (snap.phase) {
            ScreenRecordPhase.IDLE -> banner.visibility = View.GONE
            ScreenRecordPhase.RECORDING -> {
                banner.visibility = View.VISIBLE
                banner.background = card(dangerBg, 14, outlined = false).apply { setStroke(px(1), rose) }
                dot.background = rounded(rose, 8)
                titleText.text = getString(R.string.screen_record_notif_active_title)
                titleText.setTextColor(dangerInk)
                subText.text = snap.statusDetail.ifBlank {
                    "${formatDurationMmSs(snap.elapsedSeconds)} · ${snap.settings.summaryLine()}"
                }
                stopBtn.visibility = View.VISIBLE
            }
            ScreenRecordPhase.SAVING -> {
                banner.visibility = View.VISIBLE
                banner.background = card(tint, 14, outlined = false).apply { setStroke(px(1), if (dark) accentBright else accent) }
                dot.background = rounded(accentBright, 8)
                titleText.text = getString(R.string.screen_record_notif_saving)
                titleText.setTextColor(accent)
                subText.text = snap.settings.summaryLine()
                stopBtn.visibility = View.GONE
            }
        }
    }
    return banner to render
}

private class BridgeToggle(
    private val activity: BridgeActivity,
    initial: Boolean,
    private val onToggle: (Boolean) -> Unit
) : View(activity) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val trackRect = RectF()

    var checked: Boolean = initial
        set(value) {
            if (field != value) {
                field = value
                isSelected = value
                invalidate()
            }
        }

    init {
        isClickable = true
        isFocusable = true
        isSelected = initial
        setOnClickListener { toggle() }
    }

    fun toggle() {
        checked = !checked
        onToggle(checked)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val trackW = activity.px(48).toFloat()
        val trackH = activity.px(28).toFloat()
        val left = (width - trackW) / 2f
        val top = (height - trackH) / 2f
        val radius = trackH / 2f
        trackRect.set(left, top, left + trackW, top + trackH)

        paint.style = Paint.Style.FILL
        paint.color = if (checked) activity.accentStrong else activity.field
        canvas.drawRoundRect(trackRect, radius, radius, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = activity.px(2).toFloat()
        paint.color = if (checked) (if (activity.dark) activity.accent else activity.accentStrong) else activity.edge
        canvas.drawRoundRect(trackRect, radius, radius, paint)

        val knobRadius = if (checked) activity.px(10).toFloat() else activity.px(8).toFloat()
        val pad = activity.px(14).toFloat()
        val cx = if (checked) left + trackW - pad else left + pad
        val cy = top + radius
        paint.style = Paint.Style.FILL
        paint.color = if (checked) Color.WHITE else activity.muted
        canvas.drawCircle(cx, cy, knobRadius, paint)
    }
}

private class BridgeSlider(
    private val activity: BridgeActivity,
    private val min: Int,
    private val max: Int,
    initial: Int,
    private val onChange: (Int) -> Unit
) : View(activity) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    var value: Int = initial.coerceIn(min, max)
        set(next) {
            val clamped = next.coerceIn(min, max)
            if (field != clamped) {
                field = clamped
                invalidate()
            }
        }

    init {
        isClickable = true
        isFocusable = true
    }

    private fun updateFromX(x: Float) {
        val margin = activity.px(6).toFloat()
        val span = (width - margin * 2f).coerceAtLeast(1f)
        val fraction = ((x - margin) / span).coerceIn(0f, 1f)
        val next = (min + fraction * (max - min)).roundToInt().coerceIn(min, max)
        if (next != value) {
            value = next
            onChange(next)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                updateFromX(event.x)
            }
            MotionEvent.ACTION_MOVE -> updateFromX(event.x)
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                updateFromX(event.x)
                performClick()
            }
            MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        return when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> {
                val next = (value - 1).coerceIn(min, max)
                if (next != value) {
                    value = next
                    onChange(next)
                }
                true
            }
            KeyEvent.KEYCODE_DPAD_RIGHT -> {
                val next = (value + 1).coerceIn(min, max)
                if (next != value) {
                    value = next
                    onChange(next)
                }
                true
            }
            else -> super.onKeyDown(keyCode, event)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val margin = activity.px(4).toFloat()
        val cy = height / 2f
        val trackHeight = activity.px(14).toFloat()
        val trackRadius = trackHeight / 2f
        val thumbW = activity.px(4).toFloat()
        val thumbH = activity.px(28).toFloat()
        val gap = activity.px(5).toFloat()
        val startX = margin
        val endX = width - margin
        val span = (endX - startX).coerceAtLeast(1f)
        val fraction = ((value - min).toFloat() / (max - min).coerceAtLeast(1)).coerceIn(0f, 1f)
        val thumbX = startX + span * fraction

        val activeColor = if (activity.dark) activity.accentBright else activity.accentStrong
        val inactiveColor = if (activity.dark) activity.surfaceElevated else activity.tint

        // Active track (left of thumb)
        val activeRight = (thumbX - thumbW / 2f - gap).coerceAtLeast(startX)
        if (activeRight > startX + activity.px(2)) {
            paint.style = Paint.Style.FILL
            paint.color = activeColor
            rect.set(startX, cy - trackHeight / 2f, activeRight, cy + trackHeight / 2f)
            canvas.drawRoundRect(rect, trackRadius, trackRadius, paint)
        }

        // Inactive track (right of thumb)
        val inactiveLeft = (thumbX + thumbW / 2f + gap).coerceAtMost(endX)
        if (endX > inactiveLeft + activity.px(2)) {
            paint.style = Paint.Style.FILL
            paint.color = inactiveColor
            rect.set(inactiveLeft, cy - trackHeight / 2f, endX, cy + trackHeight / 2f)
            canvas.drawRoundRect(rect, trackRadius, trackRadius, paint)

            if (activity.dark) {
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = activity.px(1).toFloat()
                paint.color = activity.edge
                canvas.drawRoundRect(rect, trackRadius, trackRadius, paint)
            }

            // Subtle end-stop dot inside right tip
            paint.style = Paint.Style.FILL
            paint.color = activeColor
            canvas.drawCircle(endX - trackRadius, cy, activity.px(2).toFloat(), paint)
        }

        // Vertical capsule thumb matching M3 expressive style
        paint.style = Paint.Style.FILL
        paint.color = activeColor
        rect.set(thumbX - thumbW / 2f, cy - thumbH / 2f, thumbX + thumbW / 2f, cy + thumbH / 2f)
        canvas.drawRoundRect(rect, thumbW / 2f, thumbW / 2f, paint)
    }
}
