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

import io.github.liquidglass.internal.recordSafe
import android.graphics.Bitmap
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.util.Log
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Điểm ảnh làm việc trên 1 dp của đường CPU. */
private const val CPU_SCALE = 1.5f

/** Khúc xạ sát mép có thể lấy mẫu rất xa (hàng trăm dp) nên vùng nền phải rộng hơn kính. */
private const val REACH_DP = 240

/** Ảnh của phần nội dung nằm dưới kính. */
class Backdrop(val layer: GraphicsLayer) {
    var origin by mutableStateOf(Offset.Zero)

    /** Số tấm kính CPU đang cần ảnh chụp; bằng 0 thì không chụp. */
    var users by mutableIntStateOf(0)

    /** Bỏ qua đúng một lần vẽ do chính kính gây ra, tránh vòng chụp vô tận. */
    var selfDraw = false

    /** Ảnh chụp đã thu nhỏ còn [CPU_SCALE] điểm ảnh / dp (chỉ dùng dưới Android 13). */
    var snapshot by mutableStateOf<Bitmap?>(null)

    private var cacheOf: Bitmap? = null
    private var cacheBase = 0
    private var cache = IntArray(0)

    /** Điểm ảnh của [snap] đặt trên nền đục [base]; đọc một lần, mọi tấm kính dùng chung (không sửa mảng trả về). */
    @Synchronized
    fun pixels(snap: Bitmap, base: Int): IntArray {
        if (snap !== cacheOf || base != cacheBase) {
            val opaque = Bitmap.createBitmap(snap.width, snap.height, Bitmap.Config.ARGB_8888)
            android.graphics.Canvas(opaque).apply {
                drawColor(base)
                drawBitmap(snap, 0f, 0f, null)
            }
            cache = IntArray(snap.width * snap.height)
            opaque.getPixels(cache, 0, snap.width, 0, 0, snap.width, snap.height)
            cacheOf = snap
            cacheBase = base
        }
        return cache
    }
}

val LocalBackdrop = staticCompositionLocalOf<Backdrop?> { null }

@Composable
fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

fun Modifier.backdropSource(b: Backdrop): Modifier = composed {
    if (Build.VERSION.SDK_INT < 33) CaptureLoop(b)
    onGloballyPositioned { b.origin = it.positionOnScreen() }
        .graphicsLayer() // tách lớp: kính vẽ lại không kéo theo vẽ lại nguồn
        .drawWithContent {
            recordSafe(b.layer) { this@drawWithContent.drawContent() }
            drawLayer(b.layer)
        }
}

