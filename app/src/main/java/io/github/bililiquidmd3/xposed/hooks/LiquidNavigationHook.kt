package io.github.bililiquidmd3.xposed.hooks

import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.bililiquidmd3.config.Md3BottomBarStyle
import io.github.bililiquidmd3.config.ModuleConfig
import io.github.bililiquidmd3.design.LiquidGlassBackdropView
import io.github.bililiquidmd3.design.LiquidGlassLensView
import io.github.bililiquidmd3.design.LiquidGlassShader
import io.github.bililiquidmd3.design.Md3ColorScheme
import io.github.bililiquidmd3.xposed.BiliIdCache
import java.lang.ref.WeakReference

/**
 * Fixed Navigation & Top App Bar hook verified against bili_app_layout_tab_host.xml & bili_app_fragment_main.xml:
 *
 * TabHost internal structure in 3.20.4:
 *   - field `f` / @id/tab_background (ImageView, layout_gravity=bottom) -> MUST be GONE so it never covers Liquid Glass or MD3 pill!
 *   - field `h` / @id/bottom_tab_divider (TintView) -> MUST be GONE!
 *   - field `a` / @id/container (HORIZONTAL LinearLayout holding [首页, 关注, 我的]) -> actual tab strip!
 *   - field `d` (int) -> active tab index!
 *   - Each tab item (TintFrameLayout) -> strip background & foreground to remove gray selection rectangles!
 */
object LiquidNavigationHook {

    private const val TAG = "[BiliLiquidMD3:Nav]"
    private const val TAG_GLASS_BACKDROP = 0x5B110001
    private const val TAG_ACTIVE_PILL = 0x5B110002
    private const val TAG_INSETS_BOUND = 0x5B110003
    private const val TAG_LAYOUT_LISTENER = 0x5B110004
    private const val TAG_MD3_OPAQUE_BG = 0x5B110005
    private const val TAG_LOCK_TRANSPARENT = 0x5B110006
    private const val TAG_LOCK_GONE = 0x5B110007
    private const val TAG_LAST_SELECTED_INDEX = 0x5B110008
    private const val TAG_TAB_STRIP_CENTER_BOUND = 0x5B110009
    private const val TAG_TAB_PRESS_BOUND = 0x5B11000A
    private const val TAG_PILL_ANIMATOR = 0x5B11000B
    private const val TAG_BAR_MINIMIZED = 0x5B11000D
    private const val TAG_GLASS_LENS = 0x5B11000E
    private const val TAG_LENS_ANIMATOR = 0x5B11000F
    private const val TAG_LENS_TARGET_X = 0x5B110010

    private var scrollAccumDy = 0f

    private val activeTabHosts = mutableListOf<WeakReference<FrameLayout>>()
    private val activeAppBars = mutableListOf<WeakReference<ViewGroup>>()
    private val activeTabStrips = mutableListOf<WeakReference<View>>()

    fun install(classLoader: ClassLoader) {
        hookBottomTabHost(classLoader)
        hookTabBackgroundLocks()
        hookFloatingScrollMinimize(classLoader)
    }

