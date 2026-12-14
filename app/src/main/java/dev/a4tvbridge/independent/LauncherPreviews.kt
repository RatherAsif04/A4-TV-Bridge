package dev.a4tvbridge.independent

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import androidx.annotation.DrawableRes
import kotlin.math.roundToInt

internal data class LauncherVisualPreview(
    val app: ReleaseApp,
    @DrawableRes val screenshotRes: Int,
    val styleBadge: String,
    val tagline: String,
    val highlights: List<String>
)

internal val featuredLauncherPreviews: List<LauncherVisualPreview> = listOf(
    LauncherVisualPreview(
        app = ReleaseApp.PROJECTIVY,
        screenshotRes = R.drawable.img_launcher_projectivy_1796890375384,
        styleBadge = "Ad-Free Cards",
        tagline = "Clean horizontal app rows with custom wallpapers & zero sponsored banners.",
        highlights = listOf(
            "Ad-free categorized rows & custom icon scaling",
            "Works with Clean-Room 1080p wallpapers & live themes",
            "HDMI input auto-start & Accessibility home override"
        )
    ),
    LauncherVisualPreview(
        app = ReleaseApp.AURA_TV,
        screenshotRes = R.drawable.img_launcher_aura_1796890376893,
        styleBadge = "Frosted Glass",
        tagline = "Modern frosted-glass TV home theme with subtle ambient glow & fast D-pad focus.",
        highlights = listOf(
            "Translucent frosted-glass app tiles & ambient clock",
            "Zero ads, zero recommendations & smooth TV navigation",
            "Lightweight modern theater look out of the box"
        )
    ),
    LauncherVisualPreview(
        app = ReleaseApp.FLAUNCHER,
        screenshotRes = R.drawable.img_launcher_flauncher_1796890377589,
        styleBadge = "Minimal Grid",
        tagline = "Ultra-lightweight open-source grid launcher built for fast, distraction-free TVs.",
        highlights = listOf(
            "Clean app grid with custom sections & clock header",
            "Very low RAM usage — great on older TV sticks",
            "100% open-source with custom wallpaper support"
        )
    )
)

internal fun launcherVisualPreviewFor(packageName: String): LauncherVisualPreview? {
    val lower = packageName.trim().lowercase()
    if (lower.isEmpty()) return null
    featuredLauncherPreviews.firstOrNull { it.app.packageName.equals(lower, ignoreCase = true) }?.let { return it }
    if (lower == "app.aura.home" || (lower.contains("aura") && (lower.contains("tv") || lower.contains("cookedzera")))) {
        return featuredLauncherPreviews.first { it.app == ReleaseApp.AURA_TV }
    }
    return null
}

/**
 * Responsive 16:9 container that clips its screenshot content to rounded corners
 * without hardcoding pixel dimensions across phones, foldables, or tablets.
 */
internal class Aspect16x9PreviewFrame(
    private val activity: BridgeActivity,
    private val cornerRadiusDp: Int = 14
) : FrameLayout(activity) {
    init {
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, activity.px(cornerRadiusDp).toFloat())
            }
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(activity.px(140))
        val targetH = (availW * (9f / 16f)).roundToInt().coerceAtLeast(activity.px(96))
        super.onMeasure(
            MeasureSpec.makeMeasureSpec(availW, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY)
        )
    }
}

