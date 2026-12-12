package io.github.bililiquidmd3.config

import android.content.Context
import android.content.SharedPreferences
import de.robv.android.xposed.XSharedPreferences
import org.json.JSONObject

/**
 * Mutually exclusive UI design language mode (2选1).
 */
enum class UiStyleMode(val key: String, val label: String, val subtitle: String) {
    MATERIAL_DESIGN_3(
        key = "md3",
        label = "Material Design 3",
        subtitle = "Google Material You 莫奈动态取色 · 不透明色调层级 · 标准药丸指示器底栏"
    ),
    LIQUID_GLASS(
        key = "liquid_glass",
        label = "Liquid Glass",
        subtitle = "Apple iOS 26 液态玻璃 · AGSL 光学折射悬浮胶囊 · 镜面高光与窗口模糊"
    );

    companion object {
        fun fromKey(key: String?): UiStyleMode =
            entries.firstOrNull { it.key == key } ?: MATERIAL_DESIGN_3
    }
}

enum class Md3ColorSource(val key: String, val label: String) {
    MONET("monet", "系统莫奈动态取色"),
    SAKURA("sakura", "哔哩樱粉 MD3"),
    OCEAN("ocean", "海蓝 MD3"),
    EMERALD("emerald", "翡翠绿 MD3");

    companion object {
        fun fromKey(key: String?): Md3ColorSource =
            entries.firstOrNull { it.key == key } ?: MONET
    }
}

enum class Md3BottomBarStyle(val key: String, val label: String) {
    DOCKED("docked", "贴边导航栏"),
    FLOATING("floating", "悬浮胶囊栏");

    companion object {
        fun fromKey(key: String?): Md3BottomBarStyle =
            entries.firstOrNull { it.key == key } ?: DOCKED
    }
}

enum class LiquidAccentMode(val key: String, val label: String) {
    APPLE_BLUE("apple_blue", "Apple 冰川蓝"),
    BILI_PINK("bili_pink", "哔哩粉红"),
    SYSTEM_ACCENT("system", "跟随系统强调色");

    companion object {
        fun fromKey(key: String?): LiquidAccentMode =
            entries.firstOrNull { it.key == key } ?: APPLE_BLUE
    }
}

enum class LiquidGlassPreset(
    val key: String,
    val label: String,
    val blurDp: Float,
    val refraction: Float,
    val rim: Float
) {
    CRYSTAL("crystal", "清透水晶", 10f, 0.80f, 1.05f),
    BALANCED("balanced", "平衡磨砂", 18f, 0.65f, 0.85f),
    OBSIDIAN("obsidian", "深邃黑曜", 26f, 0.50f, 0.70f);
}

data class ModuleSettings(
    val enabled: Boolean = true,
    // Strictly exclusive 2-way design system choice
    val styleMode: UiStyleMode = UiStyleMode.MATERIAL_DESIGN_3,

    // Shared system options
    val edgeToEdge: Boolean = true,
    val overrideGarbSkin: Boolean = true,
    val amoledDark: Boolean = false,
    val polishSecondaryPages: Boolean = true,
    val floatingBarAutoMinimize: Boolean = true,

    // --- Pure Material Design 3 options ---
    val md3ColorSource: Md3ColorSource = Md3ColorSource.MONET,
    val md3NavBar: Boolean = true,
    val md3BottomBarStyle: Md3BottomBarStyle = Md3BottomBarStyle.DOCKED,
    val md3DragSwitch: Boolean = true,
    val md3TopBar: Boolean = true,
    val md3Cards: Boolean = true,
    val md3CardRadiusDp: Float = 16f,
    val md3DialogsAndSheets: Boolean = true,
    val md3Ripples: Boolean = true,

    // --- Pure Liquid Glass options ---
    val liquidAccent: LiquidAccentMode = LiquidAccentMode.APPLE_BLUE,
    val liquidBottomBar: Boolean = true,
    val liquidTopBar: Boolean = true,
    val liquidDialogs: Boolean = true,
    val liquidCards: Boolean = true,
    val enableAgslRefraction: Boolean = true,
    val blurRadiusDp: Float = 16f,
    val refractionStrength: Float = 0.70f,
    val rimIntensity: Float = 0.90f,
    val springTabIndicator: Boolean = true,
    val liquidDragSwitch: Boolean = true
) {
    val isMd3: Boolean get() = styleMode == UiStyleMode.MATERIAL_DESIGN_3
    val isLiquidGlass: Boolean get() = styleMode == UiStyleMode.LIQUID_GLASS
}