    /**
     * Permanently prevents Bilibili's TabHost.V() / TabHost.X() / Garb from ever repainting
     * @id/container solid white or restoring @id/tab_background on top of our MD3 / Liquid Glass layers!
     */
    private fun hookTabBackgroundLocks() {
        runCatching {
            XposedHelpers.findAndHookMethod(
                View::class.java,
                "setBackgroundColor",
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val v = param.thisObject as? View ?: return
                        if (v.getTag(TAG_LOCK_TRANSPARENT) == true) {
                            val color = param.args[0] as? Int ?: return
                            if (color != Color.TRANSPARENT) {
                                param.args[0] = Color.TRANSPARENT
                            }
                        }
                    }
                }
            )
        }
        runCatching {
            XposedHelpers.findAndHookMethod(
                ImageView::class.java,
                "setImageDrawable",
                android.graphics.drawable.Drawable::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val iv = param.thisObject as? ImageView ?: return
                        if (iv.getTag(TAG_LOCK_GONE) == true && param.args[0] != null) {
                            param.args[0] = null
                            iv.visibility = View.GONE
                        }
                    }
                }
            )
        }
    }

    fun refreshAllActiveBars() {
        // Snapshot lists before iterating to eliminate ConcurrentModificationException during hot MD3<->LG reload!
        activeTabHosts.removeAll { it.get() == null || it.get()?.isAttachedToWindow != true }
        for (ref in activeTabHosts.toList()) {
            val th = ref.get() ?: continue
            if (th.isAttachedToWindow && shouldHookBottomBar()) {
                runCatching { applyBottomBar(th) }
            }
        }
        activeAppBars.removeAll { it.get() == null || it.get()?.isAttachedToWindow != true }
        for (ref in activeAppBars.toList()) {
            val bar = ref.get() ?: continue
            if (bar.isAttachedToWindow && shouldHookTopBar()) {
                runCatching { applyTopBar(bar) }
            }
        }
        activeTabStrips.removeAll { it.get() == null || it.get()?.isAttachedToWindow != true }
        for (ref in activeTabStrips.toList()) {
            val s = ref.get() ?: continue
            if (s.isAttachedToWindow && shouldHookTopBar()) {
                runCatching { applyTopTabStrip(s) }
            }
        }
    }

    /**
     * Called from View.onAttachedToWindow() dispatcher in Md3SurfaceAndOverlayHook
     * (because HomeAppBarLayout & HomePagerSlidingTabStrip do NOT override onAttachedToWindow!).
     */
    fun onTopBarViewAttached(view: View) {
        if (!shouldHookTopBar()) return
        val className = view.javaClass.name
        when {
            className == "tv.danmaku.bili.ui.main2.widget.HomeAppBarLayout" && view is ViewGroup -> {
                trackAppBar(view)
                view.post { applyTopBar(view) }
            }
            className == "com.bilibili.lib.homepage.widget.HomePagerSlidingTabStrip" -> {
                if (activeTabStrips.none { it.get() === view }) {
                    activeTabStrips.add(WeakReference(view))
                }
                view.post { applyTopTabStrip(view) }
            }
            else -> {
                BiliIdCache.ensureInitialized(view.resources)
                val searchId = BiliIdCache.expandSearch
                if (searchId != 0 && view.id == searchId) {
                    view.post { styleSearchBar(view) }
                }
            }
        }
    }

    private fun trackTabHost(tabHost: FrameLayout) {
        if (activeTabHosts.none { it.get() === tabHost }) {
            activeTabHosts.add(WeakReference(tabHost))
        }
    }

    private fun trackAppBar(appBar: ViewGroup) {
        if (activeAppBars.none { it.get() === appBar }) {
            activeAppBars.add(WeakReference(appBar))
        }
    }

    private fun shouldHookBottomBar(): Boolean {
        val s = ModuleConfig.current
        if (!s.enabled) return false
        return if (s.isMd3) s.md3NavBar else s.liquidBottomBar
    }

    private fun shouldHookTopBar(): Boolean {
        val s = ModuleConfig.current
        if (!s.enabled) return false
        return if (s.isMd3) s.md3TopBar else s.liquidTopBar
    }

    private fun hookBottomTabHost(classLoader: ClassLoader) {
        val tabHostClass = XposedHelpers.findClassIfExists(
            "com.bilibili.lib.homepage.widget.TabHost", classLoader
        ) ?: run {
            XposedBridge.log("$TAG TabHost not found")
            return
        }

        XposedHelpers.findAndHookMethod(
            tabHostClass,
            "onAttachedToWindow",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!shouldHookBottomBar()) return
                    val tabHost = param.thisObject as? FrameLayout ?: return
                    trackTabHost(tabHost)
                    tabHost.post { applyBottomBar(tabHost) }
                    // Cold-start guard: re-apply after Bilibili's async Garb/Tab initialization settles
                    tabHost.postDelayed({
                        if (tabHost.isAttachedToWindow && shouldHookBottomBar()) {
                            applyBottomBar(tabHost)
                        }
                    }, 350L)
                }
            }
        )

        runCatching {
            XposedHelpers.findAndHookMethod(
                tabHostClass,
                "setTabs",
                List::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!shouldHookBottomBar()) return
                        val tabHost = param.thisObject as? FrameLayout ?: return
                        trackTabHost(tabHost)
                        tabHost.post {
                            applyBottomBar(tabHost)
                            updateActiveTabIndicator(tabHost, getActiveTabIndex(tabHost), animate = false)
                        }
                    }
                }
            )
        }

        // Hook ALL index-switching methods in TabHost (setCurrentItem, Z, a0, g0)
        val switchHook = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (!shouldHookBottomBar()) return
                val tabHost = param.thisObject as? FrameLayout ?: return
                val idx = (param.args.getOrNull(0) as? Int) ?: getActiveTabIndex(tabHost)
                val animate = if (ModuleConfig.current.isMd3) true else ModuleConfig.current.springTabIndicator
                tabHost.post { updateActiveTabIndicator(tabHost, idx, animate = animate) }
            }
        }
        for (m in listOf("setCurrentItem", "Z", "a0", "g0")) {
            runCatching {
                XposedHelpers.findAndHookMethod(tabHostClass, m, Int::class.javaPrimitiveType, switchHook)
            }
        }

        // Hook TabHost.V() — Bilibili calls this on resume/refresh to repaint field `a` (@id/container)
        // solid white and re-show field `f` (@id/tab_background), which covered both MD3 and Liquid Glass!
        runCatching {
            XposedHelpers.findAndHookMethod(
                tabHostClass,
                "V",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!shouldHookBottomBar()) return
                        val tabHost = param.thisObject as? FrameLayout ?: return
                        stripTabHostLegacyChrome(tabHost, fillParentHeight = true)
                        tabHost.post { applyBottomBar(tabHost) }
                    }
                }
            )
        }

        // Hook X(Garb, boolean) — Bilibili calls this on theme/garb/night-mode refresh and tries to repaint @id/tab_background!
        val garbClass = XposedHelpers.findClassIfExists("com.bilibili.lib.ui.garb.Garb", classLoader)
        if (garbClass != null) {
            runCatching {
                XposedHelpers.findAndHookMethod(
                    tabHostClass,
                    "X",
                    garbClass,
                    Boolean::class.javaPrimitiveType,
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            if (!shouldHookBottomBar()) return
                            val tabHost = param.thisObject as? FrameLayout ?: return
                            stripTabHostLegacyChrome(tabHost, fillParentHeight = true)
                            tabHost.post { applyBottomBar(tabHost) }
                        }
                    }
                )
            }
        }

        // Hook c0(View, boolean, int) — per-tab selection update
        runCatching {
            XposedHelpers.findAndHookMethod(
                tabHostClass,
                "c0",
                View::class.java,
                Boolean::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!shouldHookBottomBar()) return
                        val tabHost = param.thisObject as? FrameLayout ?: return
                        val itemView = param.args[0] as? View ?: return
                        val selected = param.args[1] as? Boolean ?: false
                        val passedIndex = param.args[2] as? Int ?: 0
                        styleTabItem(tabHost.context, itemView, selected)
                        if (selected) {
                            // Resolve REAL child index inside @id/container (never trust transient index during theme rebuild!)
                            val container = findHorizontalTabContainer(tabHost)
                            val realIdx = container?.indexOfChild(itemView)?.takeIf { it >= 0 } ?: passedIndex
                            tabHost.setTag(TAG_LAST_SELECTED_INDEX, realIdx)
                            val animate = if (ModuleConfig.current.isMd3) true else ModuleConfig.current.springTabIndicator
                            tabHost.post { updateActiveTabIndicator(tabHost, realIdx, animate = animate) }
                        }
                    }
                }
            )
        }

        XposedBridge.log("$TAG Hooked com.bilibili.lib.homepage.widget.TabHost (v2.1)")
    }

    /**
     * Authoritative active tab index resolver:
     * 1. Visual truth: inspect @id/container children for actual `tab_icon.isSelected` or `child.isSelected`
     *    (prevents indicator jumping to middle tab "关注" when toggling in-app Light/Dark mode!).
     * 2. Last verified child index recorded from TabHost.c0().
     * 3. Fallback to TabHost.getCurrentItem() / field `d`.
     */
    private fun getActiveTabIndex(tabHost: FrameLayout): Int {
        val container = findHorizontalTabContainer(tabHost)
        if (container != null && container.childCount > 0) {
            BiliIdCache.ensureInitialized(tabHost.resources)
            val iconId = BiliIdCache.tabIcon
            for (i in 0 until container.childCount) {
                val child = container.getChildAt(i) ?: continue
                val iconSelected = if (iconId != 0) child.findViewById<View>(iconId)?.isSelected == true else false
                if (iconSelected || child.isSelected) {
                    tabHost.setTag(TAG_LAST_SELECTED_INDEX, i)
                    return i
                }
            }
        }
        (tabHost.getTag(TAG_LAST_SELECTED_INDEX) as? Int)?.let { saved ->
            if (container == null || saved in 0 until container.childCount) return saved
        }
        runCatching {
            val cur = XposedHelpers.callMethod(tabHost, "getCurrentItem") as? Int
            if (cur != null && cur >= 0) return cur
        }
        runCatching {
            return XposedHelpers.getIntField(tabHost, "d")
        }
        return 0
    }

    /**
     * Exact horizontal tab container (@id/container / field `a`) from bili_app_layout_tab_host.xml.
     * NEVER returns the outer vertical wrapper LinearLayout!
     */
    private fun findHorizontalTabContainer(tabHost: FrameLayout): LinearLayout? {
        runCatching {
            val f = XposedHelpers.getObjectField(tabHost, "a") as? LinearLayout
            if (f != null) return f
        }
        BiliIdCache.ensureInitialized(tabHost.resources)
        val cid = BiliIdCache.container
        if (cid != 0) {
            tabHost.findViewById<LinearLayout>(cid)?.let { return it }
        }
        // Fallback: BFS for a HORIZONTAL LinearLayout
        fun search(vg: ViewGroup): LinearLayout? {
            for (i in 0 until vg.childCount) {
                val c = vg.getChildAt(i)
                if (c is LinearLayout && c.orientation == LinearLayout.HORIZONTAL && c.childCount >= 2) return c
                if (c is ViewGroup) search(c)?.let { return it }
            }
            return null
        }
        return search(tabHost)
    }

    /**
     * Hides Bilibili's opaque @id/tab_background ImageView (field `f`) and @id/bottom_tab_divider (field `h`),
     * and makes the outer wrapper + horizontal @id/container completely transparent & centered.
     */
    private fun stripTabHostLegacyChrome(tabHost: FrameLayout, fillParentHeight: Boolean) {
        BiliIdCache.ensureInitialized(tabHost.resources)

        // 1. Kill & LOCK @id/tab_background (ImageView field `f`) — prevents covering MD3 / Liquid Glass!
        runCatching {
            (XposedHelpers.getObjectField(tabHost, "f") as? ImageView)?.apply {
                setTag(TAG_LOCK_GONE, true)
                setTag(TAG_LOCK_TRANSPARENT, true)
                visibility = View.GONE
                setImageDrawable(null)
                setBackgroundColor(Color.TRANSPARENT)
                background = null
            }
        }
        val tabBgId = BiliIdCache.tabBackground
        if (tabBgId != 0) {
            tabHost.findViewById<View>(tabBgId)?.apply {
                setTag(TAG_LOCK_GONE, true)
                setTag(TAG_LOCK_TRANSPARENT, true)
                visibility = View.GONE
                setBackgroundColor(Color.TRANSPARENT)
                background = null
                if (this is ImageView) setImageDrawable(null)
            }
        }

        // 2. Kill @id/bottom_tab_divider (TintView field `h`)
        runCatching {
            (XposedHelpers.getObjectField(tabHost, "h") as? View)?.apply {
                setTag(TAG_LOCK_TRANSPARENT, true)
                visibility = View.GONE
            }
        }
        val divId = BiliIdCache.bottomTabDivider
        if (divId != 0) {
            tabHost.findViewById<View>(divId)?.apply {
                setTag(TAG_LOCK_TRANSPARENT, true)
                visibility = View.GONE
            }
        }

        // 3. Make & LOCK horizontal @id/container (field `a`) and its outer vertical LinearLayout transparent!
        val container = findHorizontalTabContainer(tabHost) ?: return
        container.setTag(TAG_LOCK_TRANSPARENT, true)
        container.setBackgroundColor(Color.TRANSPARENT)
        container.background = null
        container.gravity = Gravity.CENTER_VERTICAL
        if (fillParentHeight) {
            (container.layoutParams as? LinearLayout.LayoutParams)?.let { clp ->
                clp.height = ViewGroup.LayoutParams.MATCH_PARENT
                container.layoutParams = clp
            }
        }

        val outerVertical = container.parent as? LinearLayout
        if (outerVertical != null && outerVertical !== tabHost) {
            outerVertical.setTag(TAG_LOCK_TRANSPARENT, true)
            outerVertical.setBackgroundColor(Color.TRANSPARENT)
            outerVertical.background = null
            (outerVertical.layoutParams as? FrameLayout.LayoutParams)?.let { olp ->
                olp.height = if (fillParentHeight) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT
                olp.gravity = if (fillParentHeight) Gravity.CENTER else Gravity.BOTTOM
                outerVertical.layoutParams = olp
            }
        }

        // 4. Strip opaque / gray ripple backgrounds on every tab item
        val activeIdx = getActiveTabIndex(tabHost)
        for (i in 0 until container.childCount) {
            styleTabItem(tabHost.context, container.getChildAt(i), i == activeIdx)
        }
    }

    private fun applyBottomBar(tabHost: FrameLayout) {
        if (ModuleConfig.current.isMd3) {
            applyPureMd3NavigationBar(tabHost)
        } else {
            applyPureLiquidGlassBottomBar(tabHost)
        }

        // Re-align active pill ONLY when TabHost's actual width/height changes (e.g. rotation / inset update)
        // NEVER cancel an active tap-switch glide animation on child relayout!
        if (tabHost.getTag(TAG_LAYOUT_LISTENER) != true) {
            tabHost.setTag(TAG_LAYOUT_LISTENER, true)
            tabHost.addOnLayoutChangeListener { v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
                val sizeChanged = (right - left) != (oldRight - oldLeft) || (bottom - top) != (oldBottom - oldTop)
                if (sizeChanged && v is FrameLayout && shouldHookBottomBar()) {
                    val runningLens = (v.findViewWithTag<View>(TAG_GLASS_LENS)?.getTag(TAG_LENS_ANIMATOR) as? ValueAnimator)?.isRunning == true
                    if (!runningLens) {
                        v.post { updateActiveTabIndicator(v, getActiveTabIndex(v), animate = false) }
                    }
                }
            }
        }
    }

    /**
     * Pure Google Material Design 3 NavigationBar (supports both Docked & Floating Capsule styles):
     * - DOCKED: 100% opaque surfaceContainer full-width bar (76dp + navBottom) + 64dp x 32dp icon pill.
     * - FLOATING: 100% opaque surfaceContainerHigh 64dp floating capsule (32dp radius, 1dp outlineVariant stroke,
     *   gentle M3 elevation, zero glass blur) + rounded full-height secondaryContainer pill.
     */
    private fun applyPureMd3NavigationBar(tabHost: FrameLayout) {
        val ctx = tabHost.context
        val settings = ModuleConfig.current
        val isFloating = settings.md3BottomBarStyle == Md3BottomBarStyle.FLOATING
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }

        tabHost.findViewWithTag<View>(TAG_GLASS_BACKDROP)?.let { tabHost.removeView(it) }
        tabHost.findViewWithTag<View>(TAG_GLASS_LENS)?.let { tabHost.removeView(it) }
        tabHost.translationX = 0f
        // Reset any previous floating scroll-minimize transform cleanly on hot mode switch
        setFloatingBarMinimized(tabHost, minimized = false, animate = false)

        val currentNavBottom = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                tabHost.rootWindowInsets?.getInsets(WindowInsets.Type.navigationBars())?.bottom ?: 0
            } else {
                @Suppress("DEPRECATION")
                tabHost.rootWindowInsets?.systemWindowInsetBottom ?: 0
            }
        }.getOrDefault(0)

        val exactBarHeight = if (isFloating) dp(64f) else (dp(76f) + currentNavBottom)
        val floatingBottomMargin = currentNavBottom + dp(10f)
        val capsuleRadiusPx = 32f * density

        // CRITICAL: Always use an EXPLICIT pixel height (NEVER WRAP_CONTENT with MATCH_PARENT child,
        // which causes FrameLayout inside CoordinatorLayout to expand full-screen and blank out the app!)
        val lp = tabHost.layoutParams as? ViewGroup.MarginLayoutParams
        if (lp != null) {
            lp.height = exactBarHeight
            if (isFloating) {
                val sideMargin = dp(18f)
                lp.leftMargin = sideMargin
                lp.rightMargin = sideMargin
                lp.bottomMargin = floatingBottomMargin
            } else {
                lp.leftMargin = 0
                lp.rightMargin = 0
                lp.bottomMargin = 0
            }
            tabHost.layoutParams = lp
        }

        tabHost.setPadding(0, 0, 0, 0)
        tabHost.setBackgroundColor(Color.TRANSPARENT)
        tabHost.background = null
        tabHost.alpha = 1f
        if (isFloating) {
            tabHost.elevation = if (scheme.isDark) 3f * density else 6f * density
            tabHost.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, capsuleRadiusPx)
                }
            }
            tabHost.clipToOutline = true
        } else {
            tabHost.elevation = 0f
            tabHost.clipToOutline = false
            tabHost.outlineProvider = ViewOutlineProvider.BACKGROUND
        }
        tabHost.setOnTouchListener(null)

        // Ensure @id/content RecyclerViews have scroll clearance above the MD3 NavigationBar
        BiliIdCache.ensureInitialized(ctx.resources)
        val parent = tabHost.parent as? ViewGroup
        val contentId = BiliIdCache.content
        val contentSibling = if (contentId != 0 && parent != null) parent.findViewById<View>(contentId) else null
        if (contentSibling != null) {
            val totalClearance = if (isFloating) exactBarHeight + floatingBottomMargin + dp(14f) else exactBarHeight + dp(12f)
            ensureScrollClearance(contentSibling, totalClearance)
        }

        bindUnifiedTabHostInsets(tabHost)
        tabHost.requestApplyInsets()

        stripTabHostLegacyChrome(tabHost, fillParentHeight = true)
        findHorizontalTabContainer(tabHost)?.let { c ->
            if (isFloating) {
                c.setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
            } else {
                c.setPadding(c.paddingLeft, dp(10f), c.paddingRight, currentNavBottom + dp(8f))
            }
        }

        // Dedicated 100% OPAQUE MD3 backdrop with EXPLICIT pixel height (never full-screen!)
        var opaqueBg = tabHost.findViewWithTag<View>(TAG_MD3_OPAQUE_BG)
        if (opaqueBg == null) {
            opaqueBg = View(ctx).apply {
                tag = TAG_MD3_OPAQUE_BG
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    exactBarHeight
                ).apply {
                    gravity = Gravity.BOTTOM
                }
                isClickable = false
                isFocusable = false
            }
            tabHost.addView(opaqueBg, 0)
        } else if (opaqueBg.layoutParams.height != exactBarHeight) {
            opaqueBg.layoutParams.height = exactBarHeight
            opaqueBg.requestLayout()
        }
        opaqueBg.background = if (isFloating) {
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = capsuleRadiusPx
                setColor(scheme.surfaceContainerHigh or (0xFF shl 24))
                setStroke(
                    (1f * density).toInt().coerceAtLeast(1),
                    Md3ColorScheme.withAlpha(scheme.outlineVariant, if (scheme.isDark) 0.45f else 0.58f)
                )
            }
        } else {
            android.graphics.drawable.LayerDrawable(
                arrayOf(
                    // Subtle 1dp top separator in light/dark MD3
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        setColor(Md3ColorScheme.withAlpha(scheme.outlineVariant, if (scheme.isDark) 0.28f else 0.45f))
                    },
                    // Solid 100% opaque surfaceContainer body inset by 1px at top
                    GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        setColor(scheme.surfaceContainer or (0xFF shl 24))
                    }
                )
            ).apply {
                setLayerInset(1, 0, (0.75f * density).toInt().coerceAtLeast(1), 0, 0)
            }
        }

        // MD3 secondaryContainer active indicator at index 1 (above opaqueBg, below @id/container!)
        var activePill = tabHost.findViewWithTag<View>(TAG_ACTIVE_PILL)
        if (activePill == null) {
            activePill = View(ctx).apply {
                tag = TAG_ACTIVE_PILL
                layoutParams = FrameLayout.LayoutParams(dp(64f), dp(32f)).apply {
                    gravity = Gravity.TOP or Gravity.START
                }
                isClickable = false
                isFocusable = false
            }
            tabHost.addView(activePill, 1)
        }
        activePill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = (if (isFloating) 26f else 16f) * density
            setColor(scheme.secondaryContainer or (0xFF shl 24))
        }

        if (!isFloating) {
            setFloatingBarMinimized(tabHost, minimized = false, animate = false)
        }

        updateActiveTabIndicator(tabHost, getActiveTabIndex(tabHost), animate = false)
    }

    /**
     * Pure Apple iOS 26 Liquid Glass Floating Capsule:
     * - 100% unobstructed 64dp floating capsule (NO @id/tab_background covering it!).
     * - Live AGSL SDF refraction + chromatic dispersion + specular rim over scrolling @id/content.
     * - Translucent Liquid Lens sliding bubble behind the active tab.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun applyPureLiquidGlassBottomBar(tabHost: FrameLayout) {
        val ctx = tabHost.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }

        val pillHeightPx = dp(64f)
        val radiusPx = 32f * density
        val horizontalMargin = dp(16f)

        // Remove MD3 opaque backdrop if switching modes
        tabHost.findViewWithTag<View>(TAG_MD3_OPAQUE_BG)?.let { tabHost.removeView(it) }

        val lp = tabHost.layoutParams as? ViewGroup.MarginLayoutParams
        if (lp != null) {
            lp.height = pillHeightPx
            lp.leftMargin = horizontalMargin
            lp.rightMargin = horizontalMargin
            if (lp.bottomMargin < dp(10f)) {
                lp.bottomMargin = dp(12f)
            }
            tabHost.layoutParams = lp
        }

        tabHost.minimumHeight = pillHeightPx
        tabHost.setPadding(0, 0, 0, 0)
        tabHost.setBackgroundColor(Color.TRANSPARENT)
        tabHost.background = null
        // Allow the floating iOS 26 / Coolapk water-drop lens to physically overflow (+6dp top & bottom)
        // while keeping the outer 64dp glass bar rounded with elevation via `backdrop`!
        tabHost.elevation = 0f
        tabHost.translationX = 0f
        tabHost.clipToPadding = false
        tabHost.clipChildren = false
        tabHost.clipToOutline = false
        (tabHost.parent as? ViewGroup)?.clipChildren = false

        bindUnifiedTabHostInsets(tabHost)
        tabHost.requestApplyInsets()

        BiliIdCache.ensureInitialized(ctx.resources)
        val parent = tabHost.parent as? ViewGroup
        val contentId = BiliIdCache.content
        val contentSibling = if (contentId != 0 && parent != null) parent.findViewById<View>(contentId) else null

        if (contentSibling != null) {
            (contentSibling.layoutParams as? ViewGroup.MarginLayoutParams)?.let { clp ->
                if (clp.bottomMargin != 0) {
                    clp.bottomMargin = 0
                    contentSibling.layoutParams = clp
                }
            }
            ensureScrollClearance(contentSibling, dp(96f))
        }

        // CRITICAL: Strip @id/tab_background, @id/bottom_tab_divider, and opaque inner containers!
        stripTabHostLegacyChrome(tabHost, fillParentHeight = true)

        // Inject full-size LiquidGlassBackdropView at index 0 (carries the rounded capsule clip & shadow!)
        var backdrop = tabHost.findViewWithTag<LiquidGlassBackdropView>(TAG_GLASS_BACKDROP)
        if (backdrop == null) {
            backdrop = LiquidGlassBackdropView(ctx).apply {
                tag = TAG_GLASS_BACKDROP
                layoutParams = FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            tabHost.addView(backdrop, 0)
        }
        backdrop.elevation = 10f * density
        backdrop.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
        backdrop.clipToOutline = true
        backdrop.cornerRadiusPx = radiusPx
        backdrop.dimStrength = if (scheme.isDark) 0.14f else 0.16f
        backdrop.updateStyle(scheme, settings)
        backdrop.bindSource(contentSibling)

        // Ensure Tab icon container floats cleanly above `backdrop` (11dp > 10dp) and never clips overflow
        val tabContainer = findHorizontalTabContainer(tabHost)
        tabContainer?.apply {
            clipChildren = false
            clipToPadding = false
            elevation = 11f * density
            (this.parent as? ViewGroup)?.takeIf { it !== tabHost }?.apply {
                clipChildren = false
                clipToPadding = false
                elevation = 11f * density
            }
        }

        // Keep TAG_ACTIVE_PILL hidden in Liquid Glass mode (MD3 uses it; LG uses the real AGSL lens overlay!)
        var activePill = tabHost.findViewWithTag<View>(TAG_ACTIVE_PILL)
        if (activePill == null) {
            activePill = View(ctx).apply {
                tag = TAG_ACTIVE_PILL
                layoutParams = FrameLayout.LayoutParams(dp(72f), dp(50f)).apply {
                    gravity = Gravity.TOP or Gravity.START
                }
                isClickable = false
                isFocusable = false
            }
            tabHost.addView(activePill, 1)
        }
        activePill.visibility = View.INVISIBLE

        // Inject iOS 26 / Coolapk Floating Magnifying Water-Drop Lens Overlay ABOVE @id/container!
        var lensView = tabHost.findViewWithTag<LiquidGlassLensView>(TAG_GLASS_LENS)
        if (lensView == null) {
            lensView = LiquidGlassLensView(ctx).apply {
                tag = TAG_GLASS_LENS
                layoutParams = FrameLayout.LayoutParams(dp(120f), dp(84f)).apply {
                    gravity = Gravity.TOP or Gravity.START
                }
            }
            tabHost.addView(lensView)
        } else {
            lensView.bringToFront()
        }
        lensView.elevation = 14f * density
        lensView.visibility = View.VISIBLE
        lensView.updateStyle(scheme, settings)
        lensView.bindHostLayers(backdrop, tabContainer)
        backdrop.attachLensOverlay(lensView)

        attachLiquidDragController(tabHost, backdrop, activePill)
        setFloatingBarMinimized(tabHost, minimized = false, animate = false)

        updateActiveTabIndicator(tabHost, getActiveTabIndex(tabHost), animate = false)
    }

    /**
     * Single unified WindowInsets listener for TabHost handling all 3 bottom bar layouts
     * (MD3 Docked, MD3 Floating Capsule, and Liquid Glass Floating Capsule) consistently across hot mode switches!
     */
    private fun bindUnifiedTabHostInsets(tabHost: FrameLayout) {
        if (tabHost.getTag(TAG_INSETS_BOUND) == true) return
        tabHost.setTag(TAG_INSETS_BOUND, true)
        val density = tabHost.resources.displayMetrics.density
        val dp = { v: Float -> (v * density).toInt() }
        tabHost.setOnApplyWindowInsetsListener { v, insets ->
            runCatching {
                @Suppress("DEPRECATION")
                val navBottom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                } else {
                    insets.systemWindowInsetBottom
                }
                val curSettings = ModuleConfig.current
                val md3Floating = curSettings.isMd3 && curSettings.md3BottomBarStyle == Md3BottomBarStyle.FLOATING
                if (curSettings.isMd3 && !md3Floating) {
                    val h = dp(76f) + navBottom
                    v.setPadding(0, 0, 0, 0)
                    (v.layoutParams as? ViewGroup.MarginLayoutParams)?.let { mlp ->
                        if (mlp.height != h || mlp.bottomMargin != 0) {
                            mlp.height = h
                            mlp.bottomMargin = 0
                            v.layoutParams = mlp
                        }
                    }
                    if (v is FrameLayout) {
                        v.findViewWithTag<View>(TAG_MD3_OPAQUE_BG)?.let { bg ->
                            if (bg.layoutParams.height != h) {
                                bg.layoutParams.height = h
                                bg.requestLayout()
                            }
                        }
                        findHorizontalTabContainer(v)?.let { c ->
                            c.setPadding(c.paddingLeft, dp(10f), c.paddingRight, navBottom + dp(8f))
                        }
                    }
                } else {
                    val h = dp(64f)
                    val desiredBottom = navBottom + dp(10f)
                    v.setPadding(0, 0, 0, 0)
                    (v.layoutParams as? ViewGroup.MarginLayoutParams)?.let { mlp ->
                        if (mlp.height != h || mlp.bottomMargin != desiredBottom) {
                            mlp.height = h
                            mlp.bottomMargin = desiredBottom
                            v.layoutParams = mlp
                        }
                    }
                    if (md3Floating && v is FrameLayout) {
                        v.findViewWithTag<View>(TAG_MD3_OPAQUE_BG)?.let { bg ->
                            if (bg.layoutParams.height != h) {
                                bg.layoutParams.height = h
                                bg.requestLayout()
                            }
                        }
                        findHorizontalTabContainer(v)?.let { c ->
                            c.setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
                        }
                    }
                }
            }
            insets
        }
    }

    /**
     * Crash-proof, zero-ViewTreeObserver Scroll-to-Minimize via RecyclerView.dispatchOnScrolled(dx, dy):
     * - Zero overhead when floatingBarAutoMinimize is OFF or in Docked MD3 mode.
     * - Receives exact native vertical scroll delta `dy` from whichever home/dynamic RecyclerView the user scrolls.
     * - Uses pure translationY + label fade (NEVER mutates TabHost scaleX/scaleY, keeping LiquidGlass RenderNode 100% crash-free!).
     */
    private fun hookFloatingScrollMinimize(classLoader: ClassLoader) {
        val rvCls = XposedHelpers.findClassIfExists("androidx.recyclerview.widget.RecyclerView", classLoader) ?: return
        runCatching {
            XposedHelpers.findAndHookMethod(
                rvCls,
                "dispatchOnScrolled",
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val settings = ModuleConfig.current
                        if (!settings.enabled || !settings.floatingBarAutoMinimize) return
                        val isFloatingMode = settings.isLiquidGlass ||
                            (settings.isMd3 && settings.md3BottomBarStyle == Md3BottomBarStyle.FLOATING)
                        if (!isFloatingMode) return

                        val dy = param.args[1] as? Int ?: return
                        if (dy == 0) return

                        val rv = param.thisObject as? View ?: return
                        if (rv.javaClass.name.contains("ViewPager2")) return

                        // Only react to vertical RecyclerViews belonging to the active home TabHost's window
                        val rvRoot = rv.rootView ?: return
                        var host: FrameLayout? = null
                        for (ref in activeTabHosts) {
                            val th = ref.get()
                            if (th != null && th.isAttachedToWindow && th.rootView === rvRoot) {
                                host = th
                                break
                            }
                        }
                        if (host == null) return

                        val density = host.resources.displayMetrics.density
                        // Always expand cleanly at top of list
                        if (!rv.canScrollVertically(-1)) {
                            scrollAccumDy = 0f
                            if (host.getTag(TAG_BAR_MINIMIZED) == true) {
                                setFloatingBarMinimized(host, minimized = false, animate = true)
                            }
                            return
                        }

                        if ((dy > 0 && scrollAccumDy < 0f) || (dy < 0 && scrollAccumDy > 0f)) {
                            scrollAccumDy = 0f
                        }
                        scrollAccumDy += dy

                        val isMin = host.getTag(TAG_BAR_MINIMIZED) == true
                        if (!isMin && scrollAccumDy > 52f * density) {
                            scrollAccumDy = 0f
                            setFloatingBarMinimized(host, minimized = true, animate = true)
                        } else if (isMin && scrollAccumDy < -24f * density) {
                            scrollAccumDy = 0f
                            setFloatingBarMinimized(host, minimized = false, animate = true)
                        }
                    }
                }
            )
            XposedBridge.log("$TAG Hooked RecyclerView.dispatchOnScrolled for floating bar auto-minimize")
        }
    }

    private fun setFloatingBarMinimized(tabHost: FrameLayout, minimized: Boolean, animate: Boolean) {
        runCatching {
            val wasMin = tabHost.getTag(TAG_BAR_MINIMIZED) == true
            if (wasMin == minimized && animate) return
            tabHost.setTag(TAG_BAR_MINIMIZED, minimized)

            val density = tabHost.resources.displayMetrics.density
            val bottomMargin = (tabHost.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: (24f * density).toInt()
            val barH = tabHost.height.takeIf { it > 0 } ?: (64f * density).toInt()
            // Pure translationY + alpha full slide-hide off-screen:
            // - Never shifts @id/tab_icon inside @id/icon_layout (zero bottom-half icon clipping!)
            // - Never scales TabHost (keeps LiquidGlass RenderNode 100% crash-free!)
            val targetTy = if (minimized) (barH + bottomMargin + 24f * density) else 0f
            val targetAlpha = if (minimized) 0f else 1f
            tabHost.scaleX = 1f
            tabHost.scaleY = 1f

            if (animate) {
                tabHost.animate().cancel()
                tabHost.animate()
                    .translationY(targetTy)
                    .alpha(targetAlpha)
                    .setDuration(if (minimized) 240L else 280L)
                    .setInterpolator(if (minimized) DecelerateInterpolator() else OvershootInterpolator(1.05f))
                    .start()
            } else {
                tabHost.animate().cancel()
                tabHost.translationY = targetTy
                tabHost.alpha = targetAlpha
            }
        }
    }

    /**
     * Apple iOS 26 Liquid Glass Interactive Drag-Morph Controller:
     * - Press and slide horizontally across the floating pill to smoothly glide the Liquid Lens
     *   with real-time jelly squash-and-stretch (`scaleX 1.12 / scaleY 0.91`), specular rim tracking,
     *   and crisp haptic ticks on each tab boundary.
     * - Short taps pass straight through to Bilibili's native tab click handler untouched.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachLiquidDragController(
        tabHost: FrameLayout,
        backdrop: LiquidGlassBackdropView,
        activePill: View
    ) {
        val touchSlop = ViewConfiguration.get(tabHost.context).scaledTouchSlop.toFloat()
        var downX = 0f
        var isDragging = false
        var lastHoverIdx = -1

        tabHost.setOnTouchListener { _, ev ->
            backdrop.onHostTouchEvent(ev)
            if (!ModuleConfig.current.isLiquidGlass || !ModuleConfig.current.liquidDragSwitch) {
                return@setOnTouchListener false
            }
            val container = findHorizontalTabContainer(tabHost) ?: return@setOnTouchListener false
            val count = container.childCount
            if (count <= 1) return@setOnTouchListener false

            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x
                    isDragging = false
                    lastHoverIdx = getActiveTabIndex(tabHost)
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = kotlin.math.abs(ev.x - downX)
                    if (!isDragging && dx > touchSlop) {
                        isDragging = true
                        activePill.animate().scaleX(1.12f).scaleY(0.91f).setDuration(110L).start()
                    }
                    if (isDragging) {
                        val pillW = activePill.width.toFloat().coerceAtLeast(1f)
                        val clampedX = (ev.x - pillW * 0.5f).coerceIn(
                            8f * tabHost.resources.displayMetrics.density,
                            (tabHost.width - pillW - 8f * tabHost.resources.displayMetrics.density).coerceAtLeast(0f)
                        )
                        activePill.translationX = clampedX

                        val hoverIdx = ((ev.x / tabHost.width.toFloat().coerceAtLeast(1f)) * count)
                            .toInt()
                            .coerceIn(0, count - 1)
                        if (hoverIdx != lastHoverIdx) {
                            lastHoverIdx = hoverIdx
                            tabHost.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        true
                    } else {
                        false
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (isDragging) {
                        isDragging = false
                        activePill.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(220L)
                            .setInterpolator(OvershootInterpolator(1.25f))
                            .start()
                        val targetIdx = lastHoverIdx.coerceIn(0, count - 1)
                        if (ev.actionMasked == MotionEvent.ACTION_UP && targetIdx != getActiveTabIndex(tabHost)) {
                            tabHost.setTag(TAG_LAST_SELECTED_INDEX, targetIdx)
                            container.getChildAt(targetIdx)?.performClick()
                            updateActiveTabIndicator(tabHost, targetIdx, animate = true)
                        } else {
                            updateActiveTabIndicator(tabHost, getActiveTabIndex(tabHost), animate = true)
                        }
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
    }

    /**
     * Positions activePill with sub-pixel accuracy using real window coordinates relative to tabHost:
     * - MD3 Mode: 64dp x 32dp pill centered directly behind targetChild's @id/icon_layout (or @id/tab_icon).
     * - Liquid Glass Mode: full-tab translucent Liquid Lens centered vertically inside the 64dp capsule.
     */
    private fun updateActiveTabIndicator(tabHost: FrameLayout, index: Int, animate: Boolean) {
        val activePill = tabHost.findViewWithTag<View>(TAG_ACTIVE_PILL) ?: return
        val backdrop = tabHost.findViewWithTag<LiquidGlassBackdropView>(TAG_GLASS_BACKDROP)
        val container = findHorizontalTabContainer(tabHost) ?: return
        if (index < 0 || index >= container.childCount) return

        val targetChild = container.getChildAt(index) ?: return
        if (targetChild.width <= 0 || tabHost.width <= 0) {
            targetChild.post { updateActiveTabIndicator(tabHost, index, animate) }
            return
        }

        val density = tabHost.resources.displayMetrics.density
        val settings = ModuleConfig.current
        val isMd3 = settings.isMd3
        val isMd3Floating = isMd3 && settings.md3BottomBarStyle == Md3BottomBarStyle.FLOATING

        val hostLoc = IntArray(2)
        val childLoc = IntArray(2)
        tabHost.getLocationInWindow(hostLoc)
        targetChild.getLocationInWindow(childLoc)
        val childLeftInHost = (childLoc[0] - hostLoc[0]).toFloat()
        val childCenterX = childLeftInHost + targetChild.width * 0.5f

        (activePill.getTag(TAG_PILL_ANIMATOR) as? AnimatorSet)?.cancel()

        if (isMd3 && !isMd3Floating) {
            val pillW = (64f * density).toInt().coerceAtMost((targetChild.width - 12f * density).toInt().coerceAtLeast(48))
            val pillH = (32f * density).toInt()
            val lp = activePill.layoutParams as FrameLayout.LayoutParams
            lp.width = pillW
            lp.height = pillH
            lp.gravity = Gravity.TOP or Gravity.START
            activePill.layoutParams = lp

            // Align pill with SUB-PIXEL precision around @id/tab_icon ONLY (subtracting tabHost.paddingTop!)
            BiliIdCache.ensureInitialized(tabHost.resources)
            val iconId = BiliIdCache.tabIcon
            val iconLayoutId = BiliIdCache.iconLayout
            val iconView = (if (iconId != 0) targetChild.findViewById<View>(iconId) else null)
                ?.takeIf { it.height > 0 }
                ?: (if (iconLayoutId != 0) targetChild.findViewById<View>(iconLayoutId) else null)

            val targetY = if (iconView != null && iconView.height > 0) {
                val iconLoc = IntArray(2)
                iconView.getLocationInWindow(iconLoc)
                val iconCenterInHost = (iconLoc[1] - hostLoc[1]) - tabHost.paddingTop + iconView.height * 0.5f
                (iconCenterInHost - pillH * 0.5f).coerceAtLeast(2f * density)
            } else {
                8f * density
            }

            val targetX = childCenterX - pillW * 0.5f - tabHost.paddingLeft
            activePill.translationY = targetY

            if (animate && activePill.visibility == View.VISIBLE) {
                val dist = kotlin.math.abs(targetX - activePill.translationX)
                val stretchPeak = (1.10f + (dist / (tabHost.width.coerceAtLeast(1) * 3.5f))).coerceAtMost(1.22f)
                val moveX = ObjectAnimator.ofFloat(activePill, View.TRANSLATION_X, activePill.translationX, targetX)
                val pulseX = ObjectAnimator.ofFloat(activePill, View.SCALE_X, 1f, stretchPeak, 1f)
                val pulseY = ObjectAnimator.ofFloat(activePill, View.SCALE_Y, 1f, 0.93f, 1f)
                val animSet = AnimatorSet().apply {
                    playTogether(moveX, pulseX, pulseY)
                    duration = 280L
                    interpolator = OvershootInterpolator(1.05f)
                }
                activePill.setTag(TAG_PILL_ANIMATOR, animSet)
                animSet.start()
            } else {
                activePill.translationX = targetX
                activePill.scaleX = 1f
                activePill.scaleY = 1f
                activePill.visibility = View.VISIBLE
            }
        } else if (!isMd3) {
            // iOS 26 / Coolapk Floating Magnifying Water-Drop Lens positioning & spring glide
            val lens = tabHost.findViewWithTag<LiquidGlassLensView>(TAG_GLASS_LENS)
            activePill.visibility = View.INVISIBLE
            if (lens != null) {
                val padH = (6f * density).toInt()
                val restW = (targetChild.width - padH * 2).coerceAtLeast((60f * density).toInt()).toFloat()
                val restH = (tabHost.height - (12f * density).toInt()).coerceIn((44f * density).toInt(), (52f * density).toInt()).toFloat()
                val maxW = (restW * 1.24f).toInt().coerceAtMost((tabHost.width - (8f * density).toInt()).coerceAtLeast((92f * density).toInt()))
                val maxH = (84f * density).toInt()
                val lp = lens.layoutParams as FrameLayout.LayoutParams
                if (lp.width != maxW || lp.height != maxH) {
                    lp.width = maxW
                    lp.height = maxH
                    lp.gravity = Gravity.TOP or Gravity.START
                    lens.layoutParams = lp
                }
                lens.setRestDimensions(restW, restH, tabHost.height.toFloat())

                val existingAnim = lens.getTag(TAG_LENS_ANIMATOR) as? ValueAnimator
                val existingTargetX = lens.getTag(TAG_LENS_TARGET_X) as? Float
                // Deduplicate rapid back-to-back Bilibili callbacks (setCurrentItem + c0) targeting the same tab!
                if (existingAnim != null && existingAnim.isRunning && existingTargetX != null &&
                    kotlin.math.abs(existingTargetX - childCenterX) < 4f
                ) {
                    return
                }
                existingAnim?.cancel()

                val centerY = tabHost.height * 0.5f
                val startX = lens.getLensCenterX().takeIf { it > 1f } ?: childCenterX
                if (animate && lens.visibility == View.VISIBLE && kotlin.math.abs(childCenterX - startX) > 2f) {
                    val dist = kotlin.math.abs(childCenterX - startX)
                    val peakStretch = (0.06f + dist / (tabHost.width.coerceAtLeast(1) * 4.5f)).coerceAtMost(0.14f)
                    val glide = ValueAnimator.ofFloat(startX, childCenterX).apply {
                        duration = 360L
                        interpolator = OvershootInterpolator(1.12f)
                        addUpdateListener { anim ->
                            val frac = anim.animatedFraction.coerceIn(0f, 1f)
                            val curX = anim.animatedValue as Float
                            // Smooth mid-flight water-drop swell (0 -> 0.85 -> 0) so even a tap visibly pops
                            // into a crystal-clear magnifying droplet with rainbow RGB prism dispersion!
                            val bell = kotlin.math.sin(frac * Math.PI).toFloat()
                            lens.setDragProgressImmediate(bell * 0.85f)
                            lens.setVelocityStretch(bell * peakStretch)
                            val halfW = lens.getCurrentHalfWidth() + 2f * density
                            val safeX = curX.coerceIn(halfW, (tabHost.width - halfW).coerceAtLeast(halfW))
                            lens.setLensCenter(safeX, centerY)
                            backdrop?.setActiveFocalPoint(safeX, centerY, boost = 0.92f)
                            backdrop?.markDirty()
                        }
                        addListener(object : android.animation.AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: android.animation.Animator) {
                                lens.setDragProgressImmediate(0f)
                                lens.setVelocityStretch(0f)
                                lens.setLensCenter(childCenterX, centerY)
                            }
                        })
                    }
                    lens.setTag(TAG_LENS_TARGET_X, childCenterX)
                    lens.setTag(TAG_LENS_ANIMATOR, glide)
                    glide.start()
                    lens.triggerRipple(childCenterX, centerY)
                } else {
                    lens.setDragProgressImmediate(0f)
                    lens.setVelocityStretch(0f)
                    lens.setLensCenter(childCenterX, centerY)
                    lens.visibility = View.VISIBLE
                }
                backdrop?.setActiveFocalPoint(childCenterX, centerY, boost = 0.82f)
                backdrop?.invalidateFeedCache()
            }
        } else {
            val padH = (8f * density).toInt()
            val desiredWidth = (targetChild.width - padH * 2).coerceAtLeast((56f * density).toInt())
            val desiredHeight = (tabHost.height - (12f * density).toInt()).coerceIn((44f * density).toInt(), (52f * density).toInt())
            val lp = activePill.layoutParams as FrameLayout.LayoutParams
            lp.width = desiredWidth
            lp.height = desiredHeight
            lp.gravity = Gravity.TOP or Gravity.START
            activePill.layoutParams = lp

            val targetX = childCenterX - desiredWidth * 0.5f
            val targetY = (tabHost.height - desiredHeight) * 0.5f
            activePill.translationY = targetY

            if (animate && activePill.visibility == View.VISIBLE) {
                val dist = kotlin.math.abs(targetX - activePill.translationX)
                val stretchPeak = (1.10f + (dist / (tabHost.width.coerceAtLeast(1) * 4f))).coerceAtMost(1.20f)
                val moveX = ObjectAnimator.ofFloat(activePill, View.TRANSLATION_X, activePill.translationX, targetX)
                val pulseX = ObjectAnimator.ofFloat(activePill, View.SCALE_X, 1f, stretchPeak, 1f)
                val pulseY = ObjectAnimator.ofFloat(activePill, View.SCALE_Y, 1f, 0.93f, 1f)
                val animSet = AnimatorSet().apply {
                    playTogether(moveX, pulseX, pulseY)
                    duration = 280L
                    interpolator = OvershootInterpolator(1.05f)
                }
                activePill.setTag(TAG_PILL_ANIMATOR, animSet)
                animSet.start()
            } else {
                activePill.translationX = targetX
                activePill.scaleX = 1f
                activePill.scaleY = 1f
                activePill.visibility = View.VISIBLE
            }
        }

        // Expand floating bar immediately whenever user switches tabs
        if (tabHost.getTag(TAG_BAR_MINIMIZED) == true) {
            setFloatingBarMinimized(tabHost, minimized = false, animate = true)
        }

        // Refresh colors & strip gray backgrounds across all tabs
        for (i in 0 until container.childCount) {
            styleTabItem(tabHost.context, container.getChildAt(i), i == index)
        }
    }

    /**
     * Strips Bilibili's opaque / gray TintFrameLayout background & foreground from tab items
     * and applies crisp MD3 or Liquid Glass icon/label colors.
     */
    private fun styleTabItem(context: Context, itemView: View, selected: Boolean) {
        val scheme = ThemeColorHook.currentScheme(context)
        BiliIdCache.ensureInitialized(context.resources)
        val textId = BiliIdCache.tabText
        val iconId = BiliIdCache.tabIcon
        val normalLlId = BiliIdCache.normalLl

        // Eliminate ugly gray rectangle selection highlight on TintFrameLayout & inner layout
        itemView.setBackgroundColor(Color.TRANSPARENT)
        itemView.background = null
        if (normalLlId != 0) {
            itemView.findViewById<View>(normalLlId)?.apply {
                setBackgroundColor(Color.TRANSPARENT)
                background = null
                foreground = null
            }
        }

        val isMd3 = ModuleConfig.current.isMd3
        val density = context.resources.displayMetrics.density

        // Attach authentic mode-exclusive press feedback:
        // - MD3: capsule RippleDrawable
        // - Liquid Glass: ZERO gray StateListDrawable foreground (prevents stuck gray pills on long-press/drag;
        //   the overflowing AGSL water-drop lens + caustic ripple IS the authentic iOS 26 press indicator!)
        val insetH = ((if (isMd3) 8f else 4f) * density).toInt()
        val insetV = ((if (isMd3) 6f else 4f) * density).toInt()
        val pressRadius = (if (isMd3) 24f else 28f) * density
        itemView.foreground = if (isMd3) {
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = pressRadius
                setColor(Color.WHITE)
            }
            InsetDrawable(
                RippleDrawable(
                    ColorStateList.valueOf(Md3ColorScheme.withAlpha(scheme.primary, 0.16f)),
                    null,
                    mask
                ),
                insetH, insetV, insetH, insetV
            )
        } else {
            null
        }

        // Bind unified long-press & horizontal drag-to-switch controller (works identically on MD3 Docked, MD3 Floating & Liquid Glass!)
        if (itemView.getTag(TAG_TAB_PRESS_BOUND) != true) {
            itemView.setTag(TAG_TAB_PRESS_BOUND, true)
            attachUnifiedTabTouchController(itemView)
        }
        val iconColor = when {
            isMd3 && selected -> scheme.onSecondaryContainer
            selected -> scheme.primary
            else -> scheme.onSurfaceVariant
        }
        val labelColor = when {
            isMd3 && selected -> scheme.onSurface
            selected -> scheme.primary
            else -> scheme.onSurfaceVariant
        }

        val isMd3Floating = isMd3 && ModuleConfig.current.md3BottomBarStyle == Md3BottomBarStyle.FLOATING
        if (textId != 0) {
            itemView.findViewById<TextView>(textId)?.apply {
                setTextColor(labelColor)
                paint.isFakeBoldText = selected
                alpha = if (selected) 1f else 0.84f
                // Give docked MD3 7dp breathing gap below the 32dp icon pill; keep floating capsules compact (1dp)
                val topPad = ((if (isMd3 && !isMd3Floating) 7f else 1f) * density).toInt()
                if (paddingTop != topPad) {
                    setPadding(paddingLeft, topPad, paddingRight, paddingBottom)
                }
                if (isMd3) {
                    textSize = if (isMd3Floating) 11.5f else 12f
                }
            }
        }
        if (iconId != 0) {
            itemView.findViewById<ImageView>(iconId)?.apply {
                setColorFilter(iconColor)
            }
        }
    }

    /**
     * Unified press + long-press/horizontal slide-to-switch touch controller attached directly to each tab item
     * (so clickable tab items NEVER swallow ACTION_MOVE away from drag switching!).
     *
     * Supports BOTH Material Design 3 (Docked & Floating) and Apple Liquid Glass:
     * - Short tap: immediate spring micro-press + mode-exclusive ripple/highlight, passes through to Bilibili click.
     * - Long-press (180ms) OR horizontal slide (> touchSlop): enters live slide-to-switch mode where the active
     *   indicator glides smoothly under the finger with velocity-aware stretch, haptic CLOCK_TICK on tab crossings,
     *   live tab highlight preview, and spring-settle switch on release.
     */
    @SuppressLint("ClickableViewAccessibility")
    private fun attachUnifiedTabTouchController(itemView: View) {
        val touchSlop = ViewConfiguration.get(itemView.context).scaledTouchSlop.toFloat()
        val hostLoc = IntArray(2)
        val itemLoc = IntArray(2)

        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var isSliding = false
        var lastHoverIdx = -1
        var longPressRunnable: Runnable? = null

        fun applyTabPreviewHighlight(container: ViewGroup, hoverIdx: Int, animateBounce: Boolean) {
            val ctx = container.context
            val scheme = ThemeColorHook.currentScheme(ctx)
            val isMd3 = ModuleConfig.current.isMd3
            val textId = BiliIdCache.tabText
            val iconId = BiliIdCache.tabIcon
            val normalLlId = BiliIdCache.normalLl

            for (i in 0 until container.childCount) {
                val child = container.getChildAt(i)
                val sel = i == hoverIdx
                val icColor = when {
                    isMd3 && sel -> scheme.onSecondaryContainer
                    sel -> scheme.primary
                    else -> scheme.onSurfaceVariant
                }
                val lbColor = when {
                    isMd3 && sel -> scheme.onSurface
                    sel -> scheme.primary
                    else -> scheme.onSurfaceVariant
                }
                if (iconId != 0) child.findViewById<ImageView>(iconId)?.setColorFilter(icColor)
                if (textId != 0) {
                    child.findViewById<TextView>(textId)?.apply {
                        setTextColor(lbColor)
                        paint.isFakeBoldText = sel
                        alpha = if (sel) 1f else 0.84f
                    }
                }
                if (animateBounce && sel) {
                    val bounceTarget = (if (normalLlId != 0) child.findViewById<View>(normalLlId) else null) ?: child
                    bounceTarget.animate().cancel()
                    bounceTarget.animate()
                        .scaleX(1.07f).scaleY(1.07f)
                        .setDuration(90L)
                        .withEndAction {
                            bounceTarget.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                        }
                        .start()
                }
            }
        }

        fun resolveHoverIndex(container: ViewGroup, tabHost: FrameLayout, localX: Float): Int {
            val count = container.childCount
            if (count <= 1) return 0
            tabHost.getLocationInWindow(hostLoc)
            for (i in 0 until count) {
                val c = container.getChildAt(i)
                c.getLocationInWindow(itemLoc)
                val leftInHost = (itemLoc[0] - hostLoc[0]).toFloat()
                val rightInHost = leftInHost + c.width
                if (localX in leftInHost..rightInHost) return i
            }
            return ((localX / tabHost.width.toFloat().coerceAtLeast(1f)) * count)
                .toInt()
                .coerceIn(0, count - 1)
        }

        fun enterSlideMode(
            v: View,
            host: FrameLayout,
            container: ViewGroup,
            pill: View,
            backdrop: LiquidGlassBackdropView?,
            lens: LiquidGlassLensView?,
            rawX: Float,
            fromLongPress: Boolean
        ) {
            isSliding = true
            v.parent?.requestDisallowInterceptTouchEvent(true)
            v.isPressed = false
            (pill.getTag(TAG_PILL_ANIMATOR) as? AnimatorSet)?.cancel()
            (lens?.getTag(TAG_LENS_ANIMATOR) as? ValueAnimator)?.cancel()

            host.getLocationInWindow(hostLoc)
            val localX = (rawX - hostLoc[0]).coerceIn(0f, host.width.toFloat())
            val hoverIdx = resolveHoverIndex(container, host, localX)
            lastHoverIdx = hoverIdx

            val isMd3 = ModuleConfig.current.isMd3
            val density = host.resources.displayMetrics.density
            if (isMd3) {
                val pillW = pill.width.toFloat().coerceAtLeast(1f)
                val pad = 8f * density
                val clampedX = (localX - pillW * 0.5f).coerceIn(pad, (host.width - pillW - pad).coerceAtLeast(pad))

                pill.animate().cancel()
                pill.animate()
                    .translationX(clampedX)
                    .scaleX(1.09f)
                    .scaleY(1.05f)
                    .setDuration(110L)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
                applyTabPreviewHighlight(container, hoverIdx, animateBounce = true)
            } else {
                // Liquid Glass iOS 26 / Coolapk mode:
                // Keep all underlying tab icons in unselected color so ONLY the portion physically inside
                // the overflowing water-drop lens turns `scheme.primary` with convex magnification & RGB prism!
                applyTabPreviewHighlight(container, hoverIdx = -1, animateBounce = false)
                lens?.setDragActive(true, animate = true)
                val halfW = (lens?.getCurrentHalfWidth() ?: (48f * density)) + 2f * density
                val clampedCenter = localX.coerceIn(halfW, (host.width - halfW).coerceAtLeast(halfW))
                lens?.setLensCenter(clampedCenter, host.height * 0.5f)
                lens?.triggerRipple(clampedCenter, host.height * 0.5f)
                if (backdrop != null) {
                    backdrop.setActiveFocalPoint(clampedCenter, host.height * 0.5f, boost = 1.0f)
                    backdrop.markDirty()
                }
            }

            host.performHapticFeedback(
                if (fromLongPress) HapticFeedbackConstants.LONG_PRESS else HapticFeedbackConstants.CLOCK_TICK
            )
        }

        itemView.setOnTouchListener { v, ev ->
            val settings = ModuleConfig.current
            val isMd3 = settings.isMd3
            val dragEnabled = if (isMd3) settings.md3DragSwitch else settings.liquidDragSwitch
            val normalLlId = BiliIdCache.normalLl
            val targetAnim = (if (normalLlId != 0) v.findViewById<View>(normalLlId) else null) ?: v
            val host = findEnclosingTabHost(v)
            val container = host?.let { findHorizontalTabContainer(it) }
            val backdrop = host?.findViewWithTag<LiquidGlassBackdropView>(TAG_GLASS_BACKDROP)
            val pill = host?.findViewWithTag<View>(TAG_ACTIVE_PILL)
            val lens = host?.findViewWithTag<LiquidGlassLensView>(TAG_GLASS_LENS)

            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    if (host != null && host.getTag(TAG_BAR_MINIMIZED) == true) {
                        setFloatingBarMinimized(host, minimized = false, animate = true)
                    }
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    lastRawX = ev.rawX
                    isSliding = false
                    lastHoverIdx = host?.let { getActiveTabIndex(it) } ?: -1

                    // Immediate tactile press feedback
                    val downScale = if (isMd3) 0.94f else 0.92f
                    targetAnim.animate().cancel()
                    targetAnim.animate()
                        .scaleX(downScale)
                        .scaleY(downScale)
                        .setDuration(85L)
                        .setInterpolator(DecelerateInterpolator())
                        .start()

                    if (!isMd3 && host != null && backdrop != null) {
                        host.getLocationInWindow(hostLoc)
                        v.getLocationInWindow(itemLoc)
                        val tx = (itemLoc[0] - hostLoc[0]) + ev.x
                        val ty = (itemLoc[1] - hostLoc[1]) + ev.y
                        backdrop.setActiveFocalPoint(tx, ty, boost = 0.95f)
                        backdrop.markDirty()
                        lens?.triggerRipple(tx, ty)
                    }
                    if (isMd3 && pill != null && v.isSelected) {
                        pill.animate().cancel()
                        pill.animate().scaleX(1.06f).scaleY(1.04f).setDuration(90L).start()
                    }

                    // Schedule crisp 180ms long-press entry into slide-to-switch mode
                    longPressRunnable?.let { v.removeCallbacks(it) }
                    if (dragEnabled && host != null && container != null && pill != null && container.childCount > 1) {
                        val r = Runnable {
                            if (!isSliding && v.isAttachedToWindow) {
                                enterSlideMode(v, host, container, pill, backdrop, lens, lastRawX, fromLongPress = true)
                            }
                        }
                        longPressRunnable = r
                        v.postDelayed(r, 180L)
                    }
                    false
                }

                MotionEvent.ACTION_MOVE -> {
                    val vx = ev.rawX - lastRawX
                    lastRawX = ev.rawX
                    val dx = kotlin.math.abs(ev.rawX - downRawX)
                    val dy = kotlin.math.abs(ev.rawY - downRawY)

                    if (!isSliding) {
                        if (dy > touchSlop * 1.4f && dy > dx) {
                            longPressRunnable?.let { v.removeCallbacks(it) }
                            longPressRunnable = null
                            return@setOnTouchListener false
                        }
                        if (dragEnabled && dx > touchSlop && dx > dy && host != null && container != null && pill != null && container.childCount > 1) {
                            longPressRunnable?.let { v.removeCallbacks(it) }
                            longPressRunnable = null
                            targetAnim.animate().scaleX(1f).scaleY(1f).setDuration(80L).start()
                            enterSlideMode(v, host, container, pill, backdrop, lens, ev.rawX, fromLongPress = false)
                            return@setOnTouchListener true
                        }
                        return@setOnTouchListener false
                    }

                    // Active live slide tracking
                    if (host != null && container != null && pill != null) {
                        val density = host.resources.displayMetrics.density
                        host.getLocationInWindow(hostLoc)
                        // CRITICAL: subtract host.translationX from hostLoc[0] so whole-bar rubber-band
                        // NEVER feeds back into localX (eliminates edge twitching / oscillation!)
                        val restingHostLeft = hostLoc[0] - host.translationX
                        val localX = (ev.rawX - restingHostLeft).coerceIn(0f, host.width.toFloat())
                        val speedRatio = (kotlin.math.abs(vx) / (18f * density)).coerceIn(0f, 1f)

                        if (isMd3) {
                            val pillW = pill.width.toFloat().coerceAtLeast(1f)
                            val pad = 8f * density
                            val clampedX = (localX - pillW * 0.5f).coerceIn(pad, (host.width - pillW - pad).coerceAtLeast(pad))
                            val stretchX = 1.07f + speedRatio * 0.11f
                            val squashY = 0.96f - speedRatio * 0.05f
                            pill.animate().cancel()
                            pill.translationX = clampedX
                            pill.scaleX = pill.scaleX + (stretchX - pill.scaleX) * 0.35f
                            pill.scaleY = pill.scaleY + (squashY - pill.scaleY) * 0.35f
                        } else {
                            // Strictly clamp center by dynamic halfWidth so lens NEVER overflows horizontally
                            // past tabHost edges or pulls in off-screen gray space!
                            lens?.setVelocityStretch(speedRatio * 0.14f)
                            val halfW = (lens?.getCurrentHalfWidth() ?: (48f * density)) + 2f * density
                            val clampedCenter = localX.coerceIn(halfW, (host.width - halfW).coerceAtLeast(halfW))
                            lens?.setLensCenter(clampedCenter, host.height * 0.5f)
                            // Whole-bar subtle rubber-band horizontal follow (±3dp, pure translationX, zero feedback!)
                            val normOffset = ((localX - host.width * 0.5f) / (host.width * 0.5f).coerceAtLeast(1f)).coerceIn(-1f, 1f)
                            val targetBarTx = normOffset * 3.0f * density
                            host.translationX = host.translationX + (targetBarTx - host.translationX) * 0.28f
                            if (backdrop != null) {
                                backdrop.setActiveFocalPoint(clampedCenter, host.height * 0.5f, boost = 1.0f)
                                backdrop.markDirty()
                            }
                        }

                        val hoverIdx = resolveHoverIndex(container, host, localX)
                        if (hoverIdx != lastHoverIdx) {
                            lastHoverIdx = hoverIdx
                            host.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            if (isMd3) {
                                applyTabPreviewHighlight(container, hoverIdx, animateBounce = true)
                            }
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    longPressRunnable?.let { v.removeCallbacks(it) }
                    longPressRunnable = null

                    targetAnim.animate().cancel()
                    targetAnim.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(200L)
                        .setInterpolator(OvershootInterpolator(1.35f))
                        .start()

                    if (isSliding && host != null && container != null && pill != null) {
                        isSliding = false
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        if (isMd3) {
                            pill.animate().cancel()
                            pill.animate()
                                .scaleX(1f)
                                .scaleY(1f)
                                .setDuration(220L)
                                .setInterpolator(OvershootInterpolator(1.25f))
                                .start()
                        } else {
                            lens?.setDragActive(false, animate = true)
                            host.animate().cancel()
                            host.animate()
                                .translationX(0f)
                                .setDuration(260L)
                                .setInterpolator(OvershootInterpolator(1.3f))
                                .start()
                        }

                        val currentActive = getActiveTabIndex(host)
                        val targetIdx = lastHoverIdx.coerceIn(0, (container.childCount - 1).coerceAtLeast(0))
                        if (ev.actionMasked == MotionEvent.ACTION_UP) {
                            if (targetIdx != currentActive) {
                                host.setTag(TAG_LAST_SELECTED_INDEX, targetIdx)
                                container.getChildAt(targetIdx)?.performClick()
                            }
                            updateActiveTabIndicator(host, targetIdx, animate = true)
                        } else {
                            updateActiveTabIndicator(host, currentActive, animate = true)
                        }
                        return@setOnTouchListener true
                    }

                    // Short tap release
                    if (pill != null && (pill.scaleX != 1f || pill.scaleY != 1f)) {
                        pill.animate().cancel()
                        pill.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .setDuration(200L)
                            .setInterpolator(OvershootInterpolator(1.25f))
                            .start()
                    }
                    if (!isMd3 && ev.actionMasked == MotionEvent.ACTION_UP) {
                        v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    false
                }

                else -> false
            }
        }
    }

    private fun findEnclosingTabHost(view: View): FrameLayout? {
        var cur = view.parent
        var depth = 0
        while (cur is View && depth < 6) {
            if (cur is FrameLayout && cur.javaClass.name == "com.bilibili.lib.homepage.widget.TabHost") {
                return cur
            }
            cur = cur.parent
            depth++
        }
        return null
    }

    private fun ensureScrollClearance(root: View, bottomPadPx: Int) {
        if (root is ViewGroup) {
            val name = root.javaClass.name
            if (name.contains("RecyclerView")) {
                if (root.paddingBottom < bottomPadPx) {
                    root.setPadding(root.paddingLeft, root.paddingTop, root.paddingRight, bottomPadPx)
                    root.clipToPadding = false
                }
                return
            }
            for (i in 0 until root.childCount) {
                ensureScrollClearance(root.getChildAt(i), bottomPadPx)
            }
        }
    }

    private fun applyTopBar(appBar: ViewGroup) {
        val ctx = appBar.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)

        BiliIdCache.ensureInitialized(ctx.resources)
        val parent = appBar.parent as? ViewGroup
        if (parent != null) {
            // Paint coordinatorLayout + main_top_layout with scheme.surface so the status bar strip NEVER shows black!
            parent.setBackgroundColor(scheme.surface)
            if (settings.overrideGarbSkin) {
                val topBgId = BiliIdCache.mainTopBg
                if (topBgId != 0) parent.findViewById<View>(topBgId)?.visibility = View.GONE
            }
            val topLayoutId = BiliIdCache.mainTopLayout
            if (topLayoutId != 0) {
                parent.findViewById<View>(topLayoutId)?.setBackgroundColor(scheme.surface)
            }
        }

        if (settings.isMd3) {
            appBar.setBackgroundColor(scheme.surface)
            appBar.elevation = 0f
        } else {
            appBar.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
                    Md3ColorScheme.withAlpha(scheme.surface, if (scheme.isDark) 0.82f else 0.84f),
                    Md3ColorScheme.withAlpha(scheme.surfaceContainerLow, if (scheme.isDark) 0.64f else 0.68f)
                )
            )
            appBar.elevation = 0f
        }

        val searchId = BiliIdCache.expandSearch
        if (searchId != 0) {
            appBar.findViewById<View>(searchId)?.let { styleSearchBar(it) }
        }
    }

    private fun styleSearchBar(searchView: View) {
        val ctx = searchView.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density

        // Mark to prevent MagicaSakura TintLinearLayout.tint() from restoring legacy outlined drawable
        searchView.setTag(Md3SurfaceAndOverlayHook.TAG_SUPPRESS_TINT, true)

        if (settings.isMd3) {
            // Pure MD3 SearchBar: borderless solid surfaceContainerHigh 28dp full pill!
            val r = 28f * density
            searchView.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = r
                setColor(scheme.surfaceContainerHigh)
            }
            searchView.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, r)
                }
            }
            searchView.foreground = Md3SurfaceAndOverlayHook.createPressFeedbackDrawable(scheme, true, r)
            searchView.clipToOutline = true
            searchView.elevation = 0f
        } else {
            // Pure Apple Liquid Glass Search Capsule: translucent optical vertical gradient + crisp white specular rim!
            val r = 24f * density
            searchView.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (scheme.isDark) {
                    intArrayOf(
                        Color.argb(180, 56, 58, 64),
                        Color.argb(164, 36, 38, 42)
                    )
                } else {
                    intArrayOf(
                        Color.argb(236, 255, 255, 255),
                        Color.argb(214, 236, 240, 248)
                    )
                }
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = r
                setStroke(
                    (1.25f * density).toInt().coerceAtLeast(1),
                    Md3ColorScheme.withAlpha(Color.WHITE, if (scheme.isDark) 0.28f else 0.92f)
                )
            }
            searchView.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, r)
                }
            }
            searchView.foreground = Md3SurfaceAndOverlayHook.createPressFeedbackDrawable(scheme, false, r)
            searchView.clipToOutline = true
            searchView.elevation = 3f * density
        }
    }

    private fun applyTopTabStrip(strip: View) {
        val ctx = strip.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        BiliIdCache.ensureInitialized(ctx.resources)

        // Keep strip itself transparent so parent surface flows seamlessly across day/night toggles
        strip.setBackgroundColor(Color.TRANSPARENT)

        // Seamlessly unify @id/tabs_layout (bili_app_fragment_primary_multi_page.xml) with the search header surface
        val shaderContainer = strip.parent as? ViewGroup
        if (shaderContainer != null) {
            shaderContainer.clipChildren = false
            shaderContainer.clipToPadding = false
            shaderContainer.setBackgroundColor(Color.TRANSPARENT)

            val tabsLayout = shaderContainer.parent as? ViewGroup
            if (tabsLayout != null && (BiliIdCache.tabsLayout == 0 || tabsLayout.id == BiliIdCache.tabsLayout)) {
                tabsLayout.setTag(Md3SurfaceAndOverlayHook.TAG_SUPPRESS_TINT, true)
                tabsLayout.setBackgroundColor(scheme.surface)
                tabsLayout.clipChildren = false

                if (settings.overrideGarbSkin && BiliIdCache.tabsBgView != 0) {
                    tabsLayout.findViewById<View>(BiliIdCache.tabsBgView)?.visibility = View.GONE
                }
                if (BiliIdCache.divider != 0) {
                    tabsLayout.findViewById<View>(BiliIdCache.divider)?.let { div ->
                        div.setTag(Md3SurfaceAndOverlayHook.TAG_SUPPRESS_TINT, true)
                        div.setBackgroundColor(
                            if (settings.isMd3) {
                                Md3ColorScheme.withAlpha(scheme.outlineVariant, 0.25f)
                            } else {
                                Md3ColorScheme.withAlpha(
                                    if (scheme.isDark) Color.WHITE else Color.BLACK,
                                    if (scheme.isDark) 0.08f else 0.06f
                                )
                            }
                        )
                    }
                }
            }
        }

        // Bind idempotent layout listener to visually center sparse top tabs (e.g. 直播/推荐/热门) relative to full screen
        if (strip.getTag(TAG_TAB_STRIP_CENTER_BOUND) != true) {
            strip.setTag(TAG_TAB_STRIP_CENTER_BOUND, true)
            val relayoutAlign = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                alignTopTabStripToScreenCenter(strip)
            }
            strip.addOnLayoutChangeListener(relayoutAlign)
            if (strip is ViewGroup && strip.childCount > 0) {
                strip.getChildAt(0)?.addOnLayoutChangeListener(relayoutAlign)
            }
        }
        strip.post { alignTopTabStripToScreenCenter(strip) }
    }

    /**
     * Fixes the left-skew on sparse home top tabs (e.g., when only 2-4 tabs remain beside the right channel menu button).
     * Translates the entire HomePagerSlidingTabStrip as a rigid body so labels, active indicator underline,
     * and touch hit-targets remain 100% synchronized. Automatically yields (translationX = 0) when tabs overflow/scroll.
     */
    private fun alignTopTabStripToScreenCenter(strip: View) {
        if (!strip.isAttachedToWindow || strip.width <= 0 || strip !is ViewGroup || strip.childCount == 0) return
        val tabRow = strip.getChildAt(0) as? ViewGroup ?: return
        if (tabRow.childCount == 0 || tabRow.width <= 0) return

        // Only apply on the primary home multi-page tab strip (@id/tabs inside HomePageTabContainer)
        val parentContainer = strip.parent as? ViewGroup ?: return
        if (!parentContainer.javaClass.name.contains("HomePageTabContainer")) return

        val density = strip.resources.displayMetrics.density
        val screenW = strip.resources.displayMetrics.widthPixels
        if (screenW <= 0) return

        var minLeft = Int.MAX_VALUE
        var maxRight = Int.MIN_VALUE
        var visibleCount = 0
        for (i in 0 until tabRow.childCount) {
            val child = tabRow.getChildAt(i)
            if (child.visibility == View.VISIBLE && child.width > 0) {
                if (child.left < minLeft) minLeft = child.left
                if (child.right > maxRight) maxRight = child.right
                visibleCount++
            }
        }
        if (visibleCount == 0 || minLeft >= maxRight) return

        val contentWidth = maxRight - minLeft
        // If tabs are dense / scrollable, leave native scrolling behavior completely untouched
        if (contentWidth >= strip.width - (20f * density) || strip.scrollX > 0) {
            if (strip.translationX != 0f) strip.translationX = 0f
            return
        }

        val stripLoc = IntArray(2)
        strip.getLocationOnScreen(stripLoc)
        val rawStripLeft = stripLoc[0] - strip.translationX
        val rawContentLeft = rawStripLeft + tabRow.left + minLeft
        val rawContentRight = rawStripLeft + tabRow.left + maxRight
        val rawContentCenter = (rawContentLeft + rawContentRight) * 0.5f

        val desiredTx = (screenW * 0.5f) - rawContentCenter

        // Discover the leftmost visible right-side sibling obstacle (e.g. hamburger/channel drawer button)
        var rightObstacleLeft = screenW.toFloat()
        val tabsLayout = parentContainer.parent as? ViewGroup
        if (tabsLayout != null) {
            val obsLoc = IntArray(2)
            for (i in 0 until tabsLayout.childCount) {
                val sibling = tabsLayout.getChildAt(i)
                if (sibling === parentContainer || sibling.visibility != View.VISIBLE || sibling.width <= 0) continue
                if (sibling.id == BiliIdCache.divider || sibling.id == BiliIdCache.tabsBgView) continue
                sibling.getLocationOnScreen(obsLoc)
                val sibLeft = obsLoc[0].toFloat()
                if (sibLeft > screenW * 0.55f && sibLeft < rightObstacleLeft) {
                    rightObstacleLeft = sibLeft
                }
            }
        }
        if (rightObstacleLeft >= screenW - 1f) {
            val stripRight = rawStripLeft + strip.width
            rightObstacleLeft = if (stripRight < screenW - 8f * density) stripRight else (screenW - 48f * density)
        }

        val minTx = (16f * density) - rawContentLeft
        val maxTx = (rightObstacleLeft - 8f * density) - rawContentRight
        val finalTx = if (minTx <= maxTx) desiredTx.coerceIn(minTx, maxTx) else 0f

        if (kotlin.math.abs(strip.translationX - finalTx) > 0.5f) {
            strip.translationX = finalTx
        }
    }
}
