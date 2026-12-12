package io.github.bililiquidmd3.xposed

import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Color
import android.util.SparseIntArray
import io.github.bililiquidmd3.config.ModuleConfig
import io.github.bililiquidmd3.design.Md3ColorScheme

/**
 * Semantic mapping from verified com.bilibili.app.in (3.20.4) color resource names
 * to Material Design 3 semantic color roles.
 *
 * Resolved dynamically by resource name once per Resources instance into an O(1) SparseArray
 * so hooks incur near-zero overhead and never rely on fragile hardcoded R.color hex IDs.
 */
object BiliTokenRegistry {

    enum class Role {
        PRIMARY,
        PRIMARY_DEEP,
        PRIMARY_CONTAINER,
        PRIMARY_ALPHA_50,
        PRIMARY_ALPHA_30,
        PRIMARY_ALPHA_20,
        SECONDARY,
        SECONDARY_CONTAINER,
        TERTIARY,
        TERTIARY_CONTAINER,
        SURFACE,
        SURFACE_DIM,
        SURFACE_CONTAINER_LOWEST,
        SURFACE_CONTAINER_LOW,
        SURFACE_CONTAINER,
        SURFACE_CONTAINER_HIGH,
        SURFACE_CONTAINER_HIGHEST,
        ON_SURFACE,
        ON_SURFACE_VARIANT,
        OUTLINE,
        OUTLINE_VARIANT,
        ON_PRIMARY,
        PLAYER_SELECTED_TEXT,
        SEND_BUTTON_TEXT
    }

