package com.sonora.ui.components

import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.RenderEffect as ComposeEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.unit.IntSize
import com.sonora.ui.glass.LiquidGlassSpec
import com.sonora.ui.glass.clampedRadius

/** One cache per live crop. Only geometry changes require a new effect, never a scroll or a press. */
@RequiresApi(31)
internal class GlassOptics(private val spec: LiquidGlassSpec, private val lensOnly: Boolean = false) {
    private var pixels = IntSize.Zero
    private var outline: RoundRect? = null
    private var scale = 0f
    private var base: RenderEffect? = null
    private var effect: ComposeEffect? = null
    private val lens = if (Build.VERSION.SDK_INT >= 33) EdgeLens(spec) else null

    // Compress luminance while preserving the saturation of cover art.
    // The amount is per-tier: small lenses stay close to the artwork's own
    // brightness, panels compress more so their text remains legible.
    private val colorFilter = if (lensOnly) null else ColorMatrixColorFilter(ColorMatrix().apply {
        setSaturation(spec.saturation)
        val compression = spec.luminanceCompression
        for (row in 0..2) {
            array[row * 5] -= compression * .213f
            array[row * 5 + 1] -= compression * .715f
            array[row * 5 + 2] -= compression * .072f
        }
    })

    fun filter(size: IntSize, pxPerDp: Float, corners: RoundRect? = null): ComposeEffect? {
        if (size.width <= 0 || size.height <= 0 || !pxPerDp.isFinite() || pxPerDp <= 0f) return null
        if (pixels == size && outline == corners && scale == pxPerDp) return effect
        if (scale != pxPerDp && colorFilter != null) {
            val radius = spec.blurRadiusDp * pxPerDp
            val blur = RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP)
            base = RenderEffect.createColorFilterEffect(colorFilter, blur)
        }
        pixels = size
        scale = pxPerDp
        outline = corners
        val edge = if (Build.VERSION.SDK_INT >= 33) lens?.effect(size, pxPerDp, corners, lensOnly) else null
        val filtered = base
        effect = when {
            edge == null -> filtered
            filtered == null -> edge // Sliding lens takes the dock's already filtered texture.
            else -> RenderEffect.createChainEffect(edge, filtered)
        }?.asComposeRenderEffect()
        return effect
    }
}

@RequiresApi(33)
private class EdgeLens(private val spec: LiquidGlassSpec) {
    // The program and its constant uniforms live as long as this control, including while resizing.
    private var shader = try {
        RuntimeShader(EDGE_LENS).apply {
            setFloatUniform("bendPx", spec.refractionStrengthPx * GLASS_SCALE)
            setFloatUniform("dispersionPx", spec.chromaticDispersionPx * GLASS_SCALE)
            setFloatUniform("shine", spec.specularStrength)
            setFloatUniform("iridescence", spec.iridescentRimAlpha)
        }
    } catch (_: IllegalArgumentException) {
        null // A driver rejecting AGSL still gets the saturated CLAMP blur and both rims.
    }

    fun effect(size: IntSize, pxPerDp: Float, corners: RoundRect?, capsule: Boolean): RenderEffect? {
        val program = shader ?: return null
        val extent = minOf(size.width, size.height) * .5f
        fun radius(corner: Float?) = if (capsule) extent
            else clampedRadius((corner ?: 0f) * GLASS_SCALE, size.width, size.height)
        return try {
            program.setFloatUniform("halfSize", size.width * .5f, size.height * .5f)
            program.setFloatUniform("radii", radius(corners?.topLeftCornerRadius?.x), radius(corners?.topRightCornerRadius?.x),
                radius(corners?.bottomRightCornerRadius?.x), radius(corners?.bottomLeftCornerRadius?.x))
            program.setFloatUniform("bevel", minOf(spec.bevelWidthDp * pxPerDp, extent))
            RenderEffect.createRuntimeShaderEffect(program, "content")
        } catch (_: IllegalArgumentException) {
            shader = null
            null
        }
    }
}

// Rounded rectangle SDF. Flat edges need an axis normal even when both q components are negative.
// The clear center costs one sample. Only the bevel bends rays and separates the RGB channels.
private const val EDGE_LENS = """
uniform shader content;
uniform float2 halfSize;
uniform float4 radii;
uniform float bevel;
uniform float bendPx;
uniform float dispersionPx;
uniform float shine;
uniform float iridescence;

float2 bounded(float2 uv) {
    return clamp(uv, float2(0.5), 2.0 * halfSize - float2(0.5));
}

half4 main(float2 p) {
    float2 center = p - halfSize;
    float radius = center.y < 0.0 ? (center.x < 0.0 ? radii.x : radii.y)
                                  : (center.x < 0.0 ? radii.w : radii.z);
    float2 q = abs(center) - halfSize + float2(radius);
    float2 outside = max(q, float2(0.0));
    float len = length(outside);
    float inside = radius - len - min(max(q.x, q.y), 0.0);
    if (inside >= bevel) return content.eval(p);
    float2 axis = q.x > q.y ? float2(1.0, 0.0) : float2(0.0, 1.0);
    float2 normal = sign(center) * (len > 0.001 ? outside / max(len, 0.001) : axis);
    float weight = 1.0 - smoothstep(0.0, bevel, inside);
    float fresnel = weight * weight;
    float2 uv = p - normal * (min(bendPx, 0.85 * bevel) * fresnel);
    float2 split = normal * (dispersionPx * fresnel);
    half4 color = content.eval(bounded(uv));
    color.r = min(color.a, content.eval(bounded(uv - split)).r);
    color.b = min(color.a, content.eval(bounded(uv + split)).b);
    float diagonal = dot(normal, float2(-0.707107));
    float specular = pow(abs(diagonal), 6.0) * shine;
    half3 ice = half3(0.612, 0.847, 1.0);
    half3 amber = half3(0.961, 0.812, 0.627);
    half3 violet = half3(0.910, 0.706, 0.925);
    half3 film = mix(amber, ice, half(0.5 + 0.5 * diagonal));
    film = mix(film, violet, half(0.7 * (1.0 - abs(diagonal))));
    color.rgb = mix(color.rgb, film * color.a, half(iridescence * fresnel));
    color.rgb = mix(color.rgb, half3(color.a), half(specular * fresnel));
    return color;
}
"""