internal fun BridgeActivity.launcherPreviewBanner(
    preview: LauncherVisualPreview,
    showTapHint: Boolean = true,
    onClick: (() -> Unit)? = null
): FrameLayout {
    val frame = Aspect16x9PreviewFrame(this, cornerRadiusDp = 14).apply {
        setBackgroundColor(0xFF0D1321.toInt())
        foreground = card(Color.TRANSPARENT, 14, outlined = false).apply {
            setStroke(px(1), if (dark) 0x33FFFFFF else 0x220F172A)
        }
    }

    val image = ImageView(this).apply {
        setImageResource(preview.screenshotRes)
        scaleType = ImageView.ScaleType.CENTER_CROP
        contentDescription = "${preview.app.title} TV home screen preview"
    }
    frame.addView(image, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))

    // Subtle bottom gradient scrim so overlay labels stay legible over bright/dark art
    val scrim = View(this).apply {
        background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(0xB8080D18.toInt(), 0x38080D18, Color.TRANSPARENT)
        )
    }
    frame.addView(
        scrim,
        FrameLayout.LayoutParams(BridgeActivity.MATCH, px(54), Gravity.BOTTOM)
    )

    // Top-left style pill badge
    val styleBadge = text(preview.styleBadge, 11, Color.WHITE, bold = true).apply {
        background = rounded(0xB80F172A.toInt(), 10)
        setPadding(px(9), px(4), px(9), px(4))
    }
    frame.addView(
        styleBadge,
        FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.TOP or Gravity.START).apply {
            marginStart = px(10)
            topMargin = px(10)
        }
    )

    // Bottom-left TV preview caption
    val caption = text("16:9 Home Preview", 11, 0xFFE2E8F0.toInt(), bold = true)
    frame.addView(
        caption,
        FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.BOTTOM or Gravity.START).apply {
            marginStart = px(12)
            bottomMargin = px(9)
        }
    )

    if (showTapHint) {
        val hintPill = text("Preview ↗", 11, Color.WHITE, bold = true).apply {
            background = rounded(0xCC0D5C75.toInt(), 10)
            setPadding(px(10), px(4), px(10), px(4))
        }
        frame.addView(
            hintPill,
            FrameLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP, Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = px(10)
                bottomMargin = px(8)
            }
        )
    }

    if (onClick != null) {
        frame.isClickable = true
        frame.isFocusable = true
        frame.contentDescription = "Preview ${preview.app.title} home screen"
        frame.setOnClickListener { onClick() }
    }
    return frame
}

