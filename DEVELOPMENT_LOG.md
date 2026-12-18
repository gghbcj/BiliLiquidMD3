# BiliLiquid MD3 开发记录、路线图与排障日志

> **目标应用**：哔哩哔哩国际版 `com.bilibili.app.in`（`3.20.4`）  
> **模块包名**：`io.github.bililiquidmd3`（LSPosed / Xposed 模块）  
> **当前版本**：`v2.9.3-bili3.20.4`（`versionCode = 293`，`minSdk 29` / `targetSdk 35`）  
> **当前产物**：`dist/BiliLiquidMD3-v2.9.3-bili3.20.4.apk`  
> **更新日期**：2026-12-12

---

## 一、已开发内容

### 1. 核心架构：双设计语言严格互斥（二选一）

通过 `UiStyleMode` 实现 **Material Design 3** 与 **Apple Liquid Glass** 彻底隔离，绝不混搭：

| 维度 | Material Design 3 (`MATERIAL_DESIGN_3`) | Apple Liquid Glass (`LIQUID_GLASS`) |
| :--- | :--- | :--- |
| **色彩体系** | 系统 Monet 动态取色 / 樱粉 / 海蓝 / 翡翠绿（完整 tonal roles，浅色 `secondaryContainer` 带 `colorDelta < 38` 对比度保底） | 纯净 iOS 26 中性底布（浅色 `#F2F2F7`/`#FFFFFF`，深色 `#000000`/`#1C1C1E`）+ 冰川蓝 / 哔哩粉 / 系统强调色 |
| **底部导航栏** | 全宽贴底不透明 `surfaceContainer`（锁定像素高度 `76dp + navBottom`）+ 精确包裹图标的 `64dp × 32dp` `secondaryContainer` 药丸指示器 | 64dp 悬浮圆角胶囊底栏 + 双 `RenderNode` GPU 实时背景捕获 + Android 13+ AGSL SDF 折射/色散/镜面描边 + 按压/拖拽果冻形变液态镜片 + 触感反馈 |
| **顶栏与搜索栏** | 扁平不透明 MD3 顶栏 + 无描边 `surfaceContainerHigh` 28dp 胶囊搜索框 | 轻磨砂顶栏 + 镜面描边玻璃胶囊搜索栏 |
| **卡片与列表** | MD3 色调圆角卡片 + `1dp` `outlineVariant` 描边 + M3 `RippleDrawable` 涟漪状态层 | 18dp 连续圆角高对比度净面卡片 |
| **弹窗与浮层** | 28dp 不透明 M3 `Dialog` / 带 `32dp × 4dp` 拖动手柄的 `ModalBottomSheet` | Android 12+ 硬件窗口级背景模糊弹窗 / 浮层 |
| **玻璃模糊效果** | 完全禁用（零模糊、零折射、零镜面高光） | 完整开启（含 Crystal / Balanced / Obsidian 三套光学预设） |

### 2. 已完成源码模块清单

- **配置与热重载**
  - `app/src/main/java/io/github/bililiquidmd3/config/ModuleConfig.kt`：定义 `UiStyleMode`、`Md3ColorSource`、`LiquidAccentMode`、`LiquidGlassPreset`、`ModuleSettings`，支持 `XSharedPreferences` 及 `reloadIfChanged()` 切回自动热重载。
- **视觉与 GPU 渲染引擎**
  - `app/src/main/java/io/github/bililiquidmd3/design/Md3ColorPalette.kt`：互斥 MD3 语义色板与 iOS 26 中性高对比色板，支持纯黑 AMOLED 深色覆盖。
  - `app/src/main/java/io/github/bililiquidmd3/design/LiquidGlassShader.kt`：Android 13+ 双套 AGSL `RuntimeShader`——外底栏 `AGSL_SOURCE`（清透柔光磨砂 + 陀螺仪流转高光 `uTiltOffset` + 背后内容彩色焦散）与水滴透镜 `LENS_AGSL_SOURCE`（凸透镜放大 + 陡峭斜角折射 + 强 RGB 棱镜色散 `1.16/1.00/0.82` + 径向折射涟漪波 + 双层镜面高光环）。
  - `app/src/main/java/io/github/bililiquidmd3/design/LiquidGlassBackdropView.kt`：纯 GPU 双 `RenderNode` 120Hz 引擎（含上下各 `10dp` 溢出缓冲的 0.5× `blurNode` + 1:1 `glassNode`），接入低功耗前台重力/陀螺仪倾角追踪（后台自动休眠），并向 `LiquidGlassLensView` 复用已模糊帧缓冲避免二次采集信息流。
  - `app/src/main/java/io/github/bililiquidmd3/design/LiquidGlassLensView.kt`：iOS 26 / 酷安同款「破框悬浮水滴透镜」顶层覆层，叠加在 `@id/container` 之上，通过零刷新 GPU `saveLayer(PorterDuffColorFilter.SRC_IN)` 同时捕获背景与主题色高亮版 Tab 图标文字，实现按压/拖拽上下破框 `+6dp`、水滴内外实时分色与棱镜放大折射（120Hz 零 `requestLayout`）。
- **Xposed 宿主逆向与 Hook 层**（全部使用纯 Android Framework API，避免 AndroidX 类加载冲突）
  - `app/src/main/java/io/github/bililiquidmd3/xposed/MainHook.kt`：模块入口，处理自身激活状态自检（`ModuleStatus`），作用域限定 `com.bilibili.app.in` 主进程。
  - `app/src/main/java/io/github/bililiquidmd3/xposed/BiliIdCache.kt`：一次性解析并缓存 `com.bilibili.app.in` 关键 View ID（`content`, `tab_background`, `bottom_tab_divider`, `container`, `tab_text`, `tab_icon`, `icon_layout`, `normal_ll`, `main_top_bg`, `main_top_layout`, `expand_search`, `app_bar`, `toolbar_tabs`, `header_info_vip_entrance`, `shadow`, `search_input_layout`, `fake_input_layout`, `real_input_layout`, `input_layout`）。
  - `app/src/main/java/io/github/bililiquidmd3/xposed/BiliTokenRegistry.kt`：映射 100+ 已验证 `3.20.4` 色彩资源名（`Wh0`, `Ga0..Ga10`, `Pi1..Pi6`, `Bg1..Bg3`, `Text1..Text4`, `theme_color_*`, `daynight_color_*`, `bottom_sheet_daynight_color_*` 等）至原始 `SparseIntArray`（`resId -> Role.ordinal`）。
  - `app/src/main/java/io/github/bililiquidmd3/xposed/hooks/ThemeColorHook.kt`：零反射热路径颜色拦截（`Resources.getColor/getColorStateList`、MagicaSakura `gp1.m`、`tv.danmaku.bili.ui.theme.b`、`cm3.a`、`Garb`），预构建 `IntArray` 与 `Array<ColorStateList>` 查表；同步 B 站应用内夜间模式状态（`tv.danmaku.bili.ui.theme.a.j(Context)`、`Garb.isNightTheme(Context)`，Hook `a.o` / `a.r` / `gp1.m.u`）。
  - `app/src/main/java/io/github/bililiquidmd3/xposed/hooks/LiquidNavigationHook.kt`：重构 `com.bilibili.lib.homepage.widget.TabHost`、顶栏 `HomeAppBarLayout`、`@id/expand_search` 与 `HomePagerSlidingTabStrip`；实现液态镜片拖拽控制器与 `HapticFeedbackConstants.CLOCK_TICK` 触感反馈；锁定 `@id/container` 透明及旧背景隐藏；基于视觉真值（`tab_icon.isSelected` 与 `c0` 记录的容器索引）精准定位激活 Tab。
  - `app/src/main/java/io/github/bililiquidmd3/xposed/hooks/Md3SurfaceAndOverlayHook.kt`：Edge-to-Edge 系统栏与窗口背景同步（跳过全屏视频/直播播放页）、`Activity.onResume` 热重载、统一 `View.onAttachedToWindow()` 样式分发（共享 `ViewOutlineProvider` 缓存 + 签名去重）、首页 Pegasus 卡片圆角/描边/MD3 涟漪、`HomeUserCenterFragment`（我的页）暗色大会员横幅重绘 + 服务卡片分组 + 图标统一着色、搜索/视频详情评论胶囊输入框、Dialog 与 PopupWindow 重塑。
