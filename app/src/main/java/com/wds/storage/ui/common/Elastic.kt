package com.wds.storage.ui.common

import com.wds.storage.ui.theme.motion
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
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.*
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import androidx.compose.ui.zIndex
import com.wds.storage.ui.theme.DisplayPrefs
import com.wds.storage.ui.theme.Ios
import io.github.liquidglass.LiquidGlassState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*

/** Nhấn: sáng tối đa 25% quanh ngón tay. Kéo: giãn theo hướng kéo rồi nảy về. Không consume nên không chặn cuộn/click. */
fun Modifier.elastic(
    enabled: Boolean = true,
    stretch: Boolean = true,
    lit: Boolean = true,
    shine: Float = 0.25f,
    corner: Dp = 28.dp,
    /** true = bắt cử chỉ trước phần tử con (ô nhập chữ), kéo quá ngưỡng thì giành lấy. */
    overChildren: Boolean = false,
): Modifier = composed {
    val scope = rememberCoroutineScope()
    val pull = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val glow = remember { Animatable(0f) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    if (!enabled) return@composed this
    this
    .zIndex(if (pull.value.getDistance() > 1f) 1f else 0f)
    .graphicsLayer {
        val o = pull.value
        val max = (if (stretch) 34.dp else 14.dp).toPx()
        translationX = o.x * GlassConfig.ELASTIC
        translationY = o.y * GlassConfig.ELASTIC
        scaleX = 1f + (abs(o.x) - abs(o.y) * 0.5f) / max * 0.10f * GlassConfig.ELASTIC
        scaleY = 1f + (abs(o.y) - abs(o.x) * 0.5f) / max * 0.10f * GlassConfig.ELASTIC
    }.drawWithContent {
        drawContent()
        if (lit && glow.value > 0f) drawRoundRect(
            Brush.radialGradient(
                listOf(Color.White.copy(alpha = glow.value), Color.White.copy(alpha = glow.value * 0.3f)),
                center = finger, radius = size.maxDimension * 0.8f,
            ),
            cornerRadius = CornerRadius(min(size.minDimension / 2f, corner.toPx())),
        )
    }.pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = if (overChildren) PointerEventPass.Initial else PointerEventPass.Main)
            finger = down.position
            scope.launch { glow.animateTo(shine * GlassConfig.SHINE * 2f, tween(90)) }
            val max = (if (stretch) 34.dp else 14.dp).toPx()
            var holding = false
            val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
            var fling = Offset.Zero
            val slop = viewConfiguration.touchSlop
            while (true) {
                val change = awaitPointerEvent(if (overChildren) PointerEventPass.Initial else PointerEventPass.Main).changes.firstOrNull { it.id == down.id } ?: break
                // Danh sách đã giành cử chỉ để cuộn -> nhả.
                tracker.addPosition(change.uptimeMillis, change.position)
                if (!change.pressed) {
                    // Nhả tay khi đang vuốt nhanh: truyền đà vào lò xo.
                    if (stretch && !change.isConsumed) {
                        val v = tracker.calculateVelocity()
                        val limit = max * 30f
                        fling = Offset((v.x * 0.2f).coerceIn(-limit, limit), (v.y * 0.2f).coerceIn(-limit, limit))
                    }
                    break
                }
                // Giữ yên 180 ms rồi kéo: nút giữ lấy thao tác, danh sách không cuộn. Vuốt ngay: để danh sách cuộn.
                if (stretch && !change.isConsumed && change.uptimeMillis - down.uptimeMillis > 180 &&
                    (change.previousPosition - down.position).getDistance() <= slop) holding = true
                if (stretch && !holding && change.isConsumed && change.positionChangeIgnoreConsumed() != Offset.Zero) break
                if (overChildren && (change.position - down.position).getDistance() > slop) holding = true
                finger = change.position
                val d = change.position - down.position
                val len = d.getDistance()
                if (stretch && len > 0f && !DisplayPrefs.reduceMotion) {
                    // Kéo càng nhanh giãn càng mạnh (tối đa gấp đôi).
                    val v = tracker.calculateVelocity()
                    val boost = 1f + (Offset(v.x, v.y).getDistance() / (1500.dp.toPx())).coerceAtMost(1f)
                    val target = d / len * (max * (1f - exp(-len / (max * 4f))) * boost)
                    scope.launch { pull.animateTo(target, spring(dampingRatio = 0.55f, stiffness = 1400f)) }
                }
                if (holding && len > slop) change.consume()
            }
            scope.launch { glow.animateTo(0f, tween(260)) }
            scope.launch { pull.animateTo(Offset.Zero, spring(dampingRatio = 0.35f, stiffness = 500f), initialVelocity = fling) }
        }
    }
}

