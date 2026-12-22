package com.wds.storage.ui.common

import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.util.Log
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.*
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.wds.storage.ui.theme.Ios
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val DOCK_LENS = """
uniform shader img;
uniform float4 a;
uniform float4 b;
uniform float k;
uniform float4 tint;
uniform float2 off;
uniform float bezel;
uniform float thick;
uniform float ior;
uniform float blur;
uniform float spec;
uniform float tintAmt;
uniform float px;

float box(float2 p, float4 r) {
    float c = min(r.z, r.w);
    float2 q = abs(p - r.xy) - r.zw + c;
    return min(max(q.x, q.y), 0.0) + length(max(q, 0.0)) - c;
}
// Hợp mềm: hai khối lại gần thì mọc cổ chất lỏng nối nhau.
float sd(float2 p) {
    float x = box(p, a);
    float y = box(p, b);
    float h = max(k - abs(x - y), 0.0) / k;
    return min(x, y) - h * h * k * 0.25;
}
float height(float t) {
    float s = 1.0 - t;
    return pow(max(1.0 - s * s * s * s, 0.0), 0.25);
}
half4 main(float2 xy) {
    float2 p = xy - off;
    float d = sd(p);
    float inside = max(-d, 0.0);
    float t = clamp(inside / bezel, 0.0, 1.0);
    float h = height(t);
    float slope = atan((height(min(t + 0.001, 1.0)) - h) / 0.001 * (thick / bezel));
    float bent = asin(clamp(sin(slope) / ior, -1.0, 1.0));
    float shift = h * thick * (tan(slope) - tan(bent));
    float2 g = float2(sd(p + float2(0.5 * px, 0.0)) - d, sd(p + float2(0.0, 0.5 * px)) - d);
    g /= max(length(g), 0.0001);
    float2 q = xy - g * shift;
    half3 sum = half3(0.0);
    sum += img.eval(q + float2(-0.94201, -0.39906) * blur).rgb;
    sum += img.eval(q + float2(0.94558, -0.76890) * blur).rgb;
    sum += img.eval(q + float2(-0.09418, -0.92938) * blur).rgb;
    sum += img.eval(q + float2(0.34495, 0.29387) * blur).rgb;
    sum += img.eval(q + float2(-0.91588, -0.45771) * blur).rgb;
    sum += img.eval(q + float2(-0.81544, 0.48568) * blur).rgb;
    sum += img.eval(q + float2(-0.38277, -0.56071) * blur).rgb;
    sum += img.eval(q + float2(-0.12675, 0.84686) * blur).rgb;
    sum += img.eval(q + float2(0.89642, 0.41254) * blur).rgb;
    sum += img.eval(q + float2(0.18150, -0.30020) * blur).rgb;
    sum += img.eval(q + float2(-0.01445, -0.16001) * blur).rgb;
    sum += img.eval(q + float2(0.59614, 0.71118) * blur).rgb;
    sum += img.eval(q + float2(0.49742, -0.47280) * blur).rgb;
    sum += img.eval(q + float2(0.80685, 0.04588) * blur).rgb;
    sum += img.eval(q + float2(-0.32490, -0.03965) * blur).rgb;
    sum += img.eval(q + float2(-0.60975, 0.06566) * blur).rgb;
    half3 c = sum / 16.0;

    c = mix(c, tint.rgb, tint.a);
    float rim = abs(dot(g, normalize(float2(0.5, -0.7))));
    float fall = 1.0 - smoothstep(0.0, bezel * 0.4, inside);
    c += half3(pow(rim * fall, 1.5) * spec);
    float shadow = 1.0 - smoothstep(0.0, bezel * 0.6, inside);
    c *= mix(1.0, 0.7, shadow * 0.3);
    float line = smoothstep(0.0, 2.0 * px, inside) * (1.0 - smoothstep(2.0 * px, 5.0 * px, inside));
    c += half3(line * 0.15 * spec);
    c = mix(c, half3(1.0), tintAmt);
    float a = smoothstep(0.0, 1.5 * px, -d);
    return half4(clamp(c, 0.0, 1.0) * a, a);
}
"""

/** Một giọt kính: kéo thì bám theo ngón tay, vuốt càng nhanh càng giãn và nảy càng mạnh. */
class Blob {
    val pull = Animatable(Offset.Zero, Offset.VectorConverter)
    val press = Animatable(0f)

    /** Khối kính sau khi áp lực kéo, vận tốc và độ phồng khi nhấn lên [r] (đơn vị px). */
    fun shape(r: Rect, density: Float): Rect {
        val o = pull.value
        val v = pull.velocity
        val sx = (abs(v.x) / density / 2200f).coerceAtMost(0.30f) + (abs(o.x) / density / 160f).coerceAtMost(0.16f)
        val sy = (abs(v.y) / density / 2200f).coerceAtMost(0.30f) + (abs(o.y) / density / 160f).coerceAtMost(0.16f)
        val grow = 1f + 0.07f * press.value
        val w = r.width * grow * (1f + sx * 56f * density / r.width.coerceAtLeast(1f)) * (1f - sy * 0.25f * 56f * density / r.width.coerceAtLeast(1f))
        val h = r.height * grow * (1f + sy) * (1f - sx * 0.45f)
        val c = r.center + o
        return Rect(c.x - w / 2, c.y - h / 2, c.x + w / 2, c.y + h / 2)
    }
}

