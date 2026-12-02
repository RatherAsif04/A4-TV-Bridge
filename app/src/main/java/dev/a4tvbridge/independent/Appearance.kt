package dev.a4tvbridge.independent

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout

internal enum class Appearance(val label: String, val summary: String) {
    SYSTEM("System Default", "Follow Android’s light or dark setting."),
    LIGHT("Light", "Crisp white surfaces with cool slate borders."),
    DARK("Dark", "Deep slate-black with ocean-blue controls.");

    fun usesDark(systemDark: Boolean) = this == DARK || (this == SYSTEM && systemDark)

    companion object {
        fun read(value: String?): Appearance = when (value?.uppercase(java.util.Locale.ROOT)) {
            "LIGHT", "WHITE", "GLACIER", "SANDSTONE", "ORIGINAL" -> LIGHT
            "DARK", "MIDNIGHT", "AMOLED" -> DARK
            else -> SYSTEM
        }
    }
}

internal fun BridgeActivity.appearanceChoice(): Appearance {
    val saved = preferences.getString("theme", null)
        ?: getSharedPreferences("appearance", Context.MODE_PRIVATE).getString("theme", null)
    return Appearance.read(saved)
}

internal fun BridgeActivity.dynamicColorEnabled(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && preferences.getBoolean("dynamic_color", false)

internal fun Context.systemUsesDark() =
    resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

internal fun BridgeActivity.appearancePage() {
    pageHeader("Appearance", "Choose theme mode or Material You accent")
    val selected = appearanceChoice()
    for (choice in Appearance.entries) {
        val sampleDark = choice.usesDark(systemUsesDark())
        val active = selected == choice
        val tile = row().apply {
            minimumHeight = px(70)
            setPadding(px(14), px(12), px(14), px(12))
            val tileSurface = card(if (active) tint else field, corner).apply { if (active) setStroke(px(2), accent) }
            background = interactiveBackground(tileSurface)
            isFocusable = true
            isClickable = true
            isSelected = active
            contentDescription = choice.label
            setOnClickListener {
                if (!active) {
                    preferences.edit().putString("theme", choice.name).apply()
                    refresh()
                }
            }
        }
        val previewBg = if (sampleDark) 0xFF142835.toInt() else 0xFFDDF3FC.toInt()
        val preview = View(this).apply {
            background = card(previewBg, 32, outlined = false)
        }
        val swatch = object : View(this) {
            private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (sampleDark) 0xFF38BDF8.toInt() else 0xFF00587B.toInt()
            }
            override fun onDraw(canvas: Canvas) {
                canvas.drawCircle(width / 2f, height / 2f, width / 4f, brush)
            }
        }
        val layered = FrameLayout(this).apply {
            addView(preview)
            addView(swatch)
        }
        tile.addView(layered, LinearLayout.LayoutParams(px(32), px(32)))
        val legend = column().apply {
            addView(text(choice.label, 16, bold = true))
            addView(text(choice.summary, 13, muted).apply { setPadding(0, px(3), 0, 0) })
        }
        tile.addView(legend, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
            marginStart = px(12)
            marginEnd = px(10)
        })
        val radio = object : View(this) {
            private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (active) accent else muted
                strokeWidth = resources.displayMetrics.density * 2
            }
            override fun onDraw(canvas: Canvas) {
                val center = width / 2f
                brush.style = Paint.Style.STROKE
                canvas.drawCircle(center, height / 2f, center - brush.strokeWidth, brush)
                if (active) {
                    brush.style = Paint.Style.FILL
                    canvas.drawCircle(center, height / 2f, center * .52f, brush)
                }
            }
        }
        tile.addView(radio, LinearLayout.LayoutParams(px(22), px(22)).apply { gravity = Gravity.CENTER_VERTICAL })
        content.addView(tile, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(10) })
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val dynOn = dynamicColorEnabled()
        content.addView(sectionLabel("Accent color"),
            LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { topMargin = px(6); bottomMargin = px(8) })
        val dynCard = row().apply {
            minimumHeight = px(66)
            setPadding(px(14), px(12), px(14), px(12))
            val bg = card(if (dynOn) tint else field, corner).apply {
                if (dynOn) setStroke(px(2), accent)
            }
            background = RippleDrawable(ColorStateList.valueOf(ripple), bg, null)
            isFocusable = true
            isClickable = true
            isSelected = dynOn
            contentDescription = "Material You Dynamic Color"
            setOnClickListener {
                preferences.edit().putBoolean("dynamic_color", !dynOn).apply()
                refresh()
            }
        }
        val copy = column().apply {
            addView(text("Material You Dynamic Color", 15, bold = true))
            addView(text("Match accent controls to your Android wallpaper palette.", 12, muted).apply {
                setPadding(0, px(3), 0, 0)
            })
        }
        dynCard.addView(copy, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply { marginEnd = px(10) })
        dynCard.addView(text(if (dynOn) "On" else "Off", 12, if (dynOn) onAccent else muted, bold = true).apply {
            background = if (dynOn) rounded(accentStrong, 12) else card(surfaceElevated, 12, outlined = true)
            setPadding(px(12), px(6), px(12), px(6))
        })
        content.addView(dynCard, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply { bottomMargin = px(14) })
    }

    addAppLogoGallerySection(content)

    content.addView(textButton("About A4 TV Bridge") { openAbout() },
        LinearLayout.LayoutParams(BridgeActivity.WRAP, BridgeActivity.WRAP).apply { topMargin = px(4) })
}

