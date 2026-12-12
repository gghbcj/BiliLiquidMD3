package io.github.bililiquidmd3.ui

object ModuleStatus {
    /**
     * Hooked to return true by MainHook when LSPosed has loaded this module.
     */
    @JvmStatic
    fun isModuleActive(): Boolean = false
}
