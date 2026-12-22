package io.github.liquidglass.components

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
    val slide = spring<Float>(dampingRatio = 0.72f, stiffness = 380f)

    LaunchedEffect(selected, held, last) {
        if (held) return@LaunchedEffect
        // Stay swollen while travelling, then settle with a wobble. This makes a quick tap visible too.
        if (abs(position.value - selected) > 0.01f) {
            launch { press.animateTo(1f, spring(0.6f, 700f)) }
            position.animateTo(selected.toFloat(), slide)
        }
        press.animateTo(0f, spring(0.4f, 300f))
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
                    scope.launch { press.animateTo(1f, spring(0.6f, 500f)) }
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
                // Giữ giọt ở gần nút bên phải: thân thanh vươn sang để hai mảnh kính dính thật.
                val near = ((position.value / (items.size - 1).coerceAtLeast(1) - 0.5f) * 2f).coerceIn(0f, 1f)
                transformOrigin = TransformOrigin(0f, 0.5f)
                scaleX = 1f + 0.025f * near * press.value.coerceIn(0f, 1f)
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
            val margin = inset - 3.dp.toPx() * p
            val w = (item * (1f + 0.08f * p + 0.3f * stretch)).coerceAtMost(size.width - margin * 2)
            val h = size.height - margin * 2 - 6.dp.toPx() * stretch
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

        Row(
            Modifier
                .matchParentSize()
                .drawWithContent {
                    // Toạ độ thanh = toạ độ Row vì Row phủ kín thanh (padding đặt sau).
                    val r = lens()
                    val path = Path().apply { addRoundRect(r) }
                    clipPath(path, ClipOp.Difference) { this@drawWithContent.drawContent() }
                    clipPath(path) {
                        val k = 1.06f + 0.14f * press.value.coerceIn(0f, 1f)
                        drawIntoCanvas { canvas ->
                            val paint = Paint().apply { colorFilter = ColorFilter.tint(selectedColor) }
                            canvas.saveLayer(Rect(0f, 0f, size.width, size.height), paint)
                            scale(k, k, Offset((r.left + r.right) / 2, size.height / 2)) { this@drawWithContent.drawContent() }
                            canvas.restore()
                        }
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
