package io.github.bililiquidmd3.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.bililiquidmd3.config.ModuleSettings
import io.github.bililiquidmd3.design.LiquidGlassBackdropView
import io.github.bililiquidmd3.design.LiquidGlassLensView
import io.github.bililiquidmd3.design.Md3ColorScheme

/**
 * Interactive dual-mode live preview stage inside SettingsActivity:
 * - In MATERIAL_DESIGN_3 mode: renders an authentic docked opaque MD3 NavigationBar with
 *   64dp x 32dp secondaryContainer active pill indicator and MD3 tonal outlined cards (zero glass blur).
 * - In LIQUID_GLASS mode: renders the real AGSL LiquidGlassBackdropView floating capsule over
 *   Apple-style clean cards so users can drag & tune refraction, blur, and rim live.
 */
@SuppressLint("ClickableViewAccessibility")
class LiquidPreviewStage(context: Context) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private val dp = { v: Float -> (v * density).toInt() }

    private val backdropCanvasView = BackdropPatternView(context)
    private val navHost = FrameLayout(context)
    private val glassBackdrop = LiquidGlassBackdropView(context)
    private val glassLens = LiquidGlassLensView(context)
    private val md3ActivePill = View(context)
    private val tabLabels = listOf("首页", "动态", "投稿", "我的")
    private val tabViews = mutableListOf<TextView>()
    private val tabRow = LinearLayout(context)
    private var selectedIndex = 0
    private var currentScheme: Md3ColorScheme = Md3ColorScheme.resolve(context, ModuleSettings())
    private var currentSettings: ModuleSettings = ModuleSettings()

    init {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(204f))
        clipChildren = false
        clipToPadding = false
        addView(
            backdropCanvasView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        navHost.clipChildren = false
        navHost.clipToPadding = false
        glassBackdrop.cornerRadiusPx = 31f * density
        navHost.addView(
            glassBackdrop,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        md3ActivePill.layoutParams = LayoutParams(dp(58f), dp(32f)).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
        }
        navHost.addView(md3ActivePill)

        tabRow.orientation = LinearLayout.HORIZONTAL
        tabRow.gravity = Gravity.CENTER_VERTICAL
        tabRow.clipChildren = false
        tabRow.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        tabRow.setPadding(dp(8f), 0, dp(8f), 0)

        tabLabels.forEachIndexed { idx, label ->
            val tv = TextView(context).apply {
                text = label
                textSize = 13f
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                setOnClickListener {
                    selectedIndex = idx
                    refreshTabsAndIndicator()
                    if (currentSettings.isLiquidGlass) {
                        val cx = tabRow.paddingLeft + left + width * 0.5f
                        glassBackdrop.setActiveFocalPoint(cx, height * 0.5f, 0.9f)
                        glassLens.triggerRipple(cx, navHost.height * 0.5f)
                    }
                }
            }
            tabViews += tv
            tabRow.addView(tv)
        }
        navHost.addView(tabRow)

        glassLens.layoutParams = LayoutParams(dp(106f), dp(80f)).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        glassLens.elevation = 12f * density
        navHost.addView(glassLens)
        glassLens.bindHostLayers(glassBackdrop, tabRow)
        glassBackdrop.attachLensOverlay(glassLens)

        navHost.setOnTouchListener { _, ev ->
            if (currentSettings.isLiquidGlass) {
                glassBackdrop.onHostTouchEvent(ev)
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        glassLens.setDragActive(true, animate = true)
                        glassLens.triggerRipple(ev.x, navHost.height * 0.5f)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        backdropCanvasView.offsetY = (ev.x - navHost.width * 0.5f) * 0.14f
                        backdropCanvasView.invalidate()
                        val pad = 34f * density
                        val cx = ev.x.coerceIn(pad, (navHost.width - pad).coerceAtLeast(pad))
                        glassLens.setLensCenter(cx, navHost.height * 0.5f)
                        glassBackdrop.markDirty()
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        glassLens.setDragActive(false, animate = true)
                        refreshTabsAndIndicator()
                    }
                }
            }
            false
        }

        addView(navHost)
        glassBackdrop.bindSource(backdropCanvasView)
    }

    fun updatePreview(scheme: Md3ColorScheme, settings: ModuleSettings) {
        currentScheme = scheme
        currentSettings = settings

        backdropCanvasView.scheme = scheme
        backdropCanvasView.isMd3 = settings.isMd3
        backdropCanvasView.cardRadiusPx = (if (settings.isMd3) settings.md3CardRadiusDp else 18f) * density
        backdropCanvasView.offsetY = if (settings.isMd3) 0f else backdropCanvasView.offsetY
        backdropCanvasView.invalidate()

        if (settings.isMd3) {
            glassBackdrop.visibility = View.GONE
            glassLens.visibility = View.GONE
            md3ActivePill.visibility = View.VISIBLE
            val isFloating = settings.md3BottomBarStyle == io.github.bililiquidmd3.config.Md3BottomBarStyle.FLOATING
            if (isFloating) {
                // Material 3 Expressive Floating Navigation Capsule (100% opaque, zero glass blur)
                navHost.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(62f)).apply {
                    gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                    setMargins(dp(18f), 0, dp(18f), dp(14f))
                }
                navHost.background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 31f * density
                    setColor(scheme.surfaceContainerHigh)
                    setStroke(
                        (1f * density).toInt().coerceAtLeast(1),
                        Md3ColorScheme.withAlpha(scheme.outlineVariant, if (scheme.isDark) 0.45f else 0.58f)
                    )
                }
                navHost.elevation = if (scheme.isDark) 3f * density else 6f * density
            } else {
                // Pure docked opaque MD3 NavigationBar
                navHost.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(66f)).apply {
                    gravity = Gravity.BOTTOM
                    setMargins(0, 0, 0, 0)
                }
                navHost.setBackgroundColor(scheme.surfaceContainer)
                navHost.elevation = 0f
            }

            md3ActivePill.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = (if (isFloating) 22f else 16f) * density
                setColor(scheme.secondaryContainer)
            }
        } else {
            // Pure Apple Liquid Glass floating capsule + iOS 26 / Coolapk water-drop lens
            glassBackdrop.visibility = View.VISIBLE
            glassLens.visibility = View.VISIBLE
            md3ActivePill.visibility = View.INVISIBLE
            navHost.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(62f)).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                setMargins(dp(18f), 0, dp(18f), dp(14f))
            }
            navHost.setBackgroundColor(Color.TRANSPARENT)
            navHost.elevation = 0f
            glassBackdrop.elevation = 8f * density
            tabRow.elevation = 9f * density
            glassLens.elevation = 12f * density

            glassBackdrop.dimStrength = if (scheme.isDark) 0.14f else 0.16f
            glassBackdrop.updateStyle(scheme, settings)
            glassLens.updateStyle(scheme, settings)
        }

        post { refreshTabsAndIndicator() }
    }

    private fun refreshTabsAndIndicator() {
        val isMd3 = currentSettings.isMd3
        tabViews.forEachIndexed { idx, tv ->
            val selected = idx == selectedIndex
            val fg = when {
                isMd3 && selected -> currentScheme.onSecondaryContainer
                selected -> currentScheme.primary
                else -> currentScheme.onSurfaceVariant
            }
            tv.setTextColor(fg)
            tv.paint.isFakeBoldText = selected
        }

        val target = tabViews.getOrNull(selectedIndex) ?: return
        if (target.width <= 0) return

        val isMd3Floating = isMd3 && currentSettings.md3BottomBarStyle == io.github.bililiquidmd3.config.Md3BottomBarStyle.FLOATING
        if (!isMd3) {
            val restW = (target.width - dp(6f)).coerceAtLeast(dp(54f)).toFloat()
            glassLens.setRestDimensions(restW, dp(48f).toFloat(), navHost.height.toFloat())
            val centerX = tabRow.paddingLeft + target.left + target.width * 0.5f
            glassLens.setLensCenter(centerX, navHost.height * 0.5f)
            return
        }
        val pillW = if (isMd3 && !isMd3Floating) dp(60f).coerceAtMost(target.width - dp(8f)) else (target.width - dp(8f)).coerceAtLeast(dp(52f))
        val pillH = if (isMd3 && !isMd3Floating) dp(32f) else dp(46f)
        val lp = md3ActivePill.layoutParams as LayoutParams
        lp.width = pillW
        lp.height = pillH
        md3ActivePill.layoutParams = lp
        val targetX = tabRow.paddingLeft + target.left + (target.width - pillW) * 0.5f
        md3ActivePill.animate()
            .translationX(targetX)
            .setDuration(240L)
            .start()
    }

    private class BackdropPatternView(context: Context) : View(context) {
        private val density = context.resources.displayMetrics.density
        var scheme: Md3ColorScheme = Md3ColorScheme.resolve(context, ModuleSettings())
        var isMd3: Boolean = true
        var cardRadiusPx: Float = 16f * density
        var offsetY: Float = 0f

        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 1f * density
        }
        private val rect = RectF()

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            canvas.drawColor(scheme.surface)

            if (!isMd3) {
                // Soft chromatic field in Liquid Glass preview so refraction & dispersion are immediately visible
                paint.shader = LinearGradient(
                    0f, 0f, w, h,
                    intArrayOf(
                        Md3ColorScheme.withAlpha(scheme.primary, if (scheme.isDark) 0.30f else 0.16f),
                        Md3ColorScheme.withAlpha(scheme.secondary, if (scheme.isDark) 0.24f else 0.14f)
                    ),
                    null,
                    Shader.TileMode.CLAMP
                )
                canvas.drawRect(0f, 0f, w, h, paint)
                paint.shader = null
            }

            val pad = 14f * density
            val gap = 10f * density
            val cardW = (w - pad * 2f - gap) * 0.5f
            val topY = 12f * density + offsetY

            drawMockCard(canvas, pad, topY, cardW, 146f * density, scheme.primary, scheme.tertiary)
            drawMockCard(canvas, pad + cardW + gap, topY + (if (isMd3) 0f else 12f * density), cardW, 146f * density, scheme.tertiary, scheme.secondary)
        }

        private fun drawMockCard(
            canvas: Canvas,
            x: Float,
            y: Float,
            w: Float,
            h: Float,
            c1: Int,
            c2: Int
        ) {
            rect.set(x, y, x + w, y + h)
            paint.color = scheme.surfaceContainerLow
            canvas.drawRoundRect(rect, cardRadiusPx, cardRadiusPx, paint)

            if (isMd3) {
                strokePaint.color = Md3ColorScheme.withAlpha(scheme.outlineVariant, 0.7f)
                canvas.drawRoundRect(rect, cardRadiusPx, cardRadiusPx, strokePaint)
            }

            val coverH = h * 0.64f
            rect.set(x + 6f * density, y + 6f * density, x + w - 6f * density, y + coverH)
            paint.shader = LinearGradient(x, y, x + w, y + coverH, c1, c2, Shader.TileMode.CLAMP)
            val innerR = (cardRadiusPx - 3f * density).coerceAtLeast(6f * density)
            canvas.drawRoundRect(rect, innerR, innerR, paint)
            paint.shader = null

            paint.color = Color.WHITE
            paint.alpha = 185
            canvas.drawCircle(x + w * 0.26f, y + coverH * 0.52f, 15f * density, paint)
            paint.alpha = 255

            paint.color = Md3ColorScheme.withAlpha(scheme.onSurface, 0.75f)
            rect.set(x + 10f * density, y + coverH + 10f * density, x + w - 18f * density, y + coverH + 18f * density)
            canvas.drawRoundRect(rect, 4f * density, 4f * density, paint)

            paint.color = Md3ColorScheme.withAlpha(scheme.onSurfaceVariant, 0.48f)
            rect.set(x + 10f * density, y + coverH + 24f * density, x + w * 0.65f, y + coverH + 31f * density)
            canvas.drawRoundRect(rect, 4f * density, 4f * density, paint)
        }
    }
}
