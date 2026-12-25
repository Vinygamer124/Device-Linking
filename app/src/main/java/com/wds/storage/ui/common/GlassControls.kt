package com.wds.storage.ui.common

import com.wds.storage.ui.theme.motion
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.background
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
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
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.wds.storage.ui.theme.Ios
import io.github.liquidglass.LiquidGlass
import io.github.liquidglass.LiquidGlassDefaults
import io.github.liquidglass.LiquidGlassEngine
import io.github.liquidglass.LiquidGlassState
import io.github.liquidglass.LiquidGlassStyle
import io.github.liquidglass.liquidGlassSource
import io.github.liquidglass.components.liquidGlassFill
import io.github.liquidglass.rememberLiquidGlassState
import kotlin.math.abs
import kotlin.math.roundToInt

/*
 * Điều khiển kính cho nội dung NẰM TRONG danh sách cuộn (công tắc, thanh kéo, nút...).
 *
 * Kính khúc xạ thật cần một nguồn nằm phía sau, mà nguồn của cả màn hình chứa chính các điều khiển này nên không dùng
 * được (kính sẽ chụp lại chính nó). Vì vậy mỗi điều khiển tự có một nguồn nhỏ là rãnh của nó, và viên kính (thumb)
 * khúc xạ chính cái rãnh đó. Viên kính chỉ dựng khi đang giữ/kéo, giống iOS 26: lúc nghỉ là viên trắng có viền sáng,
 * lúc giữ nó phình ra và trong suốt. Nhờ vậy một màn hình có hàng chục công tắc vẫn chỉ có tối đa một bề mặt GL.
 *
 *  - Bản beta (liquidglass, OpenGL): nguồn cục bộ là [LiquidGlassState].
 *  - Làm mờ trực tiếp: nguồn cục bộ là [Backdrop] và viên kính dùng glassLens / gpuLens / cpuLens.
 *  - Cả hai tắt: viên kính vẽ bằng Compose (không lấy nền).
 */

/** Nguồn kính cục bộ của một điều khiển. Tối đa một trong hai trường khác null. */
@Stable
class LocalGlass(val beta: LiquidGlassState?, val backdrop: Backdrop?) {
    val active: Boolean get() = beta != null || backdrop != null
}

@Composable
fun rememberLocalGlass(): LocalGlass {
    val beta = GlassConfig.LIQUID_BETA
    val live = !beta && GlassConfig.LIVE_BLUR
    val state = rememberLiquidGlassState(LiquidGlassEngine.OpenGl)
    val backdrop = rememberBackdrop()
    return remember(beta, live, state, backdrop) {
        LocalGlass(if (beta) state else null, if (live) backdrop else null)
    }
}

/** Đánh dấu [this] là nguồn của [g]; [paint] vẽ nền đục (có vẽ lên màn hình, nên phải đúng màu thật). */
fun Modifier.localGlassSource(g: LocalGlass, paint: DrawScope.() -> Unit): Modifier = when {
    g.beta != null -> liquidGlassSource(g.beta, paint)
    g.backdrop != null -> backdropSource(g.backdrop).drawBehind(paint)
    else -> drawBehind(paint)
}

private fun Modifier.lensOver(b: Backdrop, shape: Shape, base: Color): Modifier {
    val tint = Color.White.copy(alpha = 0.10f)
    return if (Build.VERSION.SDK_INT >= 33) glassLens(b, shape, base, tint)
    else if (Build.VERSION.SDK_INT >= 31) gpuLens(b, shape, base, tint)
    else cpuLens(b, shape, base, tint)
}

/**
 * Viên trượt/công tắc. [glassOn] = đang giữ: dùng kính khúc xạ thật nếu có nguồn cục bộ; ngược lại viên trắng có viền.
 */
@Composable
internal fun GlassThumb(g: LocalGlass, glassOn: Boolean, base: Color, modifier: Modifier) {
    val shape = CircleShape
    when {
        glassOn && g.beta != null -> io.github.liquidglass.components.LiquidGlassThumb(g.beta, true, modifier)
        glassOn && g.backdrop != null -> Box(
            modifier
                .shadow(4.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.15f), spotColor = Color.Black.copy(alpha = 0.25f))
                .clip(shape)
                .lensOver(g.backdrop, shape, base),
        )
        else -> Box(
            modifier
                .shadow(3.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.15f), spotColor = Color.Black.copy(alpha = 0.25f))
                .glassFill(shape, if (glassOn) Color.White.copy(alpha = 0.72f) else Color.White),
        )
    }
}