    /**
     * Exact color token names extracted from com.bilibili.app.in 3.20.4 resources.arsc.
     */
    private val TOKEN_TO_ROLE: Map<String, Role> = mapOf(
        // Surfaces & Backgrounds (Wh / Ga / Bg / Graph_bg / theme_color / daynight)
        "Wh0" to Role.SURFACE_CONTAINER_LOWEST,
        "Bg1" to Role.SURFACE_CONTAINER_LOWEST,
        "Bg1_float" to Role.SURFACE_CONTAINER_HIGH,
        "Bg1_float_dark" to Role.SURFACE_CONTAINER_HIGH,
        "Bg2" to Role.SURFACE,
        "Bg2_float" to Role.SURFACE_CONTAINER,
        "Bg3" to Role.SURFACE_CONTAINER_LOW,
        "Bg3_float" to Role.SURFACE_CONTAINER_HIGHEST,
        "Ga0" to Role.SURFACE,
        "Ga0_s" to Role.SURFACE_CONTAINER_LOW,
        "Ga1" to Role.SURFACE_CONTAINER,
        "Ga2" to Role.SURFACE_CONTAINER_HIGHEST,
        "Ga3" to Role.OUTLINE_VARIANT,
        "Graph_bg_bright" to Role.SURFACE_CONTAINER_LOWEST,
        "Graph_bg_regular" to Role.SURFACE_CONTAINER,
        "Graph_bg_regular_float" to Role.SURFACE_CONTAINER_HIGH,
        "Graph_bg_thick" to Role.SURFACE_CONTAINER_HIGHEST,
        "Graph_bg_thin" to Role.SURFACE_CONTAINER_LOW,
        "Graph_bg_thin_float" to Role.SURFACE_CONTAINER_HIGH,
        "Line_light" to Role.OUTLINE_VARIANT,
        "Line_regular" to Role.OUTLINE_VARIANT,
        "Line_regular_light" to Role.OUTLINE_VARIANT,
        "Line_bold" to Role.OUTLINE,

        // theme_color_* surfaces
        "theme_color_window_background" to Role.SURFACE,
        "theme_color_window_background2" to Role.SURFACE,
        "theme_color_common_bg" to Role.SURFACE,
        "theme_color_view_background" to Role.SURFACE_CONTAINER_LOWEST,
        "theme_color_view_light_background" to Role.SURFACE_CONTAINER_LOW,
        "theme_color_view_background_darker" to Role.SURFACE_CONTAINER,
        "theme_color_bg_white" to Role.SURFACE_CONTAINER_LOWEST,
        "theme_color_bg_white_dark" to Role.SURFACE_CONTAINER_LOW,
        "theme_color_card" to Role.SURFACE_CONTAINER_LOW,
        "theme_color_bg_gray_1" to Role.SURFACE_CONTAINER,
        "theme_color_bg_gray_2" to Role.SURFACE_CONTAINER_HIGH,
        "theme_color_bg_gray_3" to Role.SURFACE_CONTAINER_HIGHEST,
        "theme_color_input" to Role.SURFACE_CONTAINER_HIGH,
        "theme_color_home_navigation_search_bg" to Role.SURFACE_CONTAINER_HIGH,
        "theme_color_second_search_bg" to Role.SURFACE_CONTAINER_HIGH,
        "theme_color_dividing_line" to Role.OUTLINE_VARIANT,
        "theme_color_gray_stroke_bg" to Role.OUTLINE_VARIANT,
        "theme_color_primary_tr_background" to Role.SURFACE_CONTAINER_LOW,

        // daynight_color_* & bottom_sheet_daynight_color_*
        "daynight_color_background" to Role.SURFACE,
        "daynight_color_background_window" to Role.SURFACE,
        "daynight_color_window_background" to Role.SURFACE,
        "daynight_color_view_background" to Role.SURFACE_CONTAINER_LOWEST,
        "daynight_color_background_card" to Role.SURFACE_CONTAINER_LOW,
        "daynight_color_background_theme" to Role.SURFACE_CONTAINER_LOW,
        "daynight_color_white" to Role.SURFACE_CONTAINER_LOWEST,
        "daynight_color_dividing_line" to Role.OUTLINE_VARIANT,
        "daynight_color_dividing_line_lighter" to Role.OUTLINE_VARIANT,
        "daynight_color_divider_line_for_white" to Role.OUTLINE_VARIANT,
        "daynight_color_divider_line_for_gray" to Role.OUTLINE_VARIANT,
        "daynight_color_stroke_line" to Role.OUTLINE_VARIANT,
        "bottom_sheet_daynight_color_background_card" to Role.SURFACE_CONTAINER_HIGH,
        "bottom_sheet_daynight_color_divider_line_for_white" to Role.OUTLINE_VARIANT,

        // Primary / Brand Accents (Pi1..Pi6, Brand_pink, theme_color_primary/pink/secondary)
        "Pi5" to Role.PRIMARY,
        "Pi6" to Role.PRIMARY_DEEP,
        "Pi4" to Role.PRIMARY,
        "Pi3" to Role.SECONDARY,
        "Pi2" to Role.PRIMARY_CONTAINER,
        "Pi1" to Role.PRIMARY_CONTAINER,
        "Pi5_alpha30" to Role.PRIMARY_ALPHA_30,
        "Pi5_u_alpha20" to Role.PRIMARY_ALPHA_20,
        "Pi5_u_alpha30" to Role.PRIMARY_ALPHA_30,
        "Brand_pink" to Role.PRIMARY,
        "Brand_pink_light" to Role.PRIMARY,
        "Brand_pink_thin" to Role.PRIMARY_CONTAINER,
        "Brand_blue" to Role.TERTIARY,
        "Brand_blue_thin" to Role.TERTIARY_CONTAINER,
        "theme_color_primary" to Role.PRIMARY,
        "theme_color_primary_dark" to Role.PRIMARY_DEEP,
        "theme_color_primary_light" to Role.PRIMARY_CONTAINER,
        "theme_color_secondary" to Role.PRIMARY,
        "theme_color_secondary_dark" to Role.PRIMARY_DEEP,
        "theme_color_pink" to Role.PRIMARY,
        "theme_color_pink_dark" to Role.PRIMARY_DEEP,
        "theme_color_pink_alpha50" to Role.PRIMARY_ALPHA_50,
        "theme_color_tab_pink" to Role.PRIMARY,
        "theme_color_text_highlight" to Role.PRIMARY,
        "daynight_color_pink" to Role.PRIMARY,
        "daynight_color_theme_pink" to Role.PRIMARY,
        "daynight_color_text_tab_selected" to Role.PRIMARY,
        "daynight_color_recommend_bg" to Role.PRIMARY_CONTAINER,
        "daynight_color_recommend_text" to Role.PRIMARY,

        // Text & Icons (Ga4..Ga10, Text1..Text4, theme_color_text_*, daynight_color_text_*)
        "Ga10" to Role.ON_SURFACE,
        "Ga9" to Role.ON_SURFACE,
        "Ga8" to Role.ON_SURFACE_VARIANT,
        "Ga7" to Role.ON_SURFACE_VARIANT,
        "Ga6" to Role.ON_SURFACE_VARIANT,
        "Ga5" to Role.OUTLINE,
        "Ga4" to Role.OUTLINE,
        "Text1" to Role.ON_SURFACE,
        "Text2" to Role.ON_SURFACE_VARIANT,
        "Text3" to Role.ON_SURFACE_VARIANT,
        "Text4" to Role.OUTLINE,
        "Graph_bold" to Role.ON_SURFACE,
        "Graph_icon" to Role.ON_SURFACE_VARIANT,
        "Graph_medium" to Role.ON_SURFACE_VARIANT,
        "Graph_weak" to Role.OUTLINE,
        "theme_color_text_primary" to Role.ON_SURFACE,
        "theme_color_text_major" to Role.ON_SURFACE,
        "theme_color_primary_tr_title" to Role.ON_SURFACE,
        "theme_color_primary_tr_icon" to Role.ON_SURFACE_VARIANT,
        "theme_color_primary_tr_subtitle" to Role.ON_SURFACE_VARIANT,
        "theme_color_text_minor_dark" to Role.ON_SURFACE_VARIANT,
        "theme_color_text_minor_light" to Role.ON_SURFACE_VARIANT,
        "theme_color_text_tertiary" to Role.OUTLINE,
        "theme_color_text_hint" to Role.OUTLINE,
        "theme_color_hint_text" to Role.OUTLINE,
        "theme_color_home_navigation_search_text" to Role.ON_SURFACE_VARIANT,
        "theme_color_home_navigation_search_icon_tint" to Role.ON_SURFACE_VARIANT,
        "theme_color_second_search_icon_tint" to Role.ON_SURFACE_VARIANT,
        "theme_color_second_search_action_tint" to Role.ON_SURFACE,
        "daynight_color_text_headline" to Role.ON_SURFACE,
        "daynight_color_text_title" to Role.ON_SURFACE,
        "daynight_color_text_body_primary" to Role.ON_SURFACE,
        "daynight_color_text_navigation" to Role.ON_SURFACE,
        "daynight_color_text_subtitle" to Role.ON_SURFACE_VARIANT,
        "daynight_color_text_body_secondary_dark" to Role.ON_SURFACE_VARIANT,
        "daynight_color_text_body_secondary_light" to Role.ON_SURFACE_VARIANT,
        "daynight_color_text_supplementary_dark" to Role.ON_SURFACE_VARIANT,
        "daynight_color_text_supplementary_light" to Role.OUTLINE,
        "daynight_color_text_hint" to Role.OUTLINE,
        "daynight_color_text_tab_unselected" to Role.ON_SURFACE_VARIANT,
        "daynight_color_icon_tint_for_white_bg" to Role.ON_SURFACE_VARIANT,
        "daynight_color_icon_tint_for_gray_bg" to Role.ON_SURFACE_VARIANT,
        "bottom_sheet_daynight_color_text_body_primary" to Role.ON_SURFACE,
        "bottom_sheet_daynight_color_text_body_secondary_dark" to Role.ON_SURFACE_VARIANT,
        "bottom_sheet_daynight_color_text_supplementary_dark" to Role.ON_SURFACE_VARIANT,

        // Brand / Comment / Dialog / Player Pink Accent Tokens (v2.5.0 + v2.5.1 verified in 3.20.4 resources.arsc)
        "Brand_pink_alpha40" to Role.PRIMARY_ALPHA_30,
        "Pi5_u" to Role.PRIMARY,
        "Pi6_u" to Role.PRIMARY_DEEP,
        "Pi4_u" to Role.PRIMARY,
        "Pi3_u" to Role.SECONDARY,
        "Pi5_alpha90" to Role.PRIMARY,
        "Pi5_u_alpha34" to Role.PRIMARY_ALPHA_30,
        "Pi5_u_alpha40" to Role.PRIMARY_ALPHA_30,
        "Pi5_u_alpha70" to Role.PRIMARY_ALPHA_50,
        "Pi5_u_alpha90" to Role.PRIMARY,
        "main_Pi5" to Role.PRIMARY,
        "main_Pi6" to Role.PRIMARY_DEEP,
        "main_Pi4" to Role.PRIMARY,
        "main_Pi3" to Role.SECONDARY,
        "pink" to Role.PRIMARY,
        "pink_dark" to Role.PRIMARY_DEEP,
        "pink_kit" to Role.PRIMARY,
        "pink_alpha20" to Role.PRIMARY_ALPHA_20,
        "pink_alpha30" to Role.PRIMARY_ALPHA_30,
        "pink_alpha40" to Role.PRIMARY_ALPHA_30,
        "pink_alpha50" to Role.PRIMARY_ALPHA_50,
        "pink_alpha90" to Role.PRIMARY,
        "color_pink" to Role.PRIMARY,
        "color_light_pink" to Role.PRIMARY_CONTAINER,
        "color_primary" to Role.PRIMARY,
        "color_secondary" to Role.PRIMARY,
        "color_FF6699" to Role.PRIMARY,
        "color_FFFB7299" to Role.PRIMARY,
        "bili_editor_edittext_cursor_color" to Role.PRIMARY,
        "btn_checked_text_color" to Role.PRIMARY,
        "comment2_Brand_pink" to Role.PRIMARY,
        "comment2_Brand_pink_night" to Role.PRIMARY,
        "comment2_Pi5" to Role.PRIMARY,
        "comment2_Pi5_night" to Role.PRIMARY,
        "comment2_theme_color_secondary_1" to Role.PRIMARY,
        "comment2_theme_color_secondary_1_night" to Role.PRIMARY,
        "bili_dialog_color_btn_pink" to Role.PRIMARY,
        "pink_light" to Role.PRIMARY,
        "pink_light_1" to Role.PRIMARY,
        "pink_light_3" to Role.PRIMARY,
        "pink_light_4" to Role.PRIMARY_CONTAINER,
        "pink_light_kit" to Role.PRIMARY,
        "upper_theme_brand_pink" to Role.PRIMARY,

        // Multi-state Player Management Drawer & Comment Selector ColorStateLists
        "selector_bplayer_panel_text_pink" to Role.PLAYER_SELECTED_TEXT,
        "selector_bplayer_selector_panel_text_pink" to Role.PLAYER_SELECTED_TEXT,
        "selector_bplayer_selector_panel_title_text_pink" to Role.PLAYER_SELECTED_TEXT,
        "selector_bplayer_selector_tab_text_pink" to Role.PLAYER_SELECTED_TEXT,
        "selector_bplayer_text1_pink" to Role.PLAYER_SELECTED_TEXT,
        "selector_bplayer_text_color_compound_button" to Role.PLAYER_SELECTED_TEXT,
        "selector_bplayer_text_color_gray_pink" to Role.PLAYER_SELECTED_TEXT,
        "selector_bplayer_text_color_pink_gray" to Role.PLAYER_SELECTED_TEXT,
        "selector_bplayer_compoundbutton_normal" to Role.PLAYER_SELECTED_TEXT,
        "bili_player_selector_text_black_pink" to Role.PLAYER_SELECTED_TEXT,
        "xplayer_selector_tab_text_pink" to Role.PLAYER_SELECTED_TEXT,
        "xplayer_selector_text_color_compound_button" to Role.PLAYER_SELECTED_TEXT,
        "xplayer_selector_white_pink_50white" to Role.PLAYER_SELECTED_TEXT,
        "cmt3_selector_pi5_ga7_color" to Role.PLAYER_SELECTED_TEXT,
        "live_room_pannel_player_setting_text_color" to Role.PLAYER_SELECTED_TEXT,
        "selector_send_button" to Role.SEND_BUTTON_TEXT
    )