- **模块设置界面**
  - `app/src/main/java/io/github/bililiquidmd3/ui/SettingsActivity.kt`、`LiquidPreviewStage.kt`、`ModuleStatus.kt`：MD3 风格设置页，支持模式切换、实时双模式预览舞台、三套 Liquid Glass 光学预设及滑块/开关调节。

### 3. 版本演进概览

- `v1.0.0`：初版脚手架，基于 `bilibili_3.20.4.apks` 完成色彩、导航栏、卡片与弹窗 Hook。
- `v1.1.0`：将 MD3 与 Liquid Glass 重构为**严格二选一互斥模式**，并拆分预览与配置项。
- `v1.2.0`：修复 `@id/tab_background` 遮挡、`@id/container` 定位、B 站应用内夜间模式同步与 `View.onAttachedToWindow` 统一分发。
- `v1.3.0`：修复浅色首页状态栏黑条、顶栏 Tab 切模式残留、浅色 MD3 药丸对比度与「我的」页同步刷新。
- `v1.4.0` → `v1.6.0`：从 CPU 软件模糊迁移至纯 GPU 双 `RenderNode` 架构；修复 MD3 `TabHost` 高度撑满全屏白屏及药丸垂直居中偏移。
- `v2.0.0`：全面性能优化（`BiliIdCache`、`SparseIntArray` + 预构建色表、选择性仅绘制 2–4 张重叠卡片、预分配数组、休眠机制、热重载、`ViewOutlineProvider` 缓存）及视觉增强（三套光学预设、按压拖拽果冻镜片 + 触感反馈、MD3 涟漪、我的页分组卡片、搜索/评论胶囊）。
- `v2.0.1`：修复 `Application.onCreate` 过早调用 B 站内部类导致的启动卡死闪退。
- `v2.0.2`：Hook `TabHost.V()` 并加锁拦截 `setBackgroundColor`/`setImageDrawable`，彻底阻止底栏被刷白。
- `v2.1.0`：修复切换深浅色时 Liquid Glass 指示器跳到「关注」的 Bug；精确匹配 `@id/header_info_vip_entrance` 解决深色「我的」页粉色大会员横幅。
- `v2.2.0`（第 2 波第一阶段）：
  - **顶栏稀疏 Tab 视觉真居中 + 接缝修复**：在 `HomePagerSlidingTabStrip` 刚体平移补偿右侧频道菜单按钮造成的偏左（文字、下划线、点击区完全同步，多 Tab 自动退回滚动），统一 `@id/tabs_layout` 与顶栏背景色，柔化 `@id/divider`。
  - **动态页（关注 Tab）精确卡片化**：锁定 `@id/following_card_root` 与 `@id/dy_list`，适配圆角卡片、描边/涟漪及内嵌转发/视频/评论子卡圆角。
  - **视频详情页（非播放区）精修**：零侵入播放器区，统一 `@id/content_container` / `@id/tabs_back_board` / `@id/fl_bottom_container`，精确区分横向推荐视频卡（圆角封面 + 柔和分割线 + MD3 涟漪）。
  - **搜索发现标签芯片化**：精确拦截 `@id/tag_name`，按 MD3 8dp Assist Chip / Liquid Glass 16dp 胶囊芯片重塑并支持切模式即时刷新。
  - **「我的」页精确 ID 化**：基于 `@id/mine_recycle` → 模块卡片 → `@id/item_recycle` → `@id/icon` 替代启发式猜测，消除首帧闪烁并统一模块分组卡片与主色图标。
- `v2.2.1`：
  - **补齐 MD3 & Liquid Glass 全局按压反馈**：MD3 为底栏 Tab（胶囊 `RippleDrawable` + 微缩放）、我的页所有菜单子项/VIP 卡补齐涟漪；Liquid Glass 为所有卡片、芯片、我的页、搜索/评论条及底栏 Tab 补齐纯正 iOS Touch Highlight `StateListDrawable` + 点按微弹性缩放与触感反馈。
  - **设置页升级为真·Inset Grouped List**：精准识别 `bili_app_layout_preference.xml` 等设置行（不再被首页双列卡片逻辑误伤成逐行独立大胶囊），按视觉邻接动态计算组首/组中/组尾圆角、16dp 左右缩进、零杂乱阴影与组内发丝分割线。
- `v2.3.0`：
  - **MD3 双形态底栏切换**：在设置页与实时预览舞台新增「贴边导航栏（Docked）」与「悬浮胶囊栏（Floating）」二选一（悬浮形态采用纯正不透明 `surfaceContainerHigh` 64dp 胶囊 + `1dp outlineVariant` 描边 + 温和抬升投影，绝不混入玻璃模糊）。
  - **MD3 & Liquid Glass 统一长按/横滑切换与弹性滑动动画**：重构触摸控制器直接挂在每个 Tab 项上（彻底解决子 View 吞掉 `ACTION_MOVE` 导致拖拽失效的问题），支持长按 `180ms` 或直接横滑进入实时跟手滑移态（速度感知弹性形变、跨 Tab `CLOCK_TICK` 触感反馈、实时预高亮与微弹、松手弹簧落位切页）；普通点击切换也全面升级为带弹性拉伸波的丝滑平移轨迹，并同步驱动 LG 焦点高光游走。
- `v2.4.0`（第 2 波完整收官）：
  - **彻底修复底部弹窗上方“神秘区域”**：重构 `hookDialogsAndPopups()`，新增 `resolveDialogSurfaceTarget` 与 `peelTransparentShell` 精确剥离透明 `CoordinatorLayout` / `touch_outside` 包裹壳，直达 `@id/design_bottom_sheet` 或真实贴底实体面板后再涂色与裁剪，并防止重复插入拖动手柄。
  - **悬浮底栏滚动自动收缩（Scroll-to-Minimize）**：同时支持 Liquid Glass 与 MD3 悬浮胶囊底栏，通过纯 Framework `ViewTreeObserver` 监测活跃垂直 `RecyclerView` 滚动方向，下划 `>48dp` 平滑微缩并淡出标签，上划 `>24dp` / 滑回顶部 / 触摸底栏立刻弹簧展开（带独立开关）。
  - **长尾页面全覆盖**：基于 `base.apk` 精确 ID 补齐历史记录（`@id/cover_layout`）、收藏夹与收藏项（`@id/cover_11`、`@id/flWrapper`）、个人空间视频卡（`@id/stats_layout` + `@id/cover`）的圆角封面与双模式按压反馈。
  - **LG 顶栏搜索胶囊轻量 AGSL 光学升级**：新增 `SEARCH_CAPSULE_AGSL` / `LiquidCapsuleRimDrawable`（API 33+，零背景捕获 `<0.05ms`），渲染解析 SDF 凸面斜角镜面高光环、微彩散折射边与玻璃纵深渐变。
  - **配置导入/导出与环境诊断面板**：支持 JSON 一键导出剪贴板、粘贴导入配置，以及查看/复制完整环境、API/AGSL 支持度、目标 B 站版本与参数诊断报告。
- `v2.4.1`：
  - **彻底修复热切换 MD3 ↔ LG 闪退**：将搜索胶囊由 `Paint.setShader(RuntimeShader)` 改为纯硬件加速多层光学 `LayerDrawable`（零 HWUI/Skia 原生崩风险）；所有 `active*` 弱引用追踪列表在热刷新时改为快照遍历并逐项 `runCatching` 防 `ConcurrentModificationException`；为滚动收缩监听补齐 `isAlive` 检查与异常隔离。
  - **去除 MD3 底部弹窗双重横杠**：递归扫描弹窗顶部 `48dp` 区域内任意嵌套原生短横杠，命中即不再重复添加 `TAG_DRAG_HANDLE`。
  - **精修搜索历史与搜索发现标签块**：为 `@id/tag_name` 显式补齐舒适圆角胶囊内边距与最小高度（弥补替换 9-patch XML 导致的 padding 丢失），并新增对 `@id/title_container`（搜索发现双列词条）的 MD3/LG 卡片与按压反馈统一美化。