internal enum class AppLogoChoice(
    val id: String,
    val title: String,
    val subtitle: String,
    val drawableRes: Int
) {
    OPTION_1("opt1", "Logo 1 · Metallic TB", "Clean brushed-silver TB inside the blue oval", R.drawable.a4_logo_opt1),
    OPTION_2("opt2", "Logo 2 · Neon TV Frame TB", "Glowing cyan TB inside a modern TV screen frame", R.drawable.a4_logo_opt2),
    OPTION_3("opt3", "Logo 3 · Bold Chrome TB", "High-contrast 3D chrome TB beside A/4", R.drawable.a4_logo_opt3),
    OPTION_4("opt4", "Logo 4 · Slash-Stroke TB", "Dynamic jagged metallic TB matching the A/4 stroke", R.drawable.a4_logo_opt4),
    ORIGINAL("orig", "Original Logo", "Original A/4 mark with corner ATB TV badge", R.drawable.a4_mark);

    companion object {
        fun fromId(id: String?): AppLogoChoice = entries.firstOrNull { it.id == id } ?: ORIGINAL
    }
}

private const val PREF_APP_LOGO_CHOICE = "app_logo_choice_id"

internal fun BridgeActivity.currentAppLogoChoice(): AppLogoChoice =
    AppLogoChoice.fromId(preferences.getString(PREF_APP_LOGO_CHOICE, AppLogoChoice.ORIGINAL.id))

internal fun BridgeActivity.appLogoRes(): Int = currentAppLogoChoice().drawableRes

internal fun BridgeActivity.selectAppLogoChoice(choice: AppLogoChoice) {
    preferences.edit().putString(PREF_APP_LOGO_CHOICE, choice.id).apply()
    report("Applied ${choice.title}.", NoticeTone.SUCCESS)
    refresh()
}

internal fun BridgeActivity.addAppLogoGallerySection(host: LinearLayout, onPicked: (() -> Unit)? = null) {
    val active = currentAppLogoChoice()
    host.addView(
        sectionLabel("App Logos (A/4 + TB) · Tap to apply", if (active != AppLogoChoice.ORIGINAL) "Reset Original" else null) {
            selectAppLogoChoice(AppLogoChoice.ORIGINAL)
            onPicked?.invoke()
        },
        LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            topMargin = px(4)
            bottomMargin = px(8)
        }
    )

    val newLogos = listOf(
        AppLogoChoice.OPTION_1,
        AppLogoChoice.OPTION_2,
        AppLogoChoice.OPTION_3,
        AppLogoChoice.OPTION_4
    )

    for (pair in newLogos.chunked(2)) {
        val gridRow = row()
        pair.forEachIndexed { idx, option ->
            val isSelected = option == active
            val cardView = column().apply {
                gravity = Gravity.CENTER_HORIZONTAL
                background = interactiveBackground(
                    card(if (isSelected) tint else field, 18, outlined = true).apply {
                        if (isSelected) setStroke(px(2), accent)
                    },
                    radius = 18
                )
                setPadding(px(12), px(14), px(12), px(12))
                isClickable = true
                isFocusable = true
                contentDescription = option.title

                val previewFrame = FrameLayout(this@addAppLogoGallerySection).apply {
                    background = card(if (dark) 0xFF081120.toInt() else 0xFF0B1327.toInt(), 16, outlined = false)
                    setPadding(px(8), px(8), px(8), px(8))
                    addView(
                        android.widget.ImageView(this@addAppLogoGallerySection).apply {
                            setImageResource(option.drawableRes)
                            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
                            contentDescription = option.title
                        },
                        FrameLayout.LayoutParams(px(88), px(88), Gravity.CENTER)
                    )
                }
                addView(previewFrame, LinearLayout.LayoutParams(px(104), px(104)).apply { bottomMargin = px(10) })

                addView(text(option.title, 13, ink, bold = true).apply {
                    gravity = Gravity.CENTER
                    isSingleLine = true
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                addView(text(option.subtitle, 11, muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, px(3), 0, px(6))
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                addView(
                    text(if (isSelected) "✓ Active Logo" else "Tap to Use", 11, if (isSelected) accent else muted, bold = true).apply {
                        background = card(if (isSelected) surfaceElevated else field, 9, outlined = true)
                        setPadding(px(10), px(4), px(10), px(4))
                    }
                )
                setOnClickListener {
                    selectAppLogoChoice(option)
                    onPicked?.invoke()
                }
            }
            gridRow.addView(cardView, LinearLayout.LayoutParams(0, BridgeActivity.WRAP, 1f).apply {
                if (idx > 0) marginStart = px(10)
            })
        }
        host.addView(gridRow, LinearLayout.LayoutParams(BridgeActivity.MATCH, BridgeActivity.WRAP).apply {
            bottomMargin = px(10)
        })
    }
}

