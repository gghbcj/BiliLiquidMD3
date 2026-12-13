# BiliLiquid MD3

[![Release](https://img.shields.io/github/v/release/gghbcj/BiliLiquidMD3?style=flat-square&color=1A73E8)](https://github.com/gghbcj/BiliLiquidMD3/releases)
[![Android](https://img.shields.io/badge/Android-10%2B%20(AGSL%20on%2013%2B)-3DDC84?style=flat-square&logo=android&logoColor=white)](https://developer.android.com/)
[![Target](https://img.shields.io/badge/Bilibili%20Intl-3.20.4-FB7299?style=flat-square)](https://github.com/gghbcj/BiliLiquidMD3/releases)
[![LSPosed](https://img.shields.io/badge/Framework-LSPosed%20%2F%20Xposed-5E35B1?style=flat-square)](https://github.com/LSPosed/LSPosed)

针对 **哔哩哔哩国际版 (`com.bilibili.app.in` 3.20.4)** 深度定制的 LSPosed / Xposed UI 重构模块。  
内置 **严格互斥的双设计语言引擎**——一键在纯正 **Google Material Design 3 (Expressive)** 与 **Apple iOS 26 Liquid Glass** 之间切换，零视觉混搭、纯 GPU 120Hz 零帧延迟渲染、内置酷安 / ColorOS 17 风格 120Hz 物理阻尼弹簧与 360° 可拖动底栏。

---

## 双设计语言对比

| 特性维度 | Material Design 3 (`MATERIAL_DESIGN_3`) | Apple Liquid Glass (`LIQUID_GLASS`) |
| :--- | :--- | :--- |
| **色彩体系** | 系统 Monet 动态取色 / 樱粉 / 海蓝 / 翡翠绿完整 Tonal 色板 | 纯净 iOS 26 中性高对比底布（浅色 `#F2F2F7` / 深空黑 `#000000`）+ 冰川蓝 / 哔哩粉 / 系统强调色 |
| **底部导航栏** | **双形态可选**：全宽贴底不透明 `surfaceContainer`（`64dp × 32dp` 药丸）或 **M3 Expressive 64dp 悬浮胶囊** | 64dp 悬浮液态玻璃胶囊 + **iOS 26 / 酷安同款「破框水滴透镜」**（双 `RenderNode` + 双套 AGSL `RuntimeShader`、1:1 锐利背景彩虹棱镜色散、无色水晶平滑过渡） |
| **物理交互与手感** | 纯 Framework 120Hz 四通道物理弹簧引擎 + 轻甩跨格 + 悬浮栏 **ColorOS 17 360° 二维弹性可拖动回弹** + 轻触感震动 | 同款 120Hz 物理弹簧引擎 + 破框水滴体积守恒果冻形变 + **360° 二维弹性可拖动**（实时刷新折射画面）+ 点击水面折射涟漪波 |
| **120Hz 流畅度** | 零玻璃模糊开销、全站原生 `RippleDrawable` 涟漪 | 同帧 `OnPreDraw` 同步录制 `RenderNode`（**0 帧延迟**，慢滑/LTPO 屏无拖影）+ 水滴动静分离架构 |
| **全局视觉覆盖** | 首页双列/动态卡、视频详情评论/Jetpack Compose 弹窗、横竖屏播放器设置与弹幕图标、搜索芯片、历史/收藏/空间、「我的」页全主题化 VIP 卡与分组卡片、MD3 Inset Grouped 设置页 | iOS 26 Inset Grouped 设置页、18dp 净面卡片、多层高光搜索胶囊、Android 12+ 窗口级硬件模糊弹窗、全站 iOS Touch Highlight 按压反馈 |

---

## 安装与使用

1. 前往 [Releases](https://github.com/gghbcj/BiliLiquidMD3/releases) 下载最新正式签名 APK：`BiliLiquidMD3-v2.9.2-bili3.20.4.apk`。
   > **提示**：自 `v2.9.0` 起已切换为独立固定 Release 签名；若此前安装过早期测试签名版本，请先卸载旧版再安装 `v2.9.0`（后续版本均可无缝覆盖升级）。
2. 在 **LSPosed Manager** 中启用 **BiliLiquid MD3**，勾选作用域 **`com.bilibili.app.in`**。
3. 打开 **BiliLiquid MD3** 设置页：
   - 在 **Material Design 3** 与 **Liquid Glass** 中二选一；
   - 直接在顶部实时预览舞台拖动底栏体验 120Hz 物理弹簧与二维弹性手感；
   - 支持配置 JSON 一键导入/导出与环境诊断报告。
4. 重启 **哔哩哔哩** 生效（切回自动热重载部分参数，切换核心设计模式建议重启 B 站）。

---

## 环境要求

- **Android 版本**：Android 10 (`API 29`) 及以上；完整 AGSL 液态玻璃折射与色散需 **Android 13 (`API 33`) 及以上**（Android 12 支持硬件 `RenderEffect` 模糊，Android 10–11 自动回退优雅半透明材质）。
- **宿主版本**：哔哩哔哩国际版 `com.bilibili.app.in` `3.20.4`（内置 `BiliClassResolver` 跨版本自适应探测）。
- **框架**：LSPosed / Zygisk-LSPosed。

---

## 本地构建与自签名

```bash
# 1. 可选：配置独立 Release 签名（默认使用本机 keystore.properties，已加入 .gitignore）
cp keystore.properties.example keystore.properties

# 2. 编译 Release APK
./gradlew --no-daemon assembleRelease
```

产物位于 `app/build/outputs/apk/release/app-release.apk`。

---

## 开发文档与演进日志

完整架构红线、逆向 ID 映射清单、版本演进（`v1.0.0` → `v2.9.2`）与排障记录见 [DEVELOPMENT_LOG.md](DEVELOPMENT_LOG.md)。

---

## 说明

本项目由个人主导产品设计、视觉审美、手感调优与多轮真机实测验收，代码实现与逆向分析在 AI 编程助手协作下完成。