- `v2.4.2`：
  - **彻底根治 Liquid Glass 从搜索/视频页返回及热切换闪退，并让滚动自动收缩真正生效**：彻底删除永久挂在 `@id/content` 上与 `LiquidGlassBackdropView` 冲突的 `ViewTreeObserver.OnScrollChangedListener`，改用原生 `RecyclerView.dispatchOnScrolled(int, int)` 精准监听同窗口垂直列表真实位移 `dy`（关闭开关零开销、零介入）；收缩动画改为纯 `translationY` 下沉 + 标签淡出（绝不缩放含 GPU `RenderNode` 的 `TabHost`）；合并统一 `TabHost` 的 `OnApplyWindowInsetsListener`；为所有 `view.post` 补齐 `isAttachedToWindow` 守卫与 `runCatching`；搜索胶囊回归单层高光渐变 `GradientDrawable`。
- `v2.5.0`：
  - **视频详情互动区与评论输入弹窗精修**：区分单行假输入胶囊与多行真实评论输入区（`@id/real_input_layout` / `@id/edit_container` 改用 16dp 圆角 + `14dp × 10dp` 舒适内边距，不再裁切提示词和光标），美化 `@id/input_container` 顶部圆角面板，将评论「发布」按钮（`@id/send`）与充电/评论操作栏同步为主题主色与按压反馈。
  - **播放器右侧管理抽屉主题色精准匹配**：在 `BiliTokenRegistry` 新增 25+ 品牌粉与播放器暗色多状态 `ColorStateList`（`PLAYER_SELECTED_TEXT`：选中=`darkScheme.primary`，未选中=`#E5E5EA` 柔白），并定向着色 `@id/setting_parent` / `@id/panel_content` 内的 `Switch`/`CompoundButton` 轨道与选中项文本（零侵入 `SurfaceView` 与全屏播放窗口），彻底告别「自动连播 / 不开启 / 不循环」残留粉色。
  - **长期维护与防官方升级失效**：新增 `BiliClassResolver`（快路径 3.20.4 + 反射签名自适应反推 MagicaSakura `ThemeUtils`、`switchColor` 实现类及夜间模式方法）与 `HookDiagnostics` 异常诊断记录器；`app/build.gradle.kts` 支持可选 `keystore.properties` 独立 Release 签名并附 `keystore.properties.example` 模板。
- `v2.5.1`：
  - **Jetpack Compose 全局主题色引擎接入（`ThemeColorHook.hookComposeThemeColors`）**：逆向定位 B 站 3.20.4 现代 Compose 页面统一色板 `com.bilibili.compose.theme.a`（被 `PublishHalfScreenComposeKt` 评论弹窗、`PlayerSettingComposeKt` 横屏播放设置抽屉及 `DanmakuSettingsComposeKt` 弹幕设置抽屉共同使用），Hook `b()`（`Pi5`）、`c()`（`Brand_pink`）、`b0()`（`Pi4`）、`m()`（`Brand_pink_thin`）、`a0()`（`Pi1`）、`Z()`（`Pi0`）、`e()`（`Brand_blue`）与 `n(String)`，支持热切换实时响应；一举消除评论弹窗「发布」按钮/光标粉色，以及横屏播放设置抽屉「不开启 / 自动连播 / 不循环」粉色残留。
  - **彻底修复评论输入弹窗灰框平切与全屏展开断层**：`Md3SurfaceAndOverlayHook.hookDialogsAndPopups()` 与 `peelTransparentShell()` 新增 Jetpack Compose 宿主守卫（`ComposeView` / `AndroidComposeView` / `AndroidViewsHandler` / `ViewFactoryHolder` / `LightPublishEdit` / `EditText`），阻止底栏弹窗涂色逻辑穿透 Compose 透明壳误涂内嵌 `LightPublishEdit` 包装器。
  - **横屏弹幕设置抽屉图标与滑块完整配色（消除蓝粉撞色）**：基于 `base.apk` 精确 ID（`@id/player_block_basic`、`@id/options_block_group`、`@id/danmaku_section_settings`、`@id/danmaku_settings_group`、`@id/seekbar_container`）及 `PlayerMinMaxLabelSeekBar`/`Box` 控件，为「按类型屏蔽」6 个 `CheckBox` 的 `drawableTop` 施加 `SRC_IN` 选中态主题着色（选中=主题主色，未选中=纯白），并为不透明度/显示区域/字体大小/速度 `SeekBar` 同步着色 `android.R.id.progress` 与 `thumb`（且 Hook `setEnabled` 防止宿主 `clearColorFilter()` 还原粉色）；同步补齐 `BiliTokenRegistry` 30+ 个遗漏的 `Pi5_u` / `pink` / `selector_bplayer_*` Token。
- `v2.5.2`：
  - **横屏 & 竖屏弹幕开关/发送图标精准像素级重着色（`ThemeColorHook.hookDanmakuDrawables`）**：Hook 底层唯一汇聚点 `android.content.res.ResourcesImpl.loadDrawable`（同时覆盖 `Resources.getDrawable*`、`TypedArray.getDrawable*`、`LevelListDrawable` 与 XML `android:src`），针对 `biliplayer_ic_danmaku_on`（横屏/全屏弹幕开关）、`ic_danmaku_opened_white_shadow`（竖屏 Story 弹幕开关）、`ic_danmaku_opened`（半屏/竖屏弹幕开关）、`ic_danmaku_send_normal`/`pressed`、`icon_send_danmaku` 与 `ic_bili_unite_player_danmaku_select` 执行**选择性粉色像素重着色**（仅替换 `#FB7299`/`#FF6699`/`#EB6F92` 勾选角标及抗锯齿过渡像素，完整保留白色小电视「弹」字与投影，并按 `(resId, accentColor)` 缓存结果零重复开销）。
  - **竖屏全屏（Story）`+ 关注` 按钮主题色同步（`Md3SurfaceAndOverlayHook.hookStoryFollowWidget`）**：逆向确认 `story_controller_include_upper_info_section.xml` 中的 `StoryFollowWidget`（继承自 `StoryFollowView`）通过 `TypedArray` 直接读取 `app:notFollowedBackground="@color/Pi5_u"` 绕过了 `Resources.getColor`；Hook `StoryFollowView` 构造器、`setNotFollowedBackground`、`setNotFollowedTextColor` 及挂载回调，同步为主题暗色 `primary` / `onPrimary`。
- `v2.6.0`（iOS 26 / 酷安同款「破框水滴透镜」液态玻璃大升级）：
  - **顶层破框水滴凸透镜（`LiquidGlassLensView` + `LENS_AGSL_SOURCE`）**：重构 Liquid Glass 底栏层级为「清透柔光磨砂底栏（`backdrop` 承载 32dp 圆角裁切与投影）→ 未选中态 Tab 图标层（`@id/container`）→ 顶层破框水滴透镜（`LiquidGlassLensView`，`clipChildren = false`）」。按下/横滑瞬间水滴弹簧膨胀至 `76dp`（上下各破出 `64dp` 底栏 `6dp`），通过零刷新 GPU `saveLayer(SRC_IN)` 捕获底栏背景（含 `10dp` 上下真实信息流溢出缓冲）+ 主题色版 Tab 图标文字，实现中心 `1.09×` 凸面放大、陡峭边缘折射、强 RGB 棱镜色散（`1.16 / 1.00 / 0.82`）与**水滴外未选中色 / 水滴内实时主题色+放大扭曲**的分色折射效果（120Hz 零 `requestLayout`）。
  - **陀螺仪/重力流转光效 & 彩色焦散**：`LiquidGlassBackdropView` 新增前台低功耗 `Sensor.TYPE_GRAVITY` / `ACCELEROMETER` 倾角追踪（后台/切页自动注销），同步驱动主底栏与水滴透镜的双弧镜面高光随手腕倾斜实时流转，并在边缘高光中混入背后画面的高饱和彩色焦散。
  - **点击/落位水面折射涟漪 + 整栏阻尼跟随**：轻点与切换 Tab 时在触点荡开一圈径向折射光波；横滑拖拽时整条底栏产生 `±3.5dp` 阻尼跟随位移（纯 `translationX`，绝不缩放 `TabHost`），松手弹簧回位；同步升级设置页 `LiquidPreviewStage` 支持实时拖拽体验破框水滴透镜。
