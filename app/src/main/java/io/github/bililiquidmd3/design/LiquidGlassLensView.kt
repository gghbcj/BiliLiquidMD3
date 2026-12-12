package io.github.bililiquidmd3.design

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.annotation.RequiresApi
import io.github.bililiquidmd3.config.ModuleSettings
import java.lang.ref.WeakReference
import kotlin.math.max
import kotlin.math.min

/**
 * v2.6.0 iOS 26 / Coolapk Floating Magnifying Water-Drop Lens Overlay:
 *
 * Sits ABOVE the TabHost icon container (`clipChildren = false`) so the sliding water-drop lens:
 * 1. Physically overflows above and below the 64dp bottom bar when pressed/dragged (+6dp top & bottom).
 * 2. Captures BOTH the already-blurred scrolling feed backdrop (including the 6dp overflow bands!)
 *    AND the Tab icons/labels tinted in `scheme.primary` via a zero-invalidation GPU `saveLayer`
 *    with `PorterDuffColorFilter(SRC_IN)`.
 * 3. Runs `LiquidGlassShader.LENS_AGSL_SOURCE` at 1:1 native display resolution:
 *    - Interior convex droplet magnification (1.03x rest -> 1.09x dragging)
 *    - Steep curved lip refraction + unmistakable RGB prism chromatic dispersion (`1.16 / 1.00 / 0.82`)
 *    - Concentric caustic ripple wave on tap / snap
 *    - Gyroscope-reactive double specular rim
 * 4. Performs ZERO `requestLayout()` calls during 120Hz sliding & expansion!
 */
class LiquidGlassLensView(context: Context) : View(context) {

    private var backdropRef: WeakReference<LiquidGlassBackdropView>? = null
    private var tabContainerRef: WeakReference<ViewGroup>? = null

    private var settings: ModuleSettings = ModuleSettings()
    private var scheme: Md3ColorScheme = Md3ColorScheme.resolve(context, settings)

    private val lensNode = RenderNode("BiliLiquidWaterDropLens")
    private var lensShader: RuntimeShader? = null

    private val accentLayerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barVeilPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fallbackRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val clipPath = Path()
    private val drawRect = RectF()

    // Base rest dimensions (updated only when tab width changes)
    private var restWidthPx: Float = 76f * resources.displayMetrics.density
    private var restHeightPx: Float = 52f * resources.displayMetrics.density
    private var barHeightPx: Float = 64f * resources.displayMetrics.density

    // Animated physical states (zero layout passes!)
    private var dragProgress: Float = 0f // 0 = rest, 1 = popped overflowing water-drop
    private var velocityStretch: Float = 0f // 0..0.16 horizontal stretch during fast slide
    private var rippleProgress: Float = 0f
    private var rippleCenterXInHost: Float = 0f
    private var rippleCenterYInHost: Float = 0f

    fun isLensEffectActive(): Boolean =
        dragProgress > 0.01f ||
            velocityStretch > 0.005f ||
            (rippleProgress > 0.001f && rippleProgress < 0.999f)

    private var dragAnimator: ValueAnimator? = null
    private var rippleAnimator: ValueAnimator? = null
    private var isRenderingLens = false

