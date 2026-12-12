package io.github.bililiquidmd3.design

import android.graphics.Color
import android.graphics.RuntimeShader
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * v2.6.0 Optical Liquid Glass AGSL RuntimeShaders (Android 13+ / API 33+):
 *
 * 1. `AGSL_SOURCE` — Outer Floating Glass Capsule Bar:
 *    - Clean, luminous iOS 26 / Coolapk frosted glass body with gentle edge refraction.
 *    - Gyroscope / gravity-reactive specular rim (`uTiltOffset`) that flows across the capsule edge as you tilt.
 *    - Content-tinted caustics: specular rim absorbs ~24% of the saturated backdrop hue so scrolling thumbnails
 *      cast live iridescent highlights along the glass rim.
 *
 * 2. `LENS_AGSL_SOURCE` — Floating Magnifying Water-Drop Lens Overlay (iOS 26 / Coolapk signature):
 *    - Renders ABOVE the tab icons, refracting BOTH the blurred backdrop and accent-colored tab icons/labels.
 *    - True convex interior magnification (1.03x at rest -> 1.09x while dragging).
 *    - Steep curved bezel lip with unmistakable RGB prism chromatic dispersion (`1.16 / 1.00 / 0.82`).
 *    - Concentric radial caustic ripple wave on tap / snap (`uRippleProgress`).
 *    - Razor-sharp double specular rim + subtle inner reflection band + gyro light rotation.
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
            float shapeAlpha = clamp(0.5 - dist, 0.0, 1.0);
            if (shapeAlpha <= 0.001) {
                return half4(0.0);
            }

            float inset = max(-dist, 0.0);
            float minDim = min(uSize.x, uSize.y);
            // Sculpted iOS 26 crystal bevel shoulder (28% curved edge, clean transparent center)
            float shoulder = clamp(minDim * 0.28, 14.0, 30.0);
            float edgeFactor = clamp(1.0 - inset / shoulder, 0.0, 1.0);
            float bendProfile = edgeFactor * edgeFactor * (3.0 - 2.0 * edgeFactor);

            float2 n = sdNormal(p, halfSize, r);
            float pullPx = uRefraction * bendProfile * clamp(minDim * 0.24, 12.0, 26.0);

            // Refined resting RGB prism dispersion along the curved lip (visible even without pressing!)
            float2 uvR = clamp(fragCoord - n * (pullPx * 1.08), float2(0.5), uSize - float2(0.5));
            float2 uvG = clamp(fragCoord - n * (pullPx * 0.96), float2(0.5), uSize - float2(0.5));
            float2 uvB = clamp(fragCoord - n * (pullPx * 0.84), float2(0.5), uSize - float2(0.5));

            half4 sR = uBackdrop.eval(uvR);
            half4 sG = uBackdrop.eval(uvG);
            half4 sB = uBackdrop.eval(uvB);
            float3 col = float3(sR.r, sG.g, sB.b);

            // Vivid chroma retention so underlying video thumbnails gleam through crystal glass
            col = saturateColor(col, mix(1.34, 1.28, uIsDark));

            // Highlight-weighted cool crystal wash (keeps white cards crisp without milky fog)
            float d = clamp(uDimStrength, 0.0, 0.36);
            col = col + d * col * (uGlassTint - col);

            // Crystal-clear balanced veil (0.18 light / 0.10 dark — never flat white frost!)
            float bodyVeil = mix(0.18, 0.10, uIsDark);
            col = mix(col, uSurfaceTint, bodyVeil);

            // Sandwich thick-glass specular optics: dual-arc studio light + inner caustic band
            float2 lightDir = normalize(float2(-0.34, -0.94));
            float ndlTop = clamp(dot(-n, lightDir) * 0.5 + 0.5, 0.0, 1.0);
            float ndlBot = clamp(dot(n, lightDir) * 0.5 + 0.5, 0.0, 1.0);
            float dualArc = max(pow(ndlTop, 1.75), pow(ndlBot, 2.7) * 0.68);

            float rimWidth = mix(2.2, 2.0, uIsDark);
            float rimBand = smoothstep(rimWidth + 0.5, 0.22, inset);
            // Secondary inner reflection band (3.5..7.5px inward) gives unmistakable glass thickness!
            float innerBand = smoothstep(8.0, 3.8, inset) * smoothstep(1.2, 3.8, inset) * mix(0.24, 0.20, uIsDark);

            float pDist = length(fragCoord - uPointerPos);
            float pRadius = max(uSize.x * 0.26, 56.0);
            float pointerFlare = exp(-(pDist * pDist) / (2.0 * pRadius * pRadius)) * uPointerBoost;

            // Delicate top-lip crystal dome sheen
            float2 topCenter = float2(uSize.x * 0.5, 0.0);
            float2 sheenDelta = (fragCoord - topCenter) / float2(max(uSize.x * 0.56, 1.0), max(uSize.y * 0.32, 1.0));
            float topSheen = clamp(1.0 - dot(sheenDelta, sheenDelta), 0.0, 1.0);
            topSheen = topSheen * topSheen * mix(0.10, 0.12, uIsDark) * uRimIntensity;

            // Content-tinted caustics: rim absorbs subtle vibrant hue from underlying thumbnails
            float3 causticHue = saturateColor(col, 1.9);
            float3 rimLight = mix(float3(1.0), clamp(causticHue * 1.18 + float3(0.22), 0.0, 1.0), 0.28);

            float fresnel = pow(edgeFactor, 3.8) * mix(0.18, 0.22, uIsDark);
            float rimBase = mix(0.88, 0.58, uIsDark) * uRimIntensity;
            float rimAlpha = clamp(rimBand * (rimBase * dualArc + pointerFlare * 0.45 * uRimIntensity), 0.0, 0.96);

            col = col + float3(1.0) * (rimAlpha + topSheen) + rimLight * ((innerBand * dualArc + fresnel) * uRimIntensity);

            // Crisp hairline contour shadow at bottom edge for light-on-light legibility
            float ny = clamp(fragCoord.y / max(uSize.y, 1.0), 0.0, 1.0);
            float outerHairline = smoothstep(1.8, 0.0, inset) * mix(0.16, 0.22, uIsDark) * mix(0.40, 1.0, ny);
            col = clamp(col - float3(outerHairline), 0.0, 1.0);

            return half4(half3(col), half(shapeAlpha));
        }
    """

    /**
     * iOS 26 / Coolapk Floating Magnifying Water-Drop Lens AGSL Shader:
     * Renders on top of the TabHost container so the sliding droplet physically magnifies,
     * curves, and chromatically disperses both the scrolling feed AND the tab icons/labels underneath!
     */
    const val LENS_AGSL_SOURCE: String = """
        uniform shader uLensContent;
        uniform float2 uSize;
        uniform float uCornerRadius;
        uniform float uMagnify;
        uniform float uDispersion;
        uniform float uRimIntensity;
        uniform float uIsDark;
        uniform float uRippleProgress;
        uniform float2 uRippleCenter;
        uniform float uLensAlpha;

        float sdRoundedBox(float2 p, float2 b, float r) {
            float2 q = abs(p) - b + float2(r);
            return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - r;
        }

        float2 sdNormal(float2 p, float2 b, float r) {
            float eps = 1.2;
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
            // Smooth 1.25px anti-aliased water-drop edge
            float shapeAlpha = clamp(0.65 - dist, 0.0, 1.0);
            if (shapeAlpha <= 0.001) {
                return half4(0.0);
            }

            float inset = max(-dist, 0.0);
            float minDim = min(uSize.x, uSize.y);
            // Thick 3D convex water-drop bevel (34% of droplet height)
            float shoulder = clamp(minDim * 0.34, 16.0, 34.0);
            float edgeFactor = clamp(1.0 - inset / shoulder, 0.0, 1.0);

            // Steep optical meniscus curve right at the droplet lip
            float bendProfile = pow(edgeFactor, 2.15);
            float2 n = sdNormal(p, halfSize, r);

            // 1. Interior convex water-drop magnification (center magnifies icons & labels cleanly!)
            float magScale = 1.0 + uMagnify * (1.0 - edgeFactor * 0.30);
            float2 baseUv = halfSize + p / magScale;

            // 2. Concentric caustic ripple wave on tap / snap
            float rippleKick = 0.0;
            if (uRippleProgress > 0.001 && uRippleProgress < 0.999) {
                float rDist = length(fragCoord - uRippleCenter);
                float maxR = max(uSize.x, uSize.y) * 0.65;
                float waveR = uRippleProgress * maxR;
                float band = exp(-pow((rDist - waveR) / max(minDim * 0.14, 8.0), 2.0));
                float fade = (1.0 - uRippleProgress) * (1.0 - uRippleProgress);
                rippleKick = band * fade;
                float2 rDir = (rDist > 0.5) ? (fragCoord - uRippleCenter) / rDist : float2(0.0);
                baseUv = baseUv - rDir * (rippleKick * 4.5);
            }

            // 3. Steep bezel refraction + unmistakable Coolapk / iOS 26 RGB prism chromatic dispersion
            float pullPx = (8.0 + 22.0 * uDispersion) * bendProfile;
            float2 uvR = clamp(baseUv - n * (pullPx * 1.22), float2(0.5), uSize - float2(0.5));
            float2 uvG = clamp(baseUv - n * (pullPx * 1.00), float2(0.5), uSize - float2(0.5));
            float2 uvB = clamp(baseUv - n * (pullPx * 0.78), float2(0.5), uSize - float2(0.5));

            half4 sR = uLensContent.eval(uvR);
            half4 sG = uLensContent.eval(uvG);
            half4 sB = uLensContent.eval(uvB);
            float3 col = float3(sR.r, sG.g, sB.b);

            // Boost chroma along the curved bevel so background thumbnail edges produce vivid rainbow caustics
            float chromaBoost = mix(1.14, 1.48, edgeFactor * uDispersion);
            col = saturateColor(col, chromaBoost);

            // Subtle crystal dome sheen inside droplet (never milky!)
            float2 topCenter = float2(uSize.x * 0.5, uSize.y * 0.12);
            float2 domeDelta = (fragCoord - topCenter) / float2(max(uSize.x * 0.52, 1.0), max(uSize.y * 0.34, 1.0));
            float domeSheen = clamp(1.0 - dot(domeDelta, domeDelta), 0.0, 1.0);
            domeSheen = domeSheen * domeSheen * mix(0.10, 0.14, uIsDark) * uRimIntensity;

            // 4. Studio double specular rim (outer razor-sharp white + inner caustic band)
            float2 lightDir = normalize(float2(-0.35, -0.92));
            float ndlTop = clamp(dot(-n, lightDir) * 0.5 + 0.5, 0.0, 1.0);
            // Opposite-edge internal total reflection (gives real water-drop top+bottom bright arcs!)
            float ndlBot = clamp(dot(n, lightDir) * 0.5 + 0.5, 0.0, 1.0);
            float dualArc = max(pow(ndlTop, 1.65), pow(ndlBot, 2.4) * 0.82);

            float outerRim = smoothstep(2.6, 0.2, inset);
            float innerCaustic = smoothstep(8.0, 3.2, inset) * smoothstep(0.8, 3.2, inset) * (0.25 + 0.50 * uDispersion);

            float3 causticColor = mix(float3(1.0), saturateColor(col, 2.0) * 1.18 + float3(0.18), 0.35);
            float rimBoost = (0.74 + 0.34 * uDispersion) * uRimIntensity;
            col = col + float3(1.0) * (outerRim * dualArc * rimBoost + domeSheen + rippleKick * 0.18);
            col = col + causticColor * (innerCaustic * dualArc * uRimIntensity);

            // Subtle outer contour shadow along bottom edge so droplet visibly floats above bar
            float ny = clamp(fragCoord.y / max(uSize.y, 1.0), 0.0, 1.0);
            float edgeShadow = smoothstep(1.6, 0.0, inset) * mix(0.16, 0.22, uIsDark) * mix(0.3, 1.0, ny);
            col = clamp(col - float3(edgeShadow), 0.0, 1.0);

            float outA = shapeAlpha * clamp(uLensAlpha, 0.0, 1.0);
            return half4(half3(col * outA), half(outA));
        }
    """

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun create(): RuntimeShader = RuntimeShader(AGSL_SOURCE)

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun createLens(): RuntimeShader = RuntimeShader(LENS_AGSL_SOURCE)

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
            setLayerInset(2, insetPx, insetPx, insetPx, insetPx)
        }
    }
}