- `v2.6.1`（`v2.6.0` 水滴透镜 4 项实机体验精修）：
  - **真·锐利背景折射与全边缘彩色焦散**：水滴透镜在膨胀/滑移态改为通过 `LiquidGlassBackdropView.drawSharpFeedForLens` 直接采集 1:1 未重度模糊的真实视频封面卡片 + 降低水滴内白雾至 ~10%，并加强 `LENS_AGSL_SOURCE` 边缘色散（`1.22 / 1.00 / 0.78`）与斜角彩度增强，使背后的视频封面与高对比度边缘也能产生酷安/iOS 26 同款清晰彩虹棱镜折射与焦散。
  - **修复点按切换无动画**：收紧 `TabHost` `OnLayoutChangeListener` 仅在真实宽高变化且无运行中透镜动画时重对齐；为 `updateActiveTabIndicator` 增加 `TAG_LENS_TARGET_X` 去重守卫防止宿主连续回调取消动画，并加入滑行中段水滴鼓起（`0 → 0.85 → 0`），点按切 Tab 同样呈现完整水滴滑移与色散。
  - **彻底消除残留灰色指示器**：Liquid Glass 模式下移除 Tab 项上的 `StateListDrawable` 灰色 `foreground`（避免长按/拦截时卡死在 `state_pressed`），由水滴透镜自身承担全部按压与切换视觉反馈。
  - **修复边缘抽搐与拉出屏幕外灰块**：计算手指局部坐标时扣除 `host.translationX` 消除整栏阻尼跟随的坐标反馈振荡；按水滴实时动态半宽（`getCurrentHalfWidth() + 2dp`）严格钳位左右边界，彻底杜绝越界截断与屏幕外灰块。
- `v2.6.2`：
  - **修复悬浮底栏滚动自动隐藏（图标腰斩 & 半残停留）**：`setFloatingBarMinimized` 不再偏移 `@id/tab_icon`（彻底消除被 `@id/icon_layout` 截断下半截图标的问题），改为整条悬浮底栏纯 `translationY` 完整滑出屏幕底部并淡出（`alpha → 0f`），上划或滑回顶部时弹性浮现；同步将设置页开关文案更新为「悬浮底栏滚动自动隐藏」。
- `v2.6.3`：
  - **修复切回「首页」后底栏指示器自动回弹到「关注」**：移除对 `TabHost` 内部单参方法 `Z(int)` / `a0(int)` / `g0(int)` 的盲目 Hook（切回首页时宿主会以参数 `1` 调用内部角标/刷新方法，此前误将其当成目标 Tab 索引），改为仅 Hook `setCurrentItem(int)` 与 `c0(View, boolean, int)` 并统一以视觉真值 `getActiveTabIndex(tabHost)` 驱动指示器。
- `v2.6.4`：
  - **修复「我的」页首行快捷卡片（离线缓存 / 历史记录 / 我的收藏 / 稍后再看）厚灰阴影框**：剥离 B 站下发的 `horizontalCardShadowUrl` / `@id/mine_module_bg` / `@id/shadow` 及外层阴影容器残留，清零 `elevation` 与多余 9-patch 内边距，并用极细轮廓描边统一浅色卡片质感，使首行快捷卡片与下方「更多服务」卡片完全对齐一致。
- `v2.6.5` → `v2.6.6`：
  - **精修「我的」页 4 图标快捷入口**：保持无标题 4 图标行透明直贴页面底色（不加白色卡片底），同时为每个图标项补齐 `10dp` 底部内边距与 `4dp × 2dp` 居中内缩，使按压高亮（阴影）下部舒展对称；下方「更多服务」等带标题模块继续保留圆角白色分组卡片。
- `v2.6.7`（120Hz 流畅度专项优化）：
  - **彻底移除陀螺仪/重力传感器监听**：消除每 60ms 主线程传感器唤醒与 `RenderEffect` 频繁重建，改用固定 45° 工作室高光方向（零电量与帧率损耗）。
  - **水滴透镜动静分离（滚动 GPU/CPU 开销直降 75%+）**：平时静止刷信息流时，`LiquidGlassLensView` 直接走零 `RenderNode` / 零 `saveLayer` / 零 `RenderEffect` 的原生硬件 2D 玻璃高光环，且滚动时不再联动重绘水滴；按下、点按切页或长按横滑瞬间无缝切入全血 AGSL 破框水滴凸透镜 + 1:1 锐利背景彩虹棱镜色散。
  - **解耦 `blurNode` 缓存与降频空闲同步**：`blurNode` 模糊 `RenderEffect` 仅在模糊半径真正变化时创建一次；`preDrawListener` 静止兜底同步放宽至 `450ms`，无 `RecyclerView` 时的全树回退限频 `240ms`，彻底消除底栏刷新卡顿。
- `v2.6.8`（静止态 iOS 26 水晶质感精修，零额外性能开销）：
  - **外底栏清透水晶斜角与双层内反射**：将浅色外底栏 `bodyVeil` 从 `0.46` 降至清透平衡的 `0.18`（深色 `0.10`），强化 `28%` 3D 倒角弯曲折射与静止态微棱镜色散（`1.08 / 0.96 / 0.84`），叠加「外锐利双弧高光 + 内侧 `3.8..8px` 彩色焦散内反射带 + 顶部微穹顶光泽」三明治厚玻璃光学结构。
  - **静止态选中胶囊升级为立体水晶穹顶**：`drawRestingGlassPill` 升级为「微抬升外轮廓线 + 三段式上亮/中透主题微光/下反光穹顶渐变 + 双弧镜面描边」，纯硬件 2D 绘制继续保持 120Hz 满帧。
- `v2.6.9`（彻底根治底栏滚动刷新顿卡）：
  - **原生 `RecyclerView.dispatchOnScrolled` 120Hz 直推刷新**：将当前滚动中的真实 `RecyclerView` 直接推送给 `LiquidGlassBackdropView.onFeedRecyclerScrolled(rv)`（即使关闭自动隐藏也生效），实时锁定 `cachedFeedRvRef` 并在当前 VSync 绘制前直接触发刷新，彻底消除 `ViewPager` 切换后锁错离屏列表退化成 2 FPS 兜底刷新与 `OnPreDrawListener` 延迟一帧的问题。
- `v2.7.0`：
  - **静止态底栏指示器回归纯净无色透明水晶玻璃**：移除 `drawRestingGlassPill` 中的主题色染色，与滑动/切换过程中的无色水滴透镜保持 100% 无缝视觉一致。
- `v2.7.1`：
  - **消除水滴透镜「白雾 ↔ 无色透明」单帧跳变割裂感**：在 `LENS_AGSL_SOURCE` 新增 `uLensAlpha` 预乘透明度输出，在 `LiquidGlassLensView` 中对 `drawRestingGlassPill(1 - lensBlend)` 与 `lensNode(uLensAlpha = lensBlend)` 执行平滑交叉渐变，同时将过渡期水滴白雾压低至 `0.16`，实现进出拖拽与点按切页的丝滑无缝过渡。