fun Modifier.blobGesture(blob: Blob): Modifier = composed {
    val scope: CoroutineScope = rememberCoroutineScope()
    pointerInput(blob) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val tracker = VelocityTracker()
            var total = Offset.Zero
            var dragging = false
            val max = 34.dp.toPx()
            scope.launch { blob.press.animateTo(1f, spring(0.6f, 900f)) }
            while (true) {
                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                // Cộng dồn độ dời tương đối: nút tự di chuyển theo tay nên không dùng toạ độ tuyệt đối.
                total += change.position - change.previousPosition
                tracker.addPosition(change.uptimeMillis, total)
                if (!dragging && total.getDistance() > viewConfiguration.touchSlop) dragging = true
                if (dragging) {
                    change.consume()
                    val len = total.getDistance()
                    val to = total / len * (max * (1f - kotlin.math.exp(-len / (max * 2f))))
                    scope.launch { blob.pull.animateTo(to, spring(1f, 1600f)) }
                }
            }
            val v = tracker.calculateVelocity()
            val fling = Offset(v.x.coerceIn(-3000f, 3000f), v.y.coerceIn(-3000f, 3000f)) * 0.5f
            scope.launch { blob.press.animateTo(0f, spring(0.45f, 500f)) }
            scope.launch {
                if (dragging) blob.pull.animateTo(Offset.Zero, spring(0.36f, 420f), initialVelocity = fling)
                else blob.pull.animateTo(Offset.Zero, spring(0.36f, 420f))
            }
        }
    }
}

/** Vẽ hai giọt kính [a], [b] chung một lớp để chúng dính nhau; [k] là tầm hút (px). */
fun Modifier.dockGlass(a: (Float) -> Rect, b: (Float) -> Rect, k: () -> Float): Modifier = composed {
    val c = Ios.colors
    val backdrop = LocalBackdrop.current
    val tint = c.cardElevated.copy(alpha = 0.85f * GlassConfig.OPACITY)
    if (Build.VERSION.SDK_INT >= 33 && GlassConfig.LIVE_BLUR && backdrop != null) {
        dockLens(backdrop, c.cardElevated, tint, a, b, k)
    } else {
        drawWithContent {
            val ra = a(density)
            val rb = b(density)
            val path = Path()
            listOf(ra, rb).forEach {
                path.addRoundRect(androidx.compose.ui.geometry.RoundRect(it, CornerRadius(min(it.width, it.height) / 2)))
            }
            val gap = rb.left - ra.right
            val near = (1f - gap / (k() * 0.8f)).coerceIn(0f, 1f)
            if (near > 0f) {
                val x0 = ra.right - ra.height / 3
                val x1 = rb.left + rb.height / 3
                val cy = rb.center.y
                val end = rb.height * 0.36f * near
                val neck = end * near * 0.6f
                val bridge = Path().apply {
                    moveTo(x0, cy - end)
                    quadraticTo((x0 + x1) / 2, cy - neck, x1, cy - end)
                    lineTo(x1, cy + end)
                    quadraticTo((x0 + x1) / 2, cy + neck, x0, cy + end)
                    close()
                }
                drawPath(androidx.compose.ui.graphics.Path.combine(androidx.compose.ui.graphics.PathOperation.Union, path, bridge), c.cardElevated.copy(alpha = 0.9f))
            } else drawPath(path, c.cardElevated.copy(alpha = 0.9f))
            drawContent()
        }
    }
}

@RequiresApi(33)
private fun Modifier.dockLens(
    backdrop: Backdrop, base: Color, tint: Color, a: (Float) -> Rect, b: (Float) -> Rect, k: () -> Float,
): Modifier = composed {
    val lens = rememberGraphicsLayer()
    val shader = remember { RuntimeShader(DOCK_LENS) }
    var pos by remember { mutableStateOf(Offset.Zero) }
    onGloballyPositioned { pos = it.positionOnScreen() }
        .drawWithContent {
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            if (w > 0 && h > 0) {
                val m = 240.dp.roundToPx()
                val ra = a(density)
                val rb = b(density)
                shader.setFloatUniform("a", ra.center.x, ra.center.y, ra.width / 2, ra.height / 2)
                shader.setFloatUniform("b", rb.center.x, rb.center.y, rb.width / 2, rb.height / 2)
                shader.setFloatUniform("k", k().coerceAtLeast(1f))
                shader.setFloatUniform("tint", tint.red, tint.green, tint.blue, tint.alpha)
                shader.setFloatUniform("off", m.toFloat(), m.toFloat())
                shader.setFloatUniform("bezel", LensSpec.BEZEL.dp.toPx().coerceAtMost(27.dp.toPx()))
                shader.setFloatUniform("thick", LensSpec.THICKNESS.dp.toPx())
                shader.setFloatUniform("ior", LensSpec.IOR)
                shader.setFloatUniform("blur", LensSpec.BLUR.dp.toPx())
                shader.setFloatUniform("spec", LensSpec.SPECULAR)
                shader.setFloatUniform("tintAmt", LensSpec.TINT)
                shader.setFloatUniform("px", 1.dp.toPx())
                lens.renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "img").asComposeRenderEffect()
                lens.topLeft = IntOffset(-m, -m)
                lens.record(size = IntSize(w + m * 2, h + m * 2)) {
                    drawRect(base)
                    translate(m + backdrop.origin.x - pos.x, m + backdrop.origin.y - pos.y) { drawLayer(backdrop.layer) }
                }
                drawLayer(lens)
            }
            drawContent()
        }
}