/** Chụp lại nền sau mỗi lần cửa sổ vẽ (tối đa ~20 lần/giây); ảnh không đổi thì không phát, nên không tự lặp. */
@Composable
private fun CaptureLoop(b: Backdrop) {
    val view = LocalView.current
    val density = LocalDensity.current.density
    val needed = b.users > 0
    val dirty = remember { Channel<Unit>(Channel.CONFLATED) }
    DisposableEffect(view, needed) {
        val listener = ViewTreeObserver.OnDrawListener { if (b.selfDraw) b.selfDraw = false else dirty.trySend(Unit) }
        if (needed) view.viewTreeObserver.addOnDrawListener(listener)
        onDispose { if (needed && view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnDrawListener(listener) }
    }
    LaunchedEffect(b, needed, density) {
        if (!needed) return@LaunchedEffect
        dirty.trySend(Unit)
        for (tick in dirty) {
            try {
                if (Build.VERSION.SDK_INT >= 31 && b.layer.size.width > 0 && b.layer.size.height > 0) {
                    // Android 12: giữ ảnh phần cứng độ phân giải gốc, không đọc về CPU.
                    b.snapshot = b.layer.toImageBitmap().asAndroidBitmap()
                    b.selfDraw = true
                } else if (b.layer.size.width > 0 && b.layer.size.height > 0) {
                    val full = b.layer.toImageBitmap().asAndroidBitmap()
                    val old = b.snapshot
                    val next = withContext(Dispatchers.Default) {
                        val soft = if (full.config == Bitmap.Config.ARGB_8888) full else full.copy(Bitmap.Config.ARGB_8888, false)
                        val k = CPU_SCALE / density
                        val small = Bitmap.createScaledBitmap(
                            soft, (soft.width * k).roundToInt().coerceAtLeast(1), (soft.height * k).roundToInt().coerceAtLeast(1), true,
                        )
                        if (old != null && old.sameAs(small)) null else small
                    }
                    if (next != null) b.snapshot = next
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Log.w("Glass", "backdrop capture failed", e)
                delay(1000)
            }
            delay(if (Build.VERSION.SDK_INT >= 31) 24 else 48)
        }
    }
}

private fun radiusOf(outline: Outline, half: Float): Float =
    (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x?.coerceAtMost(half) ?: half

/** Android 8–12: khúc xạ, làm mờ và viền sáng tính bằng CPU, cùng công thức với shader. */
fun Modifier.cpuLens(backdrop: Backdrop, shape: Shape, base: Color, tint: Color): Modifier = composed {
    val density = LocalDensity.current
    var pos by remember { mutableStateOf(Offset.Zero) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    var frame by remember { mutableStateOf<ImageBitmap?>(null) }
    val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
    DisposableEffect(backdrop) {
        backdrop.users++
        onDispose { backdrop.users-- }
    }
    LaunchedEffect(backdrop, shape, base, size, density, layoutDirection) {
        if (size.width == 0 || size.height == 0) return@LaunchedEffect
        val k = CPU_SCALE / density.density
        val w = ceil(size.width * k).toInt()
        val h = ceil(size.height * k).toInt()
        val half = minOf(size.width, size.height) / 2f
        val outline = shape.createOutline(androidx.compose.ui.geometry.Size(size.width.toFloat(), size.height.toFloat()), layoutDirection, density)
        val radiusDp = radiusOf(outline, half) / density.density
        val map = withContext(Dispatchers.Default) { LensMap(w, h, radiusDp, CPU_SCALE) }
        val baseArgb = base.toArgb() or (0xFF shl 24)
        snapshotFlow { backdrop.snapshot to (pos - backdrop.origin) }.conflate().collect { (snap, rel) ->
            if (snap == null) return@collect
            frame = withContext(Dispatchers.Default) {
                val out = IntArray(w * h)
                map.render(backdrop.pixels(snap, baseArgb), snap.width, snap.height, rel.x * k, rel.y * k, out)
                Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888).asImageBitmap()
            }
        }
    }
    onGloballyPositioned { pos = it.positionOnScreen() }
        .onSizeChanged { size = it }
        .graphicsLayer()
        .drawWithContent {
            val img = frame
            if (img == null) {
                drawRect(base)
            } else {
                drawImage(img, dstSize = IntSize(this.size.width.roundToInt(), this.size.height.roundToInt()), filterQuality = FilterQuality.Low)
            }
            if (tint != Color.Unspecified) drawRect(tint)
            drawContent()
        }
}

private const val LENS = """
uniform shader img;
uniform float2 size;
uniform float2 off;
uniform float radius;
uniform float bezel;
uniform float thick;
uniform float ior;
uniform float blur;
uniform float spec;
uniform float tintAmt;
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
    float2 p = xy - off - size * 0.5;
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

@RequiresApi(33)
fun Modifier.glassLens(backdrop: Backdrop, shape: Shape, base: Color, tint: Color): Modifier = composed {
    val lens = rememberGraphicsLayer()
    val shader = remember { RuntimeShader(LENS) }
    var pos by remember { mutableStateOf(Offset.Zero) }
    onGloballyPositioned { pos = it.positionOnScreen() }
        .drawWithContent {
            val w = size.width.roundToInt()
            val h = size.height.roundToInt()
            if (w > 0 && h > 0) {
                val half = size.minDimension / 2
                val radius = radiusOf(shape.createOutline(size, layoutDirection, this), half)
                val m = REACH_DP.dp.roundToPx()
                shader.setFloatUniform("size", size.width, size.height)
                shader.setFloatUniform("off", m.toFloat(), m.toFloat())
                shader.setFloatUniform("radius", radius)
                shader.setFloatUniform("bezel", minOf(LensSpec.BEZEL.dp.toPx(), radius - 1.dp.toPx()).coerceAtLeast(1f))
                shader.setFloatUniform("thick", LensSpec.THICKNESS.dp.toPx())
                shader.setFloatUniform("ior", LensSpec.IOR)
                shader.setFloatUniform("blur", LensSpec.BLUR.dp.toPx())
                shader.setFloatUniform("spec", LensSpec.SPECULAR)
                shader.setFloatUniform("tintAmt", LensSpec.TINT)
                shader.setFloatUniform("px", 1.dp.toPx())
                lens.renderEffect = RenderEffect.createRuntimeShaderEffect(shader, "img").asComposeRenderEffect()
                lens.topLeft = IntOffset(-m, -m)
                recordSafe(lens, IntSize(w + m * 2, h + m * 2)) {
                    drawRect(base)
                    translate(m + backdrop.origin.x - pos.x, m + backdrop.origin.y - pos.y) { drawLayer(backdrop.layer) }
                }
                drawLayer(lens)
            }
            if (tint != Color.Unspecified) drawRect(tint)
            drawContent()
        }
}

/** Nền mờ mạnh cho thanh tiêu đề dưới Android 13: thu nhỏ rồi phóng lại (không cần Haze). */
fun Modifier.cpuFrost(backdrop: Backdrop, overlay: Color): Modifier = composed {
    if (Build.VERSION.SDK_INT >= 31) {
        // Không dùng ảnh chụp (ảnh phần cứng không cắt được bằng CPU): mờ trực tiếp bằng GPU.
        val frost = rememberGraphicsLayer()
        var at by remember { mutableStateOf(Offset.Zero) }
        return@composed onGloballyPositioned { at = it.positionOnScreen() }
            .drawWithContent {
                if (size.width >= 1f && size.height >= 1f) {
                    frost.renderEffect = BlurEffect(24.dp.toPx(), 24.dp.toPx(), TileMode.Clamp)
                    recordSafe(frost, IntSize(size.width.roundToInt(), size.height.roundToInt())) {
                        translate(backdrop.origin.x - at.x, backdrop.origin.y - at.y) { drawLayer(backdrop.layer) }
                    }
                    clipRect {
                        drawRect(overlay.copy(alpha = 1f))
                        drawLayer(frost)
                    }
                }
                drawRect(overlay)
                drawContent()
            }
    }
    var pos by remember { mutableStateOf(Offset.Zero) }
    val density = LocalDensity.current.density
    DisposableEffect(backdrop) {
        backdrop.users++
        onDispose { backdrop.users-- }
    }
    onGloballyPositioned { pos = it.positionOnScreen() }
        .drawWithContent {
            val snap = backdrop.snapshot
            val k = CPU_SCALE / density
            if (snap != null && size.width >= 1f && size.height >= 1f) {
                val x = ((pos.x - backdrop.origin.x) * k).toInt().coerceIn(0, snap.width - 1)
                val y = ((pos.y - backdrop.origin.y) * k).toInt().coerceIn(0, snap.height - 1)
                val w = (size.width * k).toInt().coerceIn(1, snap.width - x)
                val h = (size.height * k).toInt().coerceIn(1, snap.height - y)
                val crop = Bitmap.createBitmap(snap, x, y, w, h)
                val tiny = Bitmap.createScaledBitmap(crop, (w / 24).coerceAtLeast(1), (h / 24).coerceAtLeast(1), true)
                drawImage(tiny.asImageBitmap(), dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Low)
            }
            drawRect(overlay)
            drawContent()
        }
}
