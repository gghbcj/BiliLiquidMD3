package io.github.bililiquidmd3.xposed

import android.content.res.Resources
import io.github.bililiquidmd3.config.ModuleConfig

/**
 * One-time resolved resource ID cache for com.bilibili.app.in 3.20.4.
 * Eliminates all hot-path Resources.getIdentifier() string lookups during scrolling and view attachment.
 */
object BiliIdCache {

    @Volatile
    private var initialized = false

    @Volatile var content: Int = 0; private set
    @Volatile var tabBackground: Int = 0; private set
    @Volatile var bottomTabDivider: Int = 0; private set
    @Volatile var container: Int = 0; private set
    @Volatile var tabText: Int = 0; private set
    @Volatile var tabIcon: Int = 0; private set
    @Volatile var iconLayout: Int = 0; private set
    @Volatile var normalLl: Int = 0; private set
    @Volatile var mainTopBg: Int = 0; private set
    @Volatile var mainTopLayout: Int = 0; private set
    @Volatile var expandSearch: Int = 0; private set
    @Volatile var appBar: Int = 0; private set
    @Volatile var toolbarTabs: Int = 0; private set
    // Wave 2 secondary page IDs (verified in com.bilibili.app.in 3.20.4 resources.arsc)
    @Volatile var headerInfoVipEntrance: Int = 0; private set
    @Volatile var vipShadow: Int = 0; private set
    @Volatile var searchInputLayout: Int = 0; private set
    @Volatile var fakeInputLayout: Int = 0; private set
    @Volatile var realInputLayout: Int = 0; private set
    @Volatile var inputLayout: Int = 0; private set

    // Wave 2 (v2.2.0) verified IDs: Top Tabs, Dynamic, Video Detail, Search Tags, Mine
    @Volatile var tabsLayout: Int = 0; private set
    @Volatile var tabsBgView: Int = 0; private set
    @Volatile var tabsShaderContainer: Int = 0; private set
    @Volatile var tabs: Int = 0; private set
    @Volatile var divider: Int = 0; private set

    @Volatile var followingCardRoot: Int = 0; private set
    @Volatile var ugcAttach: Int = 0; private set
    @Volatile var reserveAttach: Int = 0; private set
    @Volatile var viewRevealedComments: Int = 0; private set
    @Volatile var dyList: Int = 0; private set

    @Volatile var contentContainer: Int = 0; private set
    @Volatile var tabsBackBoard: Int = 0; private set
    @Volatile var shadowDig: Int = 0; private set
    @Volatile var flBottomContainer: Int = 0; private set
    @Volatile var cover: Int = 0; private set
    @Volatile var ivOperationCover: Int = 0; private set

    @Volatile var tagName: Int = 0; private set
    @Volatile var historyRv: Int = 0; private set
    @Volatile var tagLayout: Int = 0; private set

    @Volatile var mineRecycle: Int = 0; private set
    @Volatile var itemRecycle: Int = 0; private set
    @Volatile var mainTopBgImageView: Int = 0; private set
    @Volatile var mineIcon: Int = 0; private set
    @Volatile var mineModuleBg: Int = 0; private set
    @Volatile var headLayout: Int = 0; private set
    @Volatile var widgetFrame: Int = 0; private set
    @Volatile var indicator: Int = 0; private set

    // Wave 2 (v2.4.0) tail page & dialog verified IDs
    @Volatile var coverLayout: Int = 0; private set
    @Volatile var statsLayout: Int = 0; private set
    @Volatile var cover11: Int = 0; private set
    @Volatile var flWrapper: Int = 0; private set
    @Volatile var designBottomSheet: Int = 0; private set
    @Volatile var touchOutside: Int = 0; private set
    @Volatile var titleContainer: Int = 0; private set
    @Volatile var coinHelp: Int = 0; private set
    @Volatile var coinLottie: Int = 0; private set
    @Volatile var coinOne: Int = 0; private set

    // v2.5.0 verified IDs: Comment input/sheet, Video detail interactive bar, Player management drawer
    @Volatile var inputContainer: Int = 0; private set
    @Volatile var editContainer: Int = 0; private set
    @Volatile var commentEdit: Int = 0; private set
    @Volatile var commentSend: Int = 0; private set
    @Volatile var likeButton: Int = 0; private set
    @Volatile var chargeContainer: Int = 0; private set
    @Volatile var followButton: Int = 0; private set
    @Volatile var settingParent: Int = 0; private set
    @Volatile var panelContent: Int = 0; private set
    @Volatile var noSleepTimer: Int = 0; private set

