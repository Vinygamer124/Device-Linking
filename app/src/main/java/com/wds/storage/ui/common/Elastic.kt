package com.wds.storage.ui.common

import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.compose.ui.zIndex
import io.github.liquidglass.LiquidGlassState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*

/** Nhấn: sáng tối đa 25% quanh ngón tay. Kéo: giãn theo hướng kéo rồi nảy về. Không consume nên không chặn cuộn/click. */
fun Modifier.elastic(enabled: Boolean = true, stretch: Boolean = true, lit: Boolean = true): Modifier = composed {
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val glow = remember { Animatable(0f) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    if (!enabled) return@composed this
    val id = remember { Any() }
    val dpx = androidx.compose.ui.platform.LocalDensity.current.density
    var rest by remember { mutableStateOf(Rect.Zero) }
    var pulling by remember { mutableStateOf(false) }
    // Mọi phần tử kính đều nhận liên kết; góc tối đa 28 dp để thẻ và thanh lớn đo theo cạnh bo, không theo tâm.
    fun radius(d: Float) = min(min(rest.width, rest.height) / 2f, 28f * d)
    fun core(d: Float): Offset {
        val r = radius(d)
        val c = LiquidDrag.center
        return Offset(
            c.x.coerceIn(rest.left + r, maxOf(rest.left + r, rest.right - r)),
            c.y.coerceIn(rest.top + r, maxOf(rest.top + r, rest.bottom - r)),
        )
    }
    fun link(d: Float): Float {
        if (rest.width < 1f || LiquidDrag.owner == null || LiquidDrag.owner === id) return 0f
        // Bỏ qua khung đang chứa nút được kéo (thẻ chứa nút).
        if (rest.contains(LiquidDrag.home)) return 0f
        val gap = (LiquidDrag.center - core(d)).getDistance() - LiquidDrag.radius - radius(d)
        return (1f - gap / (28f * d)).coerceIn(0f, 1f)
    }
    LaunchedEffect(Unit) {
        snapshotFlow { pull.value }.collect {
            if (stretch && it.getDistance() > 1f && rest.width >= 1f) {
                pulling = true
                LiquidDrag.owner = id
                LiquidDrag.radius = radius(dpx)
                LiquidDrag.home = rest.center
                LiquidDrag.center = rest.center + it
            } else {
                pulling = false
                if (LiquidDrag.owner === id) LiquidDrag.owner = null
            }
        }
    }
    DisposableEffect(Unit) { onDispose { if (LiquidDrag.owner === id) LiquidDrag.owner = null } }
    onGloballyPositioned { rest = Rect(it.positionInWindow(), Size(it.size.width.toFloat(), it.size.height.toFloat())) }
    .zIndex(if (pulling) 1f else 0f)
    .graphicsLayer {
        val o = pull.value
        val max = (if (stretch) 34.dp else 14.dp).toPx()
        val k = link(density)
        val lean = if (k > 0f) (LiquidDrag.center - core(density)).let { it / it.getDistance().coerceAtLeast(1f) * (6.dp.toPx() * k) } else Offset.Zero
        // Phần tử càng lớn thì phồng càng ít.
        val swell = 0.08f * k * min(1f, 60.dp.toPx() / maxOf(size.width, size.height, 1f))
        translationX = o.x + lean.x
        translationY = o.y + lean.y
        scaleX = 1f + swell + (abs(o.x) - abs(o.y) * 0.5f) / max * 0.10f
        scaleY = 1f + swell + (abs(o.y) - abs(o.x) * 0.5f) / max * 0.10f
    }.drawWithContent {
        val k = link(density)
        if (k > 0f) drawNeck(core(density) - rest.topLeft, LiquidDrag.center - rest.topLeft, radius(density), LiquidDrag.radius, k)
        drawContent()
        if (lit && glow.value > 0f) drawRoundRect(
            Brush.radialGradient(
                listOf(Color.White.copy(alpha = glow.value), Color.White.copy(alpha = glow.value * 0.3f)),
                center = finger, radius = size.maxDimension * 0.8f,
            ),
            cornerRadius = CornerRadius(min(size.minDimension / 2f, 28.dp.toPx())),
        )
    }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            finger = down.position
            scope.launch { glow.animateTo(0.25f, tween(90)) }
            val max = (if (stretch) 34.dp else 14.dp).toPx()
            var holding = false
            val slop = viewConfiguration.touchSlop
            while (true) {
                val change = awaitPointerEvent(PointerEventPass.Main).changes.firstOrNull { it.id == down.id } ?: break
                // Danh sách đã giành cử chỉ để cuộn -> nhả.
                if (!change.pressed) break
                // Giữ yên 180 ms rồi kéo: nút giữ lấy thao tác, danh sách không cuộn. Vuốt ngay: để danh sách cuộn.
                if (stretch && !change.isConsumed && change.uptimeMillis - down.uptimeMillis > 180 &&
                    (change.previousPosition - down.position).getDistance() <= slop) holding = true
                if (stretch && !holding && change.isConsumed && change.positionChangeIgnoreConsumed() != Offset.Zero) break
                finger = change.position
                val d = change.position - down.position
                val len = d.getDistance()
                if (stretch && len > 0f) scope.launch { pull.snapTo(d / len * (max * (1f - exp(-len / (max * 4f))))) }
                if (holding && len > slop) change.consume()
            }
            scope.launch { glow.animateTo(0f, tween(260)) }
            scope.launch { pull.animateTo(Offset.Zero, spring(dampingRatio = 0.4f, stiffness = 420f)) }
        }
    }
}

