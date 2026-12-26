package io.github.liquidglass.components

import io.github.liquidglass.internal.recordSafe
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.graphicsLayer
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Constraints
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.liquidglass.LiquidGlass
import io.github.liquidglass.LiquidGlassDefaults
import io.github.liquidglass.LiquidGlassState
import io.github.liquidglass.LiquidGlassStyle

/** A capsule button made of glass. */
@Composable
public fun LiquidGlassButton(
    state: LiquidGlassState,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: LiquidGlassStyle = LiquidGlassStyle.Regular,
    content: @Composable RowScope.() -> Unit,
) {
    LiquidGlass(
        state = state,
        modifier = modifier.defaultMinSize(minWidth = 64.dp, minHeight = 48.dp),
        style = style,
        cornerRadius = LiquidGlassDefaults.Capsule,
        interactive = true,
        onClick = onClick,
    ) {
        Row(
            Modifier.padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** A glass-tracked switch. */
@Composable
public fun LiquidGlassSwitch(
    state: LiquidGlassState,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    checkedColor: Color = Color(0xFF30D158),
) {
    val position by animateFloatAsState(
        targetValue = if (checked) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 500f),
        label = "switch",
    )
    LiquidGlass(
        state = state,
        modifier = modifier
            .size(width = 64.dp, height = 32.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange),
        style = if (checked) LiquidGlassStyle.tinted(checkedColor).copy(tint = checkedColor.copy(alpha = 0.9f))
        else LiquidGlassStyle.Clear.copy(tint = Color.Gray.copy(alpha = 0.45f)),
        cornerRadius = LiquidGlassDefaults.Capsule,
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier
                .padding(2.dp)
                .offset(x = 22.dp * position)
                .size(width = 38.dp, height = 28.dp)
                .shadow(3.dp, CircleShape)
                .background(Color.White, CircleShape),
        )
    }
}

/** A continuous slider with a glass track. */
@Composable
public fun LiquidGlassSlider(
    state: LiquidGlassState,
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
    activeColor: Color = Color(0xFF0A84FF),
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val span = valueRange.endInclusive - valueRange.start
    require(span > 0f) { "valueRange must not be empty" }
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val change by rememberUpdatedState(onValueChange)
    val finished by rememberUpdatedState(onValueChangeFinished)
    val range by rememberUpdatedState(valueRange)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var dragging by remember { mutableStateOf(false) }
    val grow by animateFloatAsState(if (dragging) 1f else 0f, label = "thumb")

    fun valueAt(x: Float, width: Float, inset: Float): Float {
        val raw = ((x - inset) / (width - inset * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)
        val directed = if (rtl) 1f - raw else raw
        return range.start + directed * (range.endInclusive - range.start)
    }

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(44.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(value, valueRange)
                if (!enabled) disabled()
                setProgress {
                    if (!enabled) return@setProgress false
                    change(it.coerceIn(range.start, range.endInclusive))
                    finished?.invoke()
                    true
                }
            }
            .pointerInput(enabled, rtl) {
                if (!enabled) return@pointerInput
                detectTapGestures {
                    change(valueAt(it.x, size.width.toFloat(), 18.dp.toPx()))
                    finished?.invoke()
                }
            }
            .pointerInput(enabled, rtl) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures(
                    onDragStart = { dragging = true },
                    onDragEnd = {
                        dragging = false
                        finished?.invoke()
                    },
                    onDragCancel = { dragging = false },
                ) { pointer, _ ->
                    pointer.consume()
                    change(valueAt(pointer.position.x, size.width.toFloat(), 18.dp.toPx()))
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        val thumb: Dp = 36.dp
        val travel = (maxWidth - thumb).coerceAtLeast(0.dp)
        LiquidGlass(
            state = state,
            modifier = Modifier.fillMaxWidth().height(10.dp),
            style = LiquidGlassStyle.Clear.copy(shadowRadius = 0.dp, tint = Color.Gray.copy(alpha = 0.4f)),
            cornerRadius = LiquidGlassDefaults.Capsule,
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.width(thumb / 2 + travel * fraction).height(10.dp).background(activeColor, CircleShape))
        }
        Box(
            Modifier
                .offset(x = travel * fraction)
                .size(width = thumb, height = 24.dp + 4.dp * grow)
                .shadow(4.dp, CircleShape)
                .background(Color.White.copy(alpha = 1f - 0.35f * grow), CircleShape),
        )
    }
}

/** One destination of a [LiquidGlassNavigationBar]. */
@Immutable
public data class LiquidGlassNavigationItem(
    val label: String,
    val icon: @Composable (tint: Color) -> Unit,
)

/**
 * A floating tab bar with a glass lens that can be dragged between destinations.
 * The lens swells while held, stretches with speed and snaps to the nearest tab on release.
 */
@Composable
public fun LiquidGlassNavigationBar(
    state: LiquidGlassState,
    items: List<LiquidGlassNavigationItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    style: LiquidGlassStyle = LiquidGlassStyle.Regular,
    selectedColor: Color = Color(0xFF64D2FF),
    labelStyle: TextStyle = TextStyle(fontSize = 11.sp),
    /** 0..1: thân thanh vươn sang nút bên cạnh để merge. Chỉ dành cho animation, không nối với ngón tay. */
    mergeProgress: () -> Float = { 0f },
) {
    require(items.isNotEmpty()) { "items must not be empty" }
    val last = items.lastIndex
    val selected = selectedIndex.coerceIn(0, last)
    val currentSelected by rememberUpdatedState(selected)
    val select by rememberUpdatedState(onSelect)
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val position = remember { Animatable(selected.toFloat()) }
    val press = remember { Animatable(0f) }
    var held by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val slide = spring<Float>(dampingRatio = 0.86f, stiffness = 380f)

    LaunchedEffect(selected, held, last) {
        if (held) return@LaunchedEffect
        // Stay swollen while travelling, then settle with a wobble. This makes a quick tap visible too.
        if (abs(position.value - selected) > 0.01f) {
            launch { press.animateTo(1f, spring(0.85f, 700f)) }
            position.animateTo(selected.toFloat(), slide)
        }
        press.animateTo(0f, spring(0.75f, 300f))
    }

    Box(
        modifier
            .fillMaxWidth()
            .height(68.dp)
.pointerInput(items.size, rtl) {
                val edge = 5.dp.toPx()
                fun positionAt(x: Float): Float {
                    val width = size.width - edge * 2
                    val directed = if (rtl) size.width - x - edge else x - edge
                    return (directed / (width / items.size) - 0.5f).coerceIn(0f, last.toFloat())
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    held = true
                    var target = positionAt(down.position.x)
                    var cancelled = true
                    scope.launch { press.animateTo(1f, spring(0.8f, 500f)) }
                    scope.launch { position.animateTo(target, slide) }
                    try {
                        while (true) {
                            val change = awaitPointerEvent().changes
                                .firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                cancelled = change.isConsumed
                                change.consume()
                                break
                            }
                            if (change.positionChanged()) {
                                target = positionAt(change.position.x)
                                change.consume()
                                scope.launch {
                                    position.animateTo(target, spring(0.9f, 900f))
                                }
                            }
                        }
                    } finally {
                        val index = if (cancelled) currentSelected else target.roundToInt()
                        // The effect above moves the lens and releases the swell.
                        held = false
                        if (!cancelled && index != currentSelected) select(index)
                    }
                }
            },
    ) {
        LiquidGlass(
            state = state,
            modifier = Modifier.matchParentSize().graphicsLayer {
                transformOrigin = TransformOrigin(0f, 0.5f)
                scaleX = 1f + 0.025f * mergeProgress().coerceIn(0f, 1f)
            },
            style = style,
            cornerRadius = LiquidGlassDefaults.Capsule,
            mergeable = true,
        )

        // Giọt nước luôn nằm trong thanh; vẽ bằng Compose nên không có khung hình cũ bị kéo giãn.
        fun DrawScope.lens(): RoundRect {
            val inset = 5.dp.toPx()
            val item = (size.width - inset * 2) / items.size
            val p = press.value.coerceIn(0f, 1f)
            val stretch = (abs(position.velocity) / 8f).coerceAtMost(1f)
            val margin = inset - 13.dp.toPx() * p // giữ: nhô 8dp ra ngoài thanh
            val w = (item * (1f + 0.18f * p + 0.08f * stretch)).coerceAtMost(size.width - margin * 2)
            val h = size.height - margin * 2 - 1.5.dp.toPx() * stretch
            val center = inset + item * (position.value + 0.5f)
            val cx = if (rtl) size.width - center else center
            val left = (cx - w / 2).coerceIn(margin, size.width - margin - w)
            val top = (size.height - h) / 2
            return RoundRect(left, top, left + w, top + h, CornerRadius(h / 2))
        }
        Canvas(Modifier.matchParentSize()) {
            val r = lens()
            val path = Path().apply { addRoundRect(r) }
            // Dark ink means a light bar: a white droplet would disappear there, so shade it instead.
            val light = style.contentColor.luminance() < 0.5f
            val shade = if (light) Color.Black else Color.White
            drawPath(path, shade.copy(alpha = if (held) 0.06f else if (light) 0.085f else 0.13f))
            drawPath(
                path,
                Brush.linearGradient(
                    if (light) listOf(Color.Black.copy(alpha = 0.16f), Color.Black.copy(alpha = 0.06f), Color.Black.copy(alpha = 0.12f))
                    else listOf(Color.White.copy(alpha = 0.55f), Color.Transparent, Color.White.copy(alpha = 0.3f)),
                    start = Offset(r.left, r.top), end = Offset(r.right, r.bottom),
                ),
                style = Stroke(1.2.dp.toPx()),
            )
        }

        val refract = remember { if (Build.VERSION.SDK_INT >= 33) DropletLens() else null }
        val lensLayer = rememberGraphicsLayer()
        Row(
            Modifier
                .matchParentSize()
                .drawWithContent {
                    // Toạ độ thanh = toạ độ Row vì Row phủ kín thanh (padding đặt sau).
                    val r = lens()
                    val path = Path().apply { addRoundRect(r) }
                    clipPath(path, ClipOp.Difference) { this@drawWithContent.drawContent() }
                    val p = press.value.coerceIn(0f, 1f)
                    val barWidth = size.width
                    val barHeight = size.height
                    fun DrawScope.magnified() {
                        val k = 1.06f + 0.14f * p
                        drawIntoCanvas { canvas ->
                            val paint = Paint().apply { colorFilter = ColorFilter.tint(selectedColor) }
                            canvas.saveLayer(Rect(0f, 0f, barWidth, barHeight), paint)
                            scale(k, k, Offset((r.left + r.right) / 2, barHeight / 2)) { this@drawWithContent.drawContent() }
                            canvas.restore()
                        }
                    }
                    if (Build.VERSION.SDK_INT >= 33 && refract != null && p > 0.01f) {
                        val pad = 16.dp.roundToPx()
                        lensLayer.renderEffect = refract.effect(r, pad.toFloat(), p, density)
                        lensLayer.topLeft = IntOffset(0, -pad)
                        recordSafe(lensLayer, IntSize(barWidth.roundToInt(), barHeight.roundToInt() + pad * 2)) {
                            translate(0f, pad.toFloat()) {
                                // Viền thanh nằm trong ảnh nguồn để mép trên/dưới của giọt bẻ cong nó.
                                drawRoundRect(
                                    style.contentColor.copy(alpha = 0.22f * p),
                                    size = Size(barWidth, barHeight),
                                    cornerRadius = CornerRadius(barHeight / 2),
                                    style = Stroke(1.5.dp.toPx()),
                                )
                                magnified()
                            }
                        }
                        drawLayer(lensLayer)
                    } else {
                        clipPath(path) { magnified() }
                    }
                }
                .padding(5.dp)
                .selectableGroup()
        ) {
            items.forEachIndexed { index, item ->
                val tint = style.contentColor
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .semantics(mergeDescendants = true) {
                            this.selected = index == selectedIndex
                            role = Role.Tab
                            onClick {
                                select(index)
                                true
                            }
                        },
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    item.icon(tint)
                    BasicText(item.label, style = labelStyle.copy(color = tint))
                }
            }
        }

    }
}

