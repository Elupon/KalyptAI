package com.elupon.kalypt

import android.graphics.RuntimeShader
import androidx.annotation.RequiresApi
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp

// Преломление у краёв, радужная кайма и блик. Фон не размывается.
private const val AGSL = """
uniform float2 origin;
uniform float2 size;
uniform float2 screen;
uniform float radius;
uniform float px;
uniform float lens;
layout(color) uniform half4 back;
layout(color) uniform half4 c1;
layout(color) uniform half4 c2;
layout(color) uniform half4 c3;
layout(color) uniform half4 tint;

float blob(float2 p, float2 c, float r) { return 1.0 - smoothstep(r * 0.9, r, distance(p, c)); }

half3 scene(float2 p) {
    float w = screen.x;
    float h = screen.y;
    half3 col = back.rgb;
    col = mix(col, c1.rgb, half(0.7 * blob(p, float2(0.02 * w, 0.14 * h), 0.46 * w)));
    col = mix(col, c2.rgb, half(0.65 * blob(p, float2(0.98 * w, 0.40 * h), 0.40 * w)));
    col = mix(col, c3.rgb, half(0.65 * blob(p, float2(0.18 * w, 0.70 * h), 0.33 * w)));
    col = mix(col, c1.rgb, half(0.6 * blob(p, float2(0.80 * w, 0.95 * h), 0.42 * w)));
    return col;
}

half4 main(float2 xy) {
    float2 hs = size * 0.5;
    float r = min(radius, min(hs.x, hs.y));
    float2 q = xy - hs;
    float2 d = abs(q) - hs + r;
    float depth = r - length(max(d, 0.0)) - min(max(d.x, d.y), 0.0);
    float2 n = max(d.x, d.y) > 0.0 ? sign(q) * normalize(max(d, 0.0)) : (d.x > d.y ? float2(sign(q.x), 0.0) : float2(0.0, sign(q.y)));
    float bend = 1.0 - clamp(depth / (38.0 * px), 0.0, 1.0);
    float edge = lens * bend * bend;
    float2 p = origin + xy - n * edge * 95.0 * px - q * 0.10 * lens;
    float2 split = n * edge * 20.0 * px;
    half3 col = half3(scene(p - split).r, scene(p).g, scene(p + split).b);
    col = mix(col, tint.rgb, tint.a);
    float rim = lens * (1.0 - smoothstep(0.0, 3.5 * px, depth)) * (0.35 + 0.9 * abs(dot(n, float2(-0.6, -0.8))));
    col += half3(half(rim + edge * 0.18));
    return half4(col, 1.0);
}
"""

/** tint = null рисует сам фон. */
@RequiresApi(33)
@Composable
fun Modifier.liquid(tint: Color?, radius: Int): Modifier {
    val c = MaterialTheme.colorScheme
    val view = LocalView.current
    val shader = remember { RuntimeShader(AGSL) }
    val brush = remember { ShaderBrush(shader) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    return onGloballyPositioned { origin = it.positionInWindow() }
        .clip(RoundedCornerShape(radius.dp))
        .drawBehind {
            shader.setFloatUniform("origin", origin.x, origin.y)
            shader.setFloatUniform("size", size.width, size.height)
            shader.setFloatUniform("screen", view.rootView.width.toFloat(), view.rootView.height.toFloat())
            shader.setFloatUniform("radius", radius.dp.toPx())
            shader.setFloatUniform("px", density)
            shader.setFloatUniform("lens", if (tint == null) 0f else 1f)
            shader.setColorUniform("back", c.background.toArgb())
            shader.setColorUniform("c1", c.primary.toArgb())
            shader.setColorUniform("c2", c.tertiary.toArgb())
            shader.setColorUniform("c3", c.secondary.toArgb())
            shader.setColorUniform("tint", (tint?.copy(alpha = 0.10f) ?: Color.Transparent).toArgb())
            drawRect(brush)
        }
}

private const val LENS = """
uniform shader content;
uniform float2 size;
uniform float px;
half4 main(float2 p) {
    float band = 36.0 * px;
    float top = 1.0 - clamp(p.y / band, 0.0, 1.0);
    float bottom = 1.0 - clamp((size.y - p.y) / band, 0.0, 1.0);
    float k = top * top - bottom * bottom;
    float2 q = float2(p.x - (p.x - size.x * 0.5) * 0.12 * abs(k), p.y + k * 22.0 * px);
    float2 s = float2(0.0, k * 5.0 * px);
    half4 mid = content.eval(q);
    return half4(content.eval(q - s).r, mid.g, content.eval(q + s).b, mid.a);
}
"""

/** Преломляет текст у стеклянных панелей. */
@Composable
fun Modifier.textLens(on: Boolean): Modifier {
    if (!on || android.os.Build.VERSION.SDK_INT < 33) return this
    val shader = remember { RuntimeShader(LENS) }
    return graphicsLayer {
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("px", density)
        renderEffect = android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }
}
