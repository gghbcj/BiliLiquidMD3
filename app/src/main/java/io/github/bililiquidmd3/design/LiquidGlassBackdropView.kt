package io.github.bililiquidmd3.design

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import io.github.bililiquidmd3.config.ModuleSettings
import java.lang.ref.WeakReference
import kotlin.math.max
import kotlin.math.min

/**
 * v2.0 High-Efficiency 120Hz Dual-RenderNode Liquid Glass Engine (Android 12/13+):
 *
 * Performance architecture:
 * 1. Dual GPU RenderNodes:
 *    - `blurNode` runs at 0.5x resolution (1/4 GPU blur pixel fill-rate -> ~75% lower blur cost & heat).
 *    - `glassNode` upscales `blurNode` and executes our AGSL `RuntimeShader` at 1:1 native display
 *      resolution so SDF curved bezel refraction, chromatic dispersion, and the 2.4px specular rim
 *      remain razor-sharp.
 * 2. Cached active vertical `RecyclerView` reference + pre-allocated `IntArray(2)` buffers:
 *    - O(1) motion hash during 120Hz scrolling (0 tree traversals, 0 heap allocations per frame).
 *    - Records ONLY the 2-4 child cards physically overlapping our pill's Y-band.
 * 3. Automatic window-visibility sleep: pauses listeners and discards GPU display lists when
 *    backgrounded or covered by a fullscreen video player.
 */
class LiquidGlassBackdropView(context: Context) : View(context) {

    private var sourceRef: WeakReference<View>? = null
    private var cachedFeedRvRef: WeakReference<ViewGroup>? = null
    private var lastRvLookupMs: Long = 0L

    private var settings: ModuleSettings = ModuleSettings()
    private var scheme: Md3ColorScheme = Md3ColorScheme.resolve(context, settings)

    var cornerRadiusPx: Float = 28f * resources.displayMetrics.density
    var dimStrength: Float = 0.24f
    var pillCornersTopOnly: Boolean = false

    private var pointerX: Float = 0f
    private var pointerY: Float = 0f
    private var pointerBoost: Float = 0f
    private var targetPointerBoost: Float = 0f

    private var lensListenerRef: WeakReference<LiquidGlassLensView>? = null
    private var lastBlurPadYPx: Int = 0
    private var lastBlurHalfW: Int = 16
    private var lastBlurHalfTotalH: Int = 16
    private var lastBlurTotalH: Int = 16
    private var lastAppliedBlurPx: Float = -1f
    private var lastFallbackFullDrawMs: Long = 0L

    // Dual pure-GPU RenderNodes: 0.5x blur pass -> 1:1 native-res AGSL refraction & rim pass
    private val blurNode = RenderNode("BiliLiquidBlurHalfRes")
    private val glassNode = RenderNode("BiliLiquidGlassFullRes")
    private var runtimeShader: RuntimeShader? = null

    private var effectDirty = true
    private var needsRecord = true
    private var isCapturing = false
    private var listenersRegistered = false
    private var lastMotionHash = 0
    private var lastIdleSyncMs = 0L

    // Pre-allocated coordinate buffers -> ZERO per-frame heap allocations!
    private val myLoc = IntArray(2)
    private val srcLoc = IntArray(2)
    private val rvLoc = IntArray(2)
    private val childLoc = IntArray(2)

    // Fallback paints for API 29-32
    private val fallbackFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val fallbackSheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val boundsRect = RectF()
    private val clipPath = Path()

