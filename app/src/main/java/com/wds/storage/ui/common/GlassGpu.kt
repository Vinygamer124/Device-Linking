package com.wds.storage.ui.common

import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.Shader
import androidx.annotation.RequiresApi
import android.os.Build
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import kotlinx.coroutines.delay
import androidx.compose.runtime.*
import androidx.compose.ui.layout.positionOnScreen
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.*

/** Lưới đỉnh khúc xạ: dày ở mép, thưa ở giữa. GPU lấy mẫu ảnh nền ở độ phân giải gốc. */
private class LensMesh(w: Float, h: Float, radius: Float, private val d: Float) {
    private fun axis(len: Float): FloatArray {
        val out = ArrayList<Float>()
        var v = 0f
        while (v < len) {
            out += v
            v += if (min(v, len - v) < 24 * d) 2 * d else 10 * d
        }
        out += len
        return out.toFloatArray()
    }
    private val xs = axis(w)
    private val ys = axis(h)
    val verts = FloatArray(xs.size * ys.size * 2)
    val shift = FloatArray(verts.size)
    val texs = FloatArray(verts.size)
    val indices = ShortArray((xs.size - 1) * (ys.size - 1) * 6)

    init {
        val r = min(radius, min(w, h) / 2)
        val bezel = max(min(LensSpec.BEZEL * d, r), 1f)
        var k = 0
        for (y in ys) for (x in xs) {
            val px = x - w / 2
            val py = y - h / 2
            val qx = abs(px) - w / 2 + r
            val qy = abs(py) - h / 2 + r
            val sd = min(max(qx, qy), 0f) + hypot(max(qx, 0f), max(qy, 0f)) - r
            // hướng pháp tuyến ra ngoài
            var nx = max(qx, 0f)
            var ny = max(qy, 0f)
            if (nx == 0f && ny == 0f) { if (qx > qy) nx = 1f else ny = 1f }
            val n = hypot(nx, ny)
            val t = (-sd / bezel).coerceIn(0f, 1f)
            val bend = (1 - t).pow(3) * min(r * 0.45f, 18 * d)
            verts[k] = x
            verts[k + 1] = y
            shift[k] = -sign(px) * nx / n * bend
            shift[k + 1] = -sign(py) * ny / n * bend
            k += 2
        }
        var i = 0
        for (row in 0 until ys.size - 1) for (col in 0 until xs.size - 1) {
            val a = row * xs.size + col
            val b = a + xs.size
            for (v in intArrayOf(a, a + 1, b, a + 1, b + 1, b)) indices[i++] = v.toShort()
        }
    }
}

