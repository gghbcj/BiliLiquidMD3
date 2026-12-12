package io.github.bililiquidmd3.xposed

import android.content.Context
import android.content.res.ColorStateList
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Upgrade-resilient obfuscated class & method resolver for com.bilibili.app.in:
 * - Fast path uses verified 3.20.4 obfuscated names (0ms overhead).
 * - Automatic signature-based fallback discovers relocated MagicaSakura ThemeUtils, switchColor
 *   implementors, and night-mode detectors across future Bilibili updates without breaking hooks!
 */
object BiliClassResolver {

    private const val TAG = "[BiliLiquidMD3:Resolver]"

    data class ThemeClassSet(
        val themeUtilsClass: Class<*>?,
        val themeUtilsColorMethods: List<Method>,
        val themeUtilsRefreshMethod: Method?,
        val switchColorImpls: List<Class<*>>,
        val nightHelperMethod: Method?,
        val garbIsNightMethod: Method?
    )

    @Volatile
    var resolvedThemeSet: ThemeClassSet? = null
        private set

    fun resolveThemeClasses(classLoader: ClassLoader): ThemeClassSet {
        resolvedThemeSet?.let { return it }
        synchronized(this) {
            resolvedThemeSet?.let { return it }

            // 1. Resolve MagicaSakura ThemeUtils (fast path: gp1.m; fallback: discover via TintView / theme.b interfaces)
            var themeUtils = XposedHelpers.findClassIfExists("gp1.m", classLoader)
            if (themeUtils == null) {
                themeUtils = discoverThemeUtilsFallback(classLoader)
            }

            // 2. Discover (Context, int) -> int color getter methods on ThemeUtils
            val colorMethods = mutableListOf<Method>()
            var refreshMethod: Method? = null
            if (themeUtils != null) {
                // Fast path verified names on 3.20.4
                val knownNames = setOf("c", "d", "f", "g", "x")
                for (m in themeUtils.declaredMethods) {
                    val mods = m.modifiers
                    if (!Modifier.isStatic(mods)) continue
                    val params = m.parameterTypes
                    if (params.size == 2 &&
                        params[0] == Context::class.java &&
                        params[1] == Int::class.javaPrimitiveType &&
                        m.returnType == Int::class.javaPrimitiveType
                    ) {
                        if (m.name in knownNames || themeUtils.name != "gp1.m") {
                            m.isAccessible = true
                            colorMethods += m
                        }
                    } else if (params.size == 2 &&
                        params[0] == Context::class.java &&
                        params[1].isInterface &&
                        m.returnType == Void.TYPE &&
                        (m.name == "u" || refreshMethod == null)
                    ) {
                        m.isAccessible = true
                        refreshMethod = m
                    }
                }
            }

            // 3. Discover switchColor implementors (fast path: tv.danmaku.bili.ui.theme.b, cm3.a; fallback: static field on ThemeUtils)
            val impls = LinkedHashSet<Class<*>>()
            XposedHelpers.findClassIfExists("tv.danmaku.bili.ui.theme.b", classLoader)?.let { impls += it }
            XposedHelpers.findClassIfExists("cm3.a", classLoader)?.let { impls += it }
            if (themeUtils != null) {
                runCatching {
                    for (f in themeUtils.declaredFields) {
                        if (!Modifier.isStatic(f.modifiers)) continue
                        if (f.type.isInterface) {
                            f.isAccessible = true
                            val inst = f.get(null)
                            if (inst != null) impls += inst.javaClass
                        }
                    }
                }
            }

            // 4. Resolve night mode detectors with signature fallback
            val nightHelper = resolveNightMethod(
                XposedHelpers.findClassIfExists("tv.danmaku.bili.ui.theme.a", classLoader),
                preferredName = "j"
            )
            val garbNight = resolveNightMethod(
                XposedHelpers.findClassIfExists("com.bilibili.lib.ui.garb.Garb", classLoader),
                preferredName = "isNightTheme"
            )

            val result = ThemeClassSet(
                themeUtilsClass = themeUtils,
                themeUtilsColorMethods = colorMethods,
                themeUtilsRefreshMethod = refreshMethod,
                switchColorImpls = impls.toList(),
                nightHelperMethod = nightHelper,
                garbIsNightMethod = garbNight
            )
            resolvedThemeSet = result
            val summary = "ThemeUtils=${themeUtils?.name ?: "none"}(${colorMethods.size}m), " +
                "impls=${impls.joinToString { it.name }}, " +
                "night=${nightHelper?.name ?: "none"}/${garbNight?.name ?: "none"}"
            HookDiagnostics.recordResolution(summary)
            XposedBridge.log("$TAG Resolved: $summary")
            return result
        }
    }

    /**
     * Fallback discovery when a future Bilibili update renames gp1.m:
     * inspects known un-obfuscated MagicaSakura / theme.b interfaces & enclosing classes.
     */
    private fun discoverThemeUtilsFallback(classLoader: ClassLoader): Class<*>? {
        return runCatching {
            val themeB = XposedHelpers.findClassIfExists("tv.danmaku.bili.ui.theme.b", classLoader)
            if (themeB != null) {
                for (iface in themeB.interfaces) {
                    val enclosing = iface.enclosingClass
                    if (enclosing != null && looksLikeThemeUtils(enclosing)) {
                        return@runCatching enclosing
                    }
                }
            }
            // Check canonical un-obfuscated MagicaSakura ThemeUtils class name
            val canonical = XposedHelpers.findClassIfExists("com.bilibili.magicasakura.utils.ThemeUtils", classLoader)
            if (canonical != null && looksLikeThemeUtils(canonical)) {
                return@runCatching canonical
            }
            null
        }.getOrNull()
    }

    private fun looksLikeThemeUtils(cls: Class<*>): Boolean {
        var colorIntCount = 0
        var cslCount = 0
        for (m in cls.declaredMethods) {
            if (!Modifier.isStatic(m.modifiers)) continue
            val p = m.parameterTypes
            if (p.size == 2 && p[0] == Context::class.java && p[1] == Int::class.javaPrimitiveType) {
                if (m.returnType == Int::class.javaPrimitiveType) colorIntCount++
                if (m.returnType == ColorStateList::class.java) cslCount++
            }
        }
        return colorIntCount >= 2 && cslCount >= 1
    }

    private fun resolveNightMethod(cls: Class<*>?, preferredName: String): Method? {
        if (cls == null) return null
        runCatching {
            return cls.getDeclaredMethod(preferredName, Context::class.java).apply { isAccessible = true }
        }
        // Signature fallback: first static (Context) -> Boolean method whose name hints at night/dark
        val candidates = cls.declaredMethods.filter { m ->
            Modifier.isStatic(m.modifiers) &&
                m.parameterTypes.size == 1 &&
                m.parameterTypes[0] == Context::class.java &&
                m.returnType == Boolean::class.javaPrimitiveType
        }
        val hinted = candidates.firstOrNull {
            it.name.contains("night", true) || it.name.contains("dark", true)
        }
        return (hinted ?: candidates.firstOrNull())?.apply { isAccessible = true }
    }
}
