package io.github.bililiquidmd3.design

import android.graphics.Color
import android.graphics.RuntimeShader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * Optical Liquid Glass AGSL RuntimeShader (Android 13+ / API 33+).
 *
 * Implements physical refraction rather than flat blur:
 * 1. Exact rounded-rect SDF (sdRoundedBox) matching capsule/panel geometry.
 * 2. Flat interior optical pane + curved 18% bezel shoulder refracting along analytic SDF normals.
 * 3. Subtle RGB chromatic dispersion (1.00 / 0.92 / 0.84 channel ratio) along the curved bezel.
 * 4. Highlight-weighted dim wash: out = c + d * c * (tint - c), keeping true black fixed at 0
 *    while compressing harsh highlights, paired with 1.18x chroma retention so glass transmits color.
 * 5. Unblurred, light-weighted specular rim (top 1.0 -> mid 0.38 -> bottom 0.20) + inward top sheen
 *    + touch/active-tab reactive specular pointer flare.
 */
object LiquidGlassShader {

    const val AGSL_SOURCE: String = """
        uniform shader uBackdrop;
        uniform float2 uSize;
        uniform float uCornerRadius;
        uniform float uRefraction;
        uniform float uDimStrength;
        uniform float uRimIntensity;
        uniform float uIsDark;
        uniform float3 uGlassTint;
        uniform float3 uSurfaceTint;
        uniform float2 uPointerPos;
        uniform float uPointerBoost;

        float sdRoundedBox(float2 p, float2 b, float r) {
            float2 q = abs(p) - b + float2(r);
            return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
        }

        float2 sdNormal(float2 p, float2 b, float r) {
            float eps = 1.25;
            float dx = sdRoundedBox(p + float2(eps, 0.0), b, r) - sdRoundedBox(p - float2(eps, 0.0), b, r);
            float dy = sdRoundedBox(p + float2(0.0, eps), b, r) - sdRoundedBox(p - float2(0.0, eps), b, r);
            float len = max(length(float2(dx, dy)), 0.0001);
            return float2(dx, dy) / len;
        }

        float3 saturateColor(float3 c, float amount) {
            float luma = dot(c, float3(0.2126, 0.7152, 0.0722));
            return clamp(mix(float3(luma), c, amount), 0.0, 1.0);
        }

        half4 main(float2 fragCoord) {
            float2 halfSize = max(uSize * 0.5, float2(1.0));
            float r = min(uCornerRadius, min(halfSize.x, halfSize.y));
            float2 p = fragCoord - halfSize;

            float dist = sdRoundedBox(p, halfSize, r);
            // Smooth 1px anti-aliased outer capsule alpha
            float shapeAlpha = clamp(0.5 - dist, 0.0, 1.0);
            if (shapeAlpha <= 0.001) {
                return half4(0.0);
            }

            // Distance inward from border (0 at edge, positive inside)
            float inset = max(-dist, 0.0);
            float minDim = min(uSize.x, uSize.y);
            // 26% curved optical bezel shoulder; interior beyond this remains a clean crystal pane
            float shoulder = clamp(minDim * 0.28, 14.0, 32.0);
            float edgeFactor = clamp(1.0 - inset / shoulder, 0.0, 1.0);
            // Convex bezel lens profile (cubic ramp near the curved lip)
            float bendProfile = edgeFactor * edgeFactor * (3.0 - 2.0 * edgeFactor);

            float2 n = sdNormal(p, halfSize, r);
            float pullPx = uRefraction * bendProfile * clamp(minDim * 0.24, 12.0, 28.0);

            // Optical RGB chromatic dispersion along the curved bezel (1.00 / 0.89 / 0.78)
            float2 uvR = clamp(fragCoord - n * (pullPx * 1.00), float2(0.5), uSize - float2(0.5));
            float2 uvG = clamp(fragCoord - n * (pullPx * 0.89), float2(0.5), uSize - float2(0.5));
            float2 uvB = clamp(fragCoord - n * (pullPx * 0.78), float2(0.5), uSize - float2(0.5));

            half4 sR = uBackdrop.eval(uvR);
            half4 sG = uBackdrop.eval(uvG);
            half4 sB = uBackdrop.eval(uvB);
            float3 col = float3(sR.r, sG.g, sB.b);

            // Boost chroma retention so transmitted thumbnails stay vivid & glassy, never muddy or white-washed
            col = saturateColor(col, mix(1.38, 1.28, uIsDark));

            // Highlight-weighted dim wash: out = c + d * c * (tint - c)
            // In light mode this gently pulls blown-out #FFFFFF down to cool crystal slate while keeping colors rich
            float d = clamp(uDimStrength, 0.0, 0.42);
            col = col + d * col * (uGlassTint - col);

            // ZERO milky white veil in light mode (prevents blown-out solid white pill!); subtle obsidian veil in dark
            float bodyVeil = mix(0.0, 0.08, uIsDark);
            col = mix(col, uSurfaceTint, bodyVeil);

            // Unblurred sharp specular rim (2.0..2.6px), confined tightly to the outer curved lip
            float rimWidth = mix(2.4, 2.2, uIsDark);
            float rimBand = smoothstep(rimWidth + 0.5, 0.25, inset);

            float ny = clamp(fragCoord.y / max(uSize.y, 1.0), 0.0, 1.0);
            float verticalWeight = (ny < 0.52)
                ? mix(1.0, 0.36, ny / 0.52)
                : mix(0.36, 0.18, (ny - 0.52) / 0.48);

            // Tight bezel specular kick strictly at curved edge (pow 4.5 keeps center crystal clear!)
            float fresnel = pow(edgeFactor, 4.5) * mix(0.14, 0.20, uIsDark);

            // Dynamic pointer / active-tab flare focused on nearest edge
            float pDist = length(fragCoord - uPointerPos);
            float pRadius = max(uSize.x * 0.30, 60.0);
            float pointerFlare = exp(-(pDist * pDist) / (2.0 * pRadius * pRadius)) * uPointerBoost;

            // Very restrained top-lip sheen (never washes out center thumbnails in light mode)
            float2 topCenter = float2(uSize.x * 0.5, 0.0);
            float2 sheenDelta = (fragCoord - topCenter) / float2(max(uSize.x * 0.55, 1.0), max(uSize.y * 0.30, 1.0));
            float topSheen = clamp(1.0 - dot(sheenDelta, sheenDelta), 0.0, 1.0);
            topSheen = topSheen * topSheen * mix(0.05, 0.10, uIsDark);

            float rimBase = mix(0.62, 0.48, uIsDark) * uRimIntensity;
            float rimAlpha = clamp(rimBand * (rimBase * verticalWeight + pointerFlare * 0.50 * uRimIntensity), 0.0, 0.90);

            float3 rimLight = float3(1.0, 1.0, 1.0);
            col = col + rimLight * (rimAlpha + fresnel * uRimIntensity + topSheen);
            // Crisp glass contour shadow along outer edge so light-on-light pill always pops cleanly
            float outerHairline = smoothstep(2.0, 0.0, inset) * mix(0.16, 0.22, uIsDark) * mix(0.5, 1.0, ny);
            col = clamp(col - float3(outerHairline), 0.0, 1.0);

            return half4(half3(col), half(shapeAlpha));
        }
    """

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun create(): RuntimeShader = RuntimeShader(AGSL_SOURCE)

