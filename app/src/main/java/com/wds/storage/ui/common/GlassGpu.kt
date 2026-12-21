package com.wds.storage.ui.common

import android.graphics.BitmapShader
import android.graphics.Paint
import android.graphics.Shader
import androidx.annotation.RequiresApi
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
            val bend = (1 - t).pow(3) * min(r * 0.9f, 28 * d)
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
                layer.renderEffect = BlurEffect(2.dp.toPx(), 2.dp.toPx(), TileMode.Clamp)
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
 * Giọt kính khi giữ/kéo (tab bar, segmented): vẽ lại lớp chữ [labels] phóng to bên trong viên chọn,
 * mép phóng mạnh hơn để giả khúc xạ. Vẽ vector nên nét, chạy được mọi phiên bản Android.
 */
fun Modifier.glassBubble(
    labels: GraphicsLayer,
    x: () -> Float,
    segW: () -> Float,
    press: () -> Float,
    padPx: Float,
    fill: Color,
): Modifier = drawWithContent {
    drawContent()
    val p = press().coerceIn(0f, 1f)
    if (p < 0.01f || segW() <= 0f) return@drawWithContent
    val w = segW() * (1f + 0.12f * p)
    val h = (size.height - 2 * padPx) * (1f + 0.3f * p)
    val cx = padPx + x() + segW() / 2
    val cy = size.height / 2
    fun pill(inset: Float) = Path().apply {
        addRoundRect(RoundRect(cx - w / 2 + inset, cy - h / 2 + inset, cx + w / 2 - inset, cy + h / 2 - inset, CornerRadius(h)))
    }
    fun magnified(clip: Path, k: Float) = clipPath(clip) {
        drawRect(fill.copy(alpha = p))
        scale(k, Offset(cx, cy)) { translate(padPx, padPx) { drawLayer(labels) } }
    }
    magnified(pill(0f), 1f + 0.3f * p)
    magnified(pill(5.dp.toPx()), 1f + 0.14f * p)
    drawPath(pill(0f), Color.White.copy(alpha = 0.07f * p))
    drawPath(pill(0.75.dp.toPx()), rimBrush(Size(cx + w / 2, cy + h / 2)), alpha = p, style = Stroke(1.5.dp.toPx()))
}