- `v2.8.0`（酷安 120Hz 物理阻尼弹簧 + ColorOS 17 极光引擎二维可拖动底栏，MD3 与 Liquid Glass 双模式全覆盖）：
  - **纯 Framework 120Hz 四通道物理弹簧引擎（`BottomBarSpringController.kt`）**：基于 `Choreographer.FrameCallback` + 240Hz 子步半隐式欧拉积分（零 AndroidX 依赖、零帧内对象分配、收敛后自动注销休眠零后台开销），统一驱动 `indicatorX`（跟手惯性 + `VelocityTracker` 甩动速度继承与轻甩跨格）、`barTx/barTy`（悬浮底栏二维弹性拉扯回弹）、`stretch`（速度驱动果冻拉长与体积守恒微收扁）及 `lensPop`（水滴弹出/药丸饱满度与点按中段平滑鼓起），全程支持飞行中无缝打断。
  - **ColorOS 17 极光风整条悬浮底栏 360° 二维弹性可拖动**：在 Liquid Glass 与 MD3 悬浮胶囊底栏下，按住底栏任意位置向**上/下/左/右**拖动均可触发经典非线性橡皮筋阻尼（向上浮起至 `-18dp`、向下微沉至 `+10dp`、左右越界拉扯至 `±13dp`；MD3 悬浮底栏叠加密度果冻微缩放，Liquid Glass 保持 `scale=1` 零 `RenderNode` 风险并实时刷新折射画面），松手后整条底栏与指示器同步 Q 弹回位。
  - **酷安风清脆阻尼调校 + 轻触感震动**：采用清脆灵动的极光/酷安弹簧阻尼参数；跨过 Tab 切换点触发 `SEGMENT_FREQUENT_TICK` / `CLOCK_TICK` 轻哒震动，拉入左右边缘越界区触发防抖 `GESTURE_START` 边缘微震。
- `v2.8.1`（彻底根治「慢速滑动底栏延迟越来越大 & 顿卡」）：
  - **同帧 `OnPreDraw` 直接同步录制 `RenderNode`（真正 0 帧延迟）**：将 `recordHardwareBackdrop()` 前置到 `preDrawListener` 内部同步执行（在 `RecyclerView`/`AppBarLayout` 完成本帧布局偏移之后、本帧 `draw()` 提交 RenderThread 之前），彻底消除过去只在 `preDraw` 里调 `invalidate()` 导致永远滞后 1–2 帧（且在 LTPO 屏慢滑降频时被放大成肉眼明显顿卡/拖影）的根源。
  - **补齐 `computeFastMotionHash` 的 `rvLoc[0/1]` 与 `myLoc[0/1]` 窗口坐标盲区**：修复 `CoordinatorLayout` / `AppBarLayout` 折叠展开时仅通过 `offsetTopAndBottom` 移动列表（`scrollY` / `child.top` 不变、`dispatchOnScrolled` `dy == 0`）导致哈希死锁、被迫死等 `450ms` 兜底刷新的致命 Bug，同时移除误吞 `needsRecord` 的 `selfInvalidated` 分支。
  - **精准锁定最大可见重叠滚动容器**：`resolveActiveFeedRecycler` 改为按与底栏水平重叠宽度最大且 `alpha > 0.05` 选择（防止 `ViewPager` 离屏预加载列表抢占），并同时兼容 `NestedScrollView` / `ScrollView`。
- `v2.9.0`（体验统一与开源正式版）：
  - **设置页预览舞台同步 120Hz 物理引擎（`LiquidPreviewStage`）**：将实时预览舞台升级接入与宿主完全一致的 `BottomBarSpringController`、`VelocityTracker` 与 ColorOS 17 360° 二维可拖动回弹 + 轻触感震动，支持在设置页直接把玩 MD3（贴底/悬浮）与 Liquid Glass 同款手感。
  - **「我的」页浅色/深色大会员横幅全主题色统一**：隐藏浅色模式残留的粉色 `@id/shadow` 发光层，按当前主题色板重绘浅色卡片底色与文字，并对左侧粉色「大」徽章圆图标实施选择性粉色像素重着色（保留纯白「大」字，圆底同步为主题主色）。
  - **正式 Release 签名与开源门面升级**：本机配置 RSA-4096 PKCS12 独立正式签名密钥（`release.jks` + `keystore.properties`，严格 `.gitignore` 隔离）并全面升级 `README.md` 文档门面。
- `v2.9.1`：
  - **修复投币全屏互动弹窗底部被误涂浅色圆角白底（白字叠白底看不清）**：在 `Md3SurfaceAndOverlayHook.hookDialogsAndPopups` 精准排除投币弹窗（`Coin` 类名及 `@id/coin_help` / `@id/coin_lottie` / `@id/coin_one`），并在 `peelTransparentShell` 末尾增加透明浮层守卫（严禁给原本全透明的非 `design_bottom_sheet` 底部栏刷上实底），彻底恢复投币页深色通透蒙层与清晰白字。
- `v2.9.2`：
  - **修复收藏提示条双层套娃白框、竖屏黑页白框与「修改收藏夹」残留粉色**：`PopupWindow` Hook 新增透明外包装壳防套娃判定（`!contentHasBg && hasStyledInnerCard` 直接跳过外层涂色）、竖屏/全屏深色播放页暗色上下文识别，并自动将悬浮条内粉色行动链接（「修改收藏夹」）同步为主题主色。
  - **修复「选择收藏夹」弹窗底部「完成」按钮被涂成独立 28dp 圆角半透明条**：修正 `peelTransparentShell` 的子面板选择策略（改按高度占比 `>= 35%` 选主面板，并在检测到多块上下堆叠实体面板时放弃拆涂），彻底恢复底部「完成」栏与主面板的一体化衔接。
- `v2.9.3`：
  - **居中确认弹窗按钮升级为 iOS 26 风格独立圆角胶囊（带边距）**：新增 `polishCenterDialogButtons()`，清除「确认删除选中的视频?」等居中弹窗内原生纯白直角按钮背景与硬分割线，改造成与外层 28dp 圆角同心呼应的 `22dp` 独立胶囊按钮（中性柔和「取消」胶囊 + 柔光醒目红「删除」/ 主题主色主操作胶囊 + 四周对称留白与 `10dp` 间距），彻底告别直角贴底被裁切。
  - **彻底修复「稍后再看」「历史记录」等二级页顶栏与状态栏重叠**：将 `applySystemBars()` 的 `setDecorFitsSystemWindows(false)` 改为精准白名单（仅首页 `MainActivityV2` 与个人空间 `AuthorSpaceActivity` 全屏穿透），其余二级页保持 `decorFitsSystemWindows = true` 并以 `scheme.surface` 无缝同色填充状态栏，既保持沉浸一体又彻底杜绝「取消管理」等顶栏按钮被状态栏图标遮挡。

---

## 二、待开发与后续计划

### 1. 待真机验证（当前最高优先级）

- [ ] **`v2.6.0` 实机验收**：
  - Liquid Glass 模式下按住并横滑底栏，水滴透镜上下破出底栏边框，划过「首页 / 关注 / 我的」时水滴内部图标与文字实时变为主题主色并伴随凸面放大、边缘弯曲与彩虹 RGB 棱镜色散。
  - 微微晃动手机，底栏与水滴边缘的镜面高光随倾角平滑流转；轻点或切换 Tab 触发水面折射涟漪波，拖拽松手整栏阻尼回弹。
  - 模块设置页实时预览舞台同样可直接拖动体验破框水滴透镜，MD3 模式与热切换保持零闪退。

### 2. 长期维护说明

- 如需使用独立证书对外发布，复制 [keystore.properties.example](keystore.properties.example) 为 `keystore.properties` 并填入证书信息即可，未配置时默认回退 debug keystore 方便本地覆盖安装。
- 升级新版 `com.bilibili.app.in` 后，`BiliClassResolver` 会自动按签名反推 MagicaSakura 与夜间模式类，并在 `XposedBridge.log` 输出解析结果便于核查。

### 4. 工程、配置与文档完善

- [ ] **更新 `README.md`**：目前 `README.md` 仍停留在 `v1.1.0` 描述，待 `v2.1.0` 验证稳定后同步更新功能说明、截图、安装步骤与版本日志。
- [ ] **设置页体验完善**：增加一键复位默认配置、调试日志开关（便于用户反馈异常时抓取关键 Hook 状态）及生效提示。
- [ ] **构建环境说明固化**：在文档中注明本机使用便携工具链（JDK 21 + Android SDK 35）的编译与 `apksigner` 校验流程。

---

## 三、问题出现与解决方法（排障全记录）