internal object LiquidDrag {
    var owner by mutableStateOf<Any?>(null)
    var home by mutableStateOf(Offset.Zero)
    var center by mutableStateOf(Offset.Zero)
    var radius by mutableFloatStateOf(0f)
}

/** Cổ giọt nước kiểu metaball: hai đường cong lõm tiếp tuyến với hai vòng tròn, cùng chất liệu và viền với nút. */
private fun DrawScope.drawNeck(a: Offset, b: Offset, r1: Float, r2: Float, k: Float) {
    val d = (b - a).getDistance()
    if (d <= abs(r1 - r2) + 1f || r1 <= 0f || r2 <= 0f) return
    val pi = PI.toFloat()
    val over = d < r1 + r2
    val u1 = if (over) acos(((r1 * r1 + d * d - r2 * r2) / (2 * r1 * d)).coerceIn(-1f, 1f)) else 0f
    val u2 = if (over) acos(((r2 * r2 + d * d - r1 * r1) / (2 * r2 * d)).coerceIn(-1f, 1f)) else 0f
    val angle = atan2(b.y - a.y, b.x - a.x)
    val spread = acos(((r1 - r2) / d).coerceIn(-1f, 1f))
    val v = 0.25f + 0.35f * k // càng xa càng thắt
    fun polar(t: Float, r: Float) = Offset(cos(t) * r, sin(t) * r)
    val t1 = angle + u1 + (spread - u1) * v
    val t2 = angle - u1 - (spread - u1) * v
    val t3 = angle + pi - u2 - (pi - u2 - spread) * v
    val t4 = angle - pi + u2 + (pi - u2 - spread) * v
    val p1 = a + polar(t1, r1)
    val p2 = a + polar(t2, r1)
    val p3 = b + polar(t3, r2)
    val p4 = b + polar(t4, r2)
    val h = min(v * 2.4f, (p1 - p3).getDistance() / (r1 + r2)) * min(1f, d * 2f / (r1 + r2))
    fun Path.curve(c1: Offset, c2: Offset, end: Offset) = cubicTo(c1.x, c1.y, c2.x, c2.y, end.x, end.y)
    val top = Path().apply { moveTo(p1.x, p1.y); curve(p1 + polar(t1 - pi / 2, r1 * h), p3 + polar(t3 + pi / 2, r2 * h), p3) }
    val bottom = Path().apply { moveTo(p4.x, p4.y); curve(p4 + polar(t4 - pi / 2, r2 * h), p2 + polar(t2 + pi / 2, r1 * h), p2) }
    val body = Path().apply {
        moveTo(p1.x, p1.y)
        curve(p1 + polar(t1 - pi / 2, r1 * h), p3 + polar(t3 + pi / 2, r2 * h), p3)
        lineTo(p4.x, p4.y)
        curve(p4 + polar(t4 - pi / 2, r2 * h), p2 + polar(t2 + pi / 2, r1 * h), p2)
        close()
    }
    val alpha = min(1f, k * 3f)
    // Chỉ tô phần khe giữa hai nút, không đè vào trong nút (tránh lộ đường ghép).
    val inside = Path().apply { addOval(Rect(a, r1)); addOval(Rect(b, r2)) }
    val bridge = Path().apply { op(body, inside, PathOperation.Difference) }
    drawPath(bridge, Color.White.copy(alpha = 0.78f * alpha))
    for (edge in listOf(top, bottom)) {
        drawPath(edge, Color.Black.copy(alpha = 0.10f * alpha), style = Stroke(3.dp.toPx()))
        drawPath(edge, Color.White.copy(alpha = alpha), style = Stroke(1.5.dp.toPx()))
    }
}

