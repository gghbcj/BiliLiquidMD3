package io.github.bililiquidmd3.ui

import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Outline
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.slider.Slider
import io.github.bililiquidmd3.config.LiquidAccentMode
import io.github.bililiquidmd3.config.LiquidGlassPreset
import io.github.bililiquidmd3.config.Md3ColorSource
import io.github.bililiquidmd3.config.ModuleConfig
import io.github.bililiquidmd3.config.ModuleSettings
import io.github.bililiquidmd3.config.UiStyleMode
import io.github.bililiquidmd3.design.Md3ColorScheme

class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: SharedPreferences
    private lateinit var settings: ModuleSettings
    private lateinit var previewStage: LiquidPreviewStage
    private lateinit var rootLayout: LinearLayout
    private lateinit var scrollView: ScrollView

    private val dp: (Float) -> Int
        get() = { (it * resources.displayMetrics.density).toInt() }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        prefs = ModuleConfig.openAppPrefs(this)
        settings = ModuleConfig.readFrom(prefs)

        val scheme = Md3ColorScheme.resolve(this, settings)

        scrollView = ScrollView(this).apply {
            setBackgroundColor(scheme.surface)
            isFillViewport = true
        }

        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(32f))
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(dp(16f), bars.top + dp(16f), dp(16f), bars.bottom + dp(28f))
            insets
        }

        buildUi(scheme)
        scrollView.addView(rootLayout)
        setContentView(scrollView)
    }

    private fun buildUi(scheme: Md3ColorScheme) {
        scrollView.setBackgroundColor(scheme.surface)
        rootLayout.removeAllViews()

        // 1. Header
        rootLayout.addView(TextView(this).apply {
            text = "BiliLiquid MD3"
            textSize = 28f
            setTextColor(scheme.onSurface)
            paint.isFakeBoldText = true
        })
        rootLayout.addView(TextView(this).apply {
            text = "com.bilibili.app.in 3.20.4 · 当前模式：${settings.styleMode.label}"
            textSize = 13f
            setTextColor(scheme.onSurfaceVariant)
            setPadding(0, dp(4f), 0, dp(14f))
        })

        // 2. Module Status Card
        val active = ModuleStatus.isModuleActive()
        val apiLabel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · 支持 AGSL 光学折射"
        } else {
            "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · 模糊高光兼容模式"
        }
        rootLayout.addView(makeCard(scheme, if (active) scheme.primaryContainer else scheme.errorContainer).apply {
            val box = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            }
            val fg = if (active) scheme.onPrimaryContainer else scheme.onErrorContainer
            box.addView(TextView(context).apply {
                text = if (active) "LSPosed 模块已激活" else "LSPosed 模块未激活（请在 LSPosed 勾选 哔哩哔哩）"
                textSize = 15f
                paint.isFakeBoldText = true
                setTextColor(fg)
            })
            box.addView(TextView(context).apply {
                text = apiLabel
                textSize = 12.5f
                setTextColor(Md3ColorScheme.withAlpha(fg, 0.85f))
                setPadding(0, dp(4f), 0, 0)
            })
            addView(box)
        })

        // 3. Exclusive 2-Way Design Language Switcher (MD3 vs Liquid Glass)
        rootLayout.addView(sectionTitle("界面设计语言（二选一互斥模式）", scheme))
        val modeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8f)
            }
        }
        UiStyleMode.entries.forEachIndexed { idx, mode ->
            val selected = settings.styleMode == mode
            val card = MaterialCardView(this).apply {
                radius = 20f * resources.displayMetrics.density
                cardElevation = 0f
                setCardBackgroundColor(if (selected) scheme.primaryContainer else scheme.surfaceContainerLow)
                strokeWidth = dp(if (selected) 2f else 1f).coerceAtLeast(1)
                strokeColor = if (selected) scheme.primary else Md3ColorScheme.withAlpha(scheme.outlineVariant, 0.6f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx == 0) marginEnd = dp(8f)
                }
                setOnClickListener {
                    if (settings.styleMode != mode) {
                        updateSettings(settings.copy(styleMode = mode), rebuildUi = true)
                    }
                }
            }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            }
            val titleColor = if (selected) scheme.onPrimaryContainer else scheme.onSurface
            val subColor = if (selected) Md3ColorScheme.withAlpha(scheme.onPrimaryContainer, 0.82f) else scheme.onSurfaceVariant
            inner.addView(TextView(this).apply {
                text = if (selected) "● ${mode.label}" else "○ ${mode.label}"
                textSize = 14.5f
                paint.isFakeBoldText = true
                setTextColor(titleColor)
            })
            inner.addView(TextView(this).apply {
                text = mode.subtitle
                textSize = 11.5f
                setTextColor(subColor)
                setPadding(0, dp(6f), 0, 0)
            })
            card.addView(inner)
            modeRow.addView(card)
        }
        rootLayout.addView(modeRow)

        // 4. Mode-specific Live Preview Stage
        val previewLabel = if (settings.isMd3) {
            "Material Design 3 实时预览（纯色调层级，无玻璃模糊）"
        } else {
            "Liquid Glass 实时预览（可拖动底部胶囊观察 AGSL 折射）"
        }
        rootLayout.addView(sectionTitle(previewLabel, scheme))
        previewStage = LiquidPreviewStage(this).apply {
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 22f * resources.displayMetrics.density)
                }
            }
            clipToOutline = true
        }
        previewStage.updatePreview(scheme, settings)
        rootLayout.addView(makeCard(scheme, scheme.surfaceContainerLow).apply {
            addView(previewStage)
        })

        // 5. Exclusive Settings Card for the currently selected mode
        if (settings.isMd3) {
            buildMd3OptionsCard(scheme)
        } else {
            buildLiquidGlassOptionsCard(scheme)
        }

        // 6. Common System Settings Card
        rootLayout.addView(sectionTitle("通用开关（大部分配置切回哔哩哔哩自动热刷新生效）", scheme))
        rootLayout.addView(makeCard(scheme, scheme.surfaceContainerLow).apply {
            val col = makeCardInner()
            col.addView(makeSwitchRow("启用模块", "关闭则完全还原哔哩哔哩默认界面", settings.enabled, scheme) {
                updateSettings(settings.copy(enabled = it))
            })
            col.addView(makeSwitchRow("Edge-to-Edge 透明系统栏", "透明状态栏与手势导航栏，自动适配浅/深色图标", settings.edgeToEdge, scheme) {
                updateSettings(settings.copy(edgeToEdge = it))
            })
            col.addView(makeSwitchRow("AMOLED 纯黑深色背景", "夜间模式底层画布使用 #000000", settings.amoledDark, scheme) {
                updateSettings(settings.copy(amoledDark = it), rebuildUi = true)
            })
            col.addView(makeSwitchRow("接管官方装扮配色与横幅", "阻止官方皮肤横幅覆盖当前设计语言", settings.overrideGarbSkin, scheme) {
                updateSettings(settings.copy(overrideGarbSkin = it))
            })
            col.addView(makeSwitchRow("深度美化二级高频页面", "适配动态/详情推荐/搜索芯片/历史/收藏/空间/我的分组卡片", settings.polishSecondaryPages, scheme) {
                updateSettings(settings.copy(polishSecondaryPages = it))
            })
            col.addView(makeSwitchRow("悬浮底栏滚动自动收缩", "Liquid Glass 与 MD3 悬浮底栏下划自动精简、上划弹性展开", settings.floatingBarAutoMinimize, scheme) {
                updateSettings(settings.copy(floatingBarAutoMinimize = it))
            })
            addView(col)
        })

        // 6b. Backup & Diagnostics Card
        rootLayout.addView(sectionTitle("配置备份与环境诊断", scheme))
        rootLayout.addView(makeCard(scheme, scheme.surfaceContainerLow).apply {
            val col = makeCardInner()
            val utilRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4f), 0, dp(4f))
            }
            utilRow.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "导出配置"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6f)
                }
                setOnClickListener { exportConfigToClipboard() }
            })
            utilRow.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "导入配置"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(6f)
                }
                setOnClickListener { showImportConfigDialog() }
            })
            utilRow.addView(MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "诊断信息"
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { showDiagnosticsDialog() }
            })
            col.addView(utilRow)
            addView(col)
        })

        // 7. Action Buttons
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(16f), 0, dp(8f))
        }

        btnRow.addView(MaterialButton(this).apply {
            text = "打开哔哩哔哩"
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8f)
            }
            setOnClickListener { launchBilibili() }
        })

        btnRow.addView(MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "恢复默认"
            setOnClickListener {
                updateSettings(ModuleSettings(styleMode = settings.styleMode), rebuildUi = true)
                Toast.makeText(this@SettingsActivity, "已恢复当前模式默认参数", Toast.LENGTH_SHORT).show()
            }
        })
        rootLayout.addView(btnRow)
    }

    private fun buildMd3OptionsCard(scheme: Md3ColorScheme) {
        rootLayout.addView(sectionTitle("Material Design 3 专属配置", scheme))
        rootLayout.addView(makeCard(scheme, scheme.surfaceContainerLow).apply {
            val col = makeCardInner()
            col.addView(TextView(context).apply {
                text = "MD3 色彩主题源"
                textSize = 13.5f
                setTextColor(scheme.onSurfaceVariant)
                setPadding(0, dp(4f), 0, dp(6f))
            })
            val chipGroup = ChipGroup(context).apply {
                isSingleSelection = true
                isSelectionRequired = true
            }
            Md3ColorSource.entries.forEach { src ->
                chipGroup.addView(Chip(context).apply {
                    id = View.generateViewId()
                    text = src.label
                    isCheckable = true
                    isChecked = settings.md3ColorSource == src
                    setOnClickListener {
                        updateSettings(settings.copy(md3ColorSource = src), rebuildUi = true)
                    }
                })
            }
            col.addView(chipGroup)

            col.addView(TextView(context).apply {
                text = "MD3 底栏形态"
                textSize = 13.5f
                setTextColor(scheme.onSurfaceVariant)
                setPadding(0, dp(10f), 0, dp(6f))
            })
            val barStyleGroup = ChipGroup(context).apply {
                isSingleSelection = true
                isSelectionRequired = true
            }
            io.github.bililiquidmd3.config.Md3BottomBarStyle.entries.forEach { barStyle ->
                barStyleGroup.addView(Chip(context).apply {
                    id = View.generateViewId()
                    text = barStyle.label
                    isCheckable = true
                    isChecked = settings.md3BottomBarStyle == barStyle
                    setOnClickListener {
                        updateSettings(settings.copy(md3BottomBarStyle = barStyle), rebuildUi = false)
                    }
                })
            }
            col.addView(barStyleGroup)

            col.addView(makeSwitchRow("MD3 底部导航栏", "纯正不透明 M3 色调底栏 + 药丸选中指示器（支持贴边 / 悬浮）", settings.md3NavBar, scheme) {
                updateSettings(settings.copy(md3NavBar = it))
            })
            col.addView(makeSwitchRow("底栏长按滑动切换与滑动动画", "按住底栏左右拖动实时切换 Tab，配弹性滑移与触感反馈", settings.md3DragSwitch, scheme) {
                updateSettings(settings.copy(md3DragSwitch = it))
            })
            col.addView(makeSwitchRow("MD3 顶栏与胶囊搜索栏", "扁平不透明顶栏 + surfaceContainerHigh 28dp 搜索栏", settings.md3TopBar, scheme) {
                updateSettings(settings.copy(md3TopBar = it))
            })
            col.addView(makeSwitchRow("MD3 信息流卡片与标签规范", "surfaceContainerLow 卡片 + 1dp 轮廓描边 + 8dp 标签", settings.md3Cards, scheme) {
                updateSettings(settings.copy(md3Cards = it))
            })
            col.addView(makeSwitchRow("MD3 弹窗与 ModalBottomSheet", "28dp 大圆角不透明容器 + 32×4dp 顶部拖动手柄", settings.md3DialogsAndSheets, scheme) {
                updateSettings(settings.copy(md3DialogsAndSheets = it))
            })
            col.addView(makeSwitchRow("MD3 原生水波纹按压反馈", "为首页卡片添加 M3 规范的点击涟漪状态层", settings.md3Ripples, scheme) {
                updateSettings(settings.copy(md3Ripples = it))
            })
            col.addView(makeSliderRow("MD3 卡片圆角大小", settings.md3CardRadiusDp, 8f, 24f, 2f, { "${it.toInt()} dp" }, scheme) {
                updateSettings(settings.copy(md3CardRadiusDp = it))
            })
            addView(col)
        })
    }

    private fun buildLiquidGlassOptionsCard(scheme: Md3ColorScheme) {
        rootLayout.addView(sectionTitle("Liquid Glass 专属光学配置", scheme))
        rootLayout.addView(makeCard(scheme, scheme.surfaceContainerLow).apply {
            val col = makeCardInner()
            col.addView(TextView(context).apply {
                text = "玻璃强调色（底布保持纯净中性白/黑）"
                textSize = 13.5f
                setTextColor(scheme.onSurfaceVariant)
                setPadding(0, dp(4f), 0, dp(6f))
            })
            val chipGroup = ChipGroup(context).apply {
                isSingleSelection = true
                isSelectionRequired = true
            }
            LiquidAccentMode.entries.forEach { acc ->
                chipGroup.addView(Chip(context).apply {
                    id = View.generateViewId()
                    text = acc.label
                    isCheckable = true
                    isChecked = settings.liquidAccent == acc
                    setOnClickListener {
                        updateSettings(settings.copy(liquidAccent = acc), rebuildUi = true)
                    }
                })
            }
            col.addView(chipGroup)

            // One-tap Liquid Glass optical presets
            col.addView(TextView(context).apply {
                text = "一键光学质感预设"
                textSize = 13.5f
                setTextColor(scheme.onSurfaceVariant)
                setPadding(0, dp(10f), 0, dp(6f))
            })
            val presetGroup = ChipGroup(context).apply {
                isSingleSelection = true
            }
            LiquidGlassPreset.entries.forEach { preset ->
                val isMatch = kotlin.math.abs(settings.blurRadiusDp - preset.blurDp) < 1.5f &&
                    kotlin.math.abs(settings.refractionStrength - preset.refraction) < 0.06f
                presetGroup.addView(Chip(context).apply {
                    id = View.generateViewId()
                    text = preset.label
                    isCheckable = true
                    isChecked = isMatch
                    setOnClickListener {
                        updateSettings(
                            settings.copy(
                                blurRadiusDp = preset.blurDp,
                                refractionStrength = preset.refraction,
                                rimIntensity = preset.rim
                            ),
                            rebuildUi = true
                        )
                    }
                })
            }
            col.addView(presetGroup)

            col.addView(makeSwitchRow("悬浮液态玻璃胶囊底栏", "悬浮于信息流上方，实时折射滚动封面", settings.liquidBottomBar, scheme) {
                updateSettings(settings.copy(liquidBottomBar = it))
            })
            col.addView(makeSwitchRow("液态玻璃顶栏与搜索胶囊", "半透明磨砂顶栏 + 镜面描边胶囊搜索框", settings.liquidTopBar, scheme) {
                updateSettings(settings.copy(liquidTopBar = it))
            })
            col.addView(makeSwitchRow("液态玻璃弹窗与菜单", "Android 12+ 硬件窗口模糊 + 镜面高光描边", settings.liquidDialogs, scheme) {
                updateSettings(settings.copy(liquidDialogs = it))
            })
            col.addView(makeSwitchRow("iOS 风格大圆角干净卡片", "18dp 连续圆角纯净卡片，无 MD3 描边", settings.liquidCards, scheme) {
                updateSettings(settings.copy(liquidCards = it))
            })
            col.addView(makeSwitchRow("AGSL 边缘折射与色散 (API 33+)", "开启真实边缘弯曲折射，关闭则为磨砂玻璃", settings.enableAgslRefraction, scheme) {
                updateSettings(settings.copy(enableAgslRefraction = it))
            })
            col.addView(makeSwitchRow("弹簧液态镜片选中气泡", "切换 Tab 时滑动液态高光镜片", settings.springTabIndicator, scheme) {
                updateSettings(settings.copy(springTabIndicator = it))
            })
            col.addView(makeSwitchRow("底栏按住左右拖拽切 Tab（液态形变）", "手指按住底栏滑动时镜片果冻形变跟随并伴随触觉微震", settings.liquidDragSwitch, scheme) {
                updateSettings(settings.copy(liquidDragSwitch = it))
            })
            col.addView(makeSliderRow("玻璃模糊半径", settings.blurRadiusDp, 4f, 32f, 1f, { "${it.toInt()} dp" }, scheme) {
                updateSettings(settings.copy(blurRadiusDp = it))
            })
            col.addView(makeSliderRow("边缘光学折射强度", settings.refractionStrength, 0f, 1f, 0.05f, { "${(it * 100).toInt()}%" }, scheme) {
                updateSettings(settings.copy(refractionStrength = it))
            })
            col.addView(makeSliderRow("镜面高光边缘亮度", settings.rimIntensity, 0f, 1.5f, 0.05f, { "${(it * 100).toInt()}%" }, scheme) {
                updateSettings(settings.copy(rimIntensity = it))
            })
            addView(col)
        })
    }

    private fun updateSettings(newSettings: ModuleSettings, rebuildUi: Boolean = false) {
        settings = newSettings
        ModuleConfig.save(prefs, settings)
        val scheme = Md3ColorScheme.resolve(this, settings)
        if (rebuildUi) {
            buildUi(scheme)
        } else {
            previewStage.updatePreview(scheme, settings)
        }
    }

    private fun launchBilibili() {
        val intent = packageManager.getLaunchIntentForPackage(ModuleConfig.TARGET_PACKAGE)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            startActivity(intent)
        } else {
            Toast.makeText(this, "未检测到 com.bilibili.app.in，请先安装哔哩哔哩国际版 3.20.4", Toast.LENGTH_LONG).show()
        }
    }

    private fun exportConfigToClipboard() {
        val json = ModuleConfig.exportToJson(settings)
        val cm = getSystemService(android.content.ClipboardManager::class.java)
        cm?.setPrimaryClip(android.content.ClipData.newPlainText("BiliLiquidMD3 Config", json))
        Toast.makeText(this, "已导出当前配置 JSON 到剪贴板", Toast.LENGTH_SHORT).show()
    }

    private fun showImportConfigDialog() {
        val input = android.widget.EditText(this).apply {
            hint = "粘贴导出的配置 JSON..."
            minLines = 5
            maxLines = 10
            textSize = 12.5f
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        }
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("导入配置")
            .setView(input)
            .setNegativeButton("取消", null)
            .setPositiveButton("应用并刷新") { _, _ ->
                val parsed = ModuleConfig.importFromJson(input.text?.toString().orEmpty())
                if (parsed != null) {
                    updateSettings(parsed, rebuildUi = true)
                    Toast.makeText(this, "配置已导入并保存", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "JSON 格式无效，请检查后重试", Toast.LENGTH_LONG).show()
                }
            }
            .show()
    }

    private fun showDiagnosticsDialog() {
        val biliVersion = runCatching {
            val info = packageManager.getPackageInfo(ModuleConfig.TARGET_PACKAGE, 0)
            "${info.versionName} (${info.longVersionCode})"
        }.getOrDefault("未安装")

        val report = buildString {
            appendLine("模块版本: ${io.github.bililiquidmd3.BuildConfig.VERSION_NAME} (${io.github.bililiquidmd3.BuildConfig.VERSION_CODE})")
            appendLine("LSPosed 激活状态: ${if (ModuleStatus.isModuleActive()) "已激活" else "未激活"}")
            appendLine("目标应用: ${ModuleConfig.TARGET_PACKAGE}")
            appendLine("已安装 B 站版本: $biliVersion")
            appendLine("系统版本: Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
            appendLine("AGSL RuntimeShader: ${if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) "支持 (API 33+)" else "降级兼容模式"}")
            appendLine("窗口背景模糊: ${if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) "支持 (API 31+)" else "不支持"}")
            appendLine("当前设计模式: ${settings.styleMode.label}")
            if (settings.isMd3) {
                appendLine("MD3 主题源: ${settings.md3ColorSource.label}")
                appendLine("MD3 底栏形态: ${settings.md3BottomBarStyle.label}")
                appendLine("MD3 长按滑动切换: ${settings.md3DragSwitch}")
            } else {
                appendLine("LG 强调色: ${settings.liquidAccent.label}")
                appendLine("LG 模糊/折射/高光: ${settings.blurRadiusDp}dp / ${(settings.refractionStrength * 100).toInt()}% / ${(settings.rimIntensity * 100).toInt()}%")
                appendLine("LG 长按滑动切换: ${settings.liquidDragSwitch}")
            }
            appendLine("悬浮底栏滚动收缩: ${settings.floatingBarAutoMinimize}")
            appendLine("二级页面深度适配: ${settings.polishSecondaryPages}")
            appendLine("AMOLED 纯黑深色: ${settings.amoledDark}")
            appendLine("反混淆自适应解析: ${io.github.bililiquidmd3.xposed.BiliClassResolver::class.java.simpleName} (3.20.4+ 签名兜底)")
        }

        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle("环境与 Hook 诊断信息")
            .setMessage(report)
            .setNegativeButton("关闭", null)
            .setPositiveButton("复制报告") { _, _ ->
                val cm = getSystemService(android.content.ClipboardManager::class.java)
                cm?.setPrimaryClip(android.content.ClipData.newPlainText("BiliLiquidMD3 Diagnostics", report))
                Toast.makeText(this, "诊断信息已复制到剪贴板", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun sectionTitle(title: String, scheme: Md3ColorScheme): TextView = TextView(this).apply {
        text = title
        textSize = 13f
        paint.isFakeBoldText = true
        setTextColor(scheme.primary)
        setPadding(dp(4f), dp(14f), dp(4f), dp(6f))
    }

    private fun makeCard(scheme: Md3ColorScheme, fillColor: Int): MaterialCardView = MaterialCardView(this).apply {
        radius = 20f * resources.displayMetrics.density
        cardElevation = 0f
        setCardBackgroundColor(fillColor)
        strokeWidth = dp(1f).coerceAtLeast(1)
        strokeColor = Md3ColorScheme.withAlpha(scheme.outlineVariant, 0.55f)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            bottomMargin = dp(8f)
        }
    }

    private fun makeCardInner(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
    }

    private fun makeSwitchRow(
        title: String,
        subtitle: String,
        checked: Boolean,
        scheme: Md3ColorScheme,
        onToggle: (Boolean) -> Unit
    ): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8f), 0, dp(8f))
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(12f)
            }
        }
        textCol.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(scheme.onSurface)
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            textSize = 12.5f
            setTextColor(scheme.onSurfaceVariant)
            setPadding(0, dp(2f), 0, 0)
        })
        val sw = MaterialSwitch(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
        }
        row.addView(textCol)
        row.addView(sw)
        return row
    }

    private fun makeSliderRow(
        title: String,
        value: Float,
        from: Float,
        to: Float,
        step: Float,
        formatter: (Float) -> String,
        scheme: Md3ColorScheme,
        onChange: (Float) -> Unit
    ): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8f), 0, dp(4f))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val valueTv = TextView(this).apply {
            text = formatter(value)
            textSize = 13f
            paint.isFakeBoldText = true
            setTextColor(scheme.primary)
        }
        header.addView(TextView(this).apply {
            text = title
            textSize = 14f
            setTextColor(scheme.onSurface)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(valueTv)
        box.addView(header)

        val slider = Slider(this).apply {
            valueFrom = from
            valueTo = to
            stepSize = step
            this.value = value.coerceIn(from, to)
            addOnChangeListener { _, v, _ ->
                valueTv.text = formatter(v)
                onChange(v)
            }
        }
        box.addView(slider)
        return box
    }
}