### 问题 1：MD3 与 Liquid Glass 视觉混搭（`v1.0.0`）
- **现象**：同时开启了 MD3 取色与液态玻璃悬浮底栏，设计语言不纯粹。
- **根因**：初版将两者作为叠加开关而非互斥主题。
- **解决方法**：在 `ModuleConfig.kt` 引入 `UiStyleMode`（`MATERIAL_DESIGN_3` / `LIQUID_GLASS`）二选一枚举，彻底拆分色板（`Md3ColorPalette.kt`）、导航栏渲染路径（`applyPureMd3NavigationBar` vs `applyPureLiquidGlassBottomBar`）、弹窗策略与设置页预览。

### 问题 2：液态玻璃底栏被白/黑方块遮挡约 80%、MD3 药丸卡死在中间 Tab 且出现灰底矩形（`v1.1.0`）
- **现象**：底栏上方盖着不透明块；MD3 药丸对不准左右 Tab；每个 Tab 项自带灰色矩形底纹。
- **根因**：反编译 `bili_app_layout_tab_host.xml` 后发现 `TabHost` 内部有独立 `ImageView` `@id/tab_background`（字段 `f`）与分割线 `TintView` `@id/bottom_tab_divider`（字段 `h`）；此前误把外层垂直 `LinearLayout` 当成水平 Tab 容器 `@id/container`（字段 `a`）；Tab 项 `TintFrameLayout` 保留了自带背景/前景。
- **解决方法**：精准定位字段 `a` / `@id/container`，隐藏并锁定 `f` 与 `h`，清空每个 Tab 项的 `background` 与 `foreground`（`LiquidNavigationHook.kt`）。

### 问题 3：深色模式状态栏文字黑底黑字、首页搜索栏与卡片未生效（`v1.1.0`）
- **现象**：B 站内切换深色后系统状态栏文字仍是黑色；首页卡片圆角和搜索栏样式未应用。
- **根因**：
  1. B 站应用内夜间模式独立于 Android 系统 `uiMode`，只读 `Configuration.UI_MODE_NIGHT_MASK` 会误判。
  2. `HomeAppBarLayout`、`ForegroundConstraintLayout`、`RoundCircleFrameLayout`、`TagView` 等子类未覆写 `onAttachedToWindow()`，直接 Hook 子类该方法静默失效；且卡片底部有内置 4dp 白块 `TintView`。
- **解决方法**：
  1. 在 `ThemeColorHook.kt` 通过 `tv.danmaku.bili.ui.theme.a.j(Context)` 与 `Garb.isNightTheme(Context)` 同步 B 站真实夜间状态，并 Hook `a.o`、`a.r`、`gp1.m.u`。
  2. 改为单一全局 Hook `android.view.View.onAttachedToWindow()` 进行类型分发（`Md3SurfaceAndOverlayHook.kt`），并通过 `TAG_SUPPRESS_TINT` 抑制卡片底部白块。

### 问题 4：浅色首页顶部黑条、切深浅色后顶栏 Tab 与「我的」底部残留旧色、浅色 MD3 药丸几乎看不见（`v1.2.0`）
- **现象**：隐藏 `main_top_bg` 后露出黑色窗口底色；切换深浅色时局部控件不刷新；部分 ROM 上 Monet `a2_100` 过浅导致浅色药丸与背景融为一体。
- **根因**：窗口与根容器未涂覆 `scheme.surface`；`HomePagerSlidingTabStrip` 被硬编码背景色；`HomeUserCenterFragment` 根节点未纳入主题刷新追踪；缺少浅色 `secondaryContainer` 对比度兜底。
- **解决方法**：同步粉刷 `windowBackground` / `decorView` / `coordinatorLayout` / `main_top_layout`；保持 `HomePagerSlidingTabStrip` 透明；用弱引用集合追踪活动 `HomeUserCenterFragment` 与卡片在切模式时统一刷新；在 `Md3ColorPalette.kt` 增加 `colorDelta < 38` 对比度保底算法。

### 问题 5：浅色 Liquid Glass 滑动后变成纯白且不再恢复、深色下玻璃内部明显卡顿（`v1.3.0` → `v1.5.0`）
- **现象**：浅色模式下稍微滑动信息流，玻璃底栏变纯白卡死；深色虽不变白但内部刷新率很低、顿卡严重。
- **根因**：
  1. 早期使用软件 `Bitmap` Canvas 捕获视图树，遇到 Fresco `Bitmap.Config.HARDWARE` 硬件位图会绘制失败/变白，且 CPU `fastStackBlur` 受限导致低帧率。
  2. 迁至硬件渲染初期，Motion Hash 检测被 `ViewPager2$RecyclerViewImpl` 干扰提前返回，退化到低频刷新，且全树 `draw()` 开销过大；浅色模式下叠加白色雾面层（`bodyVeil`）也会把内容洗白。
- **解决方法**：彻底重写 `LiquidGlassBackdropView.kt` 为纯 GPU 双 `RenderNode` 架构（0.5× `blurNode` + 1:1 `glassNode`），定位并缓存当前屏内活跃垂直 `RecyclerView`，仅重绘与底栏区域重叠的 2–4 张卡片；将浅色 `bodyVeil` 设为 `0.0`，采用高光加权压暗（`dimStrength = 0.26`），实现 120Hz 流畅且通透不发白。

### 问题 6：MD3 模式下偶发全屏纯色白屏 & 底栏指示器比例不协调（`v1.5.0`）
- **现象**：打开后全屏铺满淡紫/白色底，内容全部被盖住；正常显示时 MD3 药丸偏下或把文字也框进去。
- **根因**：在 `CoordinatorLayout` 中将 `TabHost` 设为 `WRAP_CONTENT`，而其内部不透明背景层 `opaqueBg` 设为 `MATCH_PARENT`，触发布局测量撑满全屏；药丸 `translationY` 未扣除 `tabHost.paddingTop`。
- **解决方法**：将 `TabHost` 与 `TAG_MD3_OPAQUE_BG` 强制锁定为精确像素高度 `76dp + navBottom`；药丸垂直坐标扣除 `paddingTop` 并微调图标与文字间距，使其严格包裹图标区域（`64dp × 32dp`）。

### 问题 7：打开 B 站卡启动页随后闪退（`v2.0.0`）
- **现象**：升级 `v2.0.0` 后，无论 MD3 还是 Liquid Glass，打开 B 站均卡在 Splash 启动页然后闪退。
- **根因**：在 `Application.onCreate` 的 `afterHookedMethod` 中调用了 `warmUpPalettes(app)` -> `tv.danmaku.bili.ui.theme.a.j(app)`。由于 `afterHookedMethod` 执行在 `HiltApplication.onCreate()` 第一行 `super.onCreate()` 返回之后，此时 B 站内部的 `BiliBase` / `Xpref` 尚未初始化完成，触发空指针/初始化异常崩溃。
- **解决方法**：（`v2.0.1`）移除 `Application.onCreate` 中所有对 B 站内部类的调用；将 `syncNightModeState(activity)` 延后至 `Activity.onCreate`（`beforeHookedMethod`）安全执行；用 `runCatching` 保护 `reloadIfChanged()` 并移除危险的主动 `gp1.m.u(activity, null)` 调用。

### 问题 8：MD3 和 Liquid Glass 底栏再次被刷成纯白并盖住指示器（`v2.0.1`）
- **现象**：运行后底栏恢复为不透明纯白条，把底部玻璃层和 MD3 指示器彻底盖住。
- **根因**：进一步分析 `TabHost` DEX 字节码发现，除 `TabHost.X(Garb, boolean)` 外，还存在未 Hook 的 `TabHost.V()`，其内部直接执行 `a.setBackgroundColor(WHITE)`，而 `@id/container`（字段 `a`）层级高于我们插入在 index `0`/`1` 的背景与指示器层。
- **解决方法**：（`v2.0.2`）补齐 `TabHost.V()` Hook，并在 `LiquidNavigationHook.kt` 增加底层属性锁：`TAG_LOCK_TRANSPARENT`（拦截 `View.setBackgroundColor` 强制保持透明）与 `TAG_LOCK_GONE`（拦截 `ImageView.setImageDrawable` 阻止旧背景复活）。