/** null = theo giao diện sáng/tối; khác null = màu chữ đã đảo theo nền phía sau. */
val LocalGlassInk = compositionLocalOf<Color?> { null }

/** Đo độ sáng phần nền ngay dưới phần tử (thu về 8x8 pixel, 4 lần/giây). true = chữ và kính phải đảo màu. */
@Composable
fun rememberBackdropInverted(state: LiquidGlassState?, dark: Boolean, bounds: () -> Rect?): Boolean {
    var inverted by remember(dark) { mutableStateOf(false) }
    if (state == null) return false
    val layer = rememberGraphicsLayer()
    val density = androidx.compose.ui.platform.LocalDensity.current
    LaunchedEffect(state, dark) {
        while (true) {
            val r = bounds()
            val src = state.sourceCoordinates?.takeIf { it.isAttached }?.positionInWindow()
            if (r != null && src != null && r.width >= 1f && r.height >= 1f) runCatching {
                layer.record(density, LayoutDirection.Ltr, IntSize(8, 8)) {
                    scale(8f / r.width, 8f / r.height, Offset.Zero) {
                        translate(src.x - r.left, src.y - r.top) { drawLayer(state.sourceLayer) }
                    }
                }
                val bmp = layer.toImageBitmap().asAndroidBitmap().copy(android.graphics.Bitmap.Config.ARGB_8888, false)
                val px = IntArray(64).also { bmp.getPixels(it, 0, 8, 0, 0, 8, 8) }
                val luma = px.map { Color(it).let { c -> (0.299f * c.red + 0.587f * c.green + 0.114f * c.blue) * c.alpha + (if (dark) 0f else 1f) * (1f - c.alpha) } }.average()
                // Có khoảng trễ để không nhấp nháy ở vùng xám.
                inverted = if (dark) luma > (if (inverted) 0.50 else 0.62) else luma < (if (inverted) 0.50 else 0.38)
            }
            delay(250)
        }
    }
    return inverted
}

