package io.github.liquidglass.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import io.github.liquidglass.LiquidGlass
import io.github.liquidglass.LiquidGlassDefaults
import io.github.liquidglass.LiquidGlassEngine
import io.github.liquidglass.LiquidGlassStyle
import io.github.liquidglass.liquidGlassSource
import io.github.liquidglass.rememberLiquidGlassState
import kotlin.math.roundToInt

/*
 * Controls for content that scrolls INSIDE the screen's own glass source (settings lists, forms).
 *
 * A glass surface can never sit inside the source it samples, so each control owns a tiny local source, its
 * track, and the thumb refracts that. Like iOS 26 the thumb is a plain white pill at rest and turns into
 * clear glass only while held, so a screen full of switches still has at most one GL surface alive.
 */

/** An iOS 26 style switch for in-content use: coloured track, thumb that becomes refractive glass while held. */
@Composable
public fun LiquidGlassInlineSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    checkedColor: Color = Color(0xFF34C759),
    uncheckedColor: Color = Color(0xFFE9E9EB),
) {
    val state = rememberLiquidGlassState(LiquidGlassEngine.OpenGl)
    var pressed by remember { mutableStateOf(false) }
    val position by animateFloatAsState(
        if (checked) 1f else 0f, spring(dampingRatio = 0.8f, stiffness = 500f), label = "inlineSwitch",
    )
    val widen by animateFloatAsState(if (pressed) 1f else 0f, spring(0.7f, 600f), label = "inlineSwitchWiden")
    val track = lerp(uncheckedColor, checkedColor, position.coerceIn(0f, 1f))
    val density = LocalDensity.current
    val trackW = 51.dp
    val trackH = 31.dp
    val pad = 2.dp
    val thumb = trackH - pad * 2
    val travel = with(density) { (trackW - pad * 2 - thumb).toPx() }
    val latest by rememberUpdatedState(onCheckedChange)
    Box(
        modifier
            .size(trackW, trackH)
            .alpha(if (enabled) 1f else 0.4f)
            .clip(CircleShape)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onCheckedChange)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    do {
                        val event = awaitPointerEvent()
                    } while (event.changes.any { it.pressed })
                    pressed = false
                }
            },
    ) {
        Box(Modifier.fillMaxSize().liquidGlassSource(state, background = { drawRect(track) }))
        LiquidGlassThumb(
            state, pressed,
            Modifier
                .offset { IntOffset((with(density) { pad.toPx() } + travel * position - with(density) { 5.dp.toPx() } * widen * position).roundToInt(), with(density) { pad.toPx() }.roundToInt()) }
                .width(thumb + 5.dp * widen)
                .height(thumb),
        )
    }
}

/** A slider for in-content use: thin track, pill thumb that grows and becomes refractive glass while dragged. */
@Composable
public fun LiquidGlassInlineSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
    activeColor: Color = Color(0xFF0088FF),
    trackColor: Color = Color(0xFFE9E9EB),
    surfaceColor: Color = Color.White,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val state = rememberLiquidGlassState(LiquidGlassEngine.OpenGl)
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val change by rememberUpdatedState(onValueChange)
    val finished by rememberUpdatedState(onValueChangeFinished)
    val range by rememberUpdatedState(valueRange)
    var pressed by remember { mutableStateOf(false) }
    var widthPx by remember { mutableIntStateOf(0) }
    val grow by animateFloatAsState(if (pressed) 1f else 0f, spring(0.7f, 600f), label = "inlineSliderGrow")
    val density = LocalDensity.current
    val thumbW = 38.dp
    Box(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .alpha(if (enabled) 1f else 0.4f)
            .onSizeChanged { widthPx = it.width }
            .semantics { role = Role.Button }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val half = thumbW.toPx() / 2f
                    fun set(x: Float) {
                        val f = ((x - half) / (size.width - half * 2f).coerceAtLeast(1f)).coerceIn(0f, 1f)
                        change(range.start + f * (range.endInclusive - range.start))
                    }
                    pressed = true
                    set(down.position.x)
                    drag(down.id) { ch ->
                        set(ch.position.x)
                        ch.consume()
                    }
                    pressed = false
                    finished?.invoke()
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier.fillMaxSize().liquidGlassSource(state, background = {
                drawRect(surfaceColor)
                val h = 6f * density.density
                val top = (size.height - h) / 2f
                drawRoundRect(trackColor, Offset(0f, top), Size(size.width, h), CornerRadius(h / 2f))
                val half = thumbW.value * density.density / 2f
                val x = half + (size.width - half * 2f).coerceAtLeast(0f) * fraction
                drawRoundRect(activeColor, Offset(0f, top), Size(x, h), CornerRadius(h / 2f))
            }),
        )
        val thumbPx = with(density) { thumbW.toPx() }
        val extra = with(density) { 6.dp.toPx() } * grow
        LiquidGlassThumb(
            state, pressed,
            Modifier
                .offset { IntOffset(((widthPx - thumbPx).coerceAtLeast(0f) * fraction - extra / 2f).roundToInt(), 0) }
                .width(with(density) { (thumbPx + extra).toDp() })
                .height(26.dp + 4.dp * grow),
        )
    }
}
