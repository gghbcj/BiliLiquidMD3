package io.github.bililiquidmd3.xposed.hooks

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Outline
import android.graphics.PorterDuff
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.util.SparseArray
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.PopupWindow
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.bililiquidmd3.config.ModuleConfig
import io.github.bililiquidmd3.design.Md3ColorScheme
import io.github.bililiquidmd3.xposed.BiliIdCache
import io.github.bililiquidmd3.xposed.HookDiagnostics
import java.lang.ref.WeakReference

/**
 * Global Surface, Card, Overlay, and System Bar hooks for com.bilibili.app.in 3.20.4:
 *
 * Key v1.2 fixes based on real-device QA:
 * 1. Hooks android.view.View.onAttachedToWindow() ONCE instead of subclass methods that don't exist
 *    (so HomeAppBarLayout, expand_search, ForegroundConstraintLayout, RoundCircleFrameLayout, and TagView
 *    ALL reliably fire!).
 * 2. Strips the inner 4dp-corner TintView inside Pegasus cards (shape_roundrect_bottom_daynight_white_corner_4)
 *    and blocks MagicaSakura tint() from restoring legacy backgrounds on our styled views.
 * 3. Uses ThemeColorHook.isBilibiliNightMode() to set crisp white status bar icons in Bilibili's
 *    in-app dark mode, updating immediately onActivityResume and on in-app theme toggle!
 * 4. Polishes HomeUserCenterFragment ("我的") dark-mode VIP card contrast and rounded containers.
 */
object Md3SurfaceAndOverlayHook {

    private const val TAG = "[BiliLiquidMD3:Surface]"
    private const val TAG_DRAG_HANDLE = 0x5B110102
    const val TAG_SUPPRESS_TINT = 0x5B110103
    private const val TAG_STYLE_SIG = 0x5B110104
    private const val TAG_PREF_LIST_BOUND = 0x5B110105
    private const val TAG_MINE_RV_BOUND = 0x5B110106
    private const val TAG_PLAYER_MENU_BOUND = 0x5B110107

    // Shared ViewOutlineProviders keyed by radiusPx -> eliminates thousands of anonymous allocations during scroll
    private val fullRoundOutlines = SparseArray<ViewOutlineProvider>()
    private val topRoundOutlines = SparseArray<ViewOutlineProvider>()
    private val bottomRoundOutlines = SparseArray<ViewOutlineProvider>()