/** Menu nở ra từ nút: giọt kéo dọc -> nở quá cỡ -> co về; nội dung phóng to + mờ rồi nét dần. */
@Composable
fun MorphMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier,
    state: LiquidGlassState?,
    dark: Boolean,
    glass: @Composable (Modifier, Dp, Boolean) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val x = remember { Animatable(0f) }
    val y = remember { Animatable(0f) }
    var shown by remember { mutableStateOf(false) }
    var right by remember { mutableStateOf(true) }
    var bottom by remember { mutableStateOf(false) }
    LaunchedEffect(expanded) {
        if (expanded) {
            shown = true
            launch { y.animateTo(1f, spring(0.62f, 520f)) }
            x.animateTo(1f, spring(0.68f, 300f))
        } else if (shown) {
            launch { x.animateTo(0f, tween(150)) }
            y.animateTo(0f, tween(180))
            shown = false
        }
    }
    var menuBounds by remember { mutableStateOf<Rect?>(null) }
    val inverted = rememberBackdropInverted(if (shown) state else null, dark) { menuBounds }
    if (!shown) return
    val provider = remember {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                right = anchorBounds.center.x > windowSize.width / 2
                bottom = anchorBounds.center.y > windowSize.height / 2
                val at = IntOffset(
                    (if (right) anchorBounds.right - popupContentSize.width else anchorBounds.left)
                        .coerceIn(0, max(0, windowSize.width - popupContentSize.width)),
                    (if (bottom) anchorBounds.bottom - popupContentSize.height else anchorBounds.top)
                        .coerceIn(0, max(0, windowSize.height - popupContentSize.height)),
                )
                menuBounds = Rect(at.x.toFloat(), at.y.toFloat(), (at.x + popupContentSize.width).toFloat(), (at.y + popupContentSize.height).toFloat())
                return at
            }
        }
    }
    Popup(provider, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true)) {
        val p = x.value.coerceIn(0f, 1f)
        val radius = lerp(100.dp, 24.dp, p)
        Layout(content = {
            glass(Modifier, radius, inverted)
            Column(
                Modifier.width(IntrinsicSize.Max).widthIn(min = 200.dp).verticalScroll(rememberScrollState())
                    .padding(vertical = 8.dp),
                content = {
                    val base = androidx.compose.material3.MaterialTheme.colorScheme
                    val ink = if (dark != inverted) Color.White else Color.Black
                    androidx.compose.material3.MaterialTheme(
                        colorScheme = if (inverted) base.copy(onSurface = ink, onSurfaceVariant = ink) else base,
                    ) { content() }
                },
            )
        }, modifier = modifier.graphicsLayer { alpha = (y.value * 5f).coerceIn(0f, 1f) }
            .clip(object : Shape {
                override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: androidx.compose.ui.unit.Density): Outline {
                    val w = lerpF(44f * density.density, size.width, x.value)
                    val h = lerpF(44f * density.density, size.height, y.value)
                    val left = if (right) size.width - w else 0f
                    val top = if (bottom) size.height - h else 0f
                    val r = with(density) { radius.toPx() }
                    return Outline.Rounded(RoundRect(left, top, left + w, top + h, CornerRadius(min(r, min(w, h) / 2f))))
                }
            })
        ) { m, c ->
            val body = m[1].measure(c.copy(minWidth = 0, minHeight = 0))
            val start = 44.dp.roundToPx()
            val w = lerpF(start.toFloat(), body.width.toFloat(), x.value).roundToInt().coerceAtLeast(1)
            val h = lerpF(start.toFloat(), body.height.toFloat(), y.value).roundToInt().coerceAtLeast(1)
            val back = m[0].measure(androidx.compose.ui.unit.Constraints.fixed(w, h))
            layout(body.width, body.height) {
                val left = if (right) body.width - w else 0
                val top = if (bottom) body.height - h else 0
                back.place(left, top)
                body.placeWithLayer(left + (w - body.width) / 2, top + (h - body.height) / 2) {
                    val q = x.value.coerceIn(0f, 1f)
                    scaleX = 1.4f - 0.4f * q
                    scaleY = scaleX
                    this.alpha = (q * 1.5f - 0.2f).coerceIn(0f, 1f)
                    val blur = (1f - q) * 14.dp.toPx()
                    renderEffect = if (android.os.Build.VERSION.SDK_INT >= 31 && blur > 0.5f) BlurEffect(blur, blur, TileMode.Decal) else null
                }
            }
        }
    }
}

private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t

/** Theo ngón tay trên thanh tab: khi viên kính tới gần mép phải thì phát tín hiệu để nút bên cạnh nối giọt nước. */
fun Modifier.navThumbLink(count: Int): Modifier = composed {
    var origin by remember { mutableStateOf(Offset.Zero) }
    val token = remember { Any() }
    DisposableEffect(Unit) { onDispose { if (LiquidDrag.owner === token) LiquidDrag.owner = null } }
    onGloballyPositioned { origin = it.positionInWindow() }
        .pointerInput(count) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var x = down.position.x
                while (true) {
                    val half = size.width / (2f * count)
                    val r = size.height * 0.45f
                    val c = origin + Offset(x.coerceIn(half, size.width - half), size.height / 2f)
                    LiquidDrag.radius = r
                    LiquidDrag.home = c
                    LiquidDrag.center = c
                    LiquidDrag.owner = token
                    val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) break
                    x = change.position.x
                }
                if (LiquidDrag.owner === token) LiquidDrag.owner = null
            }
        }
}
