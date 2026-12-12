package io.github.bililiquidmd3.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import io.github.bililiquidmd3.config.Md3BottomBarStyle
import io.github.bililiquidmd3.config.ModuleSettings
import io.github.bililiquidmd3.design.BottomBarSpringController
import io.github.bililiquidmd3.design.LiquidGlassBackdropView
import io.github.bililiquidmd3.design.LiquidGlassLensView
import io.github.bililiquidmd3.design.Md3ColorScheme

/**
 * Interactive dual-mode live preview stage inside SettingsActivity:
 * - Drives BOTH Material Design 3 (Docked & Floating) and Apple Liquid Glass through the exact same
 *   120Hz `BottomBarSpringController` + ColorOS 17 360-degree 2D elastic drag & haptic engine used
 *   in the live Bilibili host.
 */
@SuppressLint("ClickableViewAccessibility")
class LiquidPreviewStage(context: Context) : FrameLayout(context) {

    private val density = context.resources.displayMetrics.density
    private val dp = { v: Float -> (v * density).toInt() }
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    private val backdropCanvasView = BackdropPatternView(context)
    private val navHost = FrameLayout(context)
    private val glassBackdrop = LiquidGlassBackdropView(context)
    private val glassLens = LiquidGlassLensView(context)
    private val md3ActivePill = View(context)
    private val springController = BottomBarSpringController(navHost)
    private val tabLabels = listOf("首页", "关注", "我的")
    private val tabViews = mutableListOf<TextView>()
    private val tabRow = LinearLayout(context)
    private var selectedIndex = 0
    private var currentScheme: Md3ColorScheme = Md3ColorScheme.resolve(context, ModuleSettings())
    private var currentSettings: ModuleSettings = ModuleSettings()

    // Touch drag state (shared between navHost and tabViews)
    private val hostLoc = IntArray(2)
    private var downRawX = 0f
    private var downRawY = 0f
    private var downRestingHostLeft = 0f
    private var firstTabCenterX = 0f
    private var lastTabCenterX = 0f
    private var isDragging = false
    private var lastHoverIdx = 0
    private var inEdgeOverscroll = false
    private var velocityTracker: VelocityTracker? = null