    private fun sharedRoundOutline(radiusPx: Float): ViewOutlineProvider {
        val key = radiusPx.toInt().coerceAtLeast(1)
        return fullRoundOutlines.get(key) ?: object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }.also { fullRoundOutlines.put(key, it) }
    }

    private fun sharedTopRoundOutline(radiusPx: Float): ViewOutlineProvider {
        val key = radiusPx.toInt().coerceAtLeast(1)
        return topRoundOutlines.get(key) ?: object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height + key, radiusPx)
            }
        }.also { topRoundOutlines.put(key, it) }
    }

    private fun sharedBottomRoundOutline(radiusPx: Float): ViewOutlineProvider {
        val key = radiusPx.toInt().coerceAtLeast(1)
        return bottomRoundOutlines.get(key) ?: object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, -key, view.width, view.height, radiusPx)
            }
        }.also { bottomRoundOutlines.put(key, it) }
    }

    /**
     * Mode-exclusive press feedback:
     * - MD3: authentic tonal RippleDrawable clipped to the exact corner radii.
     * - Liquid Glass: crisp Apple iOS 26 Touch Highlight StateListDrawable (no Android circular ripple).
     */
    fun createPressFeedbackDrawable(
        scheme: Md3ColorScheme,
        isMd3: Boolean,
        radiusPx: Float
    ): Drawable {
        val radii = floatArrayOf(radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx, radiusPx)
        return createPressFeedbackDrawable(scheme, isMd3, radii)
    }

    fun createPressFeedbackDrawable(
        scheme: Md3ColorScheme,
        isMd3: Boolean,
        cornerRadii: FloatArray
    ): Drawable {
        return if (isMd3) {
            val mask = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                this.cornerRadii = cornerRadii
                setColor(Color.WHITE)
            }
            RippleDrawable(
                ColorStateList.valueOf(Md3ColorScheme.withAlpha(scheme.primary, 0.14f)),
                null,
                mask
            )
        } else {
            val pressed = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                this.cornerRadii = cornerRadii
                setColor(
                    if (scheme.isDark) Color.argb(30, 255, 255, 255)
                    else Color.argb(18, 0, 0, 0)
                )
            }
            StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), pressed)
                addState(intArrayOf(), ColorDrawable(Color.TRANSPARENT))
            }
        }
    }

    @Volatile
    private var currentActivityRef: WeakReference<Activity>? = null

    private val activeMineRoots = mutableListOf<WeakReference<ViewGroup>>()
    private val activeFeedCards = mutableListOf<WeakReference<ViewGroup>>()
    private val activeDynamicCards = mutableListOf<WeakReference<ViewGroup>>()
    private val activeSearchChips = mutableListOf<WeakReference<View>>()
    private val activeSearchDiscoverCards = mutableListOf<WeakReference<ViewGroup>>()
    private val activeVideoDetailContainers = mutableListOf<WeakReference<ViewGroup>>()
    private val activeMineModuleCards = mutableListOf<WeakReference<ViewGroup>>()

    private val PLAYER_ACTIVITY_KEYWORDS = listOf(
        "StoryVideoActivity",
        "StoryTransparentActivity",
        "LiveRoomActivity",
        "Player",
        "Camera",
        "Capture",
        "PreviewTransparentActivity"
    )

    fun install(classLoader: ClassLoader) {
        hookEdgeToEdgeActivities()
        hookGlobalViewAttached()
        hookTintSuppression(classLoader)
        hookUserCenterMine(classLoader)
        hookStoryFollowWidget(classLoader)
        hookDialogsAndPopups()
        hookPlayerDanmakuSeekBars(classLoader)
    }

    fun refreshCurrentActivitySystemBars() {
        val act = currentActivityRef?.get()
        if (act != null && !act.isFinishing && !act.isDestroyed) {
            runCatching { applySystemBars(act) }
        }
        // Snapshot every tracked list before iterating to guarantee zero ConcurrentModificationException on hot reload!
        refreshWeakViews(activeMineRoots) { polishMineRoot(it) }
        if (shouldStyleCards()) {
            refreshWeakViews(activeFeedCards) { styleFeedCard(it) }
            refreshWeakViews(activeDynamicCards) { styleDynamicCard(it) }
        }
        if (ModuleConfig.current.polishSecondaryPages) {
            refreshWeakViews(activeSearchChips) { styleSearchTagChip(it) }
            refreshWeakViews(activeSearchDiscoverCards) { styleSearchDiscoverCard(it) }
            refreshWeakViews(activeVideoDetailContainers) { styleVideoDetailContent(it) }
            refreshWeakViews(activeMineModuleCards) { styleMineModuleCard(it) }
        }
    }

    private fun <T : View> refreshWeakViews(list: MutableList<WeakReference<T>>, action: (T) -> Unit) {
        list.removeAll { it.get() == null || it.get()?.isAttachedToWindow != true }
        for (ref in list.toList()) {
            val v = ref.get() ?: continue
            if (v.isAttachedToWindow) {
                runCatching { action(v) }
            }
        }
    }

    private fun shouldStyleCards(): Boolean {
        val s = ModuleConfig.current
        if (!s.enabled) return false
        return if (s.isMd3) s.md3Cards else s.liquidCards
    }

    private fun shouldStyleOverlays(): Boolean {
        val s = ModuleConfig.current
        if (!s.enabled) return false
        return if (s.isMd3) s.md3DialogsAndSheets else s.liquidDialogs
    }

    private fun hookEdgeToEdgeActivities() {
        XposedHelpers.findAndHookMethod(
            Activity::class.java,
            "onCreate",
            Bundle::class.java,
            object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    // HiltApplication.onCreate() is now 100% finished -> safe to sync Bilibili's in-app night mode
                    // BEFORE the Activity inflates its layout!
                    runCatching {
                        BiliIdCache.ensureInitialized(activity.resources)
                        ThemeColorHook.syncNightModeState(activity)
                    }
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    currentActivityRef = WeakReference(activity)
                    applySystemBars(activity)
                }
            }
        )

        XposedHelpers.findAndHookMethod(
            Activity::class.java,
            "onResume",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val activity = param.thisObject as? Activity ?: return
                    currentActivityRef = WeakReference(activity)
                    runCatching {
                        BiliIdCache.ensureInitialized(activity.resources)
                        ThemeColorHook.syncNightModeState(activity)

                        // Live hot-reload: if user tweaked module settings (palette, glass sliders, or MD3<->LG),
                        // repaint active chrome & cards immediately without needing force-stop!
                        if (ModuleConfig.reloadIfChanged()) {
                            ThemeColorHook.invalidatePaletteCache()
                            ThemeColorHook.warmUpPalettes(activity, syncBilibiliNightMode = true)
                            refreshCurrentActivitySystemBars()
                            LiquidNavigationHook.refreshAllActiveBars()
                        } else {
                            applySystemBars(activity)
                        }
                    }
                }
            }
        )
    }

    private val FULL_BLEED_EDGE_ACTIVITIES = listOf(
        "tv.danmaku.bili.MainActivityV2",
        "tv.danmaku.bili.fakepage.FakeMainActivityV2",
        "com.bilibili.app.authorspace.ui.AuthorSpaceActivity"
    )

    private fun applySystemBars(activity: Activity) {
        val settings = ModuleConfig.current
        if (!settings.enabled || !settings.edgeToEdge) return
        val actName = activity.javaClass.name
        if (PLAYER_ACTIVITY_KEYWORDS.any { actName.contains(it, ignoreCase = true) }) return

        runCatching {
            val window = activity.window ?: return
            val isDark = ThemeColorHook.isBilibiliNightMode(activity)
            val scheme = ThemeColorHook.currentScheme(activity, forceDark = isDark)
            val isFullBleed = FULL_BLEED_EDGE_ACTIVITIES.any { actName.equals(it, ignoreCase = true) }

            window.setBackgroundDrawable(ColorDrawable(scheme.surface))
            window.decorView.setBackgroundColor(scheme.surface)

            // Only draw behind system bars on verified full-bleed pages (MainActivityV2 with floating glass bar,
            // AuthorSpaceActivity with header cover). Secondary pages like WatchLater ("稍后再看") and History
            // ("历史记录") do NOT reserve top status-bar insets natively, so forcing decorFitsSystemWindows=false
            // caused their top toolbars ("取消管理", search/edit icons) to collide with the status bar!
            // Using surface-matched statusBarColor with decorFitsSystemWindows=true keeps them visually seamless
            // while guaranteeing zero overlap across ALL secondary activities.
            @Suppress("DEPRECATION")
            window.statusBarColor = if (isFullBleed) Color.TRANSPARENT else scheme.surface
            @Suppress("DEPRECATION")
            window.navigationBarColor = if (isFullBleed) Color.TRANSPARENT else scheme.surface
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
                @Suppress("DEPRECATION")
                window.isStatusBarContrastEnforced = false
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                @Suppress("DEPRECATION")
                window.setDecorFitsSystemWindows(!isFullBleed)
                val mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                val appearance = if (!isDark) mask else 0
                window.insetsController?.setSystemBarsAppearance(appearance, mask)
            } else {
                @Suppress("DEPRECATION")
                var flags = window.decorView.systemUiVisibility
                if (isFullBleed) {
                    flags = flags or
                        View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                }
                @Suppress("DEPRECATION")
                if (!isDark) {
                    flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                } else {
                    flags = flags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv() and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
                }
                @Suppress("DEPRECATION")
                window.decorView.systemUiVisibility = flags
            }
        }
    }

    /**
     * Single ultra-fast View.onAttachedToWindow() hook catching classes that do NOT override onAttachedToWindow:
     * - HomeAppBarLayout, HomePagerSlidingTabStrip, @id/expand_search
     * - ForegroundConstraintLayout (Pegasus home video cards)
     * - RoundCircleFrameLayout (Pegasus card thumbnail containers)
     * - TagView (video chips/badges)
     */
    private fun hookGlobalViewAttached() {
        XposedHelpers.findAndHookMethod(
            View::class.java,
            "onAttachedToWindow",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!ModuleConfig.current.enabled) return
                    val view = param.thisObject as? View ?: return
                    BiliIdCache.ensureInitialized(view.resources)
                    val name = view.javaClass.name

                    // 1. Dispatch top bar / search bar / top tab strip (using cached BiliIdCache -> 0 getIdentifier!)
                    if (name == "tv.danmaku.bili.ui.main2.widget.HomeAppBarLayout" ||
                        name == "com.bilibili.lib.homepage.widget.HomePagerSlidingTabStrip" ||
                        (BiliIdCache.expandSearch != 0 && view.id == BiliIdCache.expandSearch)
                    ) {
                        LiquidNavigationHook.onTopBarViewAttached(view)
                        return
                    }

                    // 1a. Portrait Story fullscreen "+ 关注" button (`StoryFollowWidget` extends `StoryFollowView`)
                    if (name.contains("StoryFollow")) {
                        applyStoryFollowTheme(view)
                        return
                    }

                    // 1b. Secondary pages polish: VIP entrance banner, Search input/chips, VideoDetail content/comment, Dynamic cards, Mine sections
                    if (ModuleConfig.current.polishSecondaryPages) {
                        val vid = view.id
                        if (vid != View.NO_ID) {
                            BiliIdCache.ensureInitialized(view.resources)
                            if (BiliIdCache.headerInfoVipEntrance != 0 && vid == BiliIdCache.headerInfoVipEntrance && view is ViewGroup) {
                                view.post { if (view.isAttachedToWindow) runCatching { styleVipEntranceCard(view) } }
                                return
                            }
                            if ((BiliIdCache.searchInputLayout != 0 && vid == BiliIdCache.searchInputLayout) ||
                                (BiliIdCache.fakeInputLayout != 0 && vid == BiliIdCache.fakeInputLayout)
                            ) {
                                view.post { if (view.isAttachedToWindow) runCatching { stylePillInputBar(view) } }
                                return
                            }
                            // Multi-line comment editor box & comment popup panel (fixes cramped padding & pink send button!)
                            if ((BiliIdCache.realInputLayout != 0 && vid == BiliIdCache.realInputLayout) ||
                                (BiliIdCache.editContainer != 0 && vid == BiliIdCache.editContainer)
                            ) {
                                view.post { if (view.isAttachedToWindow) runCatching { styleMultilineCommentBox(view) } }
                                return
                            }
                            if (BiliIdCache.inputContainer != 0 && vid == BiliIdCache.inputContainer && view is ViewGroup) {
                                view.post { if (view.isAttachedToWindow) runCatching { styleCommentSheetContainer(view) } }
                                return
                            }
                            if (BiliIdCache.commentSend != 0 && vid == BiliIdCache.commentSend) {
                                view.post { if (view.isAttachedToWindow) runCatching { styleCommentSendButton(view) } }
                                return
                            }
                            // VideoDetail interactive widgets (UP charge/follow & comment action bar)
                            if (BiliIdCache.chargeContainer != 0 && vid == BiliIdCache.chargeContainer) {
                                view.post { if (view.isAttachedToWindow) runCatching { styleVideoInteractivePill(view) } }
                                return
                            }
                            if (BiliIdCache.likeButton != 0 && vid == BiliIdCache.likeButton) {
                                view.post { if (view.isAttachedToWindow) runCatching { styleCommentActionRow(view) } }
                                return
                            }
                            // Player management right-side settings drawer & landscape danmaku settings drawer
                            if ((BiliIdCache.settingParent != 0 && vid == BiliIdCache.settingParent && view is ViewGroup) ||
                                (BiliIdCache.panelContent != 0 && vid == BiliIdCache.panelContent && view is ViewGroup) ||
                                (BiliIdCache.noSleepTimer != 0 && vid == BiliIdCache.noSleepTimer) ||
                                (BiliIdCache.playerBlockBasic != 0 && vid == BiliIdCache.playerBlockBasic && view is ViewGroup) ||
                                (BiliIdCache.optionsBlockGroup != 0 && vid == BiliIdCache.optionsBlockGroup && view is ViewGroup) ||
                                (BiliIdCache.danmakuSectionSettings != 0 && vid == BiliIdCache.danmakuSectionSettings && view is ViewGroup) ||
                                (BiliIdCache.danmakuSettingsGroup != 0 && vid == BiliIdCache.danmakuSettingsGroup && view is ViewGroup) ||
                                (BiliIdCache.seekbarContainer != 0 && vid == BiliIdCache.seekbarContainer && view is ViewGroup) ||
                                (BiliIdCache.playerOptionsDanmakuSwitch != 0 && vid == BiliIdCache.playerOptionsDanmakuSwitch)
                            ) {
                                view.post {
                                    if (view.isAttachedToWindow) runCatching {
                                        val root = (view as? ViewGroup) ?: (view.parent as? ViewGroup)
                                        if (root != null) stylePlayerManagementDrawer(root)
                                    }
                                }
                                return
                            }
                            if (BiliIdCache.tagName != 0 && vid == BiliIdCache.tagName) {
                                trackWeak(activeSearchChips, view, 80)
                                view.post { if (view.isAttachedToWindow) runCatching { styleSearchTagChip(view) } }
                                return
                            }
                            if (BiliIdCache.titleContainer != 0 && vid == BiliIdCache.titleContainer) {
                                val discoverCard = view.parent as? ViewGroup
                                if (discoverCard != null && discoverCard.javaClass.name.contains("TintConstraintLayout")) {
                                    trackWeak(activeSearchDiscoverCards, discoverCard, 48)
                                    discoverCard.post { if (discoverCard.isAttachedToWindow) runCatching { styleSearchDiscoverCard(discoverCard) } }
                                }
                                return
                            }
                            if (BiliIdCache.contentContainer != 0 && vid == BiliIdCache.contentContainer && view is ViewGroup &&
                                name.contains("TouchAwareConstraintLayout")
                            ) {
                                trackWeak(activeVideoDetailContainers, view, 8)
                                view.post { if (view.isAttachedToWindow) runCatching { styleVideoDetailContent(view) } }
                                return
                            }
                            if (BiliIdCache.dyList != 0 && vid == BiliIdCache.dyList) {
                                view.post {
                                    if (view.isAttachedToWindow) runCatching {
                                        val scheme = ThemeColorHook.currentScheme(view.context)
                                        view.setBackgroundColor(scheme.surface)
                                    }
                                }
                                return
                            }
                            if (BiliIdCache.followingCardRoot != 0 && vid == BiliIdCache.followingCardRoot && view is ViewGroup && shouldStyleCards()) {
                                trackWeak(activeDynamicCards, view, 40)
                                view.post { if (view.isAttachedToWindow) runCatching { styleDynamicCard(view) } }
                                return
                            }
                            if (BiliIdCache.itemRecycle != 0 && vid == BiliIdCache.itemRecycle && view is ViewGroup) {
                                val moduleCard = view.parent as? ViewGroup
                                if (moduleCard != null) {
                                    trackWeak(activeMineModuleCards, moduleCard, 16)
                                    moduleCard.post { if (moduleCard.isAttachedToWindow) runCatching { styleMineModuleCard(moduleCard) } }
                                }
                                return
                            }
                            // Tail pages: Favorites folder / Favorites media item / Author Space video card
                            if ((BiliIdCache.cover11 != 0 && vid == BiliIdCache.cover11) ||
                                (BiliIdCache.flWrapper != 0 && vid == BiliIdCache.flWrapper) ||
                                (BiliIdCache.statsLayout != 0 && vid == BiliIdCache.statsLayout)
                            ) {
                                view.post { if (view.isAttachedToWindow) runCatching { styleTailPageItemFromAnchor(view) } }
                                return
                            }
                        }
                    }

                    // 1c. Danmaku SeekBar widgets (PlayerMinMaxLabelSeekBar / Box) — catch dynamically added SeekBars
                    if (ModuleConfig.current.polishSecondaryPages &&
                        (name.endsWith("PlayerMinMaxLabelSeekBar") || name.endsWith("PlayerMinMaxLabelSeekBarBox")) &&
                        view is ViewGroup
                    ) {
                        view.post { if (view.isAttachedToWindow) runCatching { stylePlayerManagementDrawer(view) } }
                        return
                    }

                    if (!shouldStyleCards()) return

                    // 2. Pegasus dual-column & large video cards
                    if (name == "tv.danmaku.bili.widget.ForegroundConstraintLayout" && view is ViewGroup) {
                        if (activeFeedCards.size > 60) activeFeedCards.removeAll { it.get() == null || it.get()?.isAttachedToWindow != true }
                        if (activeFeedCards.none { it.get() === view }) activeFeedCards.add(WeakReference(view))
                        view.post { if (view.isAttachedToWindow) runCatching { styleFeedCard(view) } }
                        return
                    }

                    // 3. Pegasus card thumbnail containers
                    if (name == "com.bilibili.app.comm.list.common.widget.RoundCircleFrameLayout") {
                        view.post { if (view.isAttachedToWindow) runCatching { styleCoverThumbnail(view) } }
                        return
                    }

                    // 4. TagView chips (shared OutlineProvider)
                    if (name == "com.bilibili.app.comm.list.widget.tag.TagView") {
                        val rDp = if (ModuleConfig.current.isMd3) 8f else 10f
                        val radiusPx = rDp * view.resources.displayMetrics.density
                        view.outlineProvider = sharedRoundOutline(radiusPx)
                        view.clipToOutline = true
                    }
                }
            }
        )
        XposedBridge.log("$TAG Installed global View.onAttachedToWindow dispatcher")
    }

    /**
     * Prevents MagicaSakura Tint* widgets from overwriting backgrounds we intentionally replaced
     * (e.g. @id/expand_search and the inner 4dp card bottom TintView).
     */
    private fun hookTintSuppression(classLoader: ClassLoader) {
        val suppressHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val view = param.thisObject as? View ?: return
                if (view.getTag(TAG_SUPPRESS_TINT) == true) {
                    param.result = null
                }
            }
        }
        for (clsName in listOf(
            "com.bilibili.magicasakura.widgets.TintView",
            "com.bilibili.magicasakura.widgets.TintLinearLayout",
            "com.bilibili.magicasakura.widgets.TintFrameLayout",
            "com.bilibili.magicasakura.widgets.TintConstraintLayout",
            "com.bilibili.magicasakura.widgets.TintTextView"
        )) {
            val c = XposedHelpers.findClassIfExists(clsName, classLoader) ?: continue
            runCatching { XposedHelpers.findAndHookMethod(c, "tint", suppressHook) }
            runCatching { XposedHelpers.findAndHookMethod(c, "setBackgroundResource", Int::class.javaPrimitiveType, suppressHook) }
        }
    }

    private fun styleFeedCard(card: ViewGroup) {
        val ctx = card.context
        BiliIdCache.ensureInitialized(ctx.resources)

        // 0. NEVER style Settings/Preference rows (bili_app_layout_preference.xml) as standalone 18dp video cards!
        //    Route them to authentic iOS / MD3 Inset Grouped Settings List styling.
        if (isPreferenceRow(card)) {
            stylePreferenceRow(card)
            return
        }

        // 1. Distinguish VideoDetail horizontal related cards & History rows (bili_app_list_item_history_video/live.xml,
        //    bili_app_list_item_video_detail_related.xml, theseus_detail_related_resource_card.xml) from Home Pegasus grid cards.
        if (ModuleConfig.current.polishSecondaryPages) {
            val coverLayoutView = if (BiliIdCache.coverLayout != 0) card.findViewById<View>(BiliIdCache.coverLayout) else null
            val relCover = coverLayoutView
                ?: (if (BiliIdCache.cover != 0) card.findViewById<View>(BiliIdCache.cover) else null)
                ?: (if (BiliIdCache.ivOperationCover != 0) card.findViewById<View>(BiliIdCache.ivOperationCover) else null)
            val hasGridThumb = (0 until card.childCount).any {
                card.getChildAt(it).javaClass.name == "com.bilibili.app.comm.list.common.widget.RoundCircleFrameLayout"
            }
            if (relCover != null && !hasGridThumb) {
                styleVideoDetailRelatedCard(card, relCover)
                return
            }
        }

        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density
        val radiusDp = if (settings.isMd3) settings.md3CardRadiusDp else 18f

        val sig = (if (settings.isMd3) 1 else 2) * 31 +
            (if (settings.md3Ripples) 7 else 3) * 13 +
            scheme.surfaceContainerLow * 31 +
            scheme.outlineVariant * 17 +
            radiusDp.toInt()
        if (card.getTag(TAG_STYLE_SIG) == sig && card.background != null) {
            return
        }
        card.setTag(TAG_STYLE_SIG, sig)

        // Hide/clear the inner TintView that paints a 4dp white bottom rectangle over our rounded card
        for (i in 0 until card.childCount) {
            val child = card.getChildAt(i)
            if (child.javaClass.name == "com.bilibili.magicasakura.widgets.TintView") {
                child.setTag(TAG_SUPPRESS_TINT, true)
                child.setBackgroundColor(Color.TRANSPARENT)
                child.background = null
            }
        }

        val radiusPx = radiusDp * density

        if (settings.isMd3) {
            val cardShape = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(scheme.surfaceContainerLow)
                setStroke(
                    (1f * density).toInt().coerceAtLeast(1),
                    Md3ColorScheme.withAlpha(scheme.outlineVariant, if (scheme.isDark) 0.48f else 0.62f)
                )
            }
            card.background = cardShape
            // Authentic MD3 Ripple state layer on tap
            card.foreground = if (settings.md3Ripples) {
                createPressFeedbackDrawable(scheme, true, radiusPx)
            } else null
            card.elevation = 0f
        } else {
            card.foreground = createPressFeedbackDrawable(scheme, false, radiusPx)
            card.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(scheme.surfaceContainerLow)
            }
            card.elevation = if (scheme.isDark) 0f else 2f * density
        }
        card.outlineProvider = sharedRoundOutline(radiusPx)
        card.clipToOutline = true
    }

    /**
     * Identifies Bilibili Settings / Preference rows (bili_app_layout_preference.xml, push/silence/permission settings)
     * which also use ForegroundConstraintLayout as root.
     */
    private fun isPreferenceRow(view: View): Boolean {
        if (view !is ViewGroup) return false
        if (view.findViewById<View>(android.R.id.title) != null ||
            view.findViewById<View>(android.R.id.widget_frame) != null
        ) return true
        val wfId = BiliIdCache.widgetFrame
        val indId = BiliIdCache.indicator
        if ((wfId != 0 && view.findViewById<View>(wfId) != null) ||
            (indId != 0 && view.findViewById<View>(indId) != null)
        ) return true
        return false
    }

    /**
     * Styles Bilibili Settings pages as authentic iOS 26 Inset Grouped List (Liquid Glass)
     * or MD3 Expressive Grouped Settings (MD3):
     * - Groups adjacent preference rows seamlessly (top corners on first row, square middle rows, bottom corners on last row).
     * - Draws crisp 16dp-inset hairline separators between rows within the same group.
     * - Applies exact corner-matched MD3 Ripple or iOS Touch Highlight press feedback.
     */
    private fun stylePreferenceRow(row: ViewGroup) {
        val parent = row.parent as? ViewGroup
        if (parent != null && parent.javaClass.name.contains("RecyclerView")) {
            val scheme = ThemeColorHook.currentScheme(parent.context)
            parent.setBackgroundColor(scheme.surface)
            if (parent.getTag(TAG_PREF_LIST_BOUND) != true) {
                parent.setTag(TAG_PREF_LIST_BOUND, true)
                parent.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                    refreshPreferenceGroupCorners(parent)
                }
            }
            refreshPreferenceGroupCorners(parent)
        } else {
            applyPreferenceRowShape(row, isFirst = true, isLast = true)
        }
    }

    private fun refreshPreferenceGroupCorners(rv: ViewGroup) {
        val density = rv.resources.displayMetrics.density
        val visible = ArrayList<View>(rv.childCount)
        for (i in 0 until rv.childCount) {
            val c = rv.getChildAt(i)
            if (c.visibility == View.VISIBLE && c.height > 0) {
                visible.add(c)
            }
        }
        if (visible.isEmpty()) return
        visible.sortBy { it.top }

        val gapTolerancePx = (5f * density).toInt()
        for (i in visible.indices) {
            val cur = visible[i]
            if (cur !is ViewGroup || !isPreferenceRow(cur)) continue
            val prev = if (i > 0) visible[i - 1] else null
            val next = if (i + 1 < visible.size) visible[i + 1] else null
            val isFirst = prev == null || !isPreferenceRow(prev) || kotlin.math.abs(cur.top - prev.bottom) > gapTolerancePx
            val isLast = next == null || !isPreferenceRow(next) || kotlin.math.abs(next.top - cur.bottom) > gapTolerancePx
            applyPreferenceRowShape(cur, isFirst, isLast)
        }
    }

    private fun applyPreferenceRowShape(row: ViewGroup, isFirst: Boolean, isLast: Boolean) {
        val ctx = row.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density

        val rDp = if (settings.isMd3) 20f else 14f
        val r = rDp * density
        val groupBits = (if (isFirst) 1 else 0) or (if (isLast) 2 else 0)
        val sig = 0x70 * 31 +
            groupBits * 17 +
            (if (settings.isMd3) 1 else 2) * 13 +
            scheme.surfaceContainerLow * 31 +
            scheme.outlineVariant * 7
        if (row.getTag(TAG_STYLE_SIG) == sig && row.background != null) return
        row.setTag(TAG_STYLE_SIG, sig)

        val lp = row.layoutParams as? ViewGroup.MarginLayoutParams
        if (lp != null) {
            val insetH = (16f * density).toInt()
            if (lp.leftMargin != insetH || lp.rightMargin != insetH) {
                lp.leftMargin = insetH
                lp.rightMargin = insetH
                row.layoutParams = lp
            }
        }

        val topR = if (isFirst) r else 0f
        val botR = if (isLast) r else 0f
        val radii = floatArrayOf(topR, topR, topR, topR, botR, botR, botR, botR)

        val fill = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = radii
            setColor(scheme.surfaceContainerLow)
        }

        row.background = if (!isLast) {
            val hairlineColor = if (settings.isMd3) {
                Md3ColorScheme.withAlpha(scheme.outlineVariant, if (scheme.isDark) 0.30f else 0.42f)
            } else {
                Md3ColorScheme.withAlpha(
                    if (scheme.isDark) Color.WHITE else Color.BLACK,
                    if (scheme.isDark) 0.10f else 0.08f
                )
            }
            val dividerDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(hairlineColor)
                setSize(-1, (0.6f * density).toInt().coerceAtLeast(1))
            }
            val insetPx = (16f * density).toInt()
            LayerDrawable(arrayOf(fill, dividerDrawable)).apply {
                setLayerGravity(1, Gravity.BOTTOM or Gravity.FILL_HORIZONTAL)
                setLayerInset(1, insetPx, 0, insetPx, 0)
            }
        } else {
            fill
        }

        row.elevation = 0f
        row.foreground = createPressFeedbackDrawable(scheme, settings.isMd3, radii)
        when {
            isFirst && isLast -> {
                row.outlineProvider = sharedRoundOutline(r)
                row.clipToOutline = true
            }
            isFirst -> {
                row.outlineProvider = sharedTopRoundOutline(r)
                row.clipToOutline = true
            }
            isLast -> {
                row.outlineProvider = sharedBottomRoundOutline(r)
                row.clipToOutline = true
            }
            else -> {
                row.clipToOutline = false
            }
        }
    }

    private fun styleCoverThumbnail(thumb: View) {
        val settings = ModuleConfig.current
        val density = thumb.resources.displayMetrics.density
        val radiusDp = if (settings.isMd3) settings.md3CardRadiusDp else 18f
        val r = radiusDp * density
        thumb.outlineProvider = sharedTopRoundOutline(r)
        thumb.clipToOutline = true
    }

    /**
     * Polishes HomeUserCenterFragment ("我的") so VIP banner doesn't blind in dark mode
     * and sections adopt clean MD3 / Apple rounded container grouping.
     */
    private fun hookUserCenterMine(classLoader: ClassLoader) {
        val mineFrag = XposedHelpers.findClassIfExists(
            "tv.danmaku.bili.ui.main2.mine.HomeUserCenterFragment", classLoader
        ) ?: return

        runCatching {
            XposedHelpers.findAndHookMethod(
                mineFrag,
                "onViewCreated",
                View::class.java,
                Bundle::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!ModuleConfig.current.enabled) return
                        val root = param.args[0] as? ViewGroup ?: return
                        if (activeMineRoots.none { it.get() === root }) {
                            activeMineRoots.add(WeakReference(root))
                        }
                        root.post { polishMineRoot(root) }
                    }
                }
            )
            XposedBridge.log("$TAG Hooked HomeUserCenterFragment")
        }
    }

    /**
     * v2.5.2 Story Portrait "+ 关注" Button (`StoryFollowView` / `StoryFollowButton` / `StoryFollowWidget`):
     * `story_controller_include_upper_info_section.xml` sets `app:notFollowedBackground="@color/Pi5_u"`
     * which is read via `TypedArray.getColor()` in `StoryFollowView`'s constructor, bypassing `Resources.getColor`.
     * Hooking its constructors & setters syncs the pill background and text color with the active dark theme accent.
     */
    private fun hookStoryFollowWidget(classLoader: ClassLoader) {
        val storyFollowCls = XposedHelpers.findClassIfExists(
            "com.bilibili.video.story.view.follow.StoryFollowView",
            classLoader
        ) ?: return

        HookDiagnostics.guarded("StoryFollowView.ctor") {
            XposedBridge.hookAllConstructors(
                storyFollowCls,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val view = param.thisObject as? View ?: return
                        applyStoryFollowTheme(view)
                    }
                }
            )
        }
        HookDiagnostics.guarded("StoryFollowView.setNotFollowedBackground") {
            XposedHelpers.findAndHookMethod(
                storyFollowCls,
                "setNotFollowedBackground",
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!ModuleConfig.current.enabled) return
                        val view = param.thisObject as? View ?: return
                        val darkScheme = ThemeColorHook.currentScheme(view.context, forceDark = true)
                        param.args[0] = darkScheme.primary
                    }
                }
            )
        }
        HookDiagnostics.guarded("StoryFollowView.setNotFollowedTextColor") {
            XposedHelpers.findAndHookMethod(
                storyFollowCls,
                "setNotFollowedTextColor",
                Int::class.javaPrimitiveType,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!ModuleConfig.current.enabled) return
                        val view = param.thisObject as? View ?: return
                        val darkScheme = ThemeColorHook.currentScheme(view.context, forceDark = true)
                        param.args[0] = darkScheme.onPrimary
                    }
                }
            )
        }
    }

    private fun applyStoryFollowTheme(view: View) {
        if (!ModuleConfig.current.enabled) return
        val darkScheme = ThemeColorHook.currentScheme(view.context, forceDark = true)
        runCatching {
            XposedHelpers.callMethod(view, "setNotFollowedBackground", darkScheme.primary)
            XposedHelpers.callMethod(view, "setNotFollowedTextColor", darkScheme.onPrimary)
            view.invalidate()
        }
    }

    private fun polishMineRoot(root: ViewGroup) {
        val ctx = root.context
        val settings = ModuleConfig.current
        val isDark = ThemeColorHook.isBilibiliNightMode(ctx)
        val scheme = ThemeColorHook.currentScheme(ctx, forceDark = isDark)
        root.setBackgroundColor(scheme.surface)
        if (!settings.polishSecondaryPages) return

        BiliIdCache.ensureInitialized(ctx.resources)
        if (BiliIdCache.mainTopLayout != 0) {
            root.findViewById<View>(BiliIdCache.mainTopLayout)?.setBackgroundColor(scheme.surface)
        }
        if (settings.overrideGarbSkin && BiliIdCache.mainTopBgImageView != 0) {
            root.findViewById<View>(BiliIdCache.mainTopBgImageView)?.visibility = View.GONE
        }
        val vipId = BiliIdCache.headerInfoVipEntrance
        if (vipId != 0) {
            root.findViewById<ViewGroup>(vipId)?.let { styleVipEntranceCard(it) }
        }

        // Also style after RecyclerView / async Mine sections finish inflating
        root.postDelayed({
            if (!root.isAttachedToWindow) return@postDelayed
            if (vipId != 0) {
                root.findViewById<ViewGroup>(vipId)?.let { styleVipEntranceCard(it) }
            }
            polishMineSections(root, scheme, settings)
        }, 220L)
    }

    /**
     * Exact targeting of verified @id/header_info_vip_entrance (bili_layout_main_user_center_vip_entrance_view.xml):
     * - Harmonizes BOTH Light and Dark mode VIP banners to the active theme palette (eliminates
     *   hardcoded bright-pink background, pink shadow glow, pink CTA text, and pink VIP badge in
     *   non-pink themes such as Glacier Blue / Ocean Blue / Emerald Green).
     */
    private fun styleVipEntranceCard(vipRoot: ViewGroup) {
        val ctx = vipRoot.context
        val isDark = ThemeColorHook.isBilibiliNightMode(ctx)
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx, forceDark = isDark)
        val density = ctx.resources.displayMetrics.density
        val radiusPx = 18f * density

        val lightBgColor = if (settings.isMd3) {
            scheme.primaryContainer
        } else {
            // Subtle iOS 26 tinted card: crisp white surface with a clean 9% primary wash
            blendRgb(scheme.surfaceContainerLow, scheme.primary, 0.09f)
        }
        val cardBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            setColor(if (isDark) scheme.surfaceContainerHigh else lightBgColor)
            val strokeColor = if (isDark) {
                Md3ColorScheme.withAlpha(scheme.outlineVariant, 0.55f)
            } else if (settings.isMd3) {
                Md3ColorScheme.withAlpha(scheme.outlineVariant, 0.35f)
            } else {
                Md3ColorScheme.withAlpha(scheme.primary, 0.18f)
            }
            setStroke((1f * density).toInt().coerceAtLeast(1), strokeColor)
        }

        // Always hide Bilibili's baked pink glow @id/shadow in both Light and Dark modes
        if (BiliIdCache.vipShadow != 0) {
            vipRoot.findViewById<View>(BiliIdCache.vipShadow)?.visibility = View.GONE
        }
        val innerContainer = if (BiliIdCache.container != 0) vipRoot.findViewById<View>(BiliIdCache.container) else null
        val pressFeedback = createPressFeedbackDrawable(scheme, settings.isMd3, radiusPx)
        if (innerContainer != null) {
            innerContainer.background = cardBg
            innerContainer.foreground = pressFeedback
            innerContainer.outlineProvider = sharedRoundOutline(radiusPx)
            innerContainer.clipToOutline = true
        } else {
            vipRoot.background = cardBg
            vipRoot.foreground = pressFeedback
            vipRoot.outlineProvider = sharedRoundOutline(radiusPx)
            vipRoot.clipToOutline = true
        }

        // Harmonize text & badge/arrow colors in BOTH Light and Dark modes
        fun tintChildren(vg: ViewGroup) {
            for (i in 0 until vg.childCount) {
                val c = vg.getChildAt(i)
                if (c is android.widget.TextView) {
                    val txt = c.text?.toString() ?: ""
                    c.setTextColor(
                        if (txt.contains("立即") || txt.contains("大会员") || txt.contains("续费")) {
                            scheme.primary
                        } else {
                            scheme.onSurfaceVariant
                        }
                    )
                } else if (c is android.widget.ImageView && c.id != BiliIdCache.vipShadow) {
                    val dr = c.drawable
                    if (dr != null) {
                        val minDim = minOf(c.width, c.height)
                        if (minDim in 1 until (20f * density).toInt()) {
                            // Small chevron / arrow icon
                            c.setColorFilter(scheme.primary, android.graphics.PorterDuff.Mode.SRC_IN)
                        } else {
                            // Selective pink-pixel recoloring for the circular "大" VIP badge so the
                            // white character stays crisp while the pink circle adopts `scheme.primary`
                            val recolored = recolorPinkBadgeDrawable(ctx.resources, dr, scheme.primary)
                            if (recolored != null) {
                                c.clearColorFilter()
                                c.setImageDrawable(recolored)
                            }
                        }
                    }
                } else if (c is ViewGroup) {
                    tintChildren(c)
                }
            }
        }
        tintChildren(vipRoot)
    }

    private fun blendRgb(base: Int, overlay: Int, ratio: Float): Int {
        val inv = 1f - ratio
        val r = (Color.red(base) * inv + Color.red(overlay) * ratio).toInt().coerceIn(0, 255)
        val g = (Color.green(base) * inv + Color.green(overlay) * ratio).toInt().coerceIn(0, 255)
        val b = (Color.blue(base) * inv + Color.blue(overlay) * ratio).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun recolorPinkBadgeDrawable(
        res: android.content.res.Resources,
        source: android.graphics.drawable.Drawable,
        targetColor: Int
    ): android.graphics.drawable.BitmapDrawable? = runCatching {
        val w = source.intrinsicWidth.takeIf { it > 0 } ?: 72
        val h = source.intrinsicHeight.takeIf { it > 0 } ?: 72
        if (w > 256 || h > 256) return null
        val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(bmp)
        source.setBounds(0, 0, w, h)
        source.draw(canvas)

        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val tr = Color.red(targetColor)
        val tg = Color.green(targetColor)
        val tb = Color.blue(targetColor)
        var changed = false
        for (idx in pixels.indices) {
            val px = pixels[idx]
            val a = px ushr 24
            if (a < 16) continue
            val r = (px shr 16) and 0xFF
            val g = (px shr 8) and 0xFF
            val b = px and 0xFF
            val pinkness = r - g
            if (r > 155 && pinkness > 32 && b > 80) {
                val blend = ((pinkness - 20f) / 90f).coerceIn(0.35f, 1f)
                val nr = (r + (tr - r) * blend).toInt().coerceIn(0, 255)
                val ng = (g + (tg - g) * blend).toInt().coerceIn(0, 255)
                val nb = (b + (tb - b) * blend).toInt().coerceIn(0, 255)
                pixels[idx] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
                changed = true
            }
        }
        if (!changed) {
            bmp.recycle()
            return null
        }
        bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        android.graphics.drawable.BitmapDrawable(res, bmp)
    }.getOrNull()

    /**
     * Exact Mine ("我的") module card & icon harmonizer targeting verified bili_layout_main_user_center.xml
     * and bili_layout_main_user_center_module_normal.xml (@id/mine_recycle -> module cards -> @id/item_recycle -> @id/icon).
     */
    private fun polishMineSections(root: ViewGroup, scheme: Md3ColorScheme, settings: io.github.bililiquidmd3.config.ModuleSettings) {
        BiliIdCache.ensureInitialized(root.resources)
        if (BiliIdCache.mineRecycle != 0) {
            val mineRv = root.findViewById<ViewGroup>(BiliIdCache.mineRecycle)
            if (mineRv != null) {
                mineRv.setBackgroundColor(scheme.surface)
                for (i in 0 until mineRv.childCount) {
                    val child = mineRv.getChildAt(i) as? ViewGroup ?: continue
                    if (BiliIdCache.itemRecycle != 0 && child.findViewById<View>(BiliIdCache.itemRecycle) != null) {
                        trackWeak(activeMineModuleCards, child, 16)
                        styleMineModuleCard(child)
                    }
                }
            }
        }
    }

    private fun styleMineModuleCard(moduleCard: ViewGroup) {
        val ctx = moduleCard.context
        val settings = ModuleConfig.current
        val isDark = ThemeColorHook.isBilibiliNightMode(ctx)
        val scheme = ThemeColorHook.currentScheme(ctx, forceDark = isDark)
        val density = ctx.resources.displayMetrics.density
        val radiusPx = (if (settings.isMd3) 20f else 18f) * density

        // Prevent host MagicaSakura / async adapter binds from overwriting our clean card background
        moduleCard.setTag(TAG_SUPPRESS_TINT, true)

        // Strip Bilibili's blurry gray horizontalCardShadowUrl / mine_module_bg / 9-patch shadow frames
        // that otherwise wrap the 4-icon shortcut bar (离线缓存/历史记录/我的收藏/稍后再看) in a thick gray box!
        for (i in 0 until moduleCard.childCount) {
            val child = moduleCard.getChildAt(i) ?: continue
            val cid = child.id
            if ((BiliIdCache.mineModuleBg != 0 && cid == BiliIdCache.mineModuleBg) ||
                (BiliIdCache.vipShadow != 0 && cid == BiliIdCache.vipShadow) ||
                (child !is ViewGroup && cid != BiliIdCache.itemRecycle && cid != BiliIdCache.headLayout)
            ) {
                child.visibility = View.GONE
                child.background = null
                if (child is android.widget.ImageView) {
                    child.setImageDrawable(null)
                }
            }
        }
        // If moduleCard is wrapped inside an outer shadow container inside mine_recycle, strip its gray shadow too
        val parentVg = moduleCard.parent as? ViewGroup
        if (parentVg != null && (BiliIdCache.mineRecycle == 0 || parentVg.id != BiliIdCache.mineRecycle)) {
            parentVg.background = null
            parentVg.elevation = 0f
            parentVg.setPadding(0, 0, 0, 0)
        }

        val lp = moduleCard.layoutParams as? ViewGroup.MarginLayoutParams
        if (lp != null) {
            val hMargin = (12f * density).toInt()
            val vMargin = (6f * density).toInt()
            if (lp.leftMargin != hMargin || lp.rightMargin != hMargin || lp.topMargin < vMargin || lp.bottomMargin < vMargin) {
                lp.leftMargin = hMargin
                lp.rightMargin = hMargin
                lp.topMargin = lp.topMargin.coerceAtLeast(vMargin)
                lp.bottomMargin = lp.bottomMargin.coerceAtLeast(vMargin)
                moduleCard.layoutParams = lp
            }
        }

        // Headerless 4-icon shortcut row (离线缓存/历史记录/我的收藏/稍后再看):
        // Keep completely transparent on the page surface (NO white card box!), while giving its
        // 4 grid items symmetric bottom padding so the press highlight extends nicely below the labels.
        val hasVisibleHeader = BiliIdCache.headLayout != 0 &&
            moduleCard.findViewById<View>(BiliIdCache.headLayout)?.visibility == View.VISIBLE
        if (!hasVisibleHeader) {
            if (lp != null && (lp.leftMargin != 0 || lp.rightMargin != 0)) {
                lp.leftMargin = 0
                lp.rightMargin = 0
                moduleCard.layoutParams = lp
            }
            moduleCard.setPadding(0, (2f * density).toInt(), 0, (4f * density).toInt())
            moduleCard.background = null
            moduleCard.clipToOutline = false
            moduleCard.elevation = 0f
        } else {
            if (moduleCard.paddingLeft > (4f * density).toInt() || moduleCard.paddingRight > (4f * density).toInt()) {
                moduleCard.setPadding(0, (4f * density).toInt(), 0, (8f * density).toInt())
            }
            moduleCard.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(scheme.surfaceContainerLow)
                if (settings.isMd3) {
                    setStroke(
                        (1f * density).toInt().coerceAtLeast(1),
                        Md3ColorScheme.withAlpha(scheme.outlineVariant, if (isDark) 0.45f else 0.58f)
                    )
                } else if (!isDark) {
                    setStroke(
                        (0.75f * density).toInt().coerceAtLeast(1),
                        Color.argb(14, 0, 0, 0)
                    )
                }
            }
            moduleCard.outlineProvider = sharedRoundOutline(radiusPx)
            moduleCard.clipToOutline = true
            moduleCard.elevation = 0f
        }

        // Harmonize monochrome service icons AND attach press feedback to every row/grid item inside @id/item_recycle
        if (BiliIdCache.itemRecycle != 0) {
            val itemRv = moduleCard.findViewById<ViewGroup>(BiliIdCache.itemRecycle)
            if (itemRv != null) {
                itemRv.background = null
                itemRv.elevation = 0f
                polishMineServiceItems(itemRv, scheme, settings)
                if (itemRv.getTag(TAG_MINE_RV_BOUND) != true) {
                    itemRv.setTag(TAG_MINE_RV_BOUND, true)
                    itemRv.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
                        override fun onChildViewAdded(parent: View?, child: View?) {
                            if (child != null && itemRv.isAttachedToWindow) {
                                val curScheme = ThemeColorHook.currentScheme(ctx)
                                polishSingleMineServiceItem(child, curScheme, ModuleConfig.current)
                            }
                        }
                        override fun onChildViewRemoved(parent: View?, child: View?) = Unit
                    })
                }
                itemRv.postDelayed({
                    if (itemRv.isAttachedToWindow) {
                        polishMineServiceItems(itemRv, ThemeColorHook.currentScheme(ctx), ModuleConfig.current)
                    }
                }, 120L)
            }
        }
    }

    private fun polishMineServiceItems(
        itemRv: ViewGroup,
        scheme: Md3ColorScheme,
        settings: io.github.bililiquidmd3.config.ModuleSettings
    ) {
        for (i in 0 until itemRv.childCount) {
            polishSingleMineServiceItem(itemRv.getChildAt(i), scheme, settings)
        }
    }

    private fun polishSingleMineServiceItem(
        item: View,
        scheme: Md3ColorScheme,
        settings: io.github.bililiquidmd3.config.ModuleSettings
    ) {
        val density = item.resources.displayMetrics.density
        val iconId = BiliIdCache.mineIcon
        if (iconId != 0) {
            (item.findViewById<View>(iconId) as? android.widget.ImageView)?.setColorFilter(scheme.primary)
        }
        // Horizontal 4-icon grid items (bili_layout_main_user_center_port_item.xml) have 12dp top margin on the icon
        // but 0dp bottom padding below the label, making the press highlight look cut short at the bottom.
        // Adding 10dp bottom padding + subtle horizontal inset makes the press highlight symmetrically balanced!
        val screenW = item.resources.displayMetrics.widthPixels
        val isGridItem = (item.layoutParams?.width ?: 0) in 1..(screenW / 2) ||
            (item.width in 1..(screenW / 2)) ||
            (item.parent as? ViewGroup)?.let { p -> p.childCount >= 4 && item.width <= p.width / 2 } == true
        if (isGridItem) {
            val padBottom = (10f * density).toInt()
            if (item.paddingBottom < padBottom) {
                item.setPadding(item.paddingLeft, item.paddingTop, item.paddingRight, padBottom)
            }
        }
        val itemRadius = (if (settings.isMd3) 14f else 12f) * density
        val rawFeedback = createPressFeedbackDrawable(scheme, settings.isMd3, itemRadius)
        val insetH = if (isGridItem) (4f * density).toInt() else 0
        val insetV = if (isGridItem) (2f * density).toInt() else 0
        item.foreground = if (insetH > 0 || insetV > 0) {
            android.graphics.drawable.InsetDrawable(rawFeedback, insetH, insetV, insetH, insetV)
        } else {
            rawFeedback
        }
    }

    /**
     * Styles Dynamic ("关注") feed cards (item_following_card_base.xml -> @id/following_card_root)
     * into crisp rounded MD3 tonal cards or clean iOS 26 Liquid Glass cards with nested attachment contrast.
     */
    private fun styleDynamicCard(card: ViewGroup) {
        val ctx = card.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density
        val radiusDp = if (settings.isMd3) settings.md3CardRadiusDp else 18f

        val sig = 0xD1 * 31 +
            (if (settings.isMd3) 1 else 2) * 17 +
            (if (settings.md3Ripples) 7 else 3) * 13 +
            scheme.surfaceContainerLow * 31 +
            scheme.outlineVariant * 11 +
            radiusDp.toInt()
        if (card.getTag(TAG_STYLE_SIG) == sig && card.background != null) return
        card.setTag(TAG_STYLE_SIG, sig)

        card.setTag(TAG_SUPPRESS_TINT, true)
        val radiusPx = radiusDp * density

        val lp = card.layoutParams as? ViewGroup.MarginLayoutParams
        if (lp != null) {
            val hMargin = (10f * density).toInt()
            val tMargin = (6f * density).toInt()
            val bMargin = (4f * density).toInt()
            if (lp.leftMargin != hMargin || lp.rightMargin != hMargin || lp.topMargin < tMargin) {
                lp.leftMargin = hMargin
                lp.rightMargin = hMargin
                lp.topMargin = lp.topMargin.coerceAtLeast(tMargin)
                lp.bottomMargin = lp.bottomMargin.coerceAtLeast(bMargin)
                card.layoutParams = lp
            }
        }

        if (settings.isMd3) {
            card.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(scheme.surfaceContainerLow)
                setStroke(
                    (1f * density).toInt().coerceAtLeast(1),
                    Md3ColorScheme.withAlpha(scheme.outlineVariant, if (scheme.isDark) 0.45f else 0.58f)
                )
            }
            card.foreground = if (settings.md3Ripples) {
                createPressFeedbackDrawable(scheme, true, radiusPx)
            } else null
            card.elevation = 0f
        } else {
            card.foreground = createPressFeedbackDrawable(scheme, false, radiusPx)
            card.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = radiusPx
                setColor(scheme.surfaceContainerLow)
            }
            card.elevation = if (scheme.isDark) 0f else 1.5f * density
        }
        card.outlineProvider = sharedRoundOutline(radiusPx)
        card.clipToOutline = true

        // Style nested attachment sub-cards (UGC video attach / reserve / revealed comments)
        val subRadiusPx = (if (settings.isMd3) 12f else 14f) * density
        for (subId in intArrayOf(BiliIdCache.ugcAttach, BiliIdCache.reserveAttach, BiliIdCache.viewRevealedComments)) {
            if (subId == 0) continue
            val sub = card.findViewById<View>(subId) ?: continue
            if (sub.visibility == View.GONE) continue
            sub.outlineProvider = sharedRoundOutline(subRadiusPx)
            sub.clipToOutline = true
        }
    }

    /**
     * Polishes VideoDetail non-player area (theseus_united_video_details.xml -> @id/content_container).
     * Never touches @id/video_area or SurfaceView player layers!
     */
    private fun styleVideoDetailContent(container: ViewGroup) {
        val ctx = container.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        BiliIdCache.ensureInitialized(ctx.resources)

        container.setBackgroundColor(scheme.surface)
        if (BiliIdCache.tabsBackBoard != 0) {
            container.findViewById<View>(BiliIdCache.tabsBackBoard)?.setBackgroundColor(scheme.surface)
        }
        if (BiliIdCache.shadowDig != 0) {
            container.findViewById<View>(BiliIdCache.shadowDig)?.setBackgroundColor(
                if (settings.isMd3) {
                    Md3ColorScheme.withAlpha(scheme.outlineVariant, 0.25f)
                } else {
                    Md3ColorScheme.withAlpha(if (scheme.isDark) Color.WHITE else Color.BLACK, 0.06f)
                }
            )
        }
        if (BiliIdCache.flBottomContainer != 0) {
            container.findViewById<View>(BiliIdCache.flBottomContainer)?.setBackgroundColor(
                if (settings.isMd3) scheme.surfaceContainer else scheme.surface
            )
        }
    }

    /**
     * Polishes VideoDetail related video rows (bili_app_list_item_video_detail_related.xml / theseus_detail_related_resource_card.xml):
     * rounds thumbnails cleanly, softens legacy divider lines, and adds crisp MD3 tap ripple without cramping horizontal rows.
     */
    private fun styleVideoDetailRelatedCard(row: ViewGroup, coverView: View) {
        val ctx = row.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density
        val thumbRadiusPx = (if (settings.isMd3) 10f else 12f) * density

        val sig = 0x56 * 31 +
            (if (settings.isMd3) 1 else 2) * 17 +
            (if (settings.md3Ripples) 7 else 3) * 13 +
            scheme.surface * 31 +
            scheme.outlineVariant * 7
        if (row.getTag(TAG_STYLE_SIG) == sig) return
        row.setTag(TAG_STYLE_SIG, sig)

        coverView.outlineProvider = sharedRoundOutline(thumbRadiusPx)
        coverView.clipToOutline = true

        row.setBackgroundColor(scheme.surface)
        row.foreground = if (settings.isMd3) {
            if (settings.md3Ripples) createPressFeedbackDrawable(scheme, true, 0f) else null
        } else {
            createPressFeedbackDrawable(scheme, false, 0f)
        }

        if (BiliIdCache.divider != 0) {
            row.findViewById<View>(BiliIdCache.divider)?.setBackgroundColor(
                if (settings.isMd3) {
                    Md3ColorScheme.withAlpha(scheme.outlineVariant, 0.22f)
                } else {
                    Md3ColorScheme.withAlpha(if (scheme.isDark) Color.WHITE else Color.BLACK, 0.05f)
                }
            )
        }
    }

    /**
     * Styles Search history tags (@id/tag_name in bili_app_layout_search_discover_tag.xml & bili_new_search_discover_tag_holder.xml)
     * with generous pill padding (compensating for replaced 9-patch XML padding!) and crisp MD3 / iOS 26 chip contrast.
     */
    private fun styleSearchTagChip(chip: View) {
        val ctx = chip.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density

        val sig = 0x5E * 31 +
            (if (settings.isMd3) 1 else 2) * 19 +
            scheme.surfaceContainerHigh * 31 +
            scheme.outlineVariant * 13 +
            (if (scheme.isDark) 1 else 0)
        if (chip.getTag(TAG_STYLE_SIG) == sig && chip.background != null) return
        chip.setTag(TAG_STYLE_SIG, sig)

        chip.setTag(TAG_SUPPRESS_TINT, true)
        val radiusPx = (if (settings.isMd3) 12f else 17f) * density
        val padH = (14f * density).toInt()
        val padV = (6f * density).toInt()

        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            if (settings.isMd3) {
                setColor(scheme.surfaceContainerHigh)
                setStroke(
                    (1f * density).toInt().coerceAtLeast(1),
                    Md3ColorScheme.withAlpha(scheme.outlineVariant, if (scheme.isDark) 0.45f else 0.60f)
                )
            } else {
                setColor(
                    if (scheme.isDark) 0xFF2C2C2E.toInt() else 0xFFEAEAF2.toInt()
                )
                setStroke(
                    (1f * density).toInt().coerceAtLeast(1),
                    if (scheme.isDark) Color.argb(46, 255, 255, 255) else Color.argb(28, 15, 23, 42)
                )
            }
        }
        chip.background = bg
        chip.setPadding(padH, padV, padH, padV)
        chip.minimumHeight = (34f * density).toInt()
        chip.layoutParams?.let { lp ->
            val targetH = (34f * density).toInt()
            if (lp.height in 1 until targetH) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                chip.layoutParams = lp
            }
        }
        chip.foreground = if (settings.isMd3) {
            if (settings.md3Ripples) createPressFeedbackDrawable(scheme, true, radiusPx) else null
        } else {
            createPressFeedbackDrawable(scheme, false, radiusPx)
        }
        chip.outlineProvider = sharedRoundOutline(radiusPx)
        chip.clipToOutline = true
        if (chip is android.widget.TextView) {
            chip.gravity = Gravity.CENTER
            chip.setTextColor(scheme.onSurface)
        }
    }

    /**
     * Styles "搜索发现" 2-column suggestion tiles (bili_app_item_search_discover_tag_v2.xml)
     * into clean MD3 tonal chips or soft Apple Liquid Glass pill tiles with crisp contrast & press feedback.
     */
    private fun styleSearchDiscoverCard(card: ViewGroup) {
        val ctx = card.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density

        val sig = 0x5F * 31 +
            (if (settings.isMd3) 1 else 2) * 19 +
            scheme.surfaceContainerLow * 31 +
            scheme.outlineVariant * 13 +
            (if (scheme.isDark) 1 else 0)
        if (card.getTag(TAG_STYLE_SIG) == sig && card.background != null) return
        card.setTag(TAG_STYLE_SIG, sig)

        card.setTag(TAG_SUPPRESS_TINT, true)
        val radiusPx = (if (settings.isMd3) 12f else 14f) * density
        val padH = (12f * density).toInt()
        card.setPadding(padH, card.paddingTop, padH, card.paddingBottom)

        card.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
            if (settings.isMd3) {
                setColor(scheme.surfaceContainerLow)
                setStroke(
                    (1f * density).toInt().coerceAtLeast(1),
                    Md3ColorScheme.withAlpha(scheme.outlineVariant, if (scheme.isDark) 0.40f else 0.52f)
                )
            } else {
                setColor(
                    if (scheme.isDark) 0xFF1C1C1E.toInt() else 0xFFF2F2F7.toInt()
                )
                setStroke(
                    (1f * density).toInt().coerceAtLeast(1),
                    if (scheme.isDark) Color.argb(38, 255, 255, 255) else Color.argb(20, 15, 23, 42)
                )
            }
        }
        card.foreground = if (settings.isMd3) {
            if (settings.md3Ripples) createPressFeedbackDrawable(scheme, true, radiusPx) else null
        } else {
            createPressFeedbackDrawable(scheme, false, radiusPx)
        }
        card.outlineProvider = sharedRoundOutline(radiusPx)
        card.clipToOutline = true
    }

    private fun <T : View> trackWeak(list: MutableList<WeakReference<T>>, view: T, pruneThreshold: Int) {
        if (list.size > pruneThreshold) {
            list.removeAll { it.get() == null || it.get()?.isAttachedToWindow != true }
        }
        if (list.none { it.get() === view }) {
            list.add(WeakReference(view))
        }
    }

    /**
     * Styles Search page input bar (@id/search_input_layout) and VideoDetail comment input bar
     * (@id/fake_input_layout / @id/real_input_layout) as clean 28dp MD3 or Liquid Glass capsules.
     */
    private fun stylePillInputBar(view: View) {
        val ctx = view.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density
        val r = 24f * density

        view.setTag(TAG_SUPPRESS_TINT, true)
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            if (settings.isMd3) {
                setColor(scheme.surfaceContainerHigh)
            } else {
                setColor(
                    Md3ColorScheme.withAlpha(
                        if (scheme.isDark) 0xFF2C2C2E.toInt() else Color.WHITE,
                        if (scheme.isDark) 0.72f else 0.84f
                    )
                )
                setStroke(
                    (1f * density).toInt().coerceAtLeast(1),
                    Md3ColorScheme.withAlpha(Color.WHITE, if (scheme.isDark) 0.24f else 0.85f)
                )
            }
        }
        view.foreground = createPressFeedbackDrawable(scheme, settings.isMd3, r)
        view.outlineProvider = sharedRoundOutline(r)
        view.clipToOutline = true
    }

    /**
     * Styles multi-line real comment input boxes (@id/real_input_layout, @id/edit_container)
     * with a comfortable 16dp rounded container and generous inner padding so hint text & cursor NEVER clip!
     */
    private fun styleMultilineCommentBox(view: View) {
        val ctx = view.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density
        val r = 16f * density
        val padH = (14f * density).toInt()
        val padV = (10f * density).toInt()

        view.setTag(TAG_SUPPRESS_TINT, true)
        view.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            if (settings.isMd3) {
                setColor(scheme.surfaceContainerHigh)
                setStroke(
                    (1f * density).toInt().coerceAtLeast(1),
                    Md3ColorScheme.withAlpha(scheme.outlineVariant, if (scheme.isDark) 0.42f else 0.55f)
                )
            } else {
                setColor(
                    if (scheme.isDark) 0xFF2C2C2E.toInt() else 0xFFF2F2F7.toInt()
                )
                setStroke(
                    (1f * density).toInt().coerceAtLeast(1),
                    if (scheme.isDark) Color.argb(44, 255, 255, 255) else Color.argb(24, 15, 23, 42)
                )
            }
        }
        view.setPadding(
            view.paddingLeft.coerceAtLeast(padH),
            view.paddingTop.coerceAtLeast(padV),
            view.paddingRight.coerceAtLeast(padH),
            view.paddingBottom.coerceAtLeast(padV)
        )
        view.outlineProvider = sharedRoundOutline(r)
        view.clipToOutline = true

        // Also re-theme sibling "发布" button inside the same comment dialog if present
        var ancestor = view.parent
        var depth = 0
        while (ancestor is ViewGroup && depth < 3) {
            styleCommentSendButtonsInTree(ancestor, scheme, density)
            ancestor = ancestor.parent
            depth++
        }
    }

    private fun styleCommentSheetContainer(container: ViewGroup) {
        val ctx = container.context
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density
        val r = 20f * density

        container.setTag(TAG_SUPPRESS_TINT, true)
        container.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
            setColor(scheme.surfaceContainerLow)
        }
        container.outlineProvider = sharedTopRoundOutline(r)
        container.clipToOutline = true
        styleCommentSendButtonsInTree(container, scheme, density)
    }

    private fun styleCommentSendButtonsInTree(root: ViewGroup, scheme: Md3ColorScheme, density: Float) {
        if (BiliIdCache.commentSend != 0) {
            root.findViewById<View>(BiliIdCache.commentSend)?.let { styleCommentSendButton(it) }
        }
        for (i in 0 until root.childCount) {
            val c = root.getChildAt(i)
            if (c is android.widget.TextView && c.text?.toString()?.trim() == "发布") {
                styleCommentSendButton(c)
            } else if (c is ViewGroup && c.childCount <= 10) {
                styleCommentSendButtonsInTree(c, scheme, density)
            }
        }
    }

    private fun styleCommentSendButton(btn: View) {
        val ctx = btn.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density
        val r = 18f * density

        btn.setTag(TAG_SUPPRESS_TINT, true)
        val enabledBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(scheme.primary)
        }
        val disabledBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = r
            setColor(Md3ColorScheme.withAlpha(scheme.primary, 0.34f))
        }
        btn.background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_enabled), enabledBg)
            addState(intArrayOf(), disabledBg)
        }
        btn.foreground = createPressFeedbackDrawable(scheme, settings.isMd3, r)
        btn.outlineProvider = sharedRoundOutline(r)
        btn.clipToOutline = true
        if (btn is android.widget.TextView) {
            btn.setTextColor(scheme.onPrimary)
        }
    }

    private fun styleVideoInteractivePill(view: View) {
        val ctx = view.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density
        val r = 18f * density
        view.foreground = createPressFeedbackDrawable(scheme, settings.isMd3, r)
        view.outlineProvider = sharedRoundOutline(r)
        view.clipToOutline = true
    }

    private fun styleCommentActionRow(likeBtn: View) {
        val row = likeBtn.parent as? ViewGroup ?: return
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(row.context)
        val density = row.resources.displayMetrics.density
        val r = 14f * density
        for (i in 0 until row.childCount) {
            val child = row.getChildAt(i)
            if (child.isClickable) {
                child.foreground = createPressFeedbackDrawable(scheme, settings.isMd3, r)
            }
        }
    }

    /**
     * Harmonizes the landscape/fullscreen Player Management Settings Drawer (@id/setting_parent / @id/panel_content):
     * - Replaces Bilibili hard-coded pink Switch tracks & selected option text ("不开启", "不循环", etc.)
     *   with the active dark theme's primary accent (MD3 Monet/Ocean/Emerald or Liquid Glass Apple Blue).
     * - Strictly scoped to the settings drawer subtree; NEVER touches SurfaceView or player window flags!
     */
    private fun stylePlayerManagementDrawer(root: ViewGroup) {
        val ctx = root.context
        val darkScheme = ThemeColorHook.currentScheme(ctx, forceDark = true)
        val settings = ModuleConfig.current

        tintPlayerSettingSubtree(root, darkScheme, settings)
        if (root.getTag(TAG_PLAYER_MENU_BOUND) != true) {
            root.setTag(TAG_PLAYER_MENU_BOUND, true)
            root.setOnHierarchyChangeListener(object : ViewGroup.OnHierarchyChangeListener {
                override fun onChildViewAdded(parent: View?, child: View?) {
                    if (child != null && root.isAttachedToWindow) {
                        root.post {
                            if (root.isAttachedToWindow) runCatching {
                                val ds = ThemeColorHook.currentScheme(ctx, forceDark = true)
                                tintPlayerSettingSubtree(child, ds, ModuleConfig.current)
                            }
                        }
                    }
                }
                override fun onChildViewRemoved(parent: View?, child: View?) = Unit
            })
        }
        root.postDelayed({
            if (root.isAttachedToWindow) runCatching {
                val ds = ThemeColorHook.currentScheme(ctx, forceDark = true)
                tintPlayerSettingSubtree(root, ds, ModuleConfig.current)
            }
        }, 140L)
    }

    private fun tintPlayerSettingSubtree(node: View, darkScheme: Md3ColorScheme, settings: io.github.bililiquidmd3.config.ModuleSettings) {
        val density = node.resources.displayMetrics.density
        val accent = darkScheme.primary

        // 1. Re-tint Switches / CompoundButtons (e.g. 自动连播 / 镜像翻转 / 后台听视频 / 画面防挡 / 按类型屏蔽)
        if (node is android.widget.Switch) {
            val trackStates = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(accent, 0xFF48484A.toInt())
            )
            node.trackTintList = trackStates
            node.thumbTintList = ColorStateList.valueOf(Color.WHITE)
        } else if (node is android.widget.CompoundButton) {
            val clsName = node.javaClass.name
            if (clsName.contains("Switch", ignoreCase = true)) {
                val trackStates = ColorStateList(
                    arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                    intArrayOf(accent, 0xFF48484A.toInt())
                )
                runCatching {
                    XposedHelpers.callMethod(node, "setTrackTintList", trackStates)
                    XposedHelpers.callMethod(node, "setThumbTintList", ColorStateList.valueOf(Color.WHITE))
                }
            } else {
                // Check if this is a Danmaku "按类型屏蔽" CheckBox using compound drawableTop (e.g. biliplayer_ic_danmaku_shield_*)
                val compound = node.compoundDrawables
                val hasCompoundIcon = compound.any { it != null }
                if (hasCompoundIcon) {
                    val iconTint = ColorStateList(
                        arrayOf(
                            intArrayOf(android.R.attr.state_checked),
                            intArrayOf(android.R.attr.state_pressed),
                            intArrayOf(-android.R.attr.state_enabled),
                            intArrayOf()
                        ),
                        intArrayOf(
                            accent,
                            accent,
                            0x66FFFFFF,
                            Color.WHITE
                        )
                    )
                    node.compoundDrawableTintList = iconTint
                    node.compoundDrawableTintMode = PorterDuff.Mode.SRC_IN
                }
                if (node.buttonDrawable != null) {
                    node.buttonTintList = ColorStateList(
                        arrayOf(
                            intArrayOf(android.R.attr.state_checked),
                            intArrayOf(android.R.attr.state_selected),
                            intArrayOf()
                        ),
                        intArrayOf(accent, accent, 0xFF8E8E93.toInt())
                    )
                    node.buttonTintMode = PorterDuff.Mode.SRC_IN
                }
            }
        }

        // 1b. Re-tint SeekBars (Danmaku opacity / display area / font size / speed sliders!)
        if (node is android.widget.SeekBar) {
            tintPlayerSeekBar(node, accent)
        }

        // 2. Replace Bilibili hard-coded pink selected labels ("不开启", "不循环", etc.) with theme primary
        if (node is android.widget.TextView) {
            val curColor = node.currentTextColor
            if (isBiliHardcodedPink(curColor) || (node.isSelected && curColor != accent)) {
                val csl = ColorStateList(
                    arrayOf(
                        intArrayOf(android.R.attr.state_selected),
                        intArrayOf(android.R.attr.state_checked),
                        intArrayOf()
                    ),
                    intArrayOf(accent, accent, 0xFFE5E5EA.toInt())
                )
                node.setTextColor(if (node.isSelected) accent else csl.defaultColor)
                if (!node.isSelected && isBiliHardcodedPink(curColor)) {
                    node.setTextColor(accent)
                }
            }
        }

        // 3. Re-tint custom ImageView-based toggle switches (e.g. switch_image) or pink accent icons
        if (node is android.widget.ImageView && node.isSelected) {
            node.setColorFilter(accent)
        }

        if (node is ViewGroup) {
            for (i in 0 until node.childCount) {
                tintPlayerSettingSubtree(node.getChildAt(i), darkScheme, settings)
            }
            if (node.isClickable && node.width in (44f * density).toInt()..(140f * density).toInt() &&
                node.height in (44f * density).toInt()..(120f * density).toInt()
            ) {
                node.foreground = createPressFeedbackDrawable(darkScheme, settings.isMd3, 12f * density)
            }
        }
    }

    private fun tintPlayerSeekBar(seekBar: android.widget.SeekBar, accent: Int) {
        val accentCsl = ColorStateList.valueOf(accent)
        seekBar.progressTintList = accentCsl
        seekBar.progressTintMode = PorterDuff.Mode.SRC_IN
        seekBar.thumbTintList = accentCsl
        seekBar.thumbTintMode = PorterDuff.Mode.SRC_IN
        val pd = seekBar.progressDrawable?.mutate()
        if (pd is LayerDrawable) {
            pd.findDrawableByLayerId(android.R.id.progress)?.mutate()?.apply {
                setTintList(accentCsl)
                setTintMode(PorterDuff.Mode.SRC_IN)
            }
            pd.findDrawableByLayerId(android.R.id.secondaryProgress)?.mutate()?.apply {
                setTintList(ColorStateList.valueOf(Md3ColorScheme.withAlpha(accent, 0.45f)))
                setTintMode(PorterDuff.Mode.SRC_IN)
            }
        }
        seekBar.thumb?.mutate()?.apply {
            setTintList(accentCsl)
            setTintMode(PorterDuff.Mode.SRC_IN)
        }
    }

    /**
     * Hooks PlayerMinMaxLabelSeekBar(.setEnabled) & PlayerMinMaxLabelSeekBarBox(.setEnabled)
     * because Bilibili calls clearColorFilter() when re-enabling danmaku sliders.
     */
    private fun hookPlayerDanmakuSeekBars(classLoader: ClassLoader) {
        val reTintHook = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (!ModuleConfig.current.enabled || !ModuleConfig.current.polishSecondaryPages) return
                val host = param.thisObject as? ViewGroup ?: return
                val enabled = param.args.getOrNull(0) as? Boolean ?: true
                if (!enabled) return
                val ds = ThemeColorHook.currentScheme(host.context, forceDark = true)
                tintPlayerSettingSubtree(host, ds, ModuleConfig.current)
            }
        }
        for (clsName in listOf(
            "com.bilibili.playerbizcommon.features.danmaku.view.PlayerMinMaxLabelSeekBar",
            "com.bilibili.playerbizcommon.features.danmaku.view.PlayerMinMaxLabelSeekBarBox",
            "com.bilibili.playerbizcommonv2.danmaku.view.PlayerMinMaxLabelSeekBar",
            "com.bilibili.playerbizcommonv2.danmaku.view.PlayerMinMaxLabelSeekBarBox"
        )) {
            val c = XposedHelpers.findClassIfExists(clsName, classLoader) ?: continue
            runCatching {
                XposedHelpers.findAndHookMethod(c, "setEnabled", Boolean::class.javaPrimitiveType, reTintHook)
            }
        }
    }

    private fun isBiliHardcodedPink(color: Int): Boolean {
        val a = Color.alpha(color)
        if (a < 80) return false
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        // Matches Bilibili brand pink family (#FB7299, #FF6699, #F04E82, #D44E7D, etc.)
        return r >= 195 && g <= 155 && b in 100..210 && (r - g) >= 55
    }

    /**
     * Polishes verified tail-page items (Favorites folder/items & Author Space video cards):
     * rounds thumbnails cleanly and attaches mode-exclusive MD3 Ripple or iOS Touch Highlight press feedback.
     */
    private fun styleTailPageItemFromAnchor(anchor: View) {
        val ctx = anchor.context
        val settings = ModuleConfig.current
        val scheme = ThemeColorHook.currentScheme(ctx)
        val density = ctx.resources.displayMetrics.density
        val thumbR = (if (settings.isMd3) 10f else 12f) * density

        val vid = anchor.id
        when {
            BiliIdCache.flWrapper != 0 && vid == BiliIdCache.flWrapper -> {
                anchor.outlineProvider = sharedRoundOutline(thumbR)
                anchor.clipToOutline = true
                (anchor.parent as? View)?.let { row ->
                    row.foreground = createPressFeedbackDrawable(scheme, settings.isMd3, thumbR)
                }
            }
            BiliIdCache.cover11 != 0 && vid == BiliIdCache.cover11 -> {
                anchor.outlineProvider = sharedRoundOutline(thumbR)
                anchor.clipToOutline = true
                val parent = anchor.parent as? ViewGroup
                if (parent != null) {
                    if (BiliIdCache.cover != 0) {
                        parent.findViewById<View>(BiliIdCache.cover)?.apply {
                            outlineProvider = sharedRoundOutline(thumbR)
                            clipToOutline = true
                        }
                    }
                    parent.foreground = createPressFeedbackDrawable(scheme, settings.isMd3, 12f * density)
                }
            }
            BiliIdCache.statsLayout != 0 && vid == BiliIdCache.statsLayout -> {
                val cardInner = anchor.parent as? ViewGroup ?: return
                if (BiliIdCache.cover != 0) {
                    cardInner.findViewById<View>(BiliIdCache.cover)?.apply {
                        outlineProvider = sharedRoundOutline(thumbR)
                        clipToOutline = true
                    }
                }
                val outer = (cardInner.parent as? View) ?: cardInner
                outer.foreground = createPressFeedbackDrawable(scheme, settings.isMd3, 12f * density)
            }
        }
    }

    /**
     * Resolves the TRUE visible dialog/sheet panel inside android.R.id.content so we NEVER paint
     * a transparent CoordinatorLayout / full-screen click-outside wrapper (which caused the mysterious
     * floating translucent/lavender rectangle above "添加至稍后再看 / 我不想看" bottom sheets!).
     */
    private fun resolveDialogSurfaceTarget(content: ViewGroup, isBottomSheet: Boolean): View? {
        val ctx = content.context
        BiliIdCache.ensureInitialized(ctx.resources)
        val screenH = ctx.resources.displayMetrics.heightPixels

        // 1. Standard Material BottomSheetDialog -> locate @id/design_bottom_sheet directly
        if (BiliIdCache.designBottomSheet != 0) {
            val sheet = content.findViewById<View>(BiliIdCache.designBottomSheet)
            if (sheet != null && sheet.visibility == View.VISIBLE) {
                return peelTransparentShell(sheet, screenH)
            }
        }

        val first = content.getChildAt(0) ?: return null
        return peelTransparentShell(first, screenH)
    }

    /**
     * Recursively detects any native Bilibili bottom-sheet top drag handle (thin horizontal bar
     * inside the top 48dp of the sheet, even when wrapped in a header FrameLayout/ConstraintLayout)
     * so MD3 never stacks a duplicate second handle bar on top of it!
     */
    private fun hasExistingDragHandle(root: ViewGroup, density: Float): Boolean {
        val maxTopPx = (48f * density).toInt()
        val minW = (18f * density).toInt()
        val maxW = (76f * density).toInt()
        val maxH = (12f * density).toInt()

        fun scan(vg: ViewGroup, depth: Int, accTop: Int): Boolean {
            if (depth > 3) return false
            for (i in 0 until vg.childCount) {
                val c = vg.getChildAt(i)
                if (c.visibility != View.VISIBLE) continue
                val topInRoot = accTop + c.top
                if (topInRoot > maxTopPx) continue
                if (c !is android.widget.TextView && c.width in minW..maxW && c.height in 1..maxH &&
                    c.width >= c.height * 3
                ) {
                    return true
                }
                if (c is ViewGroup && scan(c, depth + 1, topInRoot)) {
                    return true
                }
            }
            return false
        }
        return scan(root, 0, 0)
    }

    private fun isComposeHostOrInput(v: View): Boolean {
        if (v is android.widget.EditText) return true
        val cn = v.javaClass.name
        return cn.contains("ComposeView") ||
            cn.contains("AndroidComposeView") ||
            cn.contains("AndroidViewsHandler") ||
            cn.contains("ViewFactoryHolder") ||
            cn.contains("LightPublishEdit")
    }

    private fun containsComposeTree(vg: ViewGroup, depth: Int = 0): Boolean {
        if (depth > 3) return false
        if (isComposeHostOrInput(vg)) return true
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i)
            if (isComposeHostOrInput(c)) return true
            if (c is ViewGroup && containsComposeTree(c, depth + 1)) return true
        }
        return false
    }

    private fun peelTransparentShell(candidate: View, screenH: Int): View? {
        var cur = candidate
        var depth = 0
        while (cur is ViewGroup && depth < 5) {
            // NEVER peel into Jetpack Compose hosts or EditText wrappers (fixes CommentLightPublishDialog clipped box!)
            if (isComposeHostOrInput(cur)) return null
            val cn = cur.javaClass.name
            val isShellLayout = cn.contains("CoordinatorLayout") ||
                (BiliIdCache.touchOutside != 0 && cur.findViewById<View>(BiliIdCache.touchOutside) != null)
            val hasVisibleBg = cur.background != null &&
                (cur.background !is ColorDrawable || (cur.background as ColorDrawable).alpha > 12)

            if (isShellLayout || !hasVisibleBg) {
                // Find the actual visible main content panel inside the transparent wrapper (skipping touch_outside spacers).
                // CRITICAL: If there are >=2 stacked solid content blocks (e.g. Favorite Picker sheet: folder list on top +
                // "完成" action bar at bottom), NEVER peel down to just the bottom button bar!
                var bestChild: View? = null
                var bestHeight = -1
                var visibleCount = 0
                var solidPanelCount = 0
                for (i in 0 until cur.childCount) {
                    val c = cur.getChildAt(i)
                    if (c.visibility != View.VISIBLE || c.height <= 0) continue
                    if (BiliIdCache.touchOutside != 0 && c.id == BiliIdCache.touchOutside) continue
                    if (isComposeHostOrInput(c)) return null
                    visibleCount++
                    val childHasBg = c.background != null &&
                        (c.background !is ColorDrawable || (c.background as ColorDrawable).alpha > 12)
                    if (childHasBg) solidPanelCount++
                    if (childHasBg || (c is ViewGroup && c.childCount > 0)) {
                        if (c.height > bestHeight) {
                            bestHeight = c.height
                            bestChild = c
                        }
                    }
                }
                // Composite multi-panel sheet (e.g. list + bottom "完成" bar) -> leave native layout intact!
                if (solidPanelCount >= 2 && !isShellLayout) {
                    return null
                }
                if (bestChild != null &&
                    bestChild.height >= (cur.height * 0.35f).toInt() &&
                    (isShellLayout || bestChild.height < cur.height - 24 || visibleCount == 1)
                ) {
                    cur = bestChild
                    depth++
                    continue
                }
                // If this is still a tall transparent shell with no single peelable panel, abort painting it!
                if (!hasVisibleBg && cur.height > (screenH * 0.65f).toInt()) {
                    return null
                }
            }
            break
        }
        if (isComposeHostOrInput(cur)) return null
        // Safety guard: never paint full-screen overlay dialogs (e.g. player gesture / transparent tutorial overlays)
        if (cur.height > (screenH * 0.88f).toInt()) return null
        // Never paint an intentionally transparent floating bar (e.g. Coin throw overlay bottom controls with
        // white text directly over a dark scrim) into a solid light sheet!
        val finalHasBg = cur.background != null &&
            (cur.background !is ColorDrawable || (cur.background as ColorDrawable).alpha > 12)
        if (!finalHasBg && (BiliIdCache.designBottomSheet == 0 || cur.id != BiliIdCache.designBottomSheet)) {
            return null
        }
        return cur
    }

    private fun hookDialogsAndPopups() {
        XposedHelpers.findAndHookMethod(
            Dialog::class.java,
            "onStart",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!shouldStyleOverlays()) return
                    val dialog = param.thisObject as? Dialog ?: return
                    val window = dialog.window ?: return
                    val ctx = dialog.context
                    val settings = ModuleConfig.current
                    val scheme = ThemeColorHook.currentScheme(ctx)
                    val density = ctx.resources.displayMetrics.density

                    val content = window.decorView.findViewById<ViewGroup>(android.R.id.content) ?: return
                    content.post {
                        runCatching {
                            if (!dialog.isShowing) return@runCatching
                            // Jetpack Compose dialogs (e.g. CommentLightPublishDialog, PlayerSettingDialog, DanmakuSettingsDialog)
                            // and full-screen transparent interactive overlays (e.g. Coin throw dialog with white text over dark scrim):
                            // NEVER paint Android View sheet backgrounds over them!
                            BiliIdCache.ensureInitialized(ctx.resources)
                            val isCoinOverlay = dialog.javaClass.name.contains("Coin", ignoreCase = true) ||
                                (BiliIdCache.coinHelp != 0 && content.findViewById<View>(BiliIdCache.coinHelp) != null) ||
                                (BiliIdCache.coinLottie != 0 && content.findViewById<View>(BiliIdCache.coinLottie) != null) ||
                                (BiliIdCache.coinOne != 0 && content.findViewById<View>(BiliIdCache.coinOne) != null)
                            if (isCoinOverlay ||
                                dialog.javaClass.name.contains("LightPublish", ignoreCase = true) ||
                                containsComposeTree(content)
                            ) {
                                return@runCatching
                            }
                            val isBottomSheet = dialog.javaClass.name.contains("BottomSheet", ignoreCase = true) ||
                                (window.attributes?.gravity?.and(Gravity.BOTTOM) == Gravity.BOTTOM) ||
                                (BiliIdCache.designBottomSheet != 0 && content.findViewById<View>(BiliIdCache.designBottomSheet) != null)

                            val target = resolveDialogSurfaceTarget(content, isBottomSheet) ?: return@runCatching
                            if (target.width <= 0 || target.height <= 0) return@runCatching

                            val cornerPx = 28f * density
                            val bg = GradientDrawable().apply {
                                shape = GradientDrawable.RECTANGLE
                                if (isBottomSheet) {
                                    cornerRadii = floatArrayOf(
                                        cornerPx, cornerPx, cornerPx, cornerPx,
                                        0f, 0f, 0f, 0f
                                    )
                                } else {
                                    cornerRadius = cornerPx
                                }

                                if (settings.isMd3) {
                                    setColor(scheme.surfaceContainerHigh)
                                } else {
                                    setColor(
                                        Md3ColorScheme.withAlpha(
                                            scheme.surfaceContainerHigh,
                                            if (scheme.isDark) 0.82f else 0.88f
                                        )
                                    )
                                    setStroke(
                                        (1.25f * density).toInt().coerceAtLeast(1),
                                        Md3ColorScheme.withAlpha(
                                            Color.WHITE,
                                            (if (scheme.isDark) 0.24f else 0.72f) * settings.rimIntensity.coerceAtMost(1.2f)
                                        )
                                    )
                                }
                            }

                            if (settings.isLiquidGlass && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                                window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                                window.attributes = window.attributes.apply {
                                    blurBehindRadius = (settings.blurRadiusDp * 1.4f).toInt().coerceIn(12, 48)
                                }
                                window.setBackgroundBlurRadius((settings.blurRadiusDp * 1.6f).toInt().coerceIn(16, 56))
                            }

                            window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                            target.background = bg
                            target.outlineProvider = if (isBottomSheet) {
                                sharedTopRoundOutline(cornerPx)
                            } else {
                                sharedRoundOutline(cornerPx)
                            }
                            target.clipToOutline = true

                            // Style center confirmation dialog buttons as iOS 26 / M3 Expressive floating
                            // rounded capsule pills with balanced inset margins (eliminates harsh opaque white
                            // rectangular buttons clipped by the outer 28dp dialog corner radius!)
                            if (!isBottomSheet && target is ViewGroup) {
                                runCatching { polishCenterDialogButtons(target, scheme, settings, density) }
                            }

                            // Only insert MD3 drag handle when the sheet doesn't already have a native top drag handle anywhere in its top 48dp
                            if (settings.isMd3 && isBottomSheet && target is LinearLayout &&
                                target.orientation == LinearLayout.VERTICAL &&
                                target.findViewWithTag<View>(TAG_DRAG_HANDLE) == null &&
                                !hasExistingDragHandle(target, density)
                            ) {
                                val handle = View(ctx).apply {
                                    tag = TAG_DRAG_HANDLE
                                    layoutParams = LinearLayout.LayoutParams(
                                        (32f * density).toInt(),
                                        (4f * density).toInt()
                                    ).apply {
                                        gravity = Gravity.CENTER_HORIZONTAL
                                        topMargin = (10f * density).toInt()
                                        bottomMargin = (6f * density).toInt()
                                    }
                                    background = GradientDrawable().apply {
                                        shape = GradientDrawable.RECTANGLE
                                        cornerRadius = 2f * density
                                        setColor(Md3ColorScheme.withAlpha(scheme.onSurfaceVariant, 0.40f))
                                    }
                                }
                                target.addView(handle, 0)
                            }
                        }
                    }
                }
            }
        )

        fun isDarkPlayerContext(ctx: android.content.Context): Boolean {
            var cur: android.content.Context? = ctx
            var guard = 0
            while (cur != null && guard < 8) {
                if (cur is Activity) {
                    val cn = cur.javaClass.name
                    return PLAYER_ACTIVITY_KEYWORDS.any { cn.contains(it, ignoreCase = true) }
                }
                cur = (cur as? android.content.ContextWrapper)?.baseContext
                guard++
            }
            return false
        }

        fun hasStyledInnerCard(root: View, depth: Int = 0): Boolean {
            if (depth > 3 || root !is ViewGroup) return false
            for (i in 0 until root.childCount) {
                val c = root.getChildAt(i)
                if (c.visibility != View.VISIBLE) continue
                val bg = c.background
                val visibleBg = bg != null && (bg !is ColorDrawable || bg.alpha > 16)
                if (visibleBg && c is ViewGroup) return true
                if (c is ViewGroup && hasStyledInnerCard(c, depth + 1)) return true
            }
            return false
        }

        fun recolorPinkActionTexts(root: View, accentColor: Int, depth: Int = 0) {
            if (depth > 5) return
            if (root is android.widget.TextView) {
                val tc = root.currentTextColor
                val r = Color.red(tc)
                val g = Color.green(tc)
                val b = Color.blue(tc)
                if (r > 195 && (r - g) > 50 && b > 85) {
                    root.setTextColor(accentColor)
                }
            } else if (root is ViewGroup) {
                for (i in 0 until root.childCount) {
                    recolorPinkActionTexts(root.getChildAt(i), accentColor, depth + 1)
                }
            }
        }

        val popupHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!shouldStyleOverlays()) return
                val popup = param.thisObject as? PopupWindow ?: return
                val content = popup.contentView ?: return
                val ctx = content.context ?: return
                val settings = ModuleConfig.current
                val isDarkHost = isDarkPlayerContext(ctx)
                val scheme = ThemeColorHook.currentScheme(ctx, forceDark = if (isDarkHost) true else null)
                val density = ctx.resources.displayMetrics.density
                val radiusPx = (if (settings.isMd3) 12f else 20f) * density

                runCatching {
                    // Always harmonize hardcoded pink action links inside floating Snackbars/Popups
                    // (e.g. "已加入默认收藏夹 | 修改收藏夹") to the active theme accent!
                    recolorPinkActionTexts(content, scheme.primary)

                    // Prevent double-boxed white outer wrapper around floating Snackbars/Toasts whose
                    // outer `content` is an intentionally transparent margin wrapper over a styled inner card!
                    val contentBg = content.background
                    val contentHasBg = contentBg != null && (contentBg !is ColorDrawable || contentBg.alpha > 16)
                    if (!contentHasBg && hasStyledInnerCard(content)) {
                        return@runCatching
                    }
                    // Also skip painting light popup chrome inside dark fullscreen/Story player windows
                    if (isDarkHost && !contentHasBg) {
                        return@runCatching
                    }

                    val menuBg = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = radiusPx
                        if (settings.isMd3) {
                            setColor(scheme.surfaceContainer)
                        } else {
                            setColor(
                                Md3ColorScheme.withAlpha(
                                    scheme.surfaceContainerHigh,
                                    if (scheme.isDark) 0.82f else 0.88f
                                )
                            )
                            setStroke(
                                (1.2f * density).toInt().coerceAtLeast(1),
                                Md3ColorScheme.withAlpha(Color.WHITE, if (scheme.isDark) 0.24f else 0.72f)
                            )
                        }
                    }
                    popup.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                    popup.elevation = (if (settings.isMd3) 3f else 10f) * density
                    content.background = menuBg
                    content.outlineProvider = sharedRoundOutline(radiusPx)
                    content.clipToOutline = true
                }
            }
        }

        runCatching {
            XposedHelpers.findAndHookMethod(
                PopupWindow::class.java,
                "showAsDropDown",
                View::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                popupHook
            )
        }
        runCatching {
            XposedHelpers.findAndHookMethod(
                PopupWindow::class.java,
                "showAtLocation",
                View::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                popupHook
            )
        }
    }

    /**
     * Converts harsh opaque rectangular bottom buttons inside centered alert/confirmation dialogs
     * (e.g. WatchLater "确认删除选中的视频? [取消] [删除]") into concentric iOS 26-style rounded
     * capsule buttons with clean breathing margins and subtle press feedback.
     */
    private fun polishCenterDialogButtons(
        root: ViewGroup,
        scheme: Md3ColorScheme,
        settings: io.github.bililiquidmd3.config.ModuleSettings,
        density: Float
    ) {
        val dp = { v: Float -> (v * density).toInt() }
        val actionKeywords = listOf(
            "取消", "删除", "确定", "确认", "知道了", "好的", "清空", "移除", "退出",
            "暂不", "关闭", "重试", "继续", "放弃", "保留", "允许", "拒绝", "卸载",
            "Cancel", "Delete", "OK", "Confirm", "Remove", "Done"
        )
        val destructiveKeywords = listOf("删除", "清空", "移除", "退出登录", "注销", "Delete", "Remove", "Clear")
        val cancelKeywords = listOf("取消", "暂不", "关闭", "放弃", "保留", "否", "拒绝", "Cancel")

        fun isActionButton(v: View): Boolean {
            if (v.visibility != View.VISIBLE || v !is android.widget.TextView) return false
            val txt = v.text?.toString()?.trim() ?: return false
            if (txt.isEmpty() || txt.length > 8) return false
            return (v is android.widget.Button) ||
                v.isClickable ||
                actionKeywords.any { txt.equals(it, ignoreCase = true) || txt.contains(it) }
        }

        // Locate the bottom-most horizontal row containing 1..3 action buttons
        var buttonRow: ViewGroup? = null
        var bestDepth = -1
        fun findRow(vg: ViewGroup, depth: Int) {
            if (depth > 4) return
            var btnCount = 0
            for (i in 0 until vg.childCount) {
                if (isActionButton(vg.getChildAt(i))) btnCount++
            }
            if (btnCount in 1..3 && depth >= bestDepth) {
                val isHoriz = (vg is LinearLayout && vg.orientation == LinearLayout.HORIZONTAL) ||
                    (vg !is LinearLayout && btnCount >= 2)
                if (isHoriz || (btnCount == 1 && vg.height in dp(36f)..dp(72f))) {
                    buttonRow = vg
                    bestDepth = depth
                }
            }
            for (i in 0 until vg.childCount) {
                val c = vg.getChildAt(i)
                if (c is ViewGroup) findRow(c, depth + 1)
            }
        }
        findRow(root, 0)
        val row = buttonRow ?: return

        // Hide thin horizontal divider directly above the button row (1-3dp)
        (row.parent as? ViewGroup)?.let { rowParent ->
            val idx = rowParent.indexOfChild(row)
            if (idx > 0) {
                val prev = rowParent.getChildAt(idx - 1)
                if (prev != null && prev !is ViewGroup && prev !is android.widget.TextView &&
                    prev.height in 1..dp(3f)
                ) {
                    prev.visibility = View.GONE
                }
            }
            // Clear opaque flat white background on intermediate button-row wrapper
            if (rowParent !== root) {
                rowParent.background = null
                rowParent.setBackgroundColor(Color.TRANSPARENT)
            }
        }

        row.background = null
        row.setBackgroundColor(Color.TRANSPARENT)
        if (row.paddingLeft < dp(14f) || row.paddingRight < dp(14f) || row.paddingBottom < dp(14f)) {
            row.setPadding(
                maxOf(row.paddingLeft, dp(16f)),
                maxOf(row.paddingTop, dp(6f)),
                maxOf(row.paddingRight, dp(16f)),
                maxOf(row.paddingBottom, dp(16f))
            )
        }
        // Clear any leftover opaque padding on root's non-row direct containers? Keep clean bottom breathing room.
        if (root.paddingBottom < dp(4f) && row.paddingBottom < dp(12f)) {
            root.setPadding(root.paddingLeft, root.paddingTop, root.paddingRight, dp(14f))
        }

        val buttons = mutableListOf<android.widget.TextView>()
        for (i in 0 until row.childCount) {
            val c = row.getChildAt(i)
            if (isActionButton(c)) {
                buttons += c as android.widget.TextView
            } else if (c !is ViewGroup && c.width in 1..dp(3f)) {
                // Hide vertical divider line between Cancel and Delete
                c.visibility = View.GONE
            }
        }
        if (buttons.isEmpty()) return

        val pillRadius = 22f * density
        val gapHalf = dp(5f)
        val btnHeight = dp(44f)
        val destructiveColor = if (scheme.isDark) Color.parseColor("#FF6961") else Color.parseColor("#E53935")

        buttons.forEachIndexed { idx, btn ->
            val txt = btn.text?.toString()?.trim() ?: ""
            val isDestructive = destructiveKeywords.any { txt.contains(it, ignoreCase = true) }
            val isCancel = cancelKeywords.any { txt.equals(it, ignoreCase = true) || txt.contains(it, ignoreCase = true) }
            val isPrimary = !isCancel && (buttons.size == 1 || idx == buttons.lastIndex)

            val fillColor: Int
            val textColor: Int
            when {
                isDestructive -> {
                    fillColor = Md3ColorScheme.withAlpha(destructiveColor, if (scheme.isDark) 0.22f else 0.13f)
                    textColor = destructiveColor
                }
                isPrimary -> {
                    fillColor = if (settings.isMd3) {
                        scheme.primary
                    } else {
                        Md3ColorScheme.withAlpha(scheme.primary, if (scheme.isDark) 0.26f else 0.15f)
                    }
                    textColor = if (settings.isMd3) scheme.onPrimary else scheme.primary
                }
                else -> {
                    fillColor = if (scheme.isDark) {
                        Md3ColorScheme.withAlpha(Color.WHITE, 0.14f)
                    } else {
                        Md3ColorScheme.withAlpha(Color.BLACK, 0.07f)
                    }
                    textColor = scheme.onSurface
                }
            }

            val pillBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = pillRadius
                setColor(fillColor)
                if (!settings.isMd3) {
                    setStroke(
                        (0.75f * density).toInt().coerceAtLeast(1),
                        Md3ColorScheme.withAlpha(Color.WHITE, if (scheme.isDark) 0.16f else 0.55f)
                    )
                }
            }

            btn.background = pillBg
            btn.foreground = createPressFeedbackDrawable(scheme, settings.isMd3, pillRadius)
            btn.setTextColor(textColor)
            btn.paint.isFakeBoldText = isPrimary || isDestructive
            btn.gravity = Gravity.CENTER
            btn.minHeight = btnHeight
            btn.minimumHeight = btnHeight
            btn.setPadding(dp(12f), 0, dp(12f), 0)
            btn.outlineProvider = sharedRoundOutline(pillRadius)
            btn.clipToOutline = true

            val lp = btn.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null) {
                lp.height = btnHeight
                if (buttons.size > 1) {
                    if (idx > 0) lp.leftMargin = maxOf(lp.leftMargin, gapHalf)
                    if (idx < buttons.lastIndex) lp.rightMargin = maxOf(lp.rightMargin, gapHalf)
                }
                btn.layoutParams = lp
            }
        }
    }
}
