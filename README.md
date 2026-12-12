# BiliLiquid MD3 (`v2.8.1-bili3.20.4`)

针对 **哔哩哔哩国际版 (`com.bilibili.app.in` 3.20.4)** 定制的 LSPosed / Xposed 界面重构模块，内置 **二选一互斥设计语言切换**：

- **模式 A：纯正 Material Design 3（Material You / Expressive）**
  - 系统莫奈动态取色 / 哔哩樱粉 / 海蓝 / 翡翠绿语义色板（零玻璃模糊与镜面描边）。
  - **双形态底栏可选**：全宽贴底不透明 `surfaceContainer` 导航栏（`64dp × 32dp` 图标药丸）或 **M3 Expressive 悬浮胶囊底栏**（64dp 不透明 `surfaceContainerHigh` 胶囊 + `1dp` 描边）。
  - 支持底栏**120Hz 物理阻尼弹簧横滑切 Tab / 轻甩跨格**、悬浮底栏 **ColorOS 17 风格 360° 二维弹性可拖动回弹**、滚动自动隐藏与全站 MD3 `RippleDrawable` 涟漪状态层。
  - 扁平不透明 MD3 顶栏 + `surfaceContainerHigh` 28dp 胶囊搜索框 + 稀疏顶栏 Tab 视觉真居中。
  - 首页双列/动态卡片、视频详情互动区与评论输入弹窗、播放器管理抽屉主题色匹配、搜索 8dp/12dp 标签芯片、历史/收藏/个人空间、「我的」页分组卡片、MD3 Grouped 设置页及 28dp 弹窗与 `ModalBottomSheet`。

- **模式 B：纯正 Apple Liquid Glass（iOS 26 风格）**
  - 纯净中性白/深空黑高对比底布 + 冰川蓝 / 哔哩粉红 / 系统强调色。
  - 悬浮液态玻璃胶囊底栏 + **iOS 26 / 酷安同款「破框水滴透镜」**：纯 GPU `RenderNode` 120Hz 背景捕获 + 双套 Android 13+ AGSL `RuntimeShader`（外底栏柔光磨砂与彩色焦散 + 顶层水滴凸透镜放大、陡峭边缘折射、强 RGB 棱镜色散、水滴内外实时分色折射）；内置清透水晶 / 平衡磨砂 / 深邃黑曜三套光学预设。
  - 支持点击/切页**水面折射涟漪波**、**120Hz 物理阻尼弹簧破框水滴拖拽 / 轻甩切格**、**ColorOS 17 风格整条底栏 360° 二维弹性扯动回弹**、滚动自动隐藏与轻触感震动；水滴透镜采用**动静分离 + 无色水晶平滑交叉渐变架构**确保 120Hz 满帧丝滑；全站配备纯正 iOS Touch Highlight 按压反馈。
  - iOS 26 Inset Grouped 设置页、18dp 净面卡片、多层高光液态玻璃搜索胶囊与 Android 12+ 窗口级硬件背景模糊弹窗。
  - 内置设置页**配置 JSON 一键导入/导出**、**环境/Hook 诊断信息报告**与**跨版本反混淆自适应探测**（支持可选 `keystore.properties` 独立 Release 签名）。

## 安装与使用

1. 安装 `dist/BiliLiquidMD3-v2.8.1-bili3.20.4.apk`。
2. 在 **LSPosed Manager** 中启用 **BiliLiquid MD3**，勾选作用域 `com.bilibili.app.in`。
3. 打开 **BiliLiquid MD3** 选择 **Material Design 3** 或 **Liquid Glass**（二选一），调节专属选项并查看实时预览。
4. 切回或重启 **哔哩哔哩** 生效（支持部分配置热重载，切换核心模式建议重启 B 站）。

> 详细开发演进与排障记录见 [DEVELOPMENT_LOG.md](DEVELOPMENT_LOG.md)。