/** Android 12/12L: khúc xạ bằng drawVertices + mờ nhẹ bằng RenderEffect, không tính điểm ảnh trên CPU. */
@RequiresApi(31)
fun Modifier.gpuLens(backdrop: Backdrop, shape: Shape, base: Color, tint: Color): Modifier = composed {
    var pos by remember { mutableStateOf(Offset.Zero) }
    val layer = rememberGraphicsLayer()
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val cache = remember { arrayOfNulls<Any>(4) } // size, mesh, bitmap, shader
    DisposableEffect(backdrop) {
        backdrop.users++
        onDispose { backdrop.users-- }
    }
    onGloballyPositioned { pos = it.positionOnScreen() }
        .drawWithContent {
            val snap = backdrop.snapshot
            drawRect(base)
            if (snap != null && size.width >= 1f && size.height >= 1f) {
                val outline = shape.createOutline(size, layoutDirection, this)
                val radius = (outline as? Outline.Rounded)?.roundRect?.topLeftCornerRadius?.x ?: (size.minDimension / 2)
                if (cache[0] != size) {
                    cache[0] = size
                    cache[1] = LensMesh(size.width, size.height, radius, density)
                }
                if (cache[2] !== snap) {
                    cache[2] = snap
                    cache[3] = BitmapShader(snap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                }
                val m = cache[1] as LensMesh
                val ox = pos.x - backdrop.origin.x
                val oy = pos.y - backdrop.origin.y
                for (i in m.verts.indices step 2) {
                    m.texs[i] = m.verts[i] + m.shift[i] + ox
                    m.texs[i + 1] = m.verts[i + 1] + m.shift[i + 1] + oy
                }
                paint.shader = cache[3] as Shader
                layer.renderEffect = (1.5f + 8f * GlassConfig.OPACITY).dp.toPx().let { BlurEffect(it, it, TileMode.Clamp) }
                layer.record(size = IntSize(ceil(size.width).toInt(), ceil(size.height).toInt())) {
                    drawContext.canvas.nativeCanvas.drawVertices(
                        android.graphics.Canvas.VertexMode.TRIANGLES, m.verts.size, m.verts, 0,
                        m.texs, 0, null, 0, m.indices, 0, m.indices.size, paint,
                    )
                }
                drawLayer(layer)
                drawRect(Color.White.copy(alpha = LensSpec.TINT))
                drawOutline(outline, rimBrush(size), style = Stroke(1.5.dp.toPx()))
            }
            if (tint != Color.Unspecified) drawRect(tint)
            drawContent()
        }
}

private fun rimBrush(s: Size) = Brush.linearGradient(
    listOf(Color.White.copy(0.55f), Color.White.copy(0.06f), Color.White.copy(0.06f), Color.White.copy(0.35f)),
    start = Offset.Zero, end = Offset(s.width * 0.35f, s.height),
)

/**
 * Giọt kính khi giữ/kéo (tab bar, segmented): một lưới thấu kính liền mạch trên ảnh lớp chữ [labels]
 * ở độ phân giải gốc; giữa phóng nhẹ, mép bẻ cong như iOS.
 */
fun Modifier.glassBubble(
    labels: GraphicsLayer,
    x: () -> Float,
    segW: () -> Float,
    press: () -> Float,
    padPx: Float,
    fill: Color,
): Modifier = composed {
    var snap by remember { mutableStateOf<android.graphics.Bitmap?>(null) }
    val paint = remember { Paint(Paint.FILTER_BITMAP_FLAG) }
    val held by remember { derivedStateOf { press() > 0.01f } }
    LaunchedEffect(held, labels) {
        // chụp lại liên tục khi đang giữ vì màu chữ đổi theo ô đang chọn
        while (held) {
            if (Build.VERSION.SDK_INT >= 29 && labels.size.width > 0) snap = labels.toImageBitmap().asAndroidBitmap()
            delay(50)
        }
        snap = null
    }
    drawWithContent {
        drawContent()
        val p = press().coerceIn(0f, 1f)
        val bmp = snap
        if (p < 0.01f || segW() <= 0f) return@drawWithContent
        val w = segW() * (1f + 0.22f * p)
        val h = (size.height - 2 * padPx) * (1f + 0.28f * p)
        val left = padPx + x() + segW() / 2 - w / 2
        val top = size.height / 2 - h / 2
        val path = Path().apply { addRoundRect(RoundRect(left, top, left + w, top + h, CornerRadius(h / 2))) }
        clipPath(path) {
            drawRect(fill, alpha = p)
            if (bmp != null) {
                val m = LensMesh(w, h, h / 2, density)
                val k = 1f + 0.08f * p
                for (i in m.verts.indices step 2) {
                    val vx = m.verts[i]
                    val vy = m.verts[i + 1]
                    m.texs[i] = left + w / 2 + (vx - w / 2) / k - m.shift[i] * 0.45f * p - padPx
                    m.texs[i + 1] = top + h / 2 + (vy - h / 2) / k - m.shift[i + 1] * 0.45f * p - padPx
                    m.verts[i] = vx + left
                    m.verts[i + 1] = vy + top
                }
                paint.shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                drawContext.canvas.nativeCanvas.drawVertices(
                    android.graphics.Canvas.VertexMode.TRIANGLES, m.verts.size, m.verts, 0,
                    m.texs, 0, null, 0, m.indices, 0, m.indices.size, paint,
                )
                val inner = Path().apply {
                    val t = 9.dp.toPx()
                    addRoundRect(RoundRect(left + t, top + t, left + w - t, top + h - t, CornerRadius(h / 2)))
                }
                clipPath(inner, clipOp = ClipOp.Difference) {
                    // hai bản màu lệch nhau theo hướng pháp tuyến của mép
                    for ((color, amount) in listOf(0xFFFF3B6B.toInt() to 0.22f, 0xFF20D5FF.toInt() to -0.22f)) {
                        val moved = FloatArray(m.texs.size) { m.texs[it] - m.shift[it] * amount * p }
                        paint.colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
                        paint.alpha = (150 * p).toInt()
                        drawContext.canvas.nativeCanvas.drawVertices(
                            android.graphics.Canvas.VertexMode.TRIANGLES, m.verts.size, m.verts, 0,
                            moved, 0, null, 0, m.indices, 0, m.indices.size, paint,
                        )
                    }
                    paint.colorFilter = null
                    paint.alpha = 255
                }
            } else {
                translate(padPx, padPx) { drawLayer(labels) }
            }
        }
        val rim = Brush.linearGradient(
            listOf(Color.White.copy(0.45f), Color.White.copy(0.04f), Color.White.copy(0.25f)),
            start = Offset(left, top), end = Offset(left + w * 0.3f, top + h),
        )
        drawPath(path, rim, alpha = p, style = Stroke(1.dp.toPx()))
    }
}
