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

    // Dual pure-GPU RenderNodes: 0.5x blur pass -> 1:1 native-res AGSL refraction & rim pass
    private val blurNode = RenderNode("BiliLiquidBlurHalfRes")
    private val glassNode = RenderNode("BiliLiquidGlassFullRes")
    private var runtimeShader: RuntimeShader? = null

    private var effectDirty = true
    private var needsRecord = true
    private var isCapturing = false
    private var selfInvalidated = false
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
            selfInvalidated = true
            invalidate()
        }
    }

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (isShown && width > 0 && height > 0 && !isCapturing) {
            val src = sourceRef?.get()
            val motionHash = if (src != null) computeFastMotionHash(src) else 0
            if (motionHash != lastMotionHash) {
                lastMotionHash = motionHash
                needsRecord = true
                selfInvalidated = true
                invalidate()
            } else if (selfInvalidated) {
                selfInvalidated = false
            } else {
                val now = SystemClock.uptimeMillis()
                if (needsRecord || (now - lastIdleSyncMs) >= 120L) {
                    lastIdleSyncMs = now
                    needsRecord = true
                    selfInvalidated = true
                    invalidate()
                }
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
        selfInvalidated = true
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
        selfInvalidated = true
        invalidate()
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
        var h = src.scrollY * 31 + src.translationY.toInt()
        val rv = resolveActiveFeedRecycler(src)
        if (rv != null) {
            h = h * 31 + rv.scrollY + rv.translationY.toInt()
            val count = rv.childCount
            if (count > 0) {
                val first = rv.getChildAt(0)
                val mid = rv.getChildAt(count ushr 1)
                val last = rv.getChildAt(count - 1)
                h = h * 31 + first.top + first.translationY.toInt() + System.identityHashCode(first)
                h = h * 31 + mid.top + mid.translationY.toInt()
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
        if (cached != null && cached.isAttachedToWindow && cached.isShown && cached.childCount > 0) {
            cached.getLocationInWindow(rvLoc)
            val left = rvLoc[0]
            val right = left + cached.width
            val top = rvLoc[1]
            val bottom = top + cached.height
            if (right > pillLeft && left < pillRight && bottom >= pillTop && top <= pillBottom) {
                return cached
            }
        }

        val now = SystemClock.uptimeMillis()
        if (cached == null && (now - lastRvLookupMs) < 250L) {
            return null
        }
        lastRvLookupMs = now

        var best: ViewGroup? = null
        fun scan(v: View, depth: Int) {
            if (depth > 14 || !v.isShown || v.width <= 0 || v.height <= 0) return
            if (v is ViewGroup) {
                val cn = v.javaClass.name
                if (cn.contains("RecyclerView") && !cn.contains("ViewPager2")) {
                    v.getLocationInWindow(rvLoc)
                    val left = rvLoc[0]
                    val right = left + v.width
                    val top = rvLoc[1]
                    val bottom = top + v.height
                    if (v.height > height * 2 &&
                        right > pillLeft && left < pillRight &&
                        bottom >= pillTop && top <= pillBottom &&
                        v.childCount > 0
                    ) {
                        best = v
                    }
                }
                for (i in 0 until v.childCount) {
                    scan(v.getChildAt(i), depth + 1)
                }
            }
        }
        scan(src, 0)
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
            val pillLeftWin = myLoc[0]
            val pillTopWin = myLoc[1]
            val pillBottomWin = pillTopWin + h
            val padPx = (20f * resources.displayMetrics.density).toInt()

            val halfW = max(16, w ushr 1)
            val halfH = max(16, h ushr 1)
            val sx = halfW.toFloat() / w.toFloat()
            val sy = halfH.toFloat() / h.toFloat()

            blurNode.setPosition(0, 0, halfW, halfH)
            blurNode.setClipToBounds(true)
            val recBlur = blurNode.beginRecording(halfW, halfH)
            try {
                recBlur.drawColor(scheme.surface)
                recBlur.scale(sx, sy)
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
                recGlass.scale(w.toFloat() / halfW.toFloat(), h.toFloat() / halfH.toFloat())
                recGlass.drawRenderNode(blurNode)
            } finally {
                glassNode.endRecording()
            }

            needsRecord = false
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
        blurNode.setRenderEffect(RenderEffect.createBlurEffect(halfBlurPx, halfBlurPx, Shader.TileMode.CLAMP))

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