    @Volatile
    private var idMap: SparseIntArray? = null

    @Volatile
    private var initAttempted = false

    val roleCount: Int = Role.entries.size

    fun ensureInitialized(resources: Resources) {
        if (initAttempted && idMap != null) return
        synchronized(this) {
            if (initAttempted && idMap != null) return
            val map = SparseIntArray(TOKEN_TO_ROLE.size)
            for ((name, role) in TOKEN_TO_ROLE) {
                val id = resources.getIdentifier(name, "color", ModuleConfig.TARGET_PACKAGE)
                if (id != 0) {
                    map.put(id, role.ordinal)
                }
            }
            if (map.size() > 0) {
                idMap = map
                initAttempted = true
            }
        }
    }

    /**
     * Zero-boxing primitive lookup returning Role.ordinal, or -1 if resId is not a mapped token.
     */
    fun roleOrdinalForResId(resId: Int): Int {
        if ((resId ushr 24) != 0x7f) return -1
        return idMap?.get(resId, -1) ?: -1
    }

    fun buildColorTable(scheme: Md3ColorScheme): IntArray {
        val roles = Role.entries
        return IntArray(roles.size) { idx -> colorForRole(roles[idx], scheme) }
    }

    /**
     * Builds pre-allocated ColorStateList table including true multi-state selectors
     * for dark player management drawers (selected = darkScheme.primary, unselected = soft white)
     * and comment send buttons.
     */
    fun buildColorStateListTable(scheme: Md3ColorScheme, darkScheme: Md3ColorScheme): Array<ColorStateList> {
        val roles = Role.entries
        val playerSelector = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_selected),
                intArrayOf(android.R.attr.state_checked),
                intArrayOf(android.R.attr.state_pressed),
                intArrayOf(-android.R.attr.state_enabled),
                intArrayOf()
            ),
            intArrayOf(
                darkScheme.primary,
                darkScheme.primary,
                darkScheme.primary,
                Color.argb(110, 255, 255, 255),
                0xFFE5E5EA.toInt()
            )
        )
        val sendSelector = ColorStateList(
            arrayOf(
                intArrayOf(android.R.attr.state_enabled),
                intArrayOf()
            ),
            intArrayOf(
                scheme.primary,
                Md3ColorScheme.withAlpha(scheme.primary, 0.42f)
            )
        )
        return Array(roles.size) { idx ->
            when (roles[idx]) {
                Role.PLAYER_SELECTED_TEXT -> playerSelector
                Role.SEND_BUTTON_TEXT -> sendSelector
                else -> ColorStateList.valueOf(colorForRole(roles[idx], scheme))
            }
        }
    }

    fun colorForRole(role: Role, scheme: Md3ColorScheme): Int = when (role) {
        Role.PRIMARY -> scheme.primary
        Role.PRIMARY_DEEP -> Md3ColorScheme.blend(scheme.primary, scheme.onPrimaryContainer, 0.20f)
        Role.PRIMARY_CONTAINER -> scheme.primaryContainer
        Role.PRIMARY_ALPHA_50 -> Md3ColorScheme.withAlpha(scheme.primary, 0.50f)
        Role.PRIMARY_ALPHA_30 -> Md3ColorScheme.withAlpha(scheme.primary, 0.30f)
        Role.PRIMARY_ALPHA_20 -> Md3ColorScheme.withAlpha(scheme.primary, 0.20f)
        Role.SECONDARY -> scheme.secondary
        Role.SECONDARY_CONTAINER -> scheme.secondaryContainer
        Role.TERTIARY -> scheme.tertiary
        Role.TERTIARY_CONTAINER -> scheme.tertiaryContainer
        Role.SURFACE -> scheme.surface
        Role.SURFACE_DIM -> scheme.surfaceDim
        Role.SURFACE_CONTAINER_LOWEST -> scheme.surfaceContainerLowest
        Role.SURFACE_CONTAINER_LOW -> scheme.surfaceContainerLow
        Role.SURFACE_CONTAINER -> scheme.surfaceContainer
        Role.SURFACE_CONTAINER_HIGH -> scheme.surfaceContainerHigh
        Role.SURFACE_CONTAINER_HIGHEST -> scheme.surfaceContainerHighest
        Role.ON_SURFACE -> scheme.onSurface
        Role.ON_SURFACE_VARIANT -> scheme.onSurfaceVariant
        Role.OUTLINE -> scheme.outline
        Role.OUTLINE_VARIANT -> scheme.outlineVariant
        Role.ON_PRIMARY -> scheme.onPrimary
        Role.PLAYER_SELECTED_TEXT -> scheme.primary
        Role.SEND_BUTTON_TEXT -> scheme.primary
    }
}