/** null = theo giao diện sáng/tối; khác null = màu chữ đã đảo theo nền phía sau. */
val LocalGlassInk = compositionLocalOf<Color?> { null }

/** Đo độ sáng phần nền ngay dưới phần tử (thu về 8x8 pixel, 4 lần/giây). true = chữ và kính phải đảo màu. */
@Composable
fun rememberBackdropInverted(state: LiquidGlassState?, dark: Boolean, bounds: () -> Rect?): Boolean {
    var inverted by remember(dark) { mutableStateOf(false) }
    if (state == null || !GlassConfig.ADAPT) return false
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
    /** Khác null: menu nằm hẳn dưới nút, cách mép dưới nút một khoảng này (không đè lên nút). */
    gapBelow: Dp? = null,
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
            launch { y.animateTo(1f, motion(spring(0.62f, 520f))) }
            x.animateTo(1f, motion(spring(0.68f, 300f)))
        } else if (shown) {
            launch { x.animateTo(0f, motion(tween(150))) }
            y.animateTo(0f, motion(tween(180)))
            shown = false
        }
    }
    var menuBounds by remember { mutableStateOf<Rect?>(null) }
    val inverted = rememberBackdropInverted(if (shown) state else null, dark) { menuBounds }
    if (!shown) return
    val density = androidx.compose.ui.platform.LocalDensity.current.density
    val provider = remember(density, gapBelow) {
        object : PopupPositionProvider {
            override fun calculatePosition(anchorBounds: IntRect, windowSize: IntSize, layoutDirection: LayoutDirection, popupContentSize: IntSize): IntOffset {
                val pad = (MENU_PULL_ROOM.value * density).roundToInt()
                val w = popupContentSize.width - pad * 2
                val h = popupContentSize.height - pad * 2
                right = anchorBounds.center.x > windowSize.width / 2
                bottom = gapBelow == null && anchorBounds.center.y > windowSize.height / 2
                val at = IntOffset(
                    (if (right) anchorBounds.right - w else anchorBounds.left).coerceIn(0, max(0, windowSize.width - w)),
                    (when {
                        gapBelow != null -> anchorBounds.bottom + (gapBelow.value * density).roundToInt()
                        bottom -> anchorBounds.bottom - h
                        else -> anchorBounds.top
                    }).coerceIn(0, max(0, windowSize.height - h)),
                )
                menuBounds = Rect(at.x.toFloat(), at.y.toFloat(), (at.x + w).toFloat(), (at.y + h).toFloat())
                return IntOffset(at.x - pad, at.y - pad)
            }
        }
    }
    Popup(provider, onDismissRequest = onDismiss, properties = PopupProperties(focusable = true, clippingEnabled = false)) {
        val p = x.value.coerceIn(0f, 1f)
        val radius = lerp(100.dp, 24.dp, p)
        // Room around the menu so the elastic pull is not cut off by the popup window.
        Box(
            Modifier.pointerInput(Unit) {
                detectTapGestures { at ->
                    val pad = MENU_PULL_ROOM.toPx()
                    if (at.x < pad || at.y < pad || at.x > size.width - pad || at.y > size.height - pad) onDismiss()
                }
            }.padding(MENU_PULL_ROOM),
        ) {
        Layout(content = {
            glass(Modifier, 24.dp, inverted)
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
        }, modifier = modifier.elastic(shine = 0.5f, corner = 24.dp).graphicsLayer { alpha = (y.value * 5f).coerceIn(0f, 1f) }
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
            val back = m[0].measure(androidx.compose.ui.unit.Constraints.fixed(body.width, body.height))
            layout(body.width, body.height) {
                val left = if (right) body.width - w else 0
                val top = if (bottom) body.height - h else 0
                back.place(0, 0)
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
}

private val MENU_PULL_ROOM = 36.dp

private fun lerpF(a: Float, b: Float, t: Float) = a + (b - a) * t