/** Khúc xạ quanh TOÀN BỘ mép giọt (trên, dưới, hai bên), có tán sắc và viền sáng. Android 13+. */
@RequiresApi(33)
private class DropletLens {
    private val shader = RuntimeShader(DROPLET)

    fun effect(r: RoundRect, pad: Float, press: Float, density: Float): androidx.compose.ui.graphics.RenderEffect {
        shader.setFloatUniform("center", (r.left + r.right) / 2, (r.top + r.bottom) / 2 + pad)
        shader.setFloatUniform("halfSize", r.width / 2, r.height / 2)
        shader.setFloatUniform("bezel", r.height * 0.28f)
        shader.setFloatUniform("bend", 14f * density * press)
        shader.setFloatUniform("px", density)
        shader.setFloatUniform("press", press)
        return android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    }
}

private const val DROPLET = """
uniform shader content;
uniform float2 center;
uniform float2 halfSize;
uniform float bezel;
uniform float bend;
uniform float px;
uniform float press;

float sd(float2 p) {
    float r = halfSize.y;
    float2 q = abs(p) - halfSize + r;
    return min(max(q.x, q.y), 0.0) + length(max(q, float2(0.0))) - r;
}

half4 main(float2 xy) {
    float2 p = xy - center;
    float d = sd(p);
    if (d > 0.5) return half4(0.0);
    float2 g = float2(sd(p + float2(1.0, 0.0)) - sd(p - float2(1.0, 0.0)),
                      sd(p + float2(0.0, 1.0)) - sd(p - float2(0.0, 1.0)));
    float2 n = g / max(length(g), 0.0001);
    float t = 1.0 - clamp(-d / bezel, 0.0, 1.0);
    float shift = bend * t * t;
    float2 q = xy - n * shift;
    float2 fringe = n * shift * 0.18;
    half4 c = content.eval(q);
    half4 red = content.eval(q - fringe);
    half4 blue = content.eval(q + fringe);
    c = half4(red.r, c.g, blue.b, max(c.a, max(red.a, blue.a)));

    float edge = 1.0 - smoothstep(0.0, 2.0 * px, -d);
    float facing = abs(dot(n, float2(0.3, -0.954)));
    float light = press * (edge * (0.12 + 0.45 * facing * facing) + 0.07 * t * t * t * facing);
    c += half4(light) * (1.0 - c);
    return c * clamp(0.5 - d, 0.0, 1.0);
}
"""
