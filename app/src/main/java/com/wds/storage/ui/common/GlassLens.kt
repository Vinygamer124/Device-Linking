/*
 * Shader khúc xạ chuyển từ https://github.com/archisvaze/liquid-glass
 * MIT License, Copyright (c) 2026 Archis Vaze.
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated
 * documentation files (the "Software"), to deal in the Software without restriction, including without limitation
 * the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and
 * to permit persons to whom the Software is furnished to do so, subject to the following conditions:
 * The above copyright notice and this permission notice shall be included in all copies or substantial portions of
 * the Software. THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT
 * NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO
 * EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN
 * ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR
 * OTHER DEALINGS IN THE SOFTWARE.
 */
package com.wds.storage.ui.common

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader
import androidx.annotation.RequiresApi
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.dp

/** Ảnh của phần nội dung nằm dưới kính. */
class Backdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)
}

val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

fun Modifier.backdropSource(b: Backdrop): Modifier = this
    .onGloballyPositioned { b.origin = it.positionInWindow() }
    .drawWithContent {
        b.layer.record { this@drawWithContent.drawContent() }
        drawLayer(b.layer)
    }

private const val LENS = """
uniform shader img;
uniform float2 size;
uniform float radius;
uniform float bezel;
uniform float thick;
uniform float px;

float sd(float2 p) {
    float2 q = abs(p) - size * 0.5 + radius;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - radius;
}
float height(float t) {
    float s = 1.0 - t;
    return pow(max(1.0 - s * s * s * s, 0.0), 0.25);
}
half4 main(float2 xy) {
    float2 p = xy - size * 0.5;
    float d = sd(p);
    float inside = max(-d, 0.0);
    float t = clamp(inside / bezel, 0.0, 1.0);
    float h = height(t);
    float slope = atan((height(min(t + 0.001, 1.0)) - h) / 0.001 * (thick / bezel));
    float bent = asin(clamp(sin(slope) / 3.0, -1.0, 1.0));
    float shift = min(h * thick * (tan(slope) - tan(bent)), bezel * 1.5);
    float2 g = float2(sd(p + float2(0.5, 0.0)) - d, sd(p + float2(0.0, 0.5)) - d);
    g /= max(length(g), 0.0001);
    half4 c = img.eval(xy - g * shift);

    float rim = abs(dot(g, normalize(float2(0.5, -0.7))));
    float fall = 1.0 - smoothstep(0.0, bezel * 0.4, inside);
    c.rgb += half3(pow(rim * fall, 1.5) * 0.55);
    c.rgb *= 1.0 - (1.0 - smoothstep(0.0, bezel * 0.6, inside)) * 0.09;
    float line = smoothstep(0.0, px, inside) * (1.0 - smoothstep(px, px * 2.5, inside));
    c.rgb += half3(line * 0.09);
    return c;
}
"""

@RequiresApi(33)
fun Modifier.glassLens(backdrop: Backdrop, shape: Shape, base: Color, tint: Color): Modifier = composed {
    val lens = rememberGraphicsLayer()
    val shader = remember { RuntimeShader(LENS) }
    var pos by remember { mutableStateOf(Offset.Zero) }
    onGloballyPositioned { pos = it.positionInWindow() }
        .drawWithContent {
            val half = size.minDimension / 2
            val outline = shape.createOutline(size, layoutDirection, this)
            val radius = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x?.coerceAtMost(half) ?: half
            shader.setFloatUniform("size", size.width, size.height)
            shader.setFloatUniform("radius", radius)
            shader.setFloatUniform("bezel", minOf(24.dp.toPx(), radius, half - 1f).coerceAtLeast(1f))
            shader.setFloatUniform("thick", 24.dp.toPx())
            shader.setFloatUniform("px", 1.dp.toPx())
            lens.renderEffect = RenderEffect.createChainEffect(
                RenderEffect.createRuntimeShaderEffect(shader, "img"),
                RenderEffect.createBlurEffect(6.dp.toPx(), 6.dp.toPx(), Shader.TileMode.CLAMP),
            ).asComposeRenderEffect()
            lens.record {
                drawRect(base)
                translate(backdrop.origin.x - pos.x, backdrop.origin.y - pos.y) { drawLayer(backdrop.layer) }
            }
            drawLayer(lens)
            drawRect(tint)
            drawContent()
        }
}
