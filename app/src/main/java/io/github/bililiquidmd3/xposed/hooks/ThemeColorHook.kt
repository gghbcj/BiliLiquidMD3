package io.github.bililiquidmd3.xposed.hooks

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ConcurrentHashMap
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import io.github.bililiquidmd3.config.ModuleConfig
import io.github.bililiquidmd3.design.Md3ColorScheme
import io.github.bililiquidmd3.xposed.BiliClassResolver
import io.github.bililiquidmd3.xposed.BiliIdCache
import io.github.bililiquidmd3.xposed.BiliTokenRegistry
import io.github.bililiquidmd3.xposed.HookDiagnostics
import java.lang.reflect.Method

/**
 * High-performance v2.0 Triple-Layer Color Engine for com.bilibili.app.in 3.20.4:
 *
 * Performance upgrades:
 * - Zero reflection on hot paths (Resources.getColor / getColorStateList / MagicaSakura switchColor):
 *   caches `cachedIsNight` boolean and refreshes ONLY on lifecycle & in-app theme switch events.
 * - Pre-built flat `IntArray` & `Array<ColorStateList>` role lookup tables indexed by `SparseIntArray`
 *   (zero boxing, zero ColorStateList allocation per lookup).
 * - Supports live hot-reload when user changes module settings and resumes Bilibili.
 */
object ThemeColorHook {

    private const val TAG = "[BiliLiquidMD3:Theme]"

    @Volatile private var appContext: Context? = null
    @Volatile private var cachedIsNight: Boolean = false
    @Volatile private var nightStateInitialized: Boolean = false

    @Volatile private var cachedLight: Md3ColorScheme? = null
    @Volatile private var cachedDark: Md3ColorScheme? = null

    @Volatile private var lightColorTable: IntArray? = null
    @Volatile private var darkColorTable: IntArray? = null
    @Volatile private var lightCslTable: Array<ColorStateList>? = null
    @Volatile private var darkCslTable: Array<ColorStateList>? = null

    @Volatile private var themeHelperIsNightMethod: Method? = null
    @Volatile private var garbIsNightThemeMethod: Method? = null
    @Volatile private var themeUtilsRefreshUiMethod: Method? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val reentrantGuard = ThreadLocal.withInitial { false }
    private val drawableRecolorGuard = ThreadLocal.withInitial { false }
    private val recoloredDrawableBitmaps = ConcurrentHashMap<Long, Bitmap>()

    /**
     * Fast zero-reflection read of current Bilibili night-mode state.
     */
    fun isBilibiliNightMode(context: Context? = appContext): Boolean {
        if (!nightStateInitialized && context != null) {
            syncNightModeState(context)
        }
        return cachedIsNight
    }

