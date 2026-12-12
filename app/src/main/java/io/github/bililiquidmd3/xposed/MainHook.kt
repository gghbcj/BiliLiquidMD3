package io.github.bililiquidmd3.xposed

import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import io.github.bililiquidmd3.config.ModuleConfig
import io.github.bililiquidmd3.xposed.hooks.LiquidNavigationHook
import io.github.bililiquidmd3.xposed.hooks.Md3SurfaceAndOverlayHook
import io.github.bililiquidmd3.xposed.hooks.ThemeColorHook

class MainHook : IXposedHookLoadPackage {

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        // 1. Self-hook to report live LSPosed activation status inside module SettingsActivity
        if (lpparam.packageName == ModuleConfig.MODULE_PACKAGE) {
            runCatching {
                XposedHelpers.findAndHookMethod(
                    "io.github.bililiquidmd3.ui.ModuleStatus",
                    lpparam.classLoader,
                    "isModuleActive",
                    XC_MethodReplacement.returnConstant(true)
                )
            }
            return
        }

        // 2. Target Bilibili International (com.bilibili.app.in 3.20.4)
        if (lpparam.packageName != ModuleConfig.TARGET_PACKAGE) return
        // Skip isolated background / push / webview helper processes
        if (lpparam.processName != ModuleConfig.TARGET_PACKAGE) return

        val settings = ModuleConfig.reloadForXposed()
        XposedBridge.log("[BiliLiquidMD3] Loaded into ${lpparam.packageName} (enabled=${settings.enabled}, style=${settings.styleMode.key})")
        if (!settings.enabled) return

        runCatching { ThemeColorHook.install(lpparam.classLoader) }
            .onFailure { XposedBridge.log("[BiliLiquidMD3] ThemeColorHook error: $it") }

        runCatching { LiquidNavigationHook.install(lpparam.classLoader) }
            .onFailure { XposedBridge.log("[BiliLiquidMD3] LiquidNavigationHook error: $it") }

        runCatching { Md3SurfaceAndOverlayHook.install(lpparam.classLoader) }
            .onFailure { XposedBridge.log("[BiliLiquidMD3] Md3SurfaceAndOverlayHook error: $it") }
    }
}