    init {
        setWillNotDraw(false)
        isClickable = false
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            lensShader = runCatching { LiquidGlassShader.createLens() }.getOrNull()
        }
        updatePaints()
    }

    fun bindHostLayers(backdrop: LiquidGlassBackdropView, tabContainer: ViewGroup?) {
        backdropRef = WeakReference(backdrop)
        tabContainerRef = if (tabContainer != null) WeakReference(tabContainer) else null
        invalidate()
    }

    fun updateStyle(newScheme: Md3ColorScheme, newSettings: ModuleSettings) {
        scheme = newScheme
        settings = newSettings
        updatePaints()
        invalidate()
    }

    private fun updatePaints() {
        accentLayerPaint.colorFilter = PorterDuffColorFilter(scheme.primary, PorterDuff.Mode.SRC_IN)
        barVeilPaint.color = if (scheme.isDark) {
            Md3ColorScheme.withAlpha(scheme.surfaceContainerLow, 0.22f)
        } else {
            Color.argb(122, 255, 255, 255)
        }
    }

    fun setRestDimensions(restW: Float, restH: Float, hostBarH: Float) {
        restWidthPx = restW.coerceAtLeast(56f * resources.displayMetrics.density)
        restHeightPx = restH.coerceAtLeast(44f * resources.displayMetrics.density)
        barHeightPx = hostBarH.coerceAtLeast(56f * resources.displayMetrics.density)
        invalidate()
    }

    fun setLensCenter(centerXInHost: Float, centerYInHost: Float) {
        val w = width.toFloat().takeIf { it > 0f } ?: (layoutParams?.width?.toFloat() ?: return)
        val h = height.toFloat().takeIf { it > 0f } ?: (layoutParams?.height?.toFloat() ?: return)
        translationX = centerXInHost - w * 0.5f
        translationY = centerYInHost - h * 0.5f
        invalidate()
    }

    fun getLensCenterX(): Float {
        val w = width.toFloat().takeIf { it > 0f } ?: (layoutParams?.width?.toFloat() ?: 0f)
        return translationX + w * 0.5f
    }

    fun setVelocityStretch(stretch: Float) {
        val clamped = stretch.coerceIn(0f, 0.16f)
        if (kotlin.math.abs(clamped - velocityStretch) > 0.002f) {
            velocityStretch = clamped
            invalidate()
        }
    }

    fun getCurrentHalfWidth(): Float {
        val density = resources.displayMetrics.density
        val dpProgress = dragProgress.coerceIn(0f, 1.12f)
        val vw = width.toFloat().takeIf { it > 0f } ?: (layoutParams?.width?.toFloat() ?: (120f * density))
        val curW = (restWidthPx * (1f + 0.14f * dpProgress + velocityStretch)).coerceIn(48f * density, vw)
        return curW * 0.5f
    }

    fun setDragProgressImmediate(progress: Float) {
        dragAnimator?.cancel()
        dragProgress = progress.coerceIn(0f, 1.15f)
        invalidate()
    }

    fun setDragActive(active: Boolean, animate: Boolean = true) {
        val target = if (active) 1f else 0f
        if (!animate) {
            dragAnimator?.cancel()
            dragProgress = target
            if (!active) velocityStretch = 0f
            invalidate()
            return
        }
        dragAnimator?.cancel()
        dragAnimator = ValueAnimator.ofFloat(dragProgress, target).apply {
            duration = if (active) 170L else 250L
            interpolator = if (active) OvershootInterpolator(1.22f) else OvershootInterpolator(1.08f)
            addUpdateListener { anim ->
                dragProgress = (anim.animatedValue as Float).coerceIn(0f, 1.15f)
                if (!active) {
                    velocityStretch *= 0.82f
                }
                invalidate()
            }
            start()
        }
    }

    fun triggerRipple(centerXInHost: Float, centerYInHost: Float) {
        rippleCenterXInHost = centerXInHost
        rippleCenterYInHost = centerYInHost
        rippleAnimator?.cancel()
        rippleAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                rippleProgress = anim.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    override fun onDetachedFromWindow() {
        dragAnimator?.cancel()
        rippleAnimator?.cancel()
        lensNode.discardDisplayList()
        super.onDetachedFromWindow()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        if (visibility != VISIBLE) {
            lensNode.discardDisplayList()
        } else {
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        if (isRenderingLens) return
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f) return

        val density = resources.displayMetrics.density
        val dpProgress = dragProgress.coerceIn(0f, 1.12f)
        // Popped droplet expands smoothly both horizontally (+14% + velocity stretch) and vertically
        // (+22dp -> overflows 6dp above and 6dp below the 64dp bar!) with subtle volume-preserving squash.
        val curW = (restWidthPx * (1f + 0.14f * dpProgress + velocityStretch)).coerceIn(48f * density, vw)
        val squashY = restHeightPx * velocityStretch * 0.28f
        val curH = (restHeightPx + 22f * density * dpProgress - squashY).coerceIn(40f * density, vh)
        val insetX = (vw - curW) * 0.5f
        val insetY = (vh - curH) * 0.5f
        val radius = min(curW, curH) * 0.5f

        val lensLeftInHost = translationX + insetX
        val lensTopInHost = translationY + insetY

        val backdrop = backdropRef?.get()
        val tabContainer = tabContainerRef?.get()

        // Smooth cross-fade factor between colorless resting crystal pill (0) and full AGSL water-drop (1)
        // Eliminates any 1-frame snap/flash when entering or exiting drag/tap animations!
        val dragBlend = ((dragProgress - 0.01f) / 0.34f).coerceIn(0f, 1f)
        val rippleBlend = if (rippleProgress > 0.001f && rippleProgress < 0.999f) {
            kotlin.math.sin(rippleProgress * Math.PI).toFloat() * 0.70f
        } else {
            0f
        }
        val lensBlend = max(dragBlend, rippleBlend).coerceIn(0f, 1f)

        // Performance fast-path: when resting (normal 120Hz feed scrolling with finger off the bar),
        // draw the crisp zero-saveLayer, zero-RenderNode colorless crystal pill directly on Canvas!
        if (lensBlend <= 0.005f) {
            drawRestingGlassPill(canvas, insetX, insetY, curW, curH, radius, alphaScale = 1f)
            return
        }

        // During transition (0 < lensBlend < 1), draw fading resting pill underneath for seamless morph
        if (lensBlend < 0.995f) {
            drawRestingGlassPill(canvas, insetX, insetY, curW, curH, radius, alphaScale = 1f - lensBlend)
        }

        if (canvas.isHardwareAccelerated &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            settings.enableAgslRefraction &&
            lensShader != null &&
            backdrop != null
        ) {
            isRenderingLens = true
            try {
                drawHardwareAgslLens(
                    canvas = canvas,
                    backdrop = backdrop,
                    tabContainer = tabContainer,
                    insetX = insetX,
                    insetY = insetY,
                    curW = curW,
                    curH = curH,
                    radius = radius,
                    lensLeftInHost = lensLeftInHost,
                    lensTopInHost = lensTopInHost,
                    lensAlpha = lensBlend
                )
                return
            } catch (_: Throwable) {
                // Fall through to crisp translucent droplet fallback
            } finally {
                isRenderingLens = false
            }
        }

        drawFallbackLens(canvas, insetX, insetY, curW, curH, radius)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun drawHardwareAgslLens(
        canvas: Canvas,
        backdrop: LiquidGlassBackdropView,
        tabContainer: ViewGroup?,
        insetX: Float,
        insetY: Float,
        curW: Float,
        curH: Float,
        radius: Float,
        lensLeftInHost: Float,
        lensTopInHost: Float,
        lensAlpha: Float
    ) {
        val iw = max(2, curW.toInt())
        val ih = max(2, curH.toInt())
        lensNode.setPosition(0, 0, iw, ih)
        lensNode.setClipToBounds(true)

        val rec = lensNode.beginRecording(iw, ih)
        try {
            // 1. Draw the SHARP 1:1 scrolling feed cards inside the water-drop lens!
            val dpClamped = dragProgress.coerceIn(0f, 1.1f)
            if (dpClamped > 0.05f) {
                backdrop.drawSharpFeedForLens(rec, lensLeftInHost, lensTopInHost, curW, curH)
            } else {
                backdrop.drawCachedBlurForLens(rec, lensLeftInHost, lensTopInHost)
            }

            // 2. Keep the water-drop crystal clear & colorless throughout the entire transition (never milky white!)
            val veilAlpha = if (scheme.isDark) {
                ((0.12f - 0.06f * dpClamped).coerceIn(0.04f, 0.14f) * 255f).toInt()
            } else {
                ((0.16f - 0.08f * dpClamped).coerceIn(0.06f, 0.18f) * 255f).toInt()
            }
            barVeilPaint.color = if (scheme.isDark) {
                Color.argb(veilAlpha, Color.red(scheme.surfaceContainerLow), Color.green(scheme.surfaceContainerLow), Color.blue(scheme.surfaceContainerLow))
            } else {
                Color.argb(veilAlpha, 255, 255, 255)
            }
            val barTopInLens = -lensTopInHost
            val barBottomInLens = barHeightPx - lensTopInHost
            rec.drawRect(0f, max(0f, barTopInLens), curW, min(curH, barBottomInLens), barVeilPaint)

            // 3. Draw Tab icons & labels inside the lens tinted with scheme.primary via GPU saveLayer
            if (tabContainer != null && tabContainer.isShown && tabContainer.width > 0 && tabContainer.height > 0) {
                val layerCount = rec.saveLayer(0f, 0f, curW, curH, accentLayerPaint)
                try {
                    rec.translate(tabContainer.left - lensLeftInHost, tabContainer.top - lensTopInHost)
                    tabContainer.draw(rec)
                } finally {
                    rec.restoreToCount(layerCount)
                }
            }
        } finally {
            lensNode.endRecording()
        }

        val shader = lensShader!!
        val dpClamped = dragProgress.coerceIn(0f, 1.1f)
        val magnify = (0.03f + 0.08f * dpClamped) * settings.refractionStrength.coerceIn(0.45f, 1.35f)
        val dispersion = (0.25f + 0.85f * dpClamped) * settings.refractionStrength.coerceIn(0.45f, 1.35f)

        shader.setFloatUniform("uSize", iw.toFloat(), ih.toFloat())
        shader.setFloatUniform("uCornerRadius", radius)
        shader.setFloatUniform("uMagnify", magnify)
        shader.setFloatUniform("uDispersion", dispersion)
        shader.setFloatUniform("uRimIntensity", settings.rimIntensity)
        shader.setFloatUniform("uIsDark", if (scheme.isDark) 1f else 0f)
        shader.setFloatUniform("uRippleProgress", rippleProgress)
        shader.setFloatUniform(
            "uRippleCenter",
            (rippleCenterXInHost - lensLeftInHost).coerceIn(0f, iw.toFloat()),
            (rippleCenterYInHost - lensTopInHost).coerceIn(0f, ih.toFloat())
        )
        shader.setFloatUniform("uLensAlpha", lensAlpha)

        lensNode.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "uLensContent"))

        canvas.save()
        canvas.translate(insetX, insetY)
        canvas.drawRenderNode(lensNode)
        canvas.restore()
    }

    /**
     * Sculpted resting crystal-dome active indicator drawn directly on hardware Canvas
     * (0 RenderNode, 0 saveLayer, 0 RenderEffect allocations -> 120Hz locked during scrolling!).
     * Renders a subtle lifted contour hairline + 3-stop crystal dome gradient + dual-arc specular rim.
     */
    private fun drawRestingGlassPill(
        canvas: Canvas,
        insetX: Float,
        insetY: Float,
        curW: Float,
        curH: Float,
        radius: Float,
        alphaScale: Float = 1f
    ) {
        val aScale = alphaScale.coerceIn(0f, 1f)
        if (aScale <= 0.005f) return
        val density = resources.displayMetrics.density
        val sc = { v: Int -> (v * aScale).toInt().coerceIn(0, 255) }

        // 1. Subtle outer contour halo so the colorless crystal capsule visibly sits lifted inside the glass trough
        drawRect.set(insetX, insetY + 0.6f * density, insetX + curW, insetY + curH + 0.6f * density)
        fallbackRimPaint.shader = null
        fallbackRimPaint.strokeWidth = 1.0f * density
        fallbackRimPaint.color = if (scheme.isDark) Color.argb(sc(54), 0, 0, 0) else Color.argb(sc(22), 15, 23, 42)
        canvas.drawRoundRect(drawRect, radius, radius, fallbackRimPaint)

        // 2. Pure colorless crystal dome gradient fill (100% neutral transparent glass, zero accent tint!)
        drawRect.set(insetX, insetY, insetX + curW, insetY + curH)
        clipPath.reset()
        clipPath.addRoundRect(drawRect, radius, radius, Path.Direction.CW)
        fallbackFillPaint.shader = LinearGradient(
            insetX, insetY, insetX, insetY + curH,
            if (scheme.isDark) {
                intArrayOf(
                    Color.argb(sc(54), 255, 255, 255),
                    Color.argb(sc(14), 255, 255, 255),
                    Color.argb(sc(34), 255, 255, 255)
                )
            } else {
                intArrayOf(
                    Color.argb(sc(132), 255, 255, 255),
                    Color.argb(sc(26), 255, 255, 255),
                    Color.argb(sc(92), 255, 255, 255)
                )
            },
            floatArrayOf(0f, 0.50f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(clipPath, fallbackFillPaint)
        fallbackFillPaint.shader = null

        // 3. Crisp dual-arc white specular rim stroke (bright top lip + airy sides + bottom internal reflection)
        val strokePx = 1.45f * density
        fallbackRimPaint.strokeWidth = strokePx
        fallbackRimPaint.shader = LinearGradient(
            insetX, insetY, insetX, insetY + curH,
            intArrayOf(
                Color.argb(sc(if (scheme.isDark) 175 else 248), 255, 255, 255),
                Color.argb(sc(if (scheme.isDark) 52 else 98), 255, 255, 255),
                Color.argb(sc(if (scheme.isDark) 118 else 198), 255, 255, 255)
            ),
            floatArrayOf(0f, 0.50f, 1f),
            Shader.TileMode.CLAMP
        )
        drawRect.inset(strokePx * 0.5f, strokePx * 0.5f)
        canvas.drawRoundRect(drawRect, radius, radius, fallbackRimPaint)
    }

    private fun drawFallbackLens(
        canvas: Canvas,
        insetX: Float,
        insetY: Float,
        curW: Float,
        curH: Float,
        radius: Float
    ) {
        drawRect.set(insetX, insetY, insetX + curW, insetY + curH)
        clipPath.reset()
        clipPath.addRoundRect(drawRect, radius, radius, Path.Direction.CW)

        fallbackFillPaint.color = if (scheme.isDark) {
            Color.argb((42 + 24 * dragProgress).toInt().coerceIn(0, 90), 255, 255, 255)
        } else {
            Color.argb((34 + 26 * dragProgress).toInt().coerceIn(0, 80), 255, 255, 255)
        }
        canvas.drawPath(clipPath, fallbackFillPaint)

        val strokePx = 1.6f * resources.displayMetrics.density
        fallbackRimPaint.strokeWidth = strokePx
        fallbackRimPaint.shader = LinearGradient(
            insetX, insetY, insetX, insetY + curH,
            intArrayOf(
                Color.argb(230, 255, 255, 255),
                Color.argb(95, 255, 255, 255),
                Color.argb(175, 255, 255, 255)
            ),
            floatArrayOf(0f, 0.5f, 1f),
            Shader.TileMode.CLAMP
        )
        drawRect.inset(strokePx * 0.5f, strokePx * 0.5f)
        canvas.drawRoundRect(drawRect, radius, radius, fallbackRimPaint)
    }
}