    init {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(208f))
        clipChildren = false
        clipToPadding = false
        addView(
            backdropCanvasView,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        navHost.clipChildren = false
        navHost.clipToPadding = false
        glassBackdrop.cornerRadiusPx = 31f * density
        glassBackdrop.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, 31f * density)
            }
        }
        glassBackdrop.clipToOutline = true
        navHost.addView(
            glassBackdrop,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        md3ActivePill.layoutParams = LayoutParams(dp(64f), dp(32f)).apply {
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
                    selectTab(idx, animate = true)
                }
                setOnTouchListener { v, ev -> handlePreviewBarTouch(v, ev, idx) }
            }
            tabViews += tv
            tabRow.addView(tv)
        }
        navHost.addView(tabRow)

        glassLens.layoutParams = LayoutParams(dp(116f), dp(80f)).apply {
            gravity = Gravity.TOP or Gravity.START
        }
        glassLens.elevation = 12f * density
        navHost.addView(glassLens)
        glassLens.bindHostLayers(glassBackdrop, tabRow)
        glassBackdrop.attachLensOverlay(glassLens)

        navHost.setOnTouchListener { v, ev -> handlePreviewBarTouch(v, ev, selectedIndex) }

        addView(navHost)
        glassBackdrop.bindSource(backdropCanvasView)
    }

    private fun isCurrentFloating(): Boolean =
        !currentSettings.isMd3 || currentSettings.md3BottomBarStyle == Md3BottomBarStyle.FLOATING

    private fun getTabCenterX(idx: Int): Float {
        val tv = tabViews.getOrNull(idx.coerceIn(0, tabViews.lastIndex)) ?: return navHost.width * 0.5f
        return tabRow.paddingLeft + tv.left + tv.width * 0.5f
    }

    private fun resolveHoverIdx(rawLocalX: Float): Int {
        val clamped = rawLocalX.coerceIn(0f, navHost.width.toFloat())
        tabViews.forEachIndexed { i, tv ->
            val left = (tabRow.paddingLeft + tv.left).toFloat()
            val right = left + tv.width
            if (clamped in left..right) return i
        }
        return ((clamped / navHost.width.toFloat().coerceAtLeast(1f)) * tabViews.size)
            .toInt()
            .coerceIn(0, tabViews.lastIndex)
    }

    private fun recycleTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun handlePreviewBarTouch(v: View, ev: MotionEvent, tappedIdx: Int): Boolean {
        val isMd3 = currentSettings.isMd3
        val isFloating = isCurrentFloating()

        if (!isMd3) {
            glassBackdrop.onHostTouchEvent(ev)
        }

        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                recycleTracker()
                velocityTracker = VelocityTracker.obtain().also { it.addMovement(ev) }
                downRawX = ev.rawX
                downRawY = ev.rawY
                isDragging = false
                inEdgeOverscroll = false
                lastHoverIdx = selectedIndex
                navHost.getLocationInWindow(hostLoc)
                downRestingHostLeft = hostLoc[0] - navHost.translationX
                firstTabCenterX = getTabCenterX(0)
                lastTabCenterX = getTabCenterX(tabViews.lastIndex)
                if (!isMd3) {
                    val localX = (ev.rawX - downRestingHostLeft).coerceIn(0f, navHost.width.toFloat())
                    glassLens.triggerRipple(localX, navHost.height * 0.5f)
                }
                return false
            }

            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.addMovement(ev)
                val deltaX = ev.rawX - downRawX
                val deltaY = ev.rawY - downRawY
                val absDx = kotlin.math.abs(deltaX)
                val absDy = kotlin.math.abs(deltaY)

                if (!isDragging) {
                    val shouldStart = if (isFloating) {
                        kotlin.math.hypot(deltaX.toDouble(), deltaY.toDouble()) > touchSlop
                    } else {
                        absDx > touchSlop && absDx > absDy
                    }
                    if (!shouldStart) return false

                    isDragging = true
                    inEdgeOverscroll = false
                    parent?.requestDisallowInterceptTouchEvent(true)
                    v.isPressed = false

                    val rawLocalX = (ev.rawX - downRestingHostLeft).coerceIn(0f, navHost.width.toFloat())
                    lastHoverIdx = resolveHoverIdx(rawLocalX)
                    if (!isMd3) {
                        // Unselect underlying text so water-drop lens shows real split-color refraction
                        applyTabLabelColors(hoverIdx = -1)
                    } else {
                        applyTabLabelColors(hoverIdx = lastHoverIdx)
                    }
                    val curCenter = springController.getIndicatorCenterX().takeIf { it > 1f } ?: getTabCenterX(selectedIndex)
                    springController.startDrag(initialCenterX = rawLocalX, currentCenterX = curCenter)
                    BottomBarSpringController.performTabTickHaptic(navHost)
                }

                val hostW = navHost.width.toFloat().coerceAtLeast(1f)
                val rawLocalX = ev.rawX - downRestingHostLeft
                val overX = when {
                    rawLocalX < firstTabCenterX -> rawLocalX - firstTabCenterX
                    rawLocalX > lastTabCenterX -> rawLocalX - lastTabCenterX
                    else -> 0f
                }

                if (kotlin.math.abs(overX) > 4f * density && !inEdgeOverscroll) {
                    inEdgeOverscroll = true
                    BottomBarSpringController.performEdgeBumpHaptic(navHost)
                } else if (kotlin.math.abs(overX) < 1.5f * density) {
                    inEdgeOverscroll = false
                }

                val targetIndicatorX = if (overX != 0f) {
                    val anchor = if (overX < 0f) firstTabCenterX else lastTabCenterX
                    anchor + BottomBarSpringController.rubberBand(overX, 12f * density, coeff = 0.35f)
                } else {
                    rawLocalX
                }

                val clampedNorm = rawLocalX.coerceIn(0f, hostW)
                val normOffset = ((clampedNorm - hostW * 0.5f) / (hostW * 0.5f)).coerceIn(-1f, 1f)
                val targetBarTx = if (isFloating) {
                    normOffset * 2.5f * density +
                        BottomBarSpringController.rubberBand(overX, 10f * density, coeff = 0.55f)
                } else {
                    0f
                }
                val targetBarTy = if (isFloating) {
                    if (deltaY < 0f) {
                        BottomBarSpringController.rubberBand(deltaY, 16f * density, coeff = 0.52f)
                    } else {
                        BottomBarSpringController.rubberBand(deltaY, 10f * density, coeff = 0.45f)
                    }
                } else {
                    0f
                }

                springController.updateDragTargets(targetIndicatorX, targetBarTx, targetBarTy)

                if (!isMd3) {
                    backdropCanvasView.offsetY = (rawLocalX - hostW * 0.5f) * 0.12f
                    backdropCanvasView.invalidate()
                    glassBackdrop.markDirty()
                }

                val hoverIdx = resolveHoverIdx(rawLocalX)
                if (hoverIdx != lastHoverIdx) {
                    lastHoverIdx = hoverIdx
                    BottomBarSpringController.performTabTickHaptic(navHost)
                    if (isMd3) {
                        applyTabLabelColors(hoverIdx = hoverIdx)
                    }
                }
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                var flingVx = 0f
                var flingVy = 0f
                velocityTracker?.let { vt ->
                    vt.addMovement(ev)
                    vt.computeCurrentVelocity(1000)
                    flingVx = vt.xVelocity
                    flingVy = vt.yVelocity
                }
                recycleTracker()

                if (isDragging) {
                    isDragging = false
                    inEdgeOverscroll = false
                    parent?.requestDisallowInterceptTouchEvent(false)

                    var targetIdx = lastHoverIdx.coerceIn(0, tabViews.lastIndex)
                    if (ev.actionMasked == MotionEvent.ACTION_UP &&
                        targetIdx == selectedIndex &&
                        kotlin.math.abs(flingVx) > 520f * density &&
                        kotlin.math.abs(flingVx) > kotlin.math.abs(flingVy) * 1.1f
                    ) {
                        if (flingVx > 0f && selectedIndex < tabViews.lastIndex) targetIdx = selectedIndex + 1
                        else if (flingVx < 0f && selectedIndex > 0) targetIdx = selectedIndex - 1
                    }

                    if (ev.actionMasked == MotionEvent.ACTION_UP) {
                        selectedIndex = targetIdx
                    }
                    applyTabLabelColors(hoverIdx = selectedIndex)
                    springController.releaseTo(getTabCenterX(selectedIndex), flingVx)
                    return true
                }

                if (ev.actionMasked == MotionEvent.ACTION_UP && v !== navHost) {
                    selectTab(tappedIdx, animate = true)
                    BottomBarSpringController.performTabTickHaptic(navHost)
                    return true
                }
                return false
            }

            else -> return false
        }
    }

    private fun selectTab(idx: Int, animate: Boolean) {
        selectedIndex = idx.coerceIn(0, tabViews.lastIndex)
        refreshTabsAndIndicator(animate = animate)
        if (!currentSettings.isMd3) {
            val cx = getTabCenterX(selectedIndex)
            glassBackdrop.setActiveFocalPoint(cx, navHost.height * 0.5f, 0.9f)
            glassLens.triggerRipple(cx, navHost.height * 0.5f)
        }
    }

    private fun applyTabLabelColors(hoverIdx: Int) {
        val isMd3 = currentSettings.isMd3
        tabViews.forEachIndexed { idx, tv ->
            val selected = idx == hoverIdx
            val fg = when {
                isMd3 && selected -> currentScheme.onSecondaryContainer
                selected -> currentScheme.primary
                else -> currentScheme.onSurfaceVariant
            }
            tv.setTextColor(fg)
            tv.paint.isFakeBoldText = selected
        }
    }

    fun updatePreview(scheme: Md3ColorScheme, settings: ModuleSettings) {
        currentScheme = scheme
        currentSettings = settings

        backdropCanvasView.scheme = scheme
        backdropCanvasView.isMd3 = settings.isMd3
        backdropCanvasView.cardRadiusPx = (if (settings.isMd3) settings.md3CardRadiusDp else 18f) * density
        backdropCanvasView.offsetY = if (settings.isMd3) 0f else backdropCanvasView.offsetY
        backdropCanvasView.invalidate()

        val isFloating = isCurrentFloating()
        navHost.translationX = 0f
        navHost.translationY = 0f
        navHost.scaleX = 1f
        navHost.scaleY = 1f

        if (settings.isMd3) {
            glassBackdrop.visibility = View.GONE
            glassLens.visibility = View.GONE
            md3ActivePill.visibility = View.VISIBLE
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

        springController.bindTargets(
            isMd3 = settings.isMd3,
            isFloating = isFloating,
            pill = md3ActivePill,
            lens = if (settings.isMd3) null else glassLens,
            backdrop = if (settings.isMd3) null else glassBackdrop,
            isMinimizedProvider = { false }
        )

        post { refreshTabsAndIndicator(animate = false) }
    }

    private fun refreshTabsAndIndicator(animate: Boolean) {
        val isMd3 = currentSettings.isMd3
        applyTabLabelColors(hoverIdx = selectedIndex)

        val target = tabViews.getOrNull(selectedIndex) ?: return
        if (target.width <= 0 || navHost.width <= 0) return

        val isMd3Floating = isMd3 && currentSettings.md3BottomBarStyle == Md3BottomBarStyle.FLOATING
        val targetCenterX = getTabCenterX(selectedIndex)

        if (!isMd3) {
            val restW = (target.width - dp(6f)).coerceAtLeast(dp(58f)).toFloat()
            glassLens.setRestDimensions(restW, dp(48f).toFloat(), navHost.height.toFloat())
            val startX = springController.getIndicatorCenterX().takeIf { it > 1f } ?: targetCenterX
            if (animate) {
                springController.animateTapTo(startX, targetCenterX)
            } else {
                springController.snapTo(targetCenterX)
            }
            return
        }

        val pillW = if (!isMd3Floating) dp(64f).coerceAtMost(target.width - dp(8f)) else (target.width - dp(8f)).coerceAtLeast(dp(56f))
        val pillH = if (!isMd3Floating) dp(32f) else dp(46f)
        val lp = md3ActivePill.layoutParams as LayoutParams
        if (lp.width != pillW || lp.height != pillH) {
            lp.width = pillW
            lp.height = pillH
            md3ActivePill.layoutParams = lp
        }
        val startX = springController.getIndicatorCenterX().takeIf { it > 1f } ?: targetCenterX
        if (animate) {
            springController.animateTapTo(startX, targetCenterX)
        } else {
            springController.snapTo(targetCenterX)
        }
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