/**
 * Chất liệu kính vẽ bằng Compose cho nút nằm trong nội dung: nền màu hơi trong, vệt sáng ở nửa trên, viền phản quang
 * mảnh sáng ở mép trên-trái. Dùng chung cho cả bản beta và làm mờ trực tiếp.
 */
fun Modifier.glassFill(shape: Shape, fill: Color): Modifier = background(fill, shape)

/**
 * Thanh kéo kiểu iOS 26: rãnh mảnh, phần đầy màu nhấn, viên trượt dạng viên thuốc; giữ để phình ra và hoá kính.
 * Thay cho Slider của Material.
 */
@Composable
fun GlassSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null,
    overMedia: Boolean = false,
) {
    val modifier = modifier.elastic(enabled, stretch = false, lit = false)
    val p = rememberGlassPalette()
    val c = Ios.colors
    val g = rememberLocalGlass()
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val change by rememberUpdatedState(onValueChange)
    val finished by rememberUpdatedState(onValueChangeFinished)
    val range by rememberUpdatedState(valueRange)
    var pressed by remember { mutableStateOf(false) }
    var widthPx by remember { mutableIntStateOf(0) }
    val grow by animateFloatAsState(if (pressed) 1f else 0f, motion(spring(dampingRatio = 0.7f, stiffness = 600f)), label = "sliderGrow")

    val baseColor = if (overMedia) Color.Transparent else c.card.copy(alpha = 0.82f).compositeOver(c.background)
    val trackColor = if (overMedia) Color.White.copy(alpha = 0.25f) else c.fill
    val active = p.blue
    val thumbW = 38.dp
    val thumbH = 26.dp
    val grown = 6.dp

    // Quy đổi dp sang px NGOÀI lambda vẽ: bên trong nó, toPx() của DrawScope có thể đệ quy vô hạn.
    val dpToPx = androidx.compose.ui.platform.LocalDensity.current.density
    val paint: DrawScope.() -> Unit = {
        drawRect(baseColor)
        val h = 6f * dpToPx
        val top = (size.height - h) / 2f
        drawRoundRect(trackColor, Offset(0f, top), Size(size.width, h), CornerRadius(h / 2f))
        val half = thumbW.value * dpToPx / 2f
        // Đầu phần xanh nằm giữa giọt; chỉ sát hai đầu mới đẩy hết ra mép.
        val push = ((fraction - 0.92f) / 0.08f).coerceAtLeast(0f) - ((0.08f - fraction) / 0.08f).coerceAtLeast(0f)
        val x = (half + (size.width - 2f * half) * fraction + push * half).coerceIn(0f, size.width)
        drawRoundRect(active, Offset(0f, top), Size(x, h), CornerRadius(h / 2f))
    }

    Box(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .onSizeChanged { widthPx = it.width }
            .semantics {
                role = Role.Button
                if (!enabled) disabled()
            }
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
                    // Chỉ giành cử chỉ khi kéo NGANG; vuốt dọc để trang cuộn và không đổi giá trị.
                    val start = awaitHorizontalTouchSlopOrCancellation(down.id) { ch, _ -> ch.consume() }
                    if (start != null) {
                        set(start.position.x)
                        horizontalDrag(start.id) { ch ->
                            set(ch.position.x)
                            ch.consume()
                        }
                        finished?.invoke()
                    } else {
                        val up = currentEvent.changes.firstOrNull { it.id == down.id }
                        if (up != null && !up.pressed && !up.isConsumed) { // chạm nhẹ
                            set(up.position.x)
                            finished?.invoke()
                        }
                    }
                    pressed = false
                }
            },
        contentAlignment = androidx.compose.ui.Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxSize().clip(CircleShape).localGlassSource(g, paint))
        val density = androidx.compose.ui.platform.LocalDensity.current
        val tw = with(density) { thumbW.toPx() } + with(density) { grown.toPx() } * grow
        val travel = (widthPx - with(density) { thumbW.toPx() }).coerceAtLeast(0f)
        GlassThumb(
            g, pressed, baseColor,
            Modifier
                .offset { IntOffset((travel * fraction - (tw - with(density) { thumbW.toPx() }) / 2f).roundToInt(), 0) }
                .width(with(density) { tw.toDp() })
                .height(thumbH + 4.dp * grow),
        )
    }
}