    // v2.5.1 verified IDs: Landscape Danmaku Settings Drawer (block icons, seekbars, mask switch)
    @Volatile var playerBlockBasic: Int = 0; private set
    @Volatile var optionsBlockGroup: Int = 0; private set
    @Volatile var danmakuSectionSettings: Int = 0; private set
    @Volatile var danmakuSettingsGroup: Int = 0; private set
    @Volatile var seekbarContainer: Int = 0; private set
    @Volatile var playerOptionsDanmakuSwitch: Int = 0; private set

    // v2.5.2 verified Drawable IDs: Landscape & Portrait Danmaku toggle/send icons with baked pink accents
    @Volatile var biliplayerIcDanmakuOn: Int = 0; private set
    @Volatile var icDanmakuOpened: Int = 0; private set
    @Volatile var icDanmakuOpenedWhiteShadow: Int = 0; private set
    @Volatile var icDanmakuSendNormal: Int = 0; private set
    @Volatile var icDanmakuSendPressed: Int = 0; private set
    @Volatile var iconSendDanmaku: Int = 0; private set
    @Volatile var icBiliUnitePlayerDanmakuSelect: Int = 0; private set

    fun isDanmakuPinkDrawable(resId: Int): Boolean {
        if (resId == 0) return false
        return resId == biliplayerIcDanmakuOn ||
            resId == icDanmakuOpened ||
            resId == icDanmakuOpenedWhiteShadow ||
            resId == icDanmakuSendNormal ||
            resId == icDanmakuSendPressed ||
            resId == iconSendDanmaku ||
            resId == icBiliUnitePlayerDanmakuSelect
    }

    fun isAlwaysDarkDanmakuDrawable(resId: Int): Boolean {
        return resId == biliplayerIcDanmakuOn ||
            resId == icDanmakuOpenedWhiteShadow ||
            resId == icBiliUnitePlayerDanmakuSelect
    }