object ModuleConfig {
    const val MODULE_PACKAGE = "io.github.bililiquidmd3"
    const val TARGET_PACKAGE = "com.bilibili.app.in"
    const val PREFS_NAME = "bili_liquid_md3_prefs"

    private const val KEY_ENABLED = "enabled"
    private const val KEY_STYLE_MODE = "style_mode"
    private const val KEY_EDGE_TO_EDGE = "edge_to_edge"
    private const val KEY_OVERRIDE_GARB = "override_garb"
    private const val KEY_AMOLED_DARK = "amoled_dark"
    private const val KEY_POLISH_SECONDARY = "polish_secondary_pages"
    private const val KEY_FLOATING_AUTO_MINIMIZE = "floating_auto_minimize"

    private const val KEY_MD3_COLOR_SOURCE = "md3_color_source"
    private const val KEY_MD3_NAV_BAR = "md3_nav_bar"
    private const val KEY_MD3_BOTTOM_BAR_STYLE = "md3_bottom_bar_style"
    private const val KEY_MD3_DRAG_SWITCH = "md3_drag_switch"
    private const val KEY_MD3_TOP_BAR = "md3_top_bar"
    private const val KEY_MD3_CARDS = "md3_cards"
    private const val KEY_MD3_CARD_RADIUS_DP = "md3_card_radius_dp"
    private const val KEY_MD3_DIALOGS = "md3_dialogs"
    private const val KEY_MD3_RIPPLES = "md3_ripples"

    private const val KEY_LIQUID_ACCENT = "liquid_accent"
    private const val KEY_LIQUID_BOTTOM_BAR = "liquid_bottom_bar"
    private const val KEY_LIQUID_TOP_BAR = "liquid_top_bar"
    private const val KEY_LIQUID_DIALOGS = "liquid_dialogs"
    private const val KEY_LIQUID_CARDS = "liquid_cards"
    private const val KEY_AGSL_REFRACTION = "agsl_refraction"
    private const val KEY_BLUR_RADIUS_DP = "blur_radius_dp"
    private const val KEY_REFRACTION_STRENGTH = "refraction_strength"
    private const val KEY_RIM_INTENSITY = "rim_intensity"
    private const val KEY_SPRING_TAB_INDICATOR = "spring_tab_indicator"
    private const val KEY_LIQUID_DRAG_SWITCH = "liquid_drag_switch"

    @Volatile
    private var xPrefs: XSharedPreferences? = null

    @Volatile
    var current: ModuleSettings = ModuleSettings()
        private set

    fun reloadForXposed(): ModuleSettings {
        val prefs = xPrefs ?: try {
            XSharedPreferences(MODULE_PACKAGE, PREFS_NAME).apply {
                makeWorldReadable()
                xPrefs = this
            }
        } catch (_: Throwable) {
            null
        }
        prefs?.reload()
        current = if (prefs != null) readFrom(prefs) else ModuleSettings()
        return current
    }

