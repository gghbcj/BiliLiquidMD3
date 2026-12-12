package io.github.bililiquidmd3.design

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import androidx.annotation.ColorInt
import io.github.bililiquidmd3.config.LiquidAccentMode
import io.github.bililiquidmd3.config.Md3ColorSource
import io.github.bililiquidmd3.config.ModuleSettings
import io.github.bililiquidmd3.config.UiStyleMode

/**
 * Unified semantic color scheme resolved strictly for the active exclusive UI mode:
 * - UiStyleMode.MATERIAL_DESIGN_3 -> Pure Google Material Design 3 tonal palette (Monet / Sakura / Ocean / Emerald).
 * - UiStyleMode.LIQUID_GLASS      -> Pure Apple iOS 26 neutral light/dark surfaces so Liquid Glass optics transmit cleanly.
 */
data class Md3ColorScheme(
    val isDark: Boolean,
    @ColorInt val primary: Int,
    @ColorInt val onPrimary: Int,
    @ColorInt val primaryContainer: Int,
    @ColorInt val onPrimaryContainer: Int,
    @ColorInt val secondary: Int,
    @ColorInt val onSecondary: Int,
    @ColorInt val secondaryContainer: Int,
    @ColorInt val onSecondaryContainer: Int,
    @ColorInt val tertiary: Int,
    @ColorInt val onTertiary: Int,
    @ColorInt val tertiaryContainer: Int,
    @ColorInt val onTertiaryContainer: Int,
    @ColorInt val surface: Int,
    @ColorInt val surfaceDim: Int,
    @ColorInt val surfaceBright: Int,
    @ColorInt val surfaceContainerLowest: Int,
    @ColorInt val surfaceContainerLow: Int,
    @ColorInt val surfaceContainer: Int,
    @ColorInt val surfaceContainerHigh: Int,
    @ColorInt val surfaceContainerHighest: Int,
    @ColorInt val onSurface: Int,
    @ColorInt val onSurfaceVariant: Int,
    @ColorInt val outline: Int,
    @ColorInt val outlineVariant: Int,
    @ColorInt val error: Int,
    @ColorInt val onError: Int,
    @ColorInt val errorContainer: Int,
    @ColorInt val onErrorContainer: Int,
    // Liquid Glass optical tokens (used exclusively in LIQUID_GLASS mode)
    @ColorInt val glassTint: Int,
    @ColorInt val glassRimColor: Int,
    @ColorInt val glassIndicatorFill: Int
) {
    companion object {
        fun fallback(isDark: Boolean): Md3ColorScheme = sakuraPalette(isDark)

        fun resolve(context: Context, settings: ModuleSettings, forceDark: Boolean? = null): Md3ColorScheme {
            val isDark = forceDark ?: ((context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES)
            val base = when (settings.styleMode) {
                UiStyleMode.MATERIAL_DESIGN_3 -> when (settings.md3ColorSource) {
                    Md3ColorSource.MONET -> resolveMonet(context, isDark) ?: sakuraPalette(isDark)
                    Md3ColorSource.SAKURA -> sakuraPalette(isDark)
                    Md3ColorSource.OCEAN -> oceanPalette(isDark)
                    Md3ColorSource.EMERALD -> emeraldPalette(isDark)
                }
                UiStyleMode.LIQUID_GLASS -> resolveAppleLiquidPalette(context, settings.liquidAccent, isDark)
            }
            return if (isDark && settings.amoledDark) {
                base.copy(
                    surface = 0xFF000000.toInt(),
                    surfaceDim = 0xFF000000.toInt(),
                    surfaceContainerLowest = 0xFF000000.toInt(),
                    surfaceContainerLow = 0xFF0D0D0F.toInt(),
                    surfaceContainer = 0xFF141416.toInt(),
                    surfaceContainerHigh = 0xFF1C1C1E.toInt(),
                    surfaceContainerHighest = 0xFF262629.toInt()
                )
            } else {
                base
            }
        }

        /**
         * Pure Apple iOS 26 Neutral Surface + Crisp Accent palette for Liquid Glass mode.
         * Keeps content canvas neutral (#F2F2F7 light / #000000..#1C1C1E dark) with zero Monet wash
         * so refracted video covers and glass rims stay crystal clear.
         */
        private fun resolveAppleLiquidPalette(
            context: Context,
            accentMode: LiquidAccentMode,
            isDark: Boolean
        ): Md3ColorScheme {
            val accentLight: Int
            val accentDark: Int
            when (accentMode) {
                LiquidAccentMode.APPLE_BLUE -> {
                    accentLight = 0xFF007AFF.toInt()
                    accentDark = 0xFF0A84FF.toInt()
                }
                LiquidAccentMode.BILI_PINK -> {
                    accentLight = 0xFFFF2D55.toInt()
                    accentDark = 0xFFFF375F.toInt()
                }
                LiquidAccentMode.SYSTEM_ACCENT -> {
                    val sysPair = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        runCatching {
                            context.resources.getColor(android.R.color.system_accent1_600, context.theme) to
                                context.resources.getColor(android.R.color.system_accent1_200, context.theme)
                        }.getOrNull()
                    } else null
                    accentLight = sysPair?.first ?: 0xFF007AFF.toInt()
                    accentDark = sysPair?.second ?: 0xFF0A84FF.toInt()
                }
            }

            return if (!isDark) {
                Md3ColorScheme(
                    isDark = false,
                    primary = accentLight,
                    onPrimary = 0xFFFFFFFF.toInt(),
                    primaryContainer = withAlpha(accentLight, 0.14f).let { blend(0xFFFFFFFF.toInt(), accentLight, 0.14f) },
                    onPrimaryContainer = accentLight,
                    secondary = 0xFF5856D6.toInt(),
                    onSecondary = 0xFFFFFFFF.toInt(),
                    secondaryContainer = 0xFFE5E5EA.toInt(),
                    onSecondaryContainer = 0xFF1C1C1E.toInt(),
                    tertiary = 0xFF34C759.toInt(),
                    onTertiary = 0xFFFFFFFF.toInt(),
                    tertiaryContainer = 0xFFDDF6E4.toInt(),
                    onTertiaryContainer = 0xFF0D4D1F.toInt(),
                    surface = 0xFFF2F2F7.toInt(),
                    surfaceDim = 0xFFE5E5EA.toInt(),
                    surfaceBright = 0xFFFFFFFF.toInt(),
                    surfaceContainerLowest = 0xFFFFFFFF.toInt(),
                    surfaceContainerLow = 0xFFFFFFFF.toInt(),
                    surfaceContainer = 0xFFF2F2F7.toInt(),
                    surfaceContainerHigh = 0xFFE9E9EE.toInt(),
                    surfaceContainerHighest = 0xFFE5E5EA.toInt(),
                    onSurface = 0xFF000000.toInt(),
                    onSurfaceVariant = 0xFF636366.toInt(),
                    outline = 0xFF8E8E93.toInt(),
                    outlineVariant = 0xFFD1D1D6.toInt(),
                    error = 0xFFFF3B30.toInt(),
                    onError = 0xFFFFFFFF.toInt(),
                    errorContainer = 0xFFFFE5E4.toInt(),
                    onErrorContainer = 0xFF7A0D07.toInt(),
                    glassTint = 0xFF1F1D29.toInt(),
                    glassRimColor = 0xFFFFFFFF.toInt(),
                    glassIndicatorFill = blend(0x24000000, withAlpha(accentLight, 0.22f), 0.55f)
                )
            } else {
                Md3ColorScheme(
                    isDark = true,
                    primary = accentDark,
                    onPrimary = 0xFFFFFFFF.toInt(),
                    primaryContainer = blend(0xFF1C1C1E.toInt(), accentDark, 0.24f),
                    onPrimaryContainer = accentDark,
                    secondary = 0xFF5E5CE6.toInt(),
                    onSecondary = 0xFFFFFFFF.toInt(),
                    secondaryContainer = 0xFF2C2C2E.toInt(),
                    onSecondaryContainer = 0xFFFFFFFF.toInt(),
                    tertiary = 0xFF30D158.toInt(),
                    onTertiary = 0xFF00210A.toInt(),
                    tertiaryContainer = 0xFF163820.toInt(),
                    onTertiaryContainer = 0xFF7EF09B.toInt(),
                    surface = 0xFF000000.toInt(),
                    surfaceDim = 0xFF000000.toInt(),
                    surfaceBright = 0xFF2C2C2E.toInt(),
                    surfaceContainerLowest = 0xFF0A0A0C.toInt(),
                    surfaceContainerLow = 0xFF1C1C1E.toInt(),
                    surfaceContainer = 0xFF1C1C1E.toInt(),
                    surfaceContainerHigh = 0xFF2C2C2E.toInt(),
                    surfaceContainerHighest = 0xFF3A3A3C.toInt(),
                    onSurface = 0xFFFFFFFF.toInt(),
                    onSurfaceVariant = 0xFFAEAEB2.toInt(),
                    outline = 0xFF8E8E93.toInt(),
                    outlineVariant = 0xFF38383A.toInt(),
                    error = 0xFFFF453A.toInt(),
                    onError = 0xFFFFFFFF.toInt(),
                    errorContainer = 0xFF4D100D.toInt(),
                    onErrorContainer = 0xFFFFB4AE.toInt(),
                    glassTint = 0xFF100F1C.toInt(),
                    glassRimColor = 0xFFFFFFFF.toInt(),
                    glassIndicatorFill = 0x34FFFFFF
                )
            }
        }

        private fun resolveMonet(context: Context, isDark: Boolean): Md3ColorScheme? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
            return try {
                val res = context.resources
                fun sys(id: Int) = res.getColor(id, context.theme)

                val a1_0 = sys(android.R.color.system_accent1_0)
                val a1_100 = sys(android.R.color.system_accent1_100)
                val a1_200 = sys(android.R.color.system_accent1_200)
                val a1_600 = sys(android.R.color.system_accent1_600)
                val a1_700 = sys(android.R.color.system_accent1_700)
                val a1_800 = sys(android.R.color.system_accent1_800)
                val a1_900 = sys(android.R.color.system_accent1_900)

                val a2_100 = sys(android.R.color.system_accent2_100)
                val a2_200 = sys(android.R.color.system_accent2_200)
                val a2_600 = sys(android.R.color.system_accent2_600)
                val a2_700 = sys(android.R.color.system_accent2_700)
                val a2_800 = sys(android.R.color.system_accent2_800)
                val a2_900 = sys(android.R.color.system_accent2_900)

                val a3_100 = sys(android.R.color.system_accent3_100)
                val a3_200 = sys(android.R.color.system_accent3_200)
                val a3_600 = sys(android.R.color.system_accent3_600)
                val a3_700 = sys(android.R.color.system_accent3_700)
                val a3_800 = sys(android.R.color.system_accent3_800)
                val a3_900 = sys(android.R.color.system_accent3_900)

                val n1_0 = sys(android.R.color.system_neutral1_0)
                val n1_10 = sys(android.R.color.system_neutral1_10)
                val n1_50 = sys(android.R.color.system_neutral1_50)
                val n1_100 = sys(android.R.color.system_neutral1_100)
                val n1_200 = sys(android.R.color.system_neutral1_200)
                val n1_700 = sys(android.R.color.system_neutral1_700)
                val n1_800 = sys(android.R.color.system_neutral1_800)
                val n1_900 = sys(android.R.color.system_neutral1_900)
                val n1_1000 = sys(android.R.color.system_neutral1_1000)

                val n2_200 = sys(android.R.color.system_neutral2_200)
                val n2_400 = sys(android.R.color.system_neutral2_400)
                val n2_500 = sys(android.R.color.system_neutral2_500)
                val n2_700 = sys(android.R.color.system_neutral2_700)

                if (!isDark) {
                    val surface = blend(n1_10, a1_100, 0.05f)
                    val sLow = blend(n1_50, a1_100, 0.07f)
                    val sCont = blend(n1_50, a1_200, 0.10f)
                    val sHigh = blend(n1_100, a1_200, 0.14f)
                    val sHighest = blend(n1_100, n1_200, 0.65f)
                    // Ensure MD3 NavigationBar secondaryContainer pill always has crisp contrast against surfaceContainer
                    val rawSecCont = a2_100
                    val secCont = if (colorDelta(rawSecCont, sCont) < 38) {
                        blend(sCont, a1_600, 0.22f)
                    } else {
                        rawSecCont
                    }
                    Md3ColorScheme(
                        isDark = false,
                        primary = a1_600,
                        onPrimary = a1_0,
                        primaryContainer = a1_100,
                        onPrimaryContainer = a1_900,
                        secondary = a2_600,
                        onSecondary = a1_0,
                        secondaryContainer = secCont,
                        onSecondaryContainer = a2_900,
                        tertiary = a3_600,
                        onTertiary = a1_0,
                        tertiaryContainer = a3_100,
                        onTertiaryContainer = a3_900,
                        surface = surface,
                        surfaceDim = n1_200,
                        surfaceBright = n1_10,
                        surfaceContainerLowest = n1_0,
                        surfaceContainerLow = sLow,
                        surfaceContainer = sCont,
                        surfaceContainerHigh = sHigh,
                        surfaceContainerHighest = sHighest,
                        onSurface = n1_900,
                        onSurfaceVariant = n2_700,
                        outline = n2_500,
                        outlineVariant = n2_200,
                        error = 0xFFBA1A1A.toInt(),
                        onError = 0xFFFFFFFF.toInt(),
                        errorContainer = 0xFFFFDAD6.toInt(),
                        onErrorContainer = 0xFF410002.toInt(),
                        glassTint = 0xFF1F1D29.toInt(),
                        glassRimColor = 0xFFFFFFFF.toInt(),
                        glassIndicatorFill = secCont
                    )
                } else {
                    val sLowest = blend(n1_1000, n1_900, 0.32f)
                    val surface = blend(n1_900, n1_1000, 0.48f)
                    val sLow = blend(n1_900, n1_800, 0.22f)
                    val sCont = blend(n1_900, n1_800, 0.45f)
                    val sHigh = blend(n1_800, n1_700, 0.24f)
                    val sHighest = blend(n1_800, n1_700, 0.56f)
                    Md3ColorScheme(
                        isDark = true,
                        primary = a1_200,
                        onPrimary = a1_800,
                        primaryContainer = a1_700,
                        onPrimaryContainer = a1_100,
                        secondary = a2_200,
                        onSecondary = a2_800,
                        secondaryContainer = a2_700,
                        onSecondaryContainer = a2_100,
                        tertiary = a3_200,
                        onTertiary = a3_800,
                        tertiaryContainer = a3_700,
                        onTertiaryContainer = a3_100,
                        surface = surface,
                        surfaceDim = sLowest,
                        surfaceBright = sHighest,
                        surfaceContainerLowest = sLowest,
                        surfaceContainerLow = sLow,
                        surfaceContainer = sCont,
                        surfaceContainerHigh = sHigh,
                        surfaceContainerHighest = sHighest,
                        onSurface = n1_100,
                        onSurfaceVariant = n2_200,
                        outline = n2_400,
                        outlineVariant = n2_700,
                        error = 0xFFFFB4AB.toInt(),
                        onError = 0xFF690005.toInt(),
                        errorContainer = 0xFF93000A.toInt(),
                        onErrorContainer = 0xFFFFDAD6.toInt(),
                        glassTint = 0xFF100F1C.toInt(),
                        glassRimColor = 0xFFFFFFFF.toInt(),
                        glassIndicatorFill = a2_700
                    )
                }
            } catch (_: Throwable) {
                null
            }
        }

        private fun sakuraPalette(isDark: Boolean): Md3ColorScheme {
            return if (!isDark) {
                Md3ColorScheme(
                    isDark = false,
                    primary = 0xFFAD2C5C.toInt(),
                    onPrimary = 0xFFFFFFFF.toInt(),
                    primaryContainer = 0xFFFFD9E2.toInt(),
                    onPrimaryContainer = 0xFF3E001C.toInt(),
                    secondary = 0xFF74565F.toInt(),
                    onSecondary = 0xFFFFFFFF.toInt(),
                    secondaryContainer = 0xFFFFD9E2.toInt(),
                    onSecondaryContainer = 0xFF2B151C.toInt(),
                    tertiary = 0xFF006494.toInt(),
                    onTertiary = 0xFFFFFFFF.toInt(),
                    tertiaryContainer = 0xFFCBE6FF.toInt(),
                    onTertiaryContainer = 0xFF001E30.toInt(),
                    surface = 0xFFFFF8F8.toInt(),
                    surfaceDim = 0xFFE5D6D9.toInt(),
                    surfaceBright = 0xFFFFF8F8.toInt(),
                    surfaceContainerLowest = 0xFFFFFFFF.toInt(),
                    surfaceContainerLow = 0xFFFFF0F2.toInt(),
                    surfaceContainer = 0xFFF9EAEF.toInt(),
                    surfaceContainerHigh = 0xFFF3E4E9.toInt(),
                    surfaceContainerHighest = 0xFFEDDFE4.toInt(),
                    onSurface = 0xFF22191C.toInt(),
                    onSurfaceVariant = 0xFF524347.toInt(),
                    outline = 0xFF847377.toInt(),
                    outlineVariant = 0xFFD6C2C6.toInt(),
                    error = 0xFFBA1A1A.toInt(),
                    onError = 0xFFFFFFFF.toInt(),
                    errorContainer = 0xFFFFDAD6.toInt(),
                    onErrorContainer = 0xFF410002.toInt(),
                    glassTint = 0xFF261C24.toInt(),
                    glassRimColor = 0xFFFFFFFF.toInt(),
                    glassIndicatorFill = 0xFFFFD9E2.toInt()
                )
            } else {
                Md3ColorScheme(
                    isDark = true,
                    primary = 0xFFFFB0C8.toInt(),
                    onPrimary = 0xFF65002D.toInt(),
                    primaryContainer = 0xFF8C1445.toInt(),
                    onPrimaryContainer = 0xFFFFD9E2.toInt(),
                    secondary = 0xFFE3BDC6.toInt(),
                    onSecondary = 0xFF422931.toInt(),
                    secondaryContainer = 0xFF5B3F47.toInt(),
                    onSecondaryContainer = 0xFFFFD9E2.toInt(),
                    tertiary = 0xFF8FCDFF.toInt(),
                    onTertiary = 0xFF00344F.toInt(),
                    tertiaryContainer = 0xFF004B70.toInt(),
                    onTertiaryContainer = 0xFFCBE6FF.toInt(),
                    surface = 0xFF161113.toInt(),
                    surfaceDim = 0xFF100C0E.toInt(),
                    surfaceBright = 0xFF3E3639.toInt(),
                    surfaceContainerLowest = 0xFF100C0E.toInt(),
                    surfaceContainerLow = 0xFF1F191C.toInt(),
                    surfaceContainer = 0xFF241D20.toInt(),
                    surfaceContainerHigh = 0xFF2E272A.toInt(),
                    surfaceContainerHighest = 0xFF3A3235.toInt(),
                    onSurface = 0xFFEFDFE3.toInt(),
                    onSurfaceVariant = 0xFFD6C2C6.toInt(),
                    outline = 0xFF9F8C91.toInt(),
                    outlineVariant = 0xFF524347.toInt(),
                    error = 0xFFFFB4AB.toInt(),
                    onError = 0xFF690005.toInt(),
                    errorContainer = 0xFF93000A.toInt(),
                    onErrorContainer = 0xFFFFDAD6.toInt(),
                    glassTint = 0xFF19121B.toInt(),
                    glassRimColor = 0xFFFFFFFF.toInt(),
                    glassIndicatorFill = 0xFF5B3F47.toInt()
                )
            }
        }

        private fun oceanPalette(isDark: Boolean): Md3ColorScheme {
            return if (!isDark) {
                Md3ColorScheme(
                    isDark = false,
                    primary = 0xFF0061A4.toInt(),
                    onPrimary = 0xFFFFFFFF.toInt(),
                    primaryContainer = 0xFFD1E4FF.toInt(),
                    onPrimaryContainer = 0xFF001D36.toInt(),
                    secondary = 0xFF535F70.toInt(),
                    onSecondary = 0xFFFFFFFF.toInt(),
                    secondaryContainer = 0xFFD7E3F7.toInt(),
                    onSecondaryContainer = 0xFF101C2B.toInt(),
                    tertiary = 0xFF6B5778.toInt(),
                    onTertiary = 0xFFFFFFFF.toInt(),
                    tertiaryContainer = 0xFFF2DAFF.toInt(),
                    onTertiaryContainer = 0xFF251431.toInt(),
                    surface = 0xFFF8F9FF.toInt(),
                    surfaceDim = 0xFFD8DAE0.toInt(),
                    surfaceBright = 0xFFF8F9FF.toInt(),
                    surfaceContainerLowest = 0xFFFFFFFF.toInt(),
                    surfaceContainerLow = 0xFFF2F3FA.toInt(),
                    surfaceContainer = 0xFFECEEF4.toInt(),
                    surfaceContainerHigh = 0xFFE6E8EE.toInt(),
                    surfaceContainerHighest = 0xFFE0E2E8.toInt(),
                    onSurface = 0xFF191C20.toInt(),
                    onSurfaceVariant = 0xFF43474E.toInt(),
                    outline = 0xFF73777F.toInt(),
                    outlineVariant = 0xFFC3C7CF.toInt(),
                    error = 0xFFBA1A1A.toInt(),
                    onError = 0xFFFFFFFF.toInt(),
                    errorContainer = 0xFFFFDAD6.toInt(),
                    onErrorContainer = 0xFF410002.toInt(),
                    glassTint = 0xFF1A2232.toInt(),
                    glassRimColor = 0xFFFFFFFF.toInt(),
                    glassIndicatorFill = 0xFFD7E3F7.toInt()
                )
            } else {
                Md3ColorScheme(
                    isDark = true,
                    primary = 0xFF9ECAFF.toInt(),
                    onPrimary = 0xFF003258.toInt(),
                    primaryContainer = 0xFF00497D.toInt(),
                    onPrimaryContainer = 0xFFD1E4FF.toInt(),
                    secondary = 0xFFBBC7DB.toInt(),
                    onSecondary = 0xFF253140.toInt(),
                    secondaryContainer = 0xFF3B4858.toInt(),
                    onSecondaryContainer = 0xFFD7E3F7.toInt(),
                    tertiary = 0xFFD6BEE4.toInt(),
                    onTertiary = 0xFF3B2948.toInt(),
                    tertiaryContainer = 0xFF523F5F.toInt(),
                    onTertiaryContainer = 0xFFF2DAFF.toInt(),
                    surface = 0xFF101318.toInt(),
                    surfaceDim = 0xFF0B0E12.toInt(),
                    surfaceBright = 0xFF36393F.toInt(),
                    surfaceContainerLowest = 0xFF0B0E12.toInt(),
                    surfaceContainerLow = 0xFF191C20.toInt(),
                    surfaceContainer = 0xFF1D2025.toInt(),
                    surfaceContainerHigh = 0xFF272A2F.toInt(),
                    surfaceContainerHighest = 0xFF32353A.toInt(),
                    onSurface = 0xFFE1E2E8.toInt(),
                    onSurfaceVariant = 0xFFC3C7CF.toInt(),
                    outline = 0xFF8D9199.toInt(),
                    outlineVariant = 0xFF43474E.toInt(),
                    error = 0xFFFFB4AB.toInt(),
                    onError = 0xFF690005.toInt(),
                    errorContainer = 0xFF93000A.toInt(),
                    onErrorContainer = 0xFFFFDAD6.toInt(),
                    glassTint = 0xFF0E1420.toInt(),
                    glassRimColor = 0xFFFFFFFF.toInt(),
                    glassIndicatorFill = 0xFF3B4858.toInt()
                )
            }
        }

        private fun emeraldPalette(isDark: Boolean): Md3ColorScheme {
            return if (!isDark) {
                Md3ColorScheme(
                    isDark = false,
                    primary = 0xFF006B5A.toInt(),
                    onPrimary = 0xFFFFFFFF.toInt(),
                    primaryContainer = 0xFF7AF8DC.toInt(),
                    onPrimaryContainer = 0xFF00201A.toInt(),
                    secondary = 0xFF4A635D.toInt(),
                    onSecondary = 0xFFFFFFFF.toInt(),
                    secondaryContainer = 0xFFCDE8E0.toInt(),
                    onSecondaryContainer = 0xFF06201B.toInt(),
                    tertiary = 0xFF446179.toInt(),
                    onTertiary = 0xFFFFFFFF.toInt(),
                    tertiaryContainer = 0xFFCAE6FF.toInt(),
                    onTertiaryContainer = 0xFF001E30.toInt(),
                    surface = 0xFFF5FBF7.toInt(),
                    surfaceDim = 0xFFD5DBD8.toInt(),
                    surfaceBright = 0xFFF5FBF7.toInt(),
                    surfaceContainerLowest = 0xFFFFFFFF.toInt(),
                    surfaceContainerLow = 0xFFEFF5F1.toInt(),
                    surfaceContainer = 0xFFE9EFEB.toInt(),
                    surfaceContainerHigh = 0xFFE3EAE6.toInt(),
                    surfaceContainerHighest = 0xFFDEE4E0.toInt(),
                    onSurface = 0xFF171D1B.toInt(),
                    onSurfaceVariant = 0xFF3F4946.toInt(),
                    outline = 0xFF6F7976.toInt(),
                    outlineVariant = 0xFFBEC9C5.toInt(),
                    error = 0xFFBA1A1A.toInt(),
                    onError = 0xFFFFFFFF.toInt(),
                    errorContainer = 0xFFFFDAD6.toInt(),
                    onErrorContainer = 0xFF410002.toInt(),
                    glassTint = 0xFF142420.toInt(),
                    glassRimColor = 0xFFFFFFFF.toInt(),
                    glassIndicatorFill = 0xFFCDE8E0.toInt()
                )
            } else {
                Md3ColorScheme(
                    isDark = true,
                    primary = 0xFF5ADBC0.toInt(),
                    onPrimary = 0xFF00382E.toInt(),
                    primaryContainer = 0xFF005143.toInt(),
                    onPrimaryContainer = 0xFF7AF8DC.toInt(),
                    secondary = 0xFFB1CCC4.toInt(),
                    onSecondary = 0xFF1D352F.toInt(),
                    secondaryContainer = 0xFF334B45.toInt(),
                    onSecondaryContainer = 0xFFCDE8E0.toInt(),
                    tertiary = 0xFFACC9E5.toInt(),
                    onTertiary = 0xFF133349.toInt(),
                    tertiaryContainer = 0xFF2C4A60.toInt(),
                    onTertiaryContainer = 0xFFCAE6FF.toInt(),
                    surface = 0xFF0E1513.toInt(),
                    surfaceDim = 0xFF090F0E.toInt(),
                    surfaceBright = 0xFF343B38.toInt(),
                    surfaceContainerLowest = 0xFF090F0E.toInt(),
                    surfaceContainerLow = 0xFF171D1B.toInt(),
                    surfaceContainer = 0xFF1B211F.toInt(),
                    surfaceContainerHigh = 0xFF252B29.toInt(),
                    surfaceContainerHighest = 0xFF303634.toInt(),
                    onSurface = 0xFFDEE4E0.toInt(),
                    onSurfaceVariant = 0xFFBEC9C5.toInt(),
                    outline = 0xFF89938F.toInt(),
                    outlineVariant = 0xFF3F4946.toInt(),
                    error = 0xFFFFB4AB.toInt(),
                    onError = 0xFF690005.toInt(),
                    errorContainer = 0xFF93000A.toInt(),
                    onErrorContainer = 0xFFFFDAD6.toInt(),
                    glassTint = 0xFF0D1A18.toInt(),
                    glassRimColor = 0xFFFFFFFF.toInt(),
                    glassIndicatorFill = 0xFF334B45.toInt()
                )
            }
        }

        @ColorInt
        fun blend(@ColorInt c1: Int, @ColorInt c2: Int, ratio: Float): Int {
            val t = ratio.coerceIn(0f, 1f)
            val inv = 1f - t
            val a = (Color.alpha(c1) * inv + Color.alpha(c2) * t).toInt()
            val r = (Color.red(c1) * inv + Color.red(c2) * t).toInt()
            val g = (Color.green(c1) * inv + Color.green(c2) * t).toInt()
            val b = (Color.blue(c1) * inv + Color.blue(c2) * t).toInt()
            return Color.argb(a, r, g, b)
        }

        @ColorInt
        fun withAlpha(@ColorInt color: Int, alphaFraction: Float): Int {
            val a = (alphaFraction.coerceIn(0f, 1f) * 255f).toInt()
            return (color and 0x00FFFFFF) or (a shl 24)
        }

        private fun colorDelta(@ColorInt c1: Int, @ColorInt c2: Int): Int {
            val dr = kotlin.math.abs(Color.red(c1) - Color.red(c2))
            val dg = kotlin.math.abs(Color.green(c1) - Color.green(c2))
            val db = kotlin.math.abs(Color.blue(c1) - Color.blue(c2))
            return dr + dg + db
        }
    }
}