    fun ensureInitialized(res: Resources) {
        if (initialized) return
        synchronized(this) {
            if (initialized) return
            val pkg = ModuleConfig.TARGET_PACKAGE
            content = res.getIdentifier("content", "id", pkg)
            tabBackground = res.getIdentifier("tab_background", "id", pkg)
            bottomTabDivider = res.getIdentifier("bottom_tab_divider", "id", pkg)
            container = res.getIdentifier("container", "id", pkg)
            tabText = res.getIdentifier("tab_text", "id", pkg)
            tabIcon = res.getIdentifier("tab_icon", "id", pkg)
            iconLayout = res.getIdentifier("icon_layout", "id", pkg)
            normalLl = res.getIdentifier("normal_ll", "id", pkg)
            mainTopBg = res.getIdentifier("main_top_bg", "id", pkg)
            mainTopLayout = res.getIdentifier("main_top_layout", "id", pkg)
            expandSearch = res.getIdentifier("expand_search", "id", pkg)
            appBar = res.getIdentifier("app_bar", "id", pkg)
            toolbarTabs = res.getIdentifier("toolbar_tabs", "id", pkg)
            headerInfoVipEntrance = res.getIdentifier("header_info_vip_entrance", "id", pkg)
            vipShadow = res.getIdentifier("shadow", "id", pkg)
            searchInputLayout = res.getIdentifier("search_input_layout", "id", pkg)
            fakeInputLayout = res.getIdentifier("fake_input_layout", "id", pkg)
            realInputLayout = res.getIdentifier("real_input_layout", "id", pkg)
            inputLayout = res.getIdentifier("input_layout", "id", pkg)

            tabsLayout = res.getIdentifier("tabs_layout", "id", pkg)
            tabsBgView = res.getIdentifier("tabs_bg_view", "id", pkg)
            tabsShaderContainer = res.getIdentifier("tabs_shader_container", "id", pkg)
            tabs = res.getIdentifier("tabs", "id", pkg)
            divider = res.getIdentifier("divider", "id", pkg)

            followingCardRoot = res.getIdentifier("following_card_root", "id", pkg)
            ugcAttach = res.getIdentifier("ugc_attach", "id", pkg)
            reserveAttach = res.getIdentifier("reserve_attach", "id", pkg)
            viewRevealedComments = res.getIdentifier("view_revealed_comments", "id", pkg)
            dyList = res.getIdentifier("dy_list", "id", pkg)

            contentContainer = res.getIdentifier("content_container", "id", pkg)
            tabsBackBoard = res.getIdentifier("tabs_back_board", "id", pkg)
            shadowDig = res.getIdentifier("shadow_dig", "id", pkg)
            flBottomContainer = res.getIdentifier("fl_bottom_container", "id", pkg)
            cover = res.getIdentifier("cover", "id", pkg)
            ivOperationCover = res.getIdentifier("iv_operation_cover", "id", pkg)

            tagName = res.getIdentifier("tag_name", "id", pkg)
            historyRv = res.getIdentifier("historyRv", "id", pkg)
            tagLayout = res.getIdentifier("tag_layout", "id", pkg)

            mineRecycle = res.getIdentifier("mine_recycle", "id", pkg)
            itemRecycle = res.getIdentifier("item_recycle", "id", pkg)
            mainTopBgImageView = res.getIdentifier("main_top_bg_imageview", "id", pkg)
            mineIcon = res.getIdentifier("icon", "id", pkg)
            mineModuleBg = res.getIdentifier("mine_module_bg", "id", pkg)
            headLayout = res.getIdentifier("head_layout", "id", pkg)
            widgetFrame = res.getIdentifier("widget_frame", "id", pkg)
            indicator = res.getIdentifier("indicator", "id", pkg)

            coverLayout = res.getIdentifier("cover_layout", "id", pkg)
            statsLayout = res.getIdentifier("stats_layout", "id", pkg)
            cover11 = res.getIdentifier("cover_11", "id", pkg)
            flWrapper = res.getIdentifier("flWrapper", "id", pkg)
            designBottomSheet = res.getIdentifier("design_bottom_sheet", "id", pkg)
            touchOutside = res.getIdentifier("touch_outside", "id", pkg)
            titleContainer = res.getIdentifier("title_container", "id", pkg)
            coinHelp = res.getIdentifier("coin_help", "id", pkg)
            coinLottie = res.getIdentifier("coin_lottie", "id", pkg)
            coinOne = res.getIdentifier("coin_one", "id", pkg)

            inputContainer = res.getIdentifier("input_container", "id", pkg)
            editContainer = res.getIdentifier("edit_container", "id", pkg)
            commentEdit = res.getIdentifier("edit", "id", pkg)
            commentSend = res.getIdentifier("send", "id", pkg)
            likeButton = res.getIdentifier("like_button", "id", pkg)
            chargeContainer = res.getIdentifier("charge_container", "id", pkg)
            followButton = res.getIdentifier("follow", "id", pkg)
            settingParent = res.getIdentifier("setting_parent", "id", pkg)
            panelContent = res.getIdentifier("panel_content", "id", pkg)
            noSleepTimer = res.getIdentifier("no_sleep_timer", "id", pkg)

            playerBlockBasic = res.getIdentifier("player_block_basic", "id", pkg)
            optionsBlockGroup = res.getIdentifier("options_block_group", "id", pkg)
            danmakuSectionSettings = res.getIdentifier("danmaku_section_settings", "id", pkg)
            danmakuSettingsGroup = res.getIdentifier("danmaku_settings_group", "id", pkg)
            seekbarContainer = res.getIdentifier("seekbar_container", "id", pkg)
            playerOptionsDanmakuSwitch = res.getIdentifier("player_options_danmaku_switch", "id", pkg)

            biliplayerIcDanmakuOn = res.getIdentifier("biliplayer_ic_danmaku_on", "drawable", pkg)
            icDanmakuOpened = res.getIdentifier("ic_danmaku_opened", "drawable", pkg)
            icDanmakuOpenedWhiteShadow = res.getIdentifier("ic_danmaku_opened_white_shadow", "drawable", pkg)
            icDanmakuSendNormal = res.getIdentifier("ic_danmaku_send_normal", "drawable", pkg)
            icDanmakuSendPressed = res.getIdentifier("ic_danmaku_send_pressed", "drawable", pkg)
            iconSendDanmaku = res.getIdentifier("icon_send_danmaku", "drawable", pkg)
            icBiliUnitePlayerDanmakuSelect = res.getIdentifier("ic_bili_unite_player_danmaku_select", "drawable", pkg)
            initialized = true
        }
    }
}