### 问题 9：切换浅色/深色模式时，Liquid Glass 指示器错跳到「关注」且深色「我的」页大会员横幅仍为粉色（`v2.0.2`）
- **现象**：在「我的」页点击右上角切换深浅色后，页面仍在「我的」，但底栏液态镜片跑到了中间「关注」位置；同时深色模式下「开通大会员」横幅依然是刺眼的浅粉色。
- **根因**：
  1. 主题重建瞬间 `TabHost.getCurrentItem()` 返回瞬态/不一致索引，导致指示器读错目标位置。
  2. 早期 VIP 横幅检测依赖布局完成后的高度判断（`height == 0` 时被跳过），在视图刚挂载时未命中。
- **解决方法**：（`v2.1.0`）
  1. `getActiveTabIndex` 改为优先读取视觉真值（遍历 `@id/container` 子项检查 `tab_icon.isSelected`），并在 `c0` 回调中直接记录 `container.indexOfChild(itemView)`。
  2. 通过反编译 `bili_layout_main_user_center_vip_entrance_view.xml` 获取精确 ID `@id/header_info_vip_entrance`（及内部 `@id/shadow`、`@id/container`、`@id/title`、`@id/sub_title`、`@id/button`），直接按 ID 精准重绘深色样式，不再依赖测量高度猜测。

### 问题 10：精简顶部 Tab 后「直播 / 推荐 / 热门」整体偏左且与搜索栏有白色接缝（`v2.1.0`）
- **现象**：安装精简顶栏模块仅保留 3 个 Tab 后，顶栏 Tab 相对屏幕明显偏左；且 `直播/推荐/热门` 所在行底色偏纯白，与上方搜索栏淡色背景产生明显分界线。
- **根因**：反编译 `bili_app_fragment_primary_multi_page.xml` 发现，`HomePagerSlidingTabStrip`（`@id/tabs`）位于 `HomePageTabContainer` 内并设置了 `pstsTextCenter=true`（仅在自身宽度内居中），而同级右侧存在三横线频道菜单按钮占去 ~44–48dp，导致中点向左偏 ~22dp；同时外层 `TintFrameLayout`（`@id/tabs_layout`）被 MagicaSakura 刷回白色。
- **解决方法**：（`v2.2.0`）
  1. 在 `LiquidNavigationHook.kt` 中以 `OnLayoutChangeListener` 测量可见 Tab 包络宽度与右侧兄弟障碍边界，当 Tab 稀疏无需滚动时对 `HomePagerSlidingTabStrip` 整体施加刚体 `translationX` 居中（文字、下划线指示器、触摸区 100% 同步），多 Tab 溢出时自动归零保留原生滚动。
  2. 扩展 `TAG_SUPPRESS_TINT` 支持 `TintFrameLayout` 与 `TintTextView`，将 `@id/tabs_layout` 统一涂覆 `scheme.surface` 并柔化 `@id/divider`。

### 问题 11：MD3「我的」页与底栏无按压反馈、Liquid Glass 全局无按压反馈、B 站设置页变成逐行独立大胶囊（`v2.2.0`）
- **现象**：
  1. MD3 模式下点击「我的」页菜单项及底部导航栏无按压反馈；
  2. Liquid Glass 模式下所有卡片、菜单及底栏均无按压反馈；
  3. Liquid Glass 下进入 B 站「设置」页，每一行设置项都被切成 18dp 独立圆角大胶囊并带阴影，杂乱难看。
- **根因**：
  1. `styleTabItem` 为消除原生灰色方块清空了 `foreground = null`，且 `tabHost.setOnTouchListener` 在子 Tab 消费点击时收不到短按事件；`styleMineModuleCard` 只美化了外层卡片，未给 `@id/item_recycle` 子项加按压层。
  2. `styleFeedCard` / `styleDynamicCard` / `styleVideoDetailRelatedCard` 在 Liquid Glass 分支全部将 `foreground = null`。
  3. 反编译 `bili_app_layout_preference.xml` 发现 B 站设置行根节点同样使用 `tv.danmaku.bili.widget.ForegroundConstraintLayout`（内含 `android.R.id.title` / `android.R.id.widget_frame`），导致被首页视频卡片 Hook 误伤。
- **解决方法**：（`v2.2.1`）
  1. 在 `Md3SurfaceAndOverlayHook.kt` 新增双轨互斥 `createPressFeedbackDrawable`（MD3 走精准圆角 `RippleDrawable`，Liquid Glass 走纯正 iOS `StateListDrawable` Touch Highlight），统一覆盖首页/动态/详情推荐/搜索芯片/我的页子项（含 `OnHierarchyChangeListener` 监听动态挂载）/VIP 卡/搜索与评论胶囊。
  2. 在 `LiquidNavigationHook.kt` 为每个底栏 Tab 挂载对应模式的胶囊 `foreground` 及非消费型弹性微缩 `OnTouchListener`（LG 点按即时同步焦点高光、微膨镜片并触发 `CLOCK_TICK`）。
  3. 新增 `isPreferenceRow` 与 `stylePreferenceRow` / `refreshPreferenceGroupCorners`：按物理 Y 坐标邻接关系动态为设置页分组绘制首行上圆角、中间行直角、尾行下圆角 + 16dp Inset 边距 + 组内发丝分割线 + 零逐行阴影。

### 问题 12：视频卡片三点/长按弹窗上方出现半透明或淡紫“神秘区域”（`v2.3.0`）
- **现象**：点击首页视频卡片右下角三个点或长按卡片弹出「添加至稍后再看 / 我不想看」底部弹窗时，真正弹窗卡片上方多出一大片带 28dp 圆角的半透明玻璃框（LG）或不透明淡紫框（MD3）。
- **根因**：`hookDialogsAndPopups()` 在 `Dialog.onStart` 时直接给 `android.R.id.content` 的 `getChildAt(0)` 涂上了弹窗背景色。而 `BottomSheetDialog` / B 站底部弹窗的最外层子视图是包含 `touch_outside` 透明点击关闭区的 `CoordinatorLayout` 或透明占位容器，给外层壳涂色导致上半部分透明占位区显形。
- **解决方法**：（`v2.4.0`）延迟到 `content.post` 获取真实测量高度后，通过 `resolveDialogSurfaceTarget` + `peelTransparentShell` 优先锁定 `@id/design_bottom_sheet` 并逐层剥离透明 `CoordinatorLayout`/占位壳，仅对底部真实实体面板涂色与裁剪，且若面板高度占比过高且自身无背景则主动跳过；同时检测原生自带拖动手柄避免重复叠加。

### 问题 13：热切换 MD3 ↔ LG 经常闪退、MD3 弹窗出现双重小横杠、搜索历史/搜索发现标签块紧绷发虚（`v2.4.0`）
- **现象**：
  1. 在模块设置中热切换 MD3 与 LG 后切回 B 站，频繁闪退；
  2. MD3 模式下「添加至稍后再看」弹窗顶部出现上下两根小横杠；
  3. 搜索历史 `tag_name` 文字紧贴边缘（LG 下发虚缩水），搜索发现双列词条缺少统一精致卡片感。
- **根因**：
  1. `v2.4.0` 将 `RuntimeShader` 直接绑定到 `View.background` 的 `Paint.shader` 绘制搜索胶囊（在部分 OEM ROM 的 HWUI/DisplayListCanvas 热重建时易触发 Skia 异常/原生崩溃），且热刷新 `refreshAllActiveBars()` / `refreshCurrentActivitySystemBars()` 直接遍历 `mutableListOf`（同步 `addView` 触发 `onAttachedToWindow` 改写同一列表可引发 `ConcurrentModificationException`），滚动收缩 `OnScrollChangedListener` 也缺少 `runCatching` 与 `isAlive` 保护。
  2. B 站原生弹窗的顶栏横杠包在内部容器里，单层 `firstChild` 检测未命中导致又插入了第二根 `TAG_DRAG_HANDLE`。
  3. 替换 `@id/tag_name` 原生带 `<padding>` 的 XML/9-patch 背景后丢失内边距；「搜索发现」双列词条（`bili_app_item_search_discover_tag_v2.xml` -> `@id/title_container`）此前未单独适配。