    /**
     * Authoritative sync via Bilibili's tv.danmaku.bili.ui.theme.a.j(Context) & Garb.isNightTheme(Context).
     * Called ONLY on lifecycle/theme-switch boundaries — NEVER inside hot getColor() paths.
     */
    fun syncNightModeState(context: Context? = appContext): Boolean {
        val ctx = context ?: appContext ?: return cachedIsNight
        val prev = reentrantGuard.get() ?: false
        reentrantGuard.set(true)
        try {
            val fromHelper = themeHelperIsNightMethod?.let { m ->
                runCatching { m.invoke(null, ctx) as? Boolean }.getOrNull()
            }
            val resolved = fromHelper
                ?: garbIsNightThemeMethod?.let { m ->
                    runCatching { m.invoke(null, ctx) as? Boolean }.getOrNull()
                }
                ?: ((ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)

            cachedIsNight = resolved
            nightStateInitialized = true
            return resolved
        } finally {
            reentrantGuard.set(prev)
        }
    }

    fun currentScheme(context: Context? = appContext, forceDark: Boolean? = null): Md3ColorScheme {
        val ctx = context ?: appContext
        val isDark = forceDark ?: isBilibiliNightMode(ctx)
        val cached = if (isDark) cachedDark else cachedLight
        if (cached != null) return cached
        if (ctx == null) return Md3ColorScheme.fallback(isDark)
        return resolveGuarded(ctx, isDark)
    }

    fun invalidatePaletteCache() {
        cachedLight = null
        cachedDark = null
        lightColorTable = null
        darkColorTable = null
        lightCslTable = null
        darkCslTable = null
        recoloredDrawableBitmaps.clear()
    }

    /**
     * Safe palette & ID cache warm-up using ONLY Android framework Resources.
     * NEVER touches Bilibili internal singletons (Xpref/BiliBase) so it is 100% safe during Application.onCreate!
     */
    fun warmUpPalettes(context: Context, syncBilibiliNightMode: Boolean = false) {
        BiliTokenRegistry.ensureInitialized(context.resources)
        BiliIdCache.ensureInitialized(context.resources)
        if (syncBilibiliNightMode) {
            syncNightModeState(context)
        } else {
            cachedIsNight = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        }
        resolveGuarded(context, false)
        resolveGuarded(context, true)
    }

    /**
     * Triggers Bilibili's own MagicaSakura ThemeUtils.refreshUI(context, null) on hot config reload
     * so Tint* views across the current Activity immediately adopt updated MD3 / Liquid Glass colors.
     */
    fun triggerHostThemeRefresh(activity: Activity) {
        val m = themeUtilsRefreshUiMethod ?: return
        runCatching {
            m.invoke(null, activity, null)
        }
    }

    private fun resolveGuarded(context: Context, isDark: Boolean): Md3ColorScheme {
        val prev = reentrantGuard.get() ?: false
        reentrantGuard.set(true)
        return try {
            val darkScheme = cachedDark ?: Md3ColorScheme.resolve(context, ModuleConfig.current, forceDark = true).also {
                cachedDark = it
            }
            val scheme = if (isDark) darkScheme else Md3ColorScheme.resolve(context, ModuleConfig.current, forceDark = false)
            val colors = BiliTokenRegistry.buildColorTable(scheme)
            val csls = BiliTokenRegistry.buildColorStateListTable(scheme, darkScheme)
            if (isDark) {
                cachedDark = scheme
                darkColorTable = colors
                darkCslTable = csls
            } else {
                cachedLight = scheme
                lightColorTable = colors
                lightCslTable = csls
            }
            scheme
        } finally {
            reentrantGuard.set(prev)
        }
    }

    fun install(classLoader: ClassLoader) {
        resolveNightModeDetectors(classLoader)
        hookApplicationLifecycle()
        hookInAppNightModeSwitch(classLoader)
        hookResourcesColors()
        hookDanmakuDrawables()
        hookMagicaSakura(classLoader)
        hookGarb(classLoader)
        hookComposeThemeColors(classLoader)
    }

    private fun resolveNightModeDetectors(classLoader: ClassLoader) {
        val set = BiliClassResolver.resolveThemeClasses(classLoader)
        themeHelperIsNightMethod = set.nightHelperMethod
        garbIsNightThemeMethod = set.garbIsNightMethod
        themeUtilsRefreshUiMethod = set.themeUtilsRefreshMethod
        XposedBridge.log("$TAG v2.5 adaptive detectors: helper=${themeHelperIsNightMethod != null}, garb=${garbIsNightThemeMethod != null}, utils=${set.themeUtilsClass?.name}")
    }

    private fun hookApplicationLifecycle() {
        XposedHelpers.findAndHookMethod(
            Application::class.java,
            "onCreate",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val app = param.thisObject as? Application ?: return
                    appContext = app
                    ModuleConfig.reloadForXposed()
                    invalidatePaletteCache()
                    // DO NOT invoke Bilibili's ThemeHelper.j(app) here: HiltApplication.onCreate() hasn't
                    // finished initializing Bilibili's Xpref/BiliBase singletons yet!
                    runCatching { warmUpPalettes(app, syncBilibiliNightMode = false) }
                }
            }
        )
        runCatching {
            XposedHelpers.findAndHookMethod(
                Application::class.java,
                "onConfigurationChanged",
                Configuration::class.java,
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val app = param.thisObject as? Application ?: return
                        invalidatePaletteCache()
                        runCatching { warmUpPalettes(app, syncBilibiliNightMode = nightStateInitialized) }
                    }
                }
            )
        }
    }

    private fun hookInAppNightModeSwitch(classLoader: ClassLoader) {
        val onThemeSwitched = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (!ModuleConfig.current.enabled) return
                val ctx = (param.args.getOrNull(0) as? Context) ?: appContext
                syncNightModeState(ctx)
                mainHandler.post {
                    syncNightModeState(ctx)
                    Md3SurfaceAndOverlayHook.refreshCurrentActivitySystemBars()
                    LiquidNavigationHook.refreshAllActiveBars()
                }
                mainHandler.postDelayed({
                    syncNightModeState(ctx)
                    Md3SurfaceAndOverlayHook.refreshCurrentActivitySystemBars()
                    LiquidNavigationHook.refreshAllActiveBars()
                }, 180L)
            }
        }

        val themeHelper = XposedHelpers.findClassIfExists("tv.danmaku.bili.ui.theme.a", classLoader)
        if (themeHelper != null) {
            runCatching {
                XposedHelpers.findAndHookMethod(
                    themeHelper, "o",
                    Context::class.java, Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType,
                    onThemeSwitched
                )
            }
            runCatching {
                XposedHelpers.findAndHookMethod(
                    themeHelper, "r",
                    Activity::class.java,
                    onThemeSwitched
                )
            }
        }

        val themeUtils = XposedHelpers.findClassIfExists("gp1.m", classLoader)
        val refreshIface = XposedHelpers.findClassIfExists("gp1.m\$a", classLoader)
        if (themeUtils != null && refreshIface != null) {
            runCatching {
                XposedHelpers.findAndHookMethod(
                    themeUtils, "u",
                    Context::class.java, refreshIface,
                    onThemeSwitched
                )
            }
        }
    }

    private fun hookResourcesColors() {
        val colorHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!ModuleConfig.current.enabled) return
                val resId = param.args[0] as? Int ?: return
                val ordinal = BiliTokenRegistry.roleOrdinalForResId(resId)
                if (ordinal < 0) return

                val table = if (cachedIsNight) darkColorTable else lightColorTable
                if (table != null) {
                    param.result = table[ordinal]
                    return
                }
                if (reentrantGuard.get() == true) return
                val ctx = appContext ?: return
                resolveGuarded(ctx, cachedIsNight)
                val built = if (cachedIsNight) darkColorTable else lightColorTable
                if (built != null) param.result = built[ordinal]
            }
        }

        runCatching {
            XposedHelpers.findAndHookMethod(
                Resources::class.java,
                "getColor",
                Int::class.javaPrimitiveType,
                Resources.Theme::class.java,
                colorHook
            )
        }
        runCatching {
            XposedHelpers.findAndHookMethod(
                Resources::class.java,
                "getColor",
                Int::class.javaPrimitiveType,
                colorHook
            )
        }

        val cslHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!ModuleConfig.current.enabled) return
                val resId = param.args[0] as? Int ?: return
                val ordinal = BiliTokenRegistry.roleOrdinalForResId(resId)
                if (ordinal < 0) return

                val table = if (cachedIsNight) darkCslTable else lightCslTable
                if (table != null) {
                    param.result = table[ordinal]
                    return
                }
                if (reentrantGuard.get() == true) return
                val ctx = appContext ?: return
                resolveGuarded(ctx, cachedIsNight)
                val built = if (cachedIsNight) darkCslTable else lightCslTable
                if (built != null) param.result = built[ordinal]
            }
        }

        runCatching {
            XposedHelpers.findAndHookMethod(
                Resources::class.java,
                "getColorStateList",
                Int::class.javaPrimitiveType,
                Resources.Theme::class.java,
                cslHook
            )
        }
    }

    /**
     * v2.5.2 Selective Pink-Pixel Drawable Recolorer for Landscape & Portrait Danmaku Icons:
     * Hooks `android.content.res.ResourcesImpl.loadDrawable` (the single choke point for both
     * `Resources.getDrawable*`, `TypedArray.getDrawable*`, `LevelListDrawable` items, and XML `android:src`)
     * to replace ONLY the baked Bilibili pink checkmark/accent pixels (`#FB7299` / `#FF6699` / `#EB6F92`)
     * with the active theme's primary color while keeping white TV outlines & drop shadows untouched.
     */
    private fun hookDanmakuDrawables() {
        val resourcesImplCls = runCatching { Class.forName("android.content.res.ResourcesImpl") }.getOrNull() ?: return
        HookDiagnostics.guarded("ResourcesImpl.loadDrawable") {
            XposedBridge.hookAllMethods(
                resourcesImplCls,
                "loadDrawable",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        if (!ModuleConfig.current.enabled) return
                        if (drawableRecolorGuard.get() == true) return
                        val args = param.args ?: return
                        // Signature: loadDrawable(Resources wrapper, TypedValue value, int id, int density, Resources.Theme theme)
                        val res = args.getOrNull(0) as? Resources ?: return
                        val resId = args.getOrNull(2) as? Int ?: return
                        if (!BiliIdCache.isDanmakuPinkDrawable(resId)) return
                        val original = param.result as? Drawable ?: return

                        drawableRecolorGuard.set(true)
                        try {
                            val accentColor = if (BiliIdCache.isAlwaysDarkDanmakuDrawable(resId)) {
                                currentScheme(appContext, forceDark = true).primary
                            } else {
                                currentScheme(appContext).primary
                            }
                            val cacheKey = (resId.toLong() shl 32) or (accentColor.toLong() and 0xFFFFFFFFL)
                            val cachedBmp = recoloredDrawableBitmaps[cacheKey]
                            val finalBmp = if (cachedBmp != null && !cachedBmp.isRecycled) {
                                cachedBmp
                            } else {
                                val mutable = drawableToMutableBitmap(original, res) ?: return
                                recolorPinkPixels(mutable, accentColor)
                                recoloredDrawableBitmaps[cacheKey] = mutable
                                mutable
                            }
                            param.result = BitmapDrawable(res, finalBmp)
                        } finally {
                            drawableRecolorGuard.set(false)
                        }
                    }
                }
            )
        }
    }

    private fun drawableToMutableBitmap(drawable: Drawable, res: Resources): Bitmap? {
        if (drawable is BitmapDrawable) {
            val src = drawable.bitmap ?: return null
            if (src.isRecycled) return null
            val copy = src.copy(Bitmap.Config.ARGB_8888, true) ?: return null
            copy.density = src.density
            return copy
        }
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 72
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 72
        if (w > 256 || h > 256) return null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.density = res.displayMetrics.densityDpi
        val canvas = Canvas(bmp)
        val prevBounds = Rect(drawable.bounds)
        drawable.setBounds(0, 0, w, h)
        drawable.draw(canvas)
        drawable.bounds = prevBounds
        return bmp
    }

    private fun recolorPinkPixels(bmp: Bitmap, accentColor: Int) {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return
        val pixels = IntArray(w * h)
        bmp.getPixels(pixels, 0, w, 0, 0, w, h)
        val tr = Color.red(accentColor)
        val tg = Color.green(accentColor)
        val tb = Color.blue(accentColor)
        var changed = false
        for (i in pixels.indices) {
            val px = pixels[i]
            val a = (px ushr 24) and 0xFF
            if (a == 0) continue
            val r = (px ushr 16) and 0xFF
            val g = (px ushr 8) and 0xFF
            val b = px and 0xFF
            if (r > g + 12 && b >= g - 8 && r >= b - 4) {
                val scale = (r / 252f).coerceIn(0f, 1f)
                val denom = (137f * scale).coerceAtLeast(16f)
                val t = ((r - g) / denom).coerceIn(0f, 1f)
                if (t > 0.06f) {
                    val base = r.toFloat()
                    val nr = (base * (1f - t) + tr * scale * t).toInt().coerceIn(0, 255)
                    val ng = (base * (1f - t) + tg * scale * t).toInt().coerceIn(0, 255)
                    val nb = (base * (1f - t) + tb * scale * t).toInt().coerceIn(0, 255)
                    pixels[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
                    changed = true
                }
            }
        }
        if (changed) {
            bmp.setPixels(pixels, 0, w, 0, 0, w, h)
        }
    }

    private fun hookMagicaSakura(classLoader: ClassLoader) {
        val switchColorHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!ModuleConfig.current.enabled) return
                val resId = param.args.getOrNull(1) as? Int ?: return
                val ordinal = BiliTokenRegistry.roleOrdinalForResId(resId)
                if (ordinal < 0) return

                val table = if (cachedIsNight) darkColorTable else lightColorTable
                if (table != null) {
                    param.result = table[ordinal]
                    return
                }
                if (reentrantGuard.get() == true) return
                val ctx = (param.args.getOrNull(0) as? Context) ?: appContext ?: return
                BiliTokenRegistry.ensureInitialized(ctx.resources)
                resolveGuarded(ctx, cachedIsNight)
                val built = if (cachedIsNight) darkColorTable else lightColorTable
                if (built != null) param.result = built[ordinal]
            }
        }

        val resolved = BiliClassResolver.resolveThemeClasses(classLoader)
        for (clazz in resolved.switchColorImpls) {
            for (m in clazz.declaredMethods) {
                val p = m.parameterTypes
                if (m.returnType == Int::class.javaPrimitiveType &&
                    ((p.size == 2 && p[0] == Context::class.java && p[1] == Int::class.javaPrimitiveType) ||
                        (p.size == 3 && p[0] == Context::class.java && p[1] == Int::class.javaPrimitiveType && p[2] == Int::class.javaPrimitiveType))
                ) {
                    HookDiagnostics.guarded("ThemeColorHook.switchColor") {
                        XposedBridge.hookMethod(m, switchColorHook)
                    }
                }
            }
        }

        for (m in resolved.themeUtilsColorMethods) {
            HookDiagnostics.guarded("ThemeColorHook.themeUtils") {
                XposedBridge.hookMethod(m, switchColorHook)
            }
        }
    }

    private fun hookGarb(classLoader: ClassLoader) {
        val garbClass = XposedHelpers.findClassIfExists("com.bilibili.lib.ui.garb.Garb", classLoader) ?: return

        fun hookIntGetter(name: String, provider: (Md3ColorScheme) -> Int) {
            runCatching {
                XposedHelpers.findAndHookMethod(garbClass, name, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val settings = ModuleConfig.current
                        if (!settings.enabled || !settings.overrideGarbSkin) return
                        val scheme = currentScheme(appContext, forceDark = cachedIsNight)
                        param.result = provider(scheme)
                    }
                })
            }
        }

        hookIntGetter("getTailColor") {
            if (ModuleConfig.current.isLiquidGlass && ModuleConfig.current.liquidBottomBar) {
                android.graphics.Color.TRANSPARENT
            } else {
                it.surfaceContainer
            }
        }
        hookIntGetter("getTailSelectedColor") { it.primary }
        hookIntGetter("getTailIconColor") { it.onSurfaceVariant }
        hookIntGetter("getTailIconColorNight") { it.onSurfaceVariant }
        hookIntGetter("getTailIconColorSelected") { it.primary }
        hookIntGetter("getTailIconColorSelectedNight") { it.primary }
        hookIntGetter("getSecondaryPageColor") { it.surface }
        hookIntGetter("getSideBgColor") { it.surfaceContainerLow }
        hookIntGetter("getSideLineColor") { it.outlineVariant }
        hookIntGetter("getMainFontColor") { it.onSurface }
        hookIntGetter("getFontColor") { it.onSurface }
        hookIntGetter("getBtnBgStartColor") { it.primaryContainer }
        hookIntGetter("getBtnBgEndColor") { it.primaryContainer }
        hookIntGetter("getBtnIconColor") { it.onPrimaryContainer }

        val emptyPathHook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                val settings = ModuleConfig.current
                val customChrome = if (settings.isMd3) {
                    settings.md3NavBar || settings.md3TopBar
                } else {
                    settings.liquidBottomBar || settings.liquidTopBar
                }
                if (settings.enabled && settings.overrideGarbSkin && customChrome) {
                    param.result = ""
                }
            }
        }
        for (pathMethod in listOf("getHeadBgPath", "getTailBgPath", "getHeadTabBgPath")) {
            runCatching { XposedHelpers.findAndHookMethod(garbClass, pathMethod, emptyPathHook) }
        }
    }

    /**
     * v2.5.1 Jetpack Compose Theme Engine Hook (`com.bilibili.compose.theme.a`):
     * Intercepts Bilibili's unified Compose design-token palette used by modern Compose UIs:
     * - Comment LightPublish Dialog (`PublishHalfScreenComposeKt` / `PublishBottomToolsKt` / `LightPublishEdit` cursor)
     * - Landscape Player Playback Settings Drawer (`PlayerSettingComposeKt` — 定时关闭 / 自动连播 / 循环播放)
     * - Landscape Player Danmaku Settings V2 (`DanmakuSettingsComposeKt`)
     *
     * Reads `this.a` ("bili_theme_day_color" vs "bili_theme_night_color") and live `ModuleConfig.current`
     * so MD3 <-> Liquid Glass hot-switching & accent color changes apply immediately with zero restart.
     */
    private fun hookComposeThemeColors(classLoader: ClassLoader) {
        val composePaletteCls = XposedHelpers.findClassIfExists("com.bilibili.compose.theme.a", classLoader) ?: return
        val themeNameField = runCatching {
            composePaletteCls.getDeclaredField("a").apply { isAccessible = true }
        }.getOrNull()

        fun packComposeColor(argb: Int): Long = (argb.toLong() and 0xFFFFFFFFL) shl 32

        fun isNightPalette(instance: Any?): Boolean {
            if (instance != null && themeNameField != null) {
                val tag = runCatching { themeNameField.get(instance) as? String }.getOrNull()
                if (tag != null) return tag.contains("night", ignoreCase = true)
            }
            return cachedIsNight
        }

        fun hookLongGetter(methodName: String, colorProvider: (Md3ColorScheme, Boolean) -> Int) {
            HookDiagnostics.guarded("ComposeTheme.$methodName") {
                XposedHelpers.findAndHookMethod(
                    composePaletteCls,
                    methodName,
                    object : XC_MethodHook() {
                        override fun beforeHookedMethod(param: MethodHookParam) {
                            if (!ModuleConfig.current.enabled) return
                            val isDark = isNightPalette(param.thisObject)
                            val scheme = currentScheme(appContext, forceDark = isDark)
                            param.result = packComposeColor(colorProvider(scheme, isDark))
                        }
                    }
                )
            }
        }

        // Verified 3.20.4 getters on com.bilibili.compose.theme.a:
        // b()=Pi5, c()=Brand_pink, b0()=Pi4, m()=Brand_pink_thin, a0()=Pi1, Z()=Pi0, e()=Brand_blue
        hookLongGetter("b") { s, _ -> s.primary }
        hookLongGetter("c") { s, _ -> s.primary }
        hookLongGetter("b0") { s, dark ->
            Md3ColorScheme.blend(s.primary, if (dark) Color.BLACK else Color.WHITE, 0.28f)
        }
        hookLongGetter("m") { s, _ -> s.primaryContainer }
        hookLongGetter("a0") { s, _ -> s.primaryContainer }
        hookLongGetter("Z") { s, _ -> s.surfaceContainerLow }
        hookLongGetter("e") { s, _ -> s.tertiary }

        // Generic token lookup fallback: com.bilibili.compose.theme.a.n(String): Long
        HookDiagnostics.guarded("ComposeTheme.n") {
            XposedHelpers.findAndHookMethod(
                composePaletteCls,
                "n",
                String::class.java,
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (!ModuleConfig.current.enabled) return
                        val token = param.args.getOrNull(0) as? String ?: return
                        val isDark = isNightPalette(param.thisObject)
                        val scheme = currentScheme(appContext, forceDark = isDark)
                        val replacement = when (token) {
                            "Pi5", "Pi5_t", "Brand_pink" -> scheme.primary
                            "Pi6", "Pi7" -> Md3ColorScheme.blend(scheme.primary, Color.BLACK, 0.14f)
                            "Pi4", "Pi3" -> Md3ColorScheme.blend(scheme.primary, if (isDark) Color.BLACK else Color.WHITE, 0.28f)
                            "Pi2", "Pi1", "Brand_pink_thin" -> scheme.primaryContainer
                            "Pi0" -> scheme.surfaceContainerLow
                            "Brand_blue" -> scheme.tertiary
                            "Brand_blue_thin" -> scheme.tertiaryContainer
                            else -> return
                        }
                        param.result = packComposeColor(replacement)
                    }
                }
            )
        }
        XposedBridge.log("$TAG Installed Compose theme engine hook on ${composePaletteCls.name}")
    }
}