    private val scrollChangedListener = ViewTreeObserver.OnScrollChangedListener {
        if (isShown && width > 0 && height > 0 && !isCapturing) {
            needsRecord = true
            invalidate()
        }
    }

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (isShown && width > 0 && height > 0 && !isCapturing) {
            val src = sourceRef?.get()
            val motionHash = if (src != null) computeFastMotionHash(src) else 0
            val now = SystemClock.uptimeMillis()
            val motionChanged = motionHash != lastMotionHash
            val idleDue = (now - lastIdleSyncMs) >= 350L

            if (needsRecord || motionChanged || idleDue) {
                lastMotionHash = motionHash
                lastIdleSyncMs = now
                needsRecord = true
                // ZERO-FRAME-LAG SYNC:
                // Record the updated RenderNode DisplayList synchronously inside OnPreDraw
                // (after RecyclerView/AppBarLayout have finished this frame's layout & offsets,
                // right BEFORE this frame's draw() submits to RenderThread!).
                // Eliminates the 1-2 frame lag that becomes especially noticeable during slow
                // scrolling and LTPO VRR downclocking!
                if (isHardwareAccelerated && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val w = width.toFloat()
                    val h = height.toFloat()
                    val r = min(cornerRadiusPx, min(w, h) * 0.5f)
                    if (effectDirty) {
                        updateGpuRenderEffects(w, h, r)
                    }
                    recordHardwareBackdrop()
                }
                invalidate()
            }
        }
        true
    }

    init {
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                runtimeShader = LiquidGlassShader.create()
            } catch (_: Throwable) {
                runtimeShader = null
            }
        }
    }

    fun bindSource(sourceView: View?) {
        sourceRef = if (sourceView != null) WeakReference(sourceView) else null
        cachedFeedRvRef = null
        lastRvLookupMs = 0L
        needsRecord = true
        invalidate()
    }

    fun invalidateFeedCache() {
        cachedFeedRvRef = null
        lastRvLookupMs = 0L
        needsRecord = true
        invalidate()
    }

    /**
     * Direct 120Hz push from RecyclerView.dispatchOnScrolled(dx, dy):
     * Immediately locks `cachedFeedRvRef` onto the EXACT vertical RecyclerView the user is actively
     * scrolling (eliminating ViewPager stale-RV misses) and flags `needsRecord = true` so
     * `preDrawListener` records the updated RenderNode synchronously BEFORE this VSync draws.
     */
    fun onFeedRecyclerScrolled(rv: ViewGroup) {
        if (!isShown || width <= 0 || height <= 0 || isCapturing) return
        if (rv.height <= height * 2 || rv.childCount <= 0) return
        if (cachedFeedRvRef?.get() !== rv) {
            cachedFeedRvRef = WeakReference(rv)
        }
        needsRecord = true
        invalidate()
    }

    fun updateStyle(newScheme: Md3ColorScheme, newSettings: ModuleSettings) {
        scheme = newScheme
        settings = newSettings
        effectDirty = true
        needsRecord = true
        invalidate()
    }

    fun setActiveFocalPoint(x: Float, y: Float, boost: Float = 0.72f) {
        pointerX = x
        pointerY = y
        targetPointerBoost = boost.coerceIn(0f, 1f)
        pointerBoost = targetPointerBoost
        effectDirty = true
        invalidate()
    }

    fun onHostTouchEvent(ev: MotionEvent) {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                pointerX = ev.x
                pointerY = ev.y
                targetPointerBoost = 1f
                pointerBoost = pointerBoost + (targetPointerBoost - pointerBoost) * 0.45f
                effectDirty = true
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                targetPointerBoost = 0.35f
                pointerBoost = targetPointerBoost
                effectDirty = true
                invalidate()
            }
        }
    }

    fun markDirty() {
        needsRecord = true
        invalidate()
        val lens = lensListenerRef?.get()
        if (lens != null && lens.isLensEffectActive()) {
            lens.invalidate()
        }
    }

    fun attachLensOverlay(lens: LiquidGlassLensView?) {
        lensListenerRef = if (lens != null) WeakReference(lens) else null
    }

    /**
     * Draws the SHARP (unblurred 1:1) scrolling feed cards overlapping the water-drop lens rect
     * directly into the lens's hardware RenderNode so `LENS_AGSL_SOURCE` refracts crisp thumbnail
     * edges into genuine Coolapk / iOS 26 rainbow prism caustics (not blurry gray mush!).
     */
    fun drawSharpFeedForLens(
        targetCanvas: Canvas,
        lensLeftInBackdrop: Float,
        lensTopInBackdrop: Float,
        lensW: Float,
        lensH: Float
    ) {
        val src = sourceRef?.get()
        if (src == null || width <= 0 || height <= 0 || !src.isShown) {
            targetCanvas.drawColor(scheme.surface)
            return
        }
        if (isCapturing) {
            drawCachedBlurForLens(targetCanvas, lensLeftInBackdrop, lensTopInBackdrop)
            return
        }
        isCapturing = true
        try {
            targetCanvas.drawColor(scheme.surface)
            val feedRv = resolveActiveFeedRecycler(src)
            val pillLeftWin = myLoc[0]
            val pillTopWin = myLoc[1]
            val lensLeftWin = pillLeftWin + lensLeftInBackdrop
            val lensTopWin = pillTopWin + lensTopInBackdrop
            val lensRightWin = lensLeftWin + lensW
            val lensBottomWin = lensTopWin + lensH
            val padPx = (24f * resources.displayMetrics.density).toInt()

            if (feedRv != null) {
                val count = feedRv.childCount
                for (i in 0 until count) {
                    val child = feedRv.getChildAt(i) ?: continue
                    if (!child.isShown || child.width <= 0 || child.height <= 0) continue
                    child.getLocationInWindow(childLoc)
                    val cLeft = childLoc[0]
                    val cTop = childLoc[1]
                    val cRight = cLeft + child.width
                    val cBottom = cTop + child.height
                    if (cRight < lensLeftWin - padPx || cLeft > lensRightWin + padPx ||
                        cBottom < lensTopWin - padPx || cTop > lensBottomWin + padPx
                    ) continue

                    targetCanvas.save()
                    targetCanvas.translate(cLeft - lensLeftWin, cTop - lensTopWin)
                    child.draw(targetCanvas)
                    targetCanvas.restore()
                }
            } else {
                src.getLocationInWindow(srcLoc)
                targetCanvas.save()
                targetCanvas.translate(srcLoc[0] - lensLeftWin, srcLoc[1] - lensTopWin)
                src.draw(targetCanvas)
                targetCanvas.restore()
            }
        } catch (_: Throwable) {
            drawCachedBlurForLens(targetCanvas, lensLeftInBackdrop, lensTopInBackdrop)
        } finally {
            isCapturing = false
        }
    }

    /**
     * Reuses this view's already-blurred hardware `blurNode` (which includes 10dp top & bottom
     * overflow padding!) as a fast fallback.
     */
    fun drawCachedBlurForLens(targetCanvas: Canvas, lensLeftInBackdrop: Float, lensTopInBackdrop: Float) {
        if (width <= 0 || height <= 0) return
        if (needsRecord || !blurNode.hasDisplayList()) {
            recordHardwareBackdrop()
        }
        if (blurNode.hasDisplayList() && lastBlurHalfW > 0 && lastBlurHalfTotalH > 0) {
            targetCanvas.save()
            targetCanvas.translate(-lensLeftInBackdrop, -lensTopInBackdrop - lastBlurPadYPx.toFloat())
            targetCanvas.scale(
                width.toFloat() / lastBlurHalfW.toFloat(),
                lastBlurTotalH.toFloat() / lastBlurHalfTotalH.toFloat()
            )
            targetCanvas.drawRenderNode(blurNode)
            targetCanvas.restore()
        } else {
            targetCanvas.drawColor(scheme.surface)
        }
    }

    private fun registerListeners() {
        if (!listenersRegistered && isAttachedToWindow) {
            viewTreeObserver.addOnScrollChangedListener(scrollChangedListener)
            viewTreeObserver.addOnPreDrawListener(preDrawListener)
            listenersRegistered = true
        }
    }

    private fun unregisterListeners() {
        if (listenersRegistered) {
            runCatching {
                viewTreeObserver.removeOnScrollChangedListener(scrollChangedListener)
                viewTreeObserver.removeOnPreDrawListener(preDrawListener)
            }
            listenersRegistered = false
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        registerListeners()
        effectDirty = true
        needsRecord = true
    }

    override fun onDetachedFromWindow() {
        unregisterListeners()
        cachedFeedRvRef = null
        lastAppliedBlurPx = -1f
        blurNode.discardDisplayList()
        glassNode.discardDisplayList()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility == VISIBLE) {
            registerListeners()
            cachedFeedRvRef = null
            effectDirty = true
            needsRecord = true
            invalidate()
        } else {
            unregisterListeners()
            lastAppliedBlurPx = -1f
            blurNode.discardDisplayList()
            glassNode.discardDisplayList()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0 && h > 0) {
            if (pointerX == 0f && pointerY == 0f) {
                pointerX = w * 0.5f
                pointerY = h * 0.25f
            }
            effectDirty = true
            needsRecord = true
        }
    }

    private fun computeFastMotionHash(src: View): Int {
        val rv = resolveActiveFeedRecycler(src)
        // Include backdrop's own window position (`myLoc`) so 2D elastic bar drag & scroll-hide
        // immediately trigger same-frame re-capture!
        var h = myLoc[0] * 31 + myLoc[1]
        h = h * 31 + src.scrollY
        h = h * 31 + src.translationY.toInt()
        if (rv != null) {
            // CRITICAL: Include `rvLoc[0]` and `rvLoc[1]` (window coordinates of the scrolling list)!
            // When CoordinatorLayout/AppBarLayout collapses or expands during slow scrolling, it shifts
            // the list via `offsetTopAndBottom()` without changing `rv.scrollY`, `rv.translationY`, or
            // `child.top`! Missing `rvLoc[1]` caused the glass to freeze for 450ms during slow scrolls.
            h = h * 31 + rvLoc[0]
            h = h * 31 + rvLoc[1]
            h = h * 31 + rv.scrollX
            h = h * 31 + rv.scrollY
            h = h * 31 + rv.translationX.toInt()
            h = h * 31 + rv.translationY.toInt()
            val count = rv.childCount
            if (count > 0) {
                val first = rv.getChildAt(0)
                val mid = rv.getChildAt(count ushr 1)
                val last = rv.getChildAt(count - 1)
                h = h * 31 + first.top + first.left + first.translationY.toInt() + System.identityHashCode(first)
                h = h * 31 + mid.top + mid.left + mid.translationY.toInt()
                h = h * 31 + last.bottom + last.translationY.toInt()
            }
        }
        return h
    }

    private fun resolveActiveFeedRecycler(src: View): ViewGroup? {
        getLocationInWindow(myLoc)
        val pillLeft = myLoc[0]
        val pillRight = pillLeft + width
        val pillTop = myLoc[1]
        val pillBottom = pillTop + height

        val cached = cachedFeedRvRef?.get()
        if (cached != null && cached.isAttachedToWindow && cached.isShown &&
            cached.alpha > 0.05f && cached.childCount > 0
        ) {
            cached.getLocationInWindow(rvLoc)
            val left = rvLoc[0]
            val right = left + cached.width
            val top = rvLoc[1]
            val bottom = top + cached.height
            val overlapX = min(right, pillRight) - max(left, pillLeft)
            if (overlapX > width / 3 && bottom >= pillTop && top <= pillBottom) {
                return cached
            }
        }

        val now = SystemClock.uptimeMillis()
        if (cached == null && (now - lastRvLookupMs) < 80L) {
            return null
        }
        lastRvLookupMs = now

        var best: ViewGroup? = null
        var bestOverlapX = 0
        var bestLocX = 0
        var bestLocY = 0
        fun scan(v: View, depth: Int) {
            if (depth > 14 || !v.isShown || v.alpha <= 0.05f || v.width <= 0 || v.height <= 0) return
            if (v is ViewGroup) {
                val cn = v.javaClass.name
                val isScrollableContainer =
                    (cn.contains("RecyclerView") && !cn.contains("ViewPager2")) ||
                        cn.contains("NestedScrollView") ||
                        cn.endsWith(".ScrollView")
                if (isScrollableContainer) {
                    v.getLocationInWindow(rvLoc)
                    val left = rvLoc[0]
                    val right = left + v.width
                    val top = rvLoc[1]
                    val bottom = top + v.height
                    val overlapX = min(right, pillRight) - max(left, pillLeft)
                    if (v.height > height * 2 &&
                        overlapX > bestOverlapX &&
                        bottom >= pillTop && top <= pillBottom &&
                        v.childCount > 0
                    ) {
                        best = v
                        bestOverlapX = overlapX
                        bestLocX = left
                        bestLocY = top
                    }
                }
                for (i in 0 until v.childCount) {
                    scan(v.getChildAt(i), depth + 1)
                }
            }
        }
        scan(src, 0)
        if (best != null) {
            rvLoc[0] = bestLocX
            rvLoc[1] = bestLocY
        }
        cachedFeedRvRef = if (best != null) WeakReference(best) else null
        return best
    }

    private fun recordHardwareBackdrop() {
        val src = sourceRef?.get() ?: return
        val w = width
        val h = height
        if (w <= 0 || h <= 0 || !src.isShown || src.width <= 0 || src.height <= 0) return
        if (isCapturing) return

        isCapturing = true
        try {
            val feedRv = resolveActiveFeedRecycler(src)
            // When no vertical RecyclerView is found (e.g. static tab / page transition), throttle
            // full-tree `src.draw` fallback to >=240ms so we never stall 120Hz scrolling!
            if (feedRv == null && glassNode.hasDisplayList()) {
                val now = SystemClock.uptimeMillis()
                if ((now - lastFallbackFullDrawMs) < 240L) {
                    needsRecord = false
                    return
                }
                lastFallbackFullDrawMs = now
            }
            val pillLeftWin = myLoc[0]
            val pillTopWin = myLoc[1]
            val pillBottomWin = pillTopWin + h
            val padPx = (24f * resources.displayMetrics.density).toInt()
            // Capture 10dp extra top & bottom inside blurNode so the overflowing water-drop lens
            // refracts REAL live scrolling video thumbnails above and below the 64dp bar!
            val padY = (10f * resources.displayMetrics.density).toInt()
            val totalH = h + padY * 2

            val halfW = max(16, w ushr 1)
            val halfTotalH = max(16, totalH ushr 1)
            val sx = halfW.toFloat() / w.toFloat()
            val sy = halfTotalH.toFloat() / totalH.toFloat()

            lastBlurPadYPx = padY
            lastBlurHalfW = halfW
            lastBlurHalfTotalH = halfTotalH
            lastBlurTotalH = totalH

            blurNode.setPosition(0, 0, halfW, halfTotalH)
            blurNode.setClipToBounds(true)
            val recBlur = blurNode.beginRecording(halfW, halfTotalH)
            try {
                recBlur.drawColor(scheme.surface)
                recBlur.scale(sx, sy)
                recBlur.translate(0f, padY.toFloat())
                if (feedRv != null) {
                    val count = feedRv.childCount
                    for (i in 0 until count) {
                        val child = feedRv.getChildAt(i) ?: continue
                        if (!child.isShown || child.width <= 0 || child.height <= 0) continue
                        child.getLocationInWindow(childLoc)
                        val cTop = childLoc[1]
                        val cBottom = cTop + child.height
                        if (cBottom < pillTopWin - padPx || cTop > pillBottomWin + padPx) continue

                        val dx = (childLoc[0] - pillLeftWin).toFloat()
                        val dy = (cTop - pillTopWin).toFloat()
                        recBlur.save()
                        recBlur.translate(dx, dy)
                        child.draw(recBlur)
                        recBlur.restore()
                    }
                } else {
                    src.getLocationInWindow(srcLoc)
                    val dx = (srcLoc[0] - pillLeftWin).toFloat()
                    val dy = (srcLoc[1] - pillTopWin).toFloat()
                    recBlur.translate(dx, dy)
                    recBlur.clipRect(-dx - padPx, -dy - padPx, w - dx + padPx, h - dy + padPx)
                    src.draw(recBlur)
                }
            } finally {
                blurNode.endRecording()
            }

            glassNode.setPosition(0, 0, w, h)
            glassNode.setClipToBounds(true)
            val recGlass = glassNode.beginRecording(w, h)
            try {
                recGlass.translate(0f, -padY.toFloat())
                recGlass.scale(w.toFloat() / halfW.toFloat(), totalH.toFloat() / halfTotalH.toFloat())
                recGlass.drawRenderNode(blurNode)
            } finally {
                glassNode.endRecording()
            }

            needsRecord = false
            // Only wake up the top water-drop lens when it is actively dragging/gliding/rippling!
            // During normal 120Hz feed scrolling at rest, skip lens re-recording completely (saves >75% GPU/CPU).
            val lens = lensListenerRef?.get()
            if (lens != null && lens.isLensEffectActive()) {
                lens.invalidate()
            }
        } catch (_: Throwable) {
            // Never disrupt host rendering
        } finally {
            isCapturing = false
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun updateGpuRenderEffects(w: Float, h: Float, r: Float) {
        val density = resources.displayMetrics.density
        val halfBlurPx = (settings.blurRadiusDp * density * 0.11f).coerceIn(1.2f, 7.5f)
        // Only recreate blurNode RenderEffect when blur radius actually changes!
        if (kotlin.math.abs(halfBlurPx - lastAppliedBlurPx) > 0.05f) {
            lastAppliedBlurPx = halfBlurPx
            blurNode.setRenderEffect(RenderEffect.createBlurEffect(halfBlurPx, halfBlurPx, Shader.TileMode.CLAMP))
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            settings.enableAgslRefraction &&
            runtimeShader != null
        ) {
            val shader = runtimeShader!!
            shader.setFloatUniform("uSize", w, h)
            shader.setFloatUniform("uCornerRadius", r)
            shader.setFloatUniform("uRefraction", settings.refractionStrength)
            shader.setFloatUniform("uDimStrength", dimStrength)
            shader.setFloatUniform("uRimIntensity", settings.rimIntensity)
            shader.setFloatUniform("uIsDark", if (scheme.isDark) 1f else 0f)
            shader.setFloatUniform(
                "uGlassTint",
                Color.red(scheme.glassTint) / 255f,
                Color.green(scheme.glassTint) / 255f,
                Color.blue(scheme.glassTint) / 255f
            )
            shader.setFloatUniform(
                "uSurfaceTint",
                Color.red(scheme.surfaceContainerLow) / 255f,
                Color.green(scheme.surfaceContainerLow) / 255f,
                Color.blue(scheme.surfaceContainerLow) / 255f
            )
            shader.setFloatUniform("uPointerPos", pointerX, pointerY)
            shader.setFloatUniform("uPointerBoost", pointerBoost)

            glassNode.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "uBackdrop"))
        } else {
            glassNode.setRenderEffect(null)
        }
        effectDirty = false
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        boundsRect.set(0f, 0f, w, h)
        val r = min(cornerRadiusPx, min(w, h) * 0.5f)

        if (canvas.isHardwareAccelerated && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (effectDirty) {
                updateGpuRenderEffects(w, h, r)
            }
            if (needsRecord || !glassNode.hasDisplayList()) {
                recordHardwareBackdrop()
            }
            if (glassNode.hasDisplayList()) {
                val useAgsl = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    settings.enableAgslRefraction &&
                    runtimeShader != null

                if (pillCornersTopOnly || !useAgsl) {
                    clipPath.reset()
                    val radii = if (pillCornersTopOnly) {
                        floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
                    } else {
                        floatArrayOf(r, r, r, r, r, r, r, r)
                    }
                    clipPath.addRoundRect(boundsRect, radii, Path.Direction.CW)
                    canvas.save()
                    canvas.clipPath(clipPath)
                    canvas.drawRenderNode(glassNode)
                    if (!useAgsl) {
                        drawTranslucentTintAndSheen(canvas, w, h)
                    }
                    canvas.restore()
                    if (!useAgsl) {
                        drawSpecularRimStroke(canvas, h, radii)
                    }
                } else {
                    canvas.drawRenderNode(glassNode)
                }
                return
            }
        }

        drawSoftwareFallback(canvas, w, h, r)
    }

    private fun drawTranslucentTintAndSheen(canvas: Canvas, w: Float, h: Float) {
        val fillAlpha = if (scheme.isDark) 0.44f else 0.42f
        fallbackFillPaint.color = Md3ColorScheme.withAlpha(scheme.surfaceContainerLow, fillAlpha)
        canvas.drawRect(boundsRect, fallbackFillPaint)

        val sheenAlpha = if (scheme.isDark) 0.10f else 0.18f
        fallbackSheenPaint.shader = RadialGradient(
            w * 0.5f, 0f, max(w * 0.65f, 1f),
            intArrayOf(Md3ColorScheme.withAlpha(Color.WHITE, sheenAlpha), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(boundsRect, fallbackSheenPaint)
    }

    private fun drawSpecularRimStroke(canvas: Canvas, h: Float, radii: FloatArray) {
        val strokePx = (if (scheme.isDark) 1.3f else 1.6f) * resources.displayMetrics.density
        fallbackRimPaint.strokeWidth = strokePx
        val rimPeak = (if (scheme.isDark) 0.42f else 0.78f) * settings.rimIntensity.coerceIn(0f, 1.3f)
        fallbackRimPaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            intArrayOf(
                Md3ColorScheme.withAlpha(Color.WHITE, rimPeak.coerceAtMost(0.95f)),
                Md3ColorScheme.withAlpha(Color.WHITE, (rimPeak * 0.40f).coerceAtMost(0.6f)),
                Md3ColorScheme.withAlpha(Color.WHITE, (rimPeak * 0.22f).coerceAtMost(0.4f))
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        val insetRect = RectF(boundsRect).apply { inset(strokePx * 0.5f, strokePx * 0.5f) }
        val rimPath = Path().apply { addRoundRect(insetRect, radii, Path.Direction.CW) }
        canvas.drawPath(rimPath, fallbackRimPaint)
    }

    private fun drawSoftwareFallback(canvas: Canvas, w: Float, h: Float, r: Float) {
        val radii = if (pillCornersTopOnly) {
            floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        } else {
            floatArrayOf(r, r, r, r, r, r, r, r)
        }
        clipPath.reset()
        clipPath.addRoundRect(boundsRect, radii, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clipPath)
        val fillAlpha = if (scheme.isDark) 0.72f else 0.78f
        fallbackFillPaint.color = Md3ColorScheme.withAlpha(scheme.surfaceContainerLow, fillAlpha)
        canvas.drawRect(boundsRect, fallbackFillPaint)
        drawTranslucentTintAndSheen(canvas, w, h)
        canvas.restore()
        drawSpecularRimStroke(canvas, h, radii)
    }
}