internal fun BridgeActivity.showLauncherVisualPreviewSheet(
    preview: LauncherVisualPreview,
    isInstalled: Boolean,
    isActive: Boolean = false,
    onInstallOrUpdate: () -> Unit,
    onSetDefault: (() -> Unit)? = null
) {
    showSheet(preview.app.title, icon = Mark.HOME) { popup, frame ->
        val body = column()
        body.addView(
            launcherPreviewBanner(preview, showTapHint = false),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            }
        )

        val metaRow = row().apply {
            addView(text(preview.styleBadge, 11, accentBright, bold = true).apply {
                background = rounded(tint, 8)
                setPadding(px(9), px(4), px(9), px(4))
                isSingleLine = true
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            addView(text(preview.app.repository, 11, muted).apply {
                typeface = monoTypeface
                setPadding(px(10), 0, 0, 0)
                isSingleLine = true
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f))
            if (isInstalled) {
                addView(text(if (isActive) "Active" else "Installed", 11, successInk, bold = true).apply {
                    background = card(greenBg, 8, outlined = false).apply { setStroke(px(1), greenStroke) }
                    setPadding(px(8), px(4), px(8), px(4))
                })
            }
        }
        body.addView(metaRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        body.addView(text(preview.tagline, 14, ink).apply {
            setLineSpacing(px(2).toFloat(), 1f)
        }, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        val highlightsCard = outlinedCard(surfaceElevated, radius = 14, stroke = 1).apply {
            addView(text("WHAT IT LOOKS LIKE ON YOUR TV", 10, dim, bold = true).apply {
                letterSpacing = 0.08f
                setPadding(0, 0, 0, px(6))
            })
            preview.highlights.forEachIndexed { index, point ->
                addView(text("•  $point", 13, muted).apply {
                    setPadding(0, px(2), 0, if (index < preview.highlights.lastIndex) px(4) else 0)
                })
            }
        }
        body.addView(highlightsCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(14)
        })

        if (isInstalled && onSetDefault != null && !isActive) {
            body.addView(
                button("Set ${preview.app.title} as Default Home", emphasis = true) {
                    popup.dismiss()
                    onSetDefault()
                },
                LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                    bottomMargin = px(8)
                }
            )
        }

        val installLabel = if (isInstalled) "Update ${preview.app.title} (Latest Release)" else "Install ${preview.app.title}"
        body.addView(
            button(installLabel, emphasis = !isInstalled) {
                popup.dismiss()
                onInstallOrUpdate()
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            }
        )

        body.addView(
            button("Check Live TV Screen Now") {
                popup.dismiss()
                showLiveTvHomePreviewSheet()
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP)
        )
        attachSheetBody(frame, body)
    }
}

internal fun BridgeActivity.showLiveTvHomePreviewSheet() {
    var currentBitmap: Bitmap? = null
    showSheet("Live TV Home Preview", icon = Mark.DISPLAY) { popup, frame ->
        val body = column()
        popup.setOnDismissListener {
            currentBitmap?.recycle()
            currentBitmap = null
        }

        body.addView(
            text("Captures a live screenshot directly from your connected TV so you can verify how your Home screen looks.", 13, muted),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(12)
            }
        )

        val previewFrame = Aspect16x9PreviewFrame(this, cornerRadiusDp = 14).apply {
            setBackgroundColor(0xFF0D1321.toInt())
            foreground = card(Color.TRANSPARENT, 14, outlined = false).apply {
                setStroke(px(1), if (dark) 0x33FFFFFF else 0x220F172A)
            }
        }
        val imageView = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = "Live screenshot from connected TV"
        }
        val spinner = ProgressBar(this).apply {
            isIndeterminate = true
        }
        val emptyMsg = text("Waiting for TV snapshot…", 13, 0xFFCBD5E1.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(px(16), px(16), px(16), px(16))
            visibility = View.GONE
        }
        previewFrame.addView(imageView, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.MATCH))
        previewFrame.addView(spinner, FrameLayout.LayoutParams(px(36), px(36), Gravity.CENTER))
        previewFrame.addView(emptyMsg, FrameLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP, Gravity.CENTER))
        body.addView(previewFrame, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })

        val statusLabel = text("Capturing TV display…", 12, muted).apply {
            gravity = Gravity.CENTER
        }
        body.addView(statusLabel, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(12)
        })

        fun capture(pressHomeFirst: Boolean) {
            if (connection == null) {
                spinner.visibility = View.GONE
                emptyMsg.text = "Connect to your TV first to view a live snapshot."
                emptyMsg.visibility = View.VISIBLE
                statusLabel.text = "No TV connected"
                return
            }
            spinner.visibility = View.VISIBLE
            emptyMsg.visibility = View.GONE
            statusLabel.text = if (pressHomeFirst) "Opening TV Home & capturing…" else "Capturing live TV screenshot…"
            tvTask({
                if (pressHomeFirst) {
                    key(3)
                    Thread.sleep(750)
                }
                screenshot()
            }) { pngBytes ->
                if (!popup.isShowing) return@tvTask
                spinner.visibility = View.GONE
                val decoded = if (pngBytes.isNotEmpty()) BitmapFactory.decodeByteArray(pngBytes, 0, pngBytes.size) else null
                if (decoded != null) {
                    val old = currentBitmap
                    currentBitmap = decoded
                    imageView.setImageBitmap(decoded)
                    old?.recycle()
                    emptyMsg.visibility = View.GONE
                    statusLabel.text = "Live TV capture (${decoded.width}×${decoded.height}) · Ready"
                } else {
                    emptyMsg.text = "Could not decode TV display frame. Tap Refresh to try again."
                    emptyMsg.visibility = View.VISIBLE
                    statusLabel.text = "Capture returned empty image"
                }
            }
        }

        body.addView(
            button("Go to TV Home & Refresh", emphasis = true) {
                capture(pressHomeFirst = true)
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
                bottomMargin = px(8)
            }
        )
        body.addView(
            button("Refresh Current Screen") {
                capture(pressHomeFirst = false)
            },
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP)
        )
        attachSheetBody(frame, body)

        capture(pressHomeFirst = false)
    }
}