- **解决方法**：（`v2.4.1`）
  1. 搜索胶囊改为纯硬件加速 3 层光学 `LayerDrawable`（外轮廓 + 纵深渐变玻璃体 + 顶部高光光泽，零原生崩风险），所有热刷新列表改用 `.toList()` 快照遍历 + 逐项 `runCatching`，热切换时重置底栏缩放/位移状态。
  2. 新增 `hasExistingDragHandle` 递归检测顶部 `48dp` 区域内任意嵌套细横条，彻底杜绝双横杠。
  3. 为 `@id/tag_name` 显式设置 `14dp × 6dp` 舒适内边距、`34dp` 最小高度与清晰浅/深色对比；新增 `styleSearchDiscoverCard`（命中 `@id/title_container` 父容器）统一美化「搜索发现」双列词条。

### 问题 14：关闭滚动收缩开关时 LG 从搜索/视频页返回仍闪退，且打开开关无收缩效果（`v2.4.1`）
- **现象**：MD3 贴边模式下开关滚动收缩均稳定不崩；但 LG 模式下无论开关是否关闭，从搜索/视频页返回仍易闪退，且打开开关滑信息流时底栏没有收缩效果。
- **根因**：
  1. `applyPureLiquidGlassBottomBar` 无条件调用了 `attachFloatingScrollMinimizer`（而贴边 MD3 压根未调用），导致一个**永不注销的 `ViewTreeObserver.OnScrollChangedListener`** 始终挂在首页 `@id/content` 上，与 `LiquidGlassBackdropView` 共用同一 `ViewTreeObserver` 并在页面返回恢复可见瞬间冲突；
  2. `findVisibleVerticalRv` 总是命中 `ViewPager` 里非当前可见页的第一个 `RecyclerView` 或错误层级，且靠 `firstChild.top` 在双列瀑布流中无法稳定累加位移，导致开关打开无效果。
- **解决方法**：（`v2.4.2`）
  1. 彻底移除 `attachFloatingScrollMinimizer` 的 `ViewTreeObserver` 监听，改为 Hook `androidx.recyclerview.widget.RecyclerView.dispatchOnScrolled(int, int)`（已在 `classes.dex` 验证未混淆），开关关闭时第一行直接返回零介入，开启时精准接收正在滚动列表的真实垂直 `dy` 实现丝滑下沉 + 标签淡出（绝不缩放 `TabHost` 保护 `RenderNode`）。
  2. 合并统一 `bindUnifiedTabHostInsets`，补全全部 `view.post` 的 `isAttachedToWindow` + `runCatching` 守卫，搜索胶囊回归单层清透高光渐变 `GradientDrawable`。

### 问题 15：评论弹窗灰框上圆下平/全屏断层/粉色发布，横屏播放抽屉全粉，弹幕抽屉蓝粉撞色（`v2.5.0`）
- **现象**：
  1. 评论输入弹窗（`CommentLightPublishDialog`）输入框灰底上圆下平、提示词与光标贴死左上角，全屏展开后灰底卡在顶部一小条、下方大面积纯白；「发布」按钮与光标仍是粉色。
  2. 横屏播放设置抽屉（「定时关闭：不开启」「自动连播」开关「循环播放：不循环」）仍是 B 站默认粉色。
  3. 横屏弹幕设置抽屉文字与「画面防挡」开关已变主题蓝，但「按类型屏蔽」已选中图标（重复/底部）及 3 条 `SeekBar`（不透明度/显示区域/字体大小）仍是粉色，形成蓝粉撞色。
- **根因**：
  1. `CommentLightPublishDialog` 与横屏播放设置抽屉（`PlayerSettingComposeKt`）均为 **Jetpack Compose** 页面，其颜色从硬编码的 `com.bilibili.compose.theme.a`（`Color` `ULong` 打包值）读取而非 `Resources.getColor`；同时 `ComposeView` 无 `View.background`，导致 `peelTransparentShell()` 穿透 `ComposeView` → `AndroidViewsHandler` → `ViewFactoryHolder`，把 28dp 顶部圆角底栏背景误涂到了内嵌 `LightPublishEdit` 上。
  2. 弹幕设置抽屉的「按类型屏蔽」使用 `CheckBox` 的 `drawableTop`（硬编码粉色图标 `biliplayer_ic_danmaku_shield_*ed`），滑块由 `PlayerMinMaxLabelSeekBar`/`Box` 动态创建的 `AppCompatSeekBar`（`bplayer_seek_pink__scrubber_horizontal`）绘制且会在 `setEnabled(true)` 时 `clearColorFilter()`。
- **解决方法**：（`v2.5.1`）
  1. 在 `ThemeColorHook.hookComposeThemeColors()` 直接 Hook `com.bilibili.compose.theme.a` 的全部品牌色 Getter（`b()`=`Pi5`, `c()`=`Brand_pink`, `b0()`=`Pi4`, `m()`=`Brand_pink_thin`, `a0()`=`Pi1`, `Z()`=`Pi0`, `e()`=`Brand_blue`）与 `n(String)`，彻底统一所有 Compose 页面主题色并支持热切换。
  2. 在 `hookDialogsAndPopups()` 与 `peelTransparentShell()` 增加 `isComposeHostOrInput()` / `containsComposeTree()` 守卫，彻底禁止向 Compose 宿主或 `EditText` 包装器涂背景。
  3. 为弹幕「按类型屏蔽」`CheckBox` 施加 `compoundDrawableTintList`（`SRC_IN`），为 `PlayerMinMaxLabelSeekBar`/`Box` 内部 `SeekBar` 定向着色 `progress` 轨道与 `thumb` 并 Hook `setEnabled` 防止清色恢复粉色。

---

## 四、已放弃方案与架构红线（防踩坑备忘）

1. **禁止 CPU 软件 `Bitmap` + `fastStackBlur` 捕获底栏背景**：无法兼容 Fresco `HARDWARE` Bitmap，会导致浅色白屏与高刷顿卡；坚持纯 GPU `RenderNode` 路线。
2. **禁止在 `Application.onCreate` 中触碰 B 站任何内部业务/主题类**：宿主框架尚未完成初始化，必现启动闪退。
3. **禁止对未覆写 `onAttachedToWindow()` 的 View 子类直接 Hook**：应统一经由 `android.view.View.onAttachedToWindow()` 分发。
4. **禁止将包含 `MATCH_PARENT` 子节点的 `TabHost` 高度设为 `WRAP_CONTENT`**：在 `CoordinatorLayout` 下会触发全屏撑开遮挡内容。
5. **禁止在 Xposed Hook 代码中引入 AndroidX 类**：Hook 侧一律使用纯 Android Framework API，避免宿主与模块类加载器冲突。
6. **禁止强行对全屏视频/直播播放页（`StoryVideoActivity`、`LiveRoomActivity`、Player 等）施加 Edge-to-Edge 或背景捕获**：防止干扰播放画布与 `SurfaceView`。
7. **禁止在未核验 `base.apk` 真实布局/ID/DEX 的情况下盲猜 Hook 目标**：新增页面适配前务必先从 `base.apk` 验证精确类名与资源 ID。
8. **禁止将 `RuntimeShader` 直接挂在普通 `View.background` 的 `Paint.shader` 上**：`RuntimeShader` 仅通过 `RenderNode` + `RenderEffect.createRuntimeShaderEffect`（且全程 `runCatching` 保护）使用；普通控件玻璃边框用多层硬件加速 `LayerDrawable` 实现，确保热切换 100% 稳定。
9. **热刷新追踪列表必须先快照（`.toList()`）再遍历**：防止 `addView` / `onAttachedToWindow` 同步回调修改同一集合触发 `ConcurrentModificationException`。
10. **禁止 `hookDialogsAndPopups` / `peelTransparentShell` 穿透 `ComposeView` 或误涂 `EditText`**：Jetpack Compose 弹窗由 Canvas 自绘表面并通过 `com.bilibili.compose.theme.a` 取色，绝不能往其内部 `AndroidView` 包装器叠背景。