    /**
     * Checks if user changed module settings since last read (used on Activity.onResume for live hot-reload).
     * Returns true ONLY when settings actually changed.
     */
    fun reloadIfChanged(): Boolean {
        return runCatching {
            val prefs = xPrefs ?: return false
            if (!prefs.hasFileChanged()) return false
            prefs.reload()
            val updated = readFrom(prefs)
            if (updated == current) return false
            current = updated
            true
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION", "WorldReadableFiles")
    fun openAppPrefs(context: Context): SharedPreferences {
        return try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_WORLD_READABLE)
        } catch (_: SecurityException) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        }
    }

    fun readFrom(prefs: SharedPreferences): ModuleSettings {
        return ModuleSettings(
            enabled = prefs.getBoolean(KEY_ENABLED, true),
            styleMode = UiStyleMode.fromKey(prefs.getString(KEY_STYLE_MODE, UiStyleMode.MATERIAL_DESIGN_3.key)),
            edgeToEdge = prefs.getBoolean(KEY_EDGE_TO_EDGE, true),
            overrideGarbSkin = prefs.getBoolean(KEY_OVERRIDE_GARB, true),
            amoledDark = prefs.getBoolean(KEY_AMOLED_DARK, false),
            polishSecondaryPages = prefs.getBoolean(KEY_POLISH_SECONDARY, true),
            floatingBarAutoMinimize = prefs.getBoolean(KEY_FLOATING_AUTO_MINIMIZE, true),
            md3ColorSource = Md3ColorSource.fromKey(prefs.getString(KEY_MD3_COLOR_SOURCE, Md3ColorSource.MONET.key)),
            md3NavBar = prefs.getBoolean(KEY_MD3_NAV_BAR, true),
            md3BottomBarStyle = Md3BottomBarStyle.fromKey(prefs.getString(KEY_MD3_BOTTOM_BAR_STYLE, Md3BottomBarStyle.DOCKED.key)),
            md3DragSwitch = prefs.getBoolean(KEY_MD3_DRAG_SWITCH, true),
            md3TopBar = prefs.getBoolean(KEY_MD3_TOP_BAR, true),
            md3Cards = prefs.getBoolean(KEY_MD3_CARDS, true),
            md3CardRadiusDp = prefs.getFloat(KEY_MD3_CARD_RADIUS_DP, 16f).coerceIn(8f, 24f),
            md3DialogsAndSheets = prefs.getBoolean(KEY_MD3_DIALOGS, true),
            md3Ripples = prefs.getBoolean(KEY_MD3_RIPPLES, true),
            liquidAccent = LiquidAccentMode.fromKey(prefs.getString(KEY_LIQUID_ACCENT, LiquidAccentMode.APPLE_BLUE.key)),
            liquidBottomBar = prefs.getBoolean(KEY_LIQUID_BOTTOM_BAR, true),
            liquidTopBar = prefs.getBoolean(KEY_LIQUID_TOP_BAR, true),
            liquidDialogs = prefs.getBoolean(KEY_LIQUID_DIALOGS, true),
            liquidCards = prefs.getBoolean(KEY_LIQUID_CARDS, true),
            enableAgslRefraction = prefs.getBoolean(KEY_AGSL_REFRACTION, true),
            blurRadiusDp = prefs.getFloat(KEY_BLUR_RADIUS_DP, 16f).coerceIn(4f, 32f),
            refractionStrength = prefs.getFloat(KEY_REFRACTION_STRENGTH, 0.70f).coerceIn(0f, 1f),
            rimIntensity = prefs.getFloat(KEY_RIM_INTENSITY, 0.90f).coerceIn(0f, 1.5f),
            springTabIndicator = prefs.getBoolean(KEY_SPRING_TAB_INDICATOR, true),
            liquidDragSwitch = prefs.getBoolean(KEY_LIQUID_DRAG_SWITCH, true)
        )
    }

    fun save(prefs: SharedPreferences, settings: ModuleSettings) {
        current = settings
        prefs.edit()
            .putBoolean(KEY_ENABLED, settings.enabled)
            .putString(KEY_STYLE_MODE, settings.styleMode.key)
            .putBoolean(KEY_EDGE_TO_EDGE, settings.edgeToEdge)
            .putBoolean(KEY_OVERRIDE_GARB, settings.overrideGarbSkin)
            .putBoolean(KEY_AMOLED_DARK, settings.amoledDark)
            .putBoolean(KEY_POLISH_SECONDARY, settings.polishSecondaryPages)
            .putBoolean(KEY_FLOATING_AUTO_MINIMIZE, settings.floatingBarAutoMinimize)
            .putString(KEY_MD3_COLOR_SOURCE, settings.md3ColorSource.key)
            .putBoolean(KEY_MD3_NAV_BAR, settings.md3NavBar)
            .putString(KEY_MD3_BOTTOM_BAR_STYLE, settings.md3BottomBarStyle.key)
            .putBoolean(KEY_MD3_DRAG_SWITCH, settings.md3DragSwitch)
            .putBoolean(KEY_MD3_TOP_BAR, settings.md3TopBar)
            .putBoolean(KEY_MD3_CARDS, settings.md3Cards)
            .putFloat(KEY_MD3_CARD_RADIUS_DP, settings.md3CardRadiusDp)
            .putBoolean(KEY_MD3_DIALOGS, settings.md3DialogsAndSheets)
            .putBoolean(KEY_MD3_RIPPLES, settings.md3Ripples)
            .putString(KEY_LIQUID_ACCENT, settings.liquidAccent.key)
            .putBoolean(KEY_LIQUID_BOTTOM_BAR, settings.liquidBottomBar)
            .putBoolean(KEY_LIQUID_TOP_BAR, settings.liquidTopBar)
            .putBoolean(KEY_LIQUID_DIALOGS, settings.liquidDialogs)
            .putBoolean(KEY_LIQUID_CARDS, settings.liquidCards)
            .putBoolean(KEY_AGSL_REFRACTION, settings.enableAgslRefraction)
            .putFloat(KEY_BLUR_RADIUS_DP, settings.blurRadiusDp)
            .putFloat(KEY_REFRACTION_STRENGTH, settings.refractionStrength)
            .putFloat(KEY_RIM_INTENSITY, settings.rimIntensity)
            .putBoolean(KEY_SPRING_TAB_INDICATOR, settings.springTabIndicator)
            .putBoolean(KEY_LIQUID_DRAG_SWITCH, settings.liquidDragSwitch)
            .apply()
    }

    fun exportToJson(settings: ModuleSettings): String {
        return JSONObject().apply {
            put("schema", 2)
            put(KEY_ENABLED, settings.enabled)
            put(KEY_STYLE_MODE, settings.styleMode.key)
            put(KEY_EDGE_TO_EDGE, settings.edgeToEdge)
            put(KEY_OVERRIDE_GARB, settings.overrideGarbSkin)
            put(KEY_AMOLED_DARK, settings.amoledDark)
            put(KEY_POLISH_SECONDARY, settings.polishSecondaryPages)
            put(KEY_FLOATING_AUTO_MINIMIZE, settings.floatingBarAutoMinimize)
            put(KEY_MD3_COLOR_SOURCE, settings.md3ColorSource.key)
            put(KEY_MD3_NAV_BAR, settings.md3NavBar)
            put(KEY_MD3_BOTTOM_BAR_STYLE, settings.md3BottomBarStyle.key)
            put(KEY_MD3_DRAG_SWITCH, settings.md3DragSwitch)
            put(KEY_MD3_TOP_BAR, settings.md3TopBar)
            put(KEY_MD3_CARDS, settings.md3Cards)
            put(KEY_MD3_CARD_RADIUS_DP, settings.md3CardRadiusDp.toDouble())
            put(KEY_MD3_DIALOGS, settings.md3DialogsAndSheets)
            put(KEY_MD3_RIPPLES, settings.md3Ripples)
            put(KEY_LIQUID_ACCENT, settings.liquidAccent.key)
            put(KEY_LIQUID_BOTTOM_BAR, settings.liquidBottomBar)
            put(KEY_LIQUID_TOP_BAR, settings.liquidTopBar)
            put(KEY_LIQUID_DIALOGS, settings.liquidDialogs)
            put(KEY_LIQUID_CARDS, settings.liquidCards)
            put(KEY_AGSL_REFRACTION, settings.enableAgslRefraction)
            put(KEY_BLUR_RADIUS_DP, settings.blurRadiusDp.toDouble())
            put(KEY_REFRACTION_STRENGTH, settings.refractionStrength.toDouble())
            put(KEY_RIM_INTENSITY, settings.rimIntensity.toDouble())
            put(KEY_SPRING_TAB_INDICATOR, settings.springTabIndicator)
            put(KEY_LIQUID_DRAG_SWITCH, settings.liquidDragSwitch)
        }.toString(2)
    }

    fun importFromJson(raw: String): ModuleSettings? {
        return runCatching {
            val j = JSONObject(raw.trim())
            val d = ModuleSettings()
            ModuleSettings(
                enabled = j.optBoolean(KEY_ENABLED, d.enabled),
                styleMode = UiStyleMode.fromKey(j.optString(KEY_STYLE_MODE, d.styleMode.key)),
                edgeToEdge = j.optBoolean(KEY_EDGE_TO_EDGE, d.edgeToEdge),
                overrideGarbSkin = j.optBoolean(KEY_OVERRIDE_GARB, d.overrideGarbSkin),
                amoledDark = j.optBoolean(KEY_AMOLED_DARK, d.amoledDark),
                polishSecondaryPages = j.optBoolean(KEY_POLISH_SECONDARY, d.polishSecondaryPages),
                floatingBarAutoMinimize = j.optBoolean(KEY_FLOATING_AUTO_MINIMIZE, d.floatingBarAutoMinimize),
                md3ColorSource = Md3ColorSource.fromKey(j.optString(KEY_MD3_COLOR_SOURCE, d.md3ColorSource.key)),
                md3NavBar = j.optBoolean(KEY_MD3_NAV_BAR, d.md3NavBar),
                md3BottomBarStyle = Md3BottomBarStyle.fromKey(j.optString(KEY_MD3_BOTTOM_BAR_STYLE, d.md3BottomBarStyle.key)),
                md3DragSwitch = j.optBoolean(KEY_MD3_DRAG_SWITCH, d.md3DragSwitch),
                md3TopBar = j.optBoolean(KEY_MD3_TOP_BAR, d.md3TopBar),
                md3Cards = j.optBoolean(KEY_MD3_CARDS, d.md3Cards),
                md3CardRadiusDp = j.optDouble(KEY_MD3_CARD_RADIUS_DP, d.md3CardRadiusDp.toDouble()).toFloat().coerceIn(8f, 24f),
                md3DialogsAndSheets = j.optBoolean(KEY_MD3_DIALOGS, d.md3DialogsAndSheets),
                md3Ripples = j.optBoolean(KEY_MD3_RIPPLES, d.md3Ripples),
                liquidAccent = LiquidAccentMode.fromKey(j.optString(KEY_LIQUID_ACCENT, d.liquidAccent.key)),
                liquidBottomBar = j.optBoolean(KEY_LIQUID_BOTTOM_BAR, d.liquidBottomBar),
                liquidTopBar = j.optBoolean(KEY_LIQUID_TOP_BAR, d.liquidTopBar),
                liquidDialogs = j.optBoolean(KEY_LIQUID_DIALOGS, d.liquidDialogs),
                liquidCards = j.optBoolean(KEY_LIQUID_CARDS, d.liquidCards),
                enableAgslRefraction = j.optBoolean(KEY_AGSL_REFRACTION, d.enableAgslRefraction),
                blurRadiusDp = j.optDouble(KEY_BLUR_RADIUS_DP, d.blurRadiusDp.toDouble()).toFloat().coerceIn(4f, 32f),
                refractionStrength = j.optDouble(KEY_REFRACTION_STRENGTH, d.refractionStrength.toDouble()).toFloat().coerceIn(0f, 1f),
                rimIntensity = j.optDouble(KEY_RIM_INTENSITY, d.rimIntensity.toDouble()).toFloat().coerceIn(0f, 1.5f),
                springTabIndicator = j.optBoolean(KEY_SPRING_TAB_INDICATOR, d.springTabIndicator),
                liquidDragSwitch = j.optBoolean(KEY_LIQUID_DRAG_SWITCH, d.liquidDragSwitch)
            )
        }.getOrNull()
    }
}
