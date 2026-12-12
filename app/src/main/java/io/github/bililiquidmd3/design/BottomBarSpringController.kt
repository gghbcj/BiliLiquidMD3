package io.github.bililiquidmd3.design

import android.os.Build
import android.view.Choreographer
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure Android Framework 120Hz 2nd-order Spring & ColorOS 17 / Coolapk Rubber-Band Physics Engine.
 *
 * Zero AndroidX dependencies, zero per-frame allocations, auto-sleeps (0 Choreographer callbacks)
 * as soon as all channels settle so 120Hz feed scrolling stays untouched.
 *
 * Drives 4 coupled physical channels for both Material Design 3 and Liquid Glass bottom bars:
 *  1. `indicatorX` : Active pill / water-drop lens horizontal center with mass inertia & fling velocity inheritance.
 *  2. `barTx/barTy`: Whole floating bar 2D elastic drag displacement (ColorOS 17 Aurora-style pull & bounce back).
 *  3. `stretch`    : Velocity-driven squash-and-stretch deformation (0..0.16) for jelly feel.
 *  4. `lensPop`    : Smooth water-drop swell / pill expansion factor (0..1.10) with mid-flight tap swell pulse.
 */
class BottomBarSpringController(
    private val tabHost: FrameLayout
) : Choreographer.FrameCallback {

    private class Spring1D(
        var value: Float = 0f,
        var velocity: Float = 0f,
        var target: Float = 0f,
        var stiffness: Float = 430f,
        var dampingRatio: Float = 0.68f,
        val posEps: Float = 0.25f,
        val velEps: Float = 4f
    ) {
        fun snap(v: Float) {
            value = v
            target = v
            velocity = 0f
        }

        fun isSettled(): Boolean =
            abs(value - target) <= posEps && abs(velocity) <= velEps

        fun step(dtTotal: Float) {
            if (isSettled()) {
                value = target
                velocity = 0f
                return
            }
            var remaining = dtTotal
            val omega = sqrt(stiffness)
            val damping = 2f * dampingRatio * omega
            while (remaining > 0f) {
                val dt = min(remaining, MAX_SUB_DT)
                val force = -stiffness * (value - target) - damping * velocity
                velocity += force * dt
                value += velocity * dt
                remaining -= dt
            }
            if (isSettled()) {
                value = target
                velocity = 0f
            }
        }
    }

    // Channel 1: indicator center X inside tabHost
    private val indicatorX = Spring1D(stiffness = SETTLE_STIFFNESS, dampingRatio = SETTLE_DAMPING, posEps = 0.25f, velEps = 4f)
    // Channel 2: whole floating bar 2D rubber-band offset (ColorOS 17 elastic drag)
    private val barTx = Spring1D(stiffness = BAR_RETURN_STIFFNESS, dampingRatio = BAR_RETURN_DAMPING, posEps = 0.2f, velEps = 3f)
    private val barTy = Spring1D(stiffness = BAR_RETURN_STIFFNESS, dampingRatio = BAR_RETURN_DAMPING, posEps = 0.2f, velEps = 3f)
    // Channel 3: velocity squash-and-stretch (0..0.16)
    private val stretch = Spring1D(stiffness = 320f, dampingRatio = 0.78f, posEps = 0.002f, velEps = 0.04f)
    // Channel 4: water-drop pop / MD3 active pill expansion (0..1)
    private val lensPop = Spring1D(stiffness = 380f, dampingRatio = 0.72f, posEps = 0.004f, velEps = 0.05f)

    private var isRunning = false
    private var lastFrameNanos = 0L
    private var isDragging = false
    private var tapSwellActive = false
    private var tapStartX = 0f
    private var tapTargetX = 0f

    // Current rendering mode & targets (updated on each bind/drag/tap)
    private var isMd3Mode = false
    private var isFloatingBar = true
    private var activePill: View? = null
    private var lensView: LiquidGlassLensView? = null
    private var backdropView: LiquidGlassBackdropView? = null
    private var activeTabTargetX: Float = -1f
    private var barMinimizedCheck: (() -> Boolean)? = null

    fun bindTargets(
        isMd3: Boolean,
        isFloating: Boolean,
        pill: View?,
        lens: LiquidGlassLensView?,
        backdrop: LiquidGlassBackdropView?,
        isMinimizedProvider: () -> Boolean
    ) {
        isMd3Mode = isMd3
        isFloatingBar = isFloating
        activePill = pill
        lensView = lens
        backdropView = backdrop
        barMinimizedCheck = isMinimizedProvider
    }

    fun isCurrentlyDragging(): Boolean = isDragging

    fun getIndicatorCenterX(): Float = indicatorX.value

    fun getTargetX(): Float = activeTabTargetX

    fun isAnimatingTo(targetX: Float): Boolean =
        isRunning && !isDragging && abs(activeTabTargetX - targetX) < 4f

    fun snapTo(centerX: Float) {
        isDragging = false
        tapSwellActive = false
        activeTabTargetX = centerX
        indicatorX.snap(centerX)
        barTx.snap(0f)
        barTy.snap(0f)
        stretch.snap(0f)
        lensPop.snap(0f)
        stopLoop()
        applyCurrentState(markBackdropDirty = false)
    }

    fun startDrag(
        initialCenterX: Float,
        currentCenterX: Float? = null
    ) {
        isDragging = true
        tapSwellActive = false
        activeTabTargetX = initialCenterX

        // Seamless mid-flight interruption: inherit existing position & velocity if already initialized
        if (currentCenterX != null && indicatorX.value <= 1f) {
            indicatorX.snap(currentCenterX)
        }
        indicatorX.stiffness = DRAG_FOLLOW_STIFFNESS
        indicatorX.dampingRatio = DRAG_FOLLOW_DAMPING
        indicatorX.target = initialCenterX

        barTx.stiffness = BAR_DRAG_STIFFNESS
        barTx.dampingRatio = BAR_DRAG_DAMPING
        barTy.stiffness = BAR_DRAG_STIFFNESS
        barTy.dampingRatio = BAR_DRAG_DAMPING

        lensPop.stiffness = 440f
        lensPop.dampingRatio = 0.72f
        lensPop.target = 1f

        ensureRunning()
    }

    fun updateDragTargets(
        targetIndicatorCenterX: Float,
        targetBarTx: Float,
        targetBarTy: Float
    ) {
        if (!isDragging) return
        activeTabTargetX = targetIndicatorCenterX
        indicatorX.target = targetIndicatorCenterX
        if (isFloatingBar) {
            barTx.target = targetBarTx
            barTy.target = targetBarTy
        } else {
            barTx.target = 0f
            barTy.target = 0f
        }
        ensureRunning()
    }

    fun releaseTo(
        targetCenterX: Float,
        flingVelocityPxPerSec: Float
    ) {
        isDragging = false
        tapSwellActive = false
        activeTabTargetX = targetCenterX

        // Inherit real finger release velocity (clamped to avoid extreme wild overshoot)
        val density = tabHost.resources.displayMetrics.density
        val maxVel = 3600f * density
        val inheritedVx = flingVelocityPxPerSec.coerceIn(-maxVel, maxVel)
        // Blend with existing spring velocity for continuity
        indicatorX.velocity = (indicatorX.velocity * 0.35f + inheritedVx * 0.65f).coerceIn(-maxVel, maxVel)
        indicatorX.stiffness = SETTLE_STIFFNESS
        indicatorX.dampingRatio = SETTLE_DAMPING
        indicatorX.target = targetCenterX

        // Crisp Aurora / Coolapk elastic bounce-back for the whole floating bar
        barTx.stiffness = BAR_RETURN_STIFFNESS
        barTx.dampingRatio = BAR_RETURN_DAMPING
        barTx.target = 0f
        barTy.stiffness = BAR_RETURN_STIFFNESS
        barTy.dampingRatio = BAR_RETURN_DAMPING
        barTy.target = 0f

        lensPop.stiffness = 290f
        lensPop.dampingRatio = 0.78f
        lensPop.target = 0f

        ensureRunning()
    }

    fun animateTapTo(
        startCenterX: Float,
        targetCenterX: Float
    ) {
        if (isDragging) return
        if (indicatorX.value <= 1f) {
            indicatorX.snap(startCenterX)
        }
        activeTabTargetX = targetCenterX
        tapStartX = indicatorX.value
        tapTargetX = targetCenterX
        tapSwellActive = abs(targetCenterX - tapStartX) > 2f

        indicatorX.stiffness = TAP_STIFFNESS
        indicatorX.dampingRatio = TAP_DAMPING
        indicatorX.target = targetCenterX

        barTx.stiffness = BAR_RETURN_STIFFNESS
        barTx.dampingRatio = BAR_RETURN_DAMPING
        barTx.target = 0f
        barTy.stiffness = BAR_RETURN_STIFFNESS
        barTy.dampingRatio = BAR_RETURN_DAMPING
        barTy.target = 0f

        if (tapSwellActive) {
            lensPop.stiffness = 400f
            lensPop.dampingRatio = 0.76f
            lensPop.target = 0.88f
        }

        ensureRunning()
    }

    fun cancelAll() {
        isDragging = false
        tapSwellActive = false
        stopLoop()
    }

    private fun ensureRunning() {
        if (!isRunning && tabHost.isAttachedToWindow) {
            isRunning = true
            lastFrameNanos = 0L
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun stopLoop() {
        if (isRunning) {
            isRunning = false
            Choreographer.getInstance().removeFrameCallback(this)
        }
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!isRunning || !tabHost.isAttachedToWindow) {
            stopLoop()
            return
        }
        val dt = if (lastFrameNanos == 0L) {
            1f / 120f
        } else {
            ((frameTimeNanos - lastFrameNanos) * 1e-9f).coerceIn(1f / 240f, 1f / 24f)
        }
        lastFrameNanos = frameTimeNanos

        indicatorX.step(dt)
        barTx.step(dt)
        barTy.step(dt)

        // Velocity-driven squash-and-stretch target (proportional to real physical speed!)
        val density = tabHost.resources.displayMetrics.density
        val speedNorm = (abs(indicatorX.velocity) / (1550f * density)).coerceIn(0f, 1f)
        stretch.target = speedNorm * 0.155f
        stretch.step(dt)

        // Mid-flight bell-curve swell for tap-to-switch: pops up into water-drop / jelly pill mid-flight,
        // then smoothly eases back to 0 as the indicator approaches the destination tab.
        if (tapSwellActive) {
            val totalDist = abs(tapTargetX - tapStartX).coerceAtLeast(1f)
            val remain = abs(tapTargetX - indicatorX.value)
            val progress = (1f - remain / totalDist).coerceIn(0f, 1f)
            if (progress > 0.52f) {
                lensPop.stiffness = 280f
                lensPop.dampingRatio = 0.82f
                lensPop.target = 0f
                if (progress > 0.96f && indicatorX.isSettled()) {
                    tapSwellActive = false
                }
            }
        }
        lensPop.step(dt)

        applyCurrentState(markBackdropDirty = true)

        val allSettled = !isDragging &&
            !tapSwellActive &&
            indicatorX.isSettled() &&
            barTx.isSettled() &&
            barTy.isSettled() &&
            stretch.isSettled() &&
            lensPop.isSettled()

        if (allSettled) {
            // Ensure final exact rest values
            indicatorX.snap(indicatorX.target)
            barTx.snap(0f)
            barTy.snap(0f)
            stretch.snap(0f)
            lensPop.snap(0f)
            applyCurrentState(markBackdropDirty = false)
            stopLoop()
        } else {
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private fun applyCurrentState(markBackdropDirty: Boolean) {
        val density = tabHost.resources.displayMetrics.density
        val hostW = tabHost.width.toFloat()
        val hostH = tabHost.height.toFloat()
        if (hostW <= 0f || hostH <= 0f) return

        val isMin = barMinimizedCheck?.invoke() == true

        // 1. Apply 2D elastic displacement to floating TabHost (ColorOS 17 Aurora drag)
        if (isFloatingBar && !isMin) {
            tabHost.translationX = barTx.value
            tabHost.translationY = barTy.value
            if (isMd3Mode) {
                // Safe subtle jelly scale on pure MD3 Floating capsule (zero RenderNode risk!)
                val pullX = (abs(barTx.value) / (12f * density)).coerceIn(0f, 1f)
                val pullY = (abs(barTy.value) / (18f * density)).coerceIn(0f, 1f)
                val sx = 1f + pullX * 0.022f - pullY * 0.012f
                val sy = 1f + pullY * 0.024f - pullX * 0.010f
                tabHost.scaleX = sx
                tabHost.scaleY = sy
            } else {
                // Keep Liquid Glass TabHost scale strictly 1.0f for 100% crash-free GPU RenderNode
                tabHost.scaleX = 1f
                tabHost.scaleY = 1f
            }
        } else if (!isFloatingBar) {
            tabHost.translationX = 0f
            tabHost.scaleX = 1f
            tabHost.scaleY = 1f
        }

        // 2. Apply indicator position + velocity squash-and-stretch
        val pop = lensPop.value.coerceIn(0f, 1.12f)
        val st = stretch.value.coerceIn(0f, 0.16f)

        if (isMd3Mode) {
            val pill = activePill ?: return
            val pillW = pill.width.toFloat().takeIf { it > 0f } ?: (pill.layoutParams?.width?.toFloat() ?: return)
            val pad = (if (isFloatingBar) 6f else 4f) * density
            val clampedLeft = (indicatorX.value - pillW * 0.5f)
                .coerceIn(pad, (hostW - pillW - pad).coerceAtLeast(pad))
            pill.translationX = clampedLeft
            // Crisp MD3 Tonal pill jelly squash-and-stretch (pure MD3 aesthetic, zero glass)
            val sx = 1f + pop * 0.075f + st * 0.95f
            val sy = 1f + pop * 0.040f - st * 0.42f
            pill.scaleX = sx
            pill.scaleY = sy
            if (pill.visibility != View.VISIBLE) {
                pill.visibility = View.VISIBLE
            }
        } else {
            val lens = lensView ?: return
            lens.setDragProgressImmediate(pop)
            lens.setVelocityStretch(st)
            val halfW = lens.getCurrentHalfWidth() + 2f * density
            val safeCenterX = indicatorX.value.coerceIn(halfW, (hostW - halfW).coerceAtLeast(halfW))
            val centerY = hostH * 0.5f
            lens.setLensCenter(safeCenterX, centerY)
            if (lens.visibility != View.VISIBLE) {
                lens.visibility = View.VISIBLE
            }
            if (markBackdropDirty) {
                backdropView?.setActiveFocalPoint(safeCenterX, centerY, boost = 0.85f + pop * 0.15f)
                backdropView?.markDirty()
            }
        }
    }

    companion object {
        private const val MAX_SUB_DT = 1f / 240f

        // Coolapk / ColorOS 17 Aurora tuning: crisp, snappy, lively jelly rebound without wobble
        private const val DRAG_FOLLOW_STIFFNESS = 640f
        private const val DRAG_FOLLOW_DAMPING = 0.84f

        private const val SETTLE_STIFFNESS = 440f
        private const val SETTLE_DAMPING = 0.67f

        private const val TAP_STIFFNESS = 410f
        private const val TAP_DAMPING = 0.70f

        private const val BAR_DRAG_STIFFNESS = 520f
        private const val BAR_DRAG_DAMPING = 0.86f

        private const val BAR_RETURN_STIFFNESS = 360f
        private const val BAR_RETURN_DAMPING = 0.62f

        /**
         * Classic iOS / ColorOS nonlinear rubber-band curve:
         * Smoothly resists overscroll and asymptotically approaches `maxDisp`.
         */
        fun rubberBand(overshoot: Float, maxDisp: Float, coeff: Float = 0.55f): Float {
            if (overshoot == 0f || maxDisp <= 0f) return 0f
            val sign = if (overshoot > 0f) 1f else -1f
            val d = abs(overshoot)
            return sign * ((d * coeff * maxDisp) / (maxDisp + coeff * d))
        }

        /**
         * Crisp lightweight haptic tick when sliding across tabs.
         */
        fun performTabTickHaptic(view: View) {
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
            } else {
                HapticFeedbackConstants.CLOCK_TICK
            }
            view.performHapticFeedback(code)
        }

        /**
         * Subtle boundary bump haptic when pulling into the left/right rubber-band overscroll zone.
         */
        fun performEdgeBumpHaptic(view: View) {
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                HapticFeedbackConstants.GESTURE_START
            } else {
                HapticFeedbackConstants.CLOCK_TICK
            }
            view.performHapticFeedback(code)
        }
    }
}