    /**
     * Crash-proof multi-layer optical glass capsule Drawable for the top Liquid Glass search bar.
     * Uses pure hardware-accelerated LayerDrawable + GradientDrawable (ZERO Paint.setShader(RuntimeShader)
     * in View.background so hot MD3<->LG switching NEVER triggers HWUI/Skia crashes on any OEM ROM!).
     */
    fun createSearchCapsuleDrawable(
        cornerRadiusPx: Float,
        rimIntensity: Float,
        isDark: Boolean,
        accentColor: Int,
        density: Float
    ): Drawable {
        val rimScale = rimIntensity.coerceIn(0.4f, 1.3f)
        // Layer 0: Outer subtle contour rim for crisp light-on-light contrast
        val outerContour = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            setColor(
                if (isDark) Color.argb(46, 0, 0, 0)
                else Color.argb(26, 15, 23, 42)
            )
        }
        // Layer 1: Optical vertical glass depth gradient body
        val glassBody = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (isDark) {
                intArrayOf(
                    Color.argb(182, 56, 58, 64),
                    Color.argb(166, 36, 38, 42)
                )
            } else {
                intArrayOf(
                    Color.argb(232, 255, 255, 255),
                    Color.argb(208, 236, 240, 248)
                )
            }
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
            setStroke(
                (1.25f * density).toInt().coerceAtLeast(1),
                Md3ColorScheme.withAlpha(
                    Color.WHITE,
                    (if (isDark) 0.28f else 0.92f) * rimScale.coerceAtMost(1f)
                )
            )
        }
        // Layer 2: Subtle top-lip specular sheen tinted very lightly with accent
        val topSheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                Md3ColorScheme.withAlpha(Color.WHITE, (if (isDark) 0.14f else 0.42f) * rimScale.coerceAtMost(1f)),
                Md3ColorScheme.withAlpha(accentColor, if (isDark) 0.04f else 0.03f),
                Color.TRANSPARENT
            )
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = cornerRadiusPx
        }
        val insetPx = (0.75f * density).toInt().coerceAtLeast(1)
        return LayerDrawable(arrayOf(outerContour, glassBody, topSheen)).apply {
            setLayerInset(1, insetPx, insetPx, insetPx, insetPx)
            setLayerInset(2, insetPx * 2, insetPx * 2, insetPx * 2, insetPx * 2)
        }
    }
}
