package com.wds.storage.ui.common

import com.wds.storage.ui.theme.motion
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.roundToInt

/** Spring dùng chung cho mọi viên thuốc trượt: mượt, chỉ nảy rất nhẹ ở cuối (giống iOS). */
internal fun <T> slideSpring() = motion(spring<T>(dampingRatio = 0.82f, stiffness = 420f))

/**
 * Trạng thái của một "viên trượt" (thumb của segmented control, viên chọn của tab bar).
 *
 * - Chạm vào ô nào thì viên trượt chạy sang ô đó bằng spring.
 * - Đặt ngón vào viên rồi kéo: viên bám theo ngón tay (không có animation trễ), thả ra thì hít vào ô gần nhất.
 * - Trong lúc giữ, [pressed] = true để vẽ viên phình nhẹ như iOS.
 */
@Stable
class SlideState(private val scope: CoroutineScope) {
    internal val anim = Animatable(0f)
    var dragX by mutableStateOf<Float?>(null)
        internal set
    var pressed by mutableStateOf(false)
        internal set
    var segW by mutableFloatStateOf(0f)
        internal set

    internal var count = 1
    internal var selected = 0
    internal var onSelect: (Int) -> Unit = {}
    internal var placed = false

    /** Vị trí hiện tại (px) của mép trái viên trượt, đọc trong lambda vẽ/offset để không phải recompose. */
    val x: Float get() = dragX ?: anim.value

    /** Ô mà viên trượt đang nằm gần nhất (dùng để đổi màu chữ theo viên trượt khi đang kéo). */
    val visualIndex: Int
        get() = if (segW <= 0f) selected else (x / segW).roundToInt().coerceIn(0, (count - 1).coerceAtLeast(0))

    internal fun settle(index: Int) {
        scope.launch {
            val from = x
            anim.snapTo(from)
            dragX = null
            anim.animateTo(index * segW, slideSpring())
        }
    }
}

@Composable
fun rememberSlideState(count: Int, selected: Int, onSelect: (Int) -> Unit): SlideState {
    val scope = rememberCoroutineScope()
    val state = remember { SlideState(scope) }
    val sel = selected.coerceIn(0, (count - 1).coerceAtLeast(0))
    state.count = count
    state.selected = sel
    state.onSelect = onSelect
    // Khi lựa chọn đổi từ bên ngoài (ví dụ điều hướng), viên trượt chạy theo; lần đầu thì đặt thẳng, không animation.
    LaunchedEffect(sel, state.segW, count) {
        val w = state.segW
        if (w <= 0f || state.dragX != null) return@LaunchedEffect
        if (!state.placed) {
            state.anim.snapTo(sel * w)
            state.placed = true
        } else if (state.anim.targetValue != sel * w) {
            state.anim.animateTo(sel * w, slideSpring())
        }
    }
    return state
}

/**
 * Cử chỉ chọn kiểu iOS. [padPx] là lề giữa mép vùng nhận cử chỉ và ô đầu tiên.
 * Cuộn dọc của cha vẫn hoạt động: chỉ tiêu thụ sự kiện khi ngón tay đã kéo ngang quá ngưỡng.
 */
fun Modifier.slideSelect(state: SlideState, padPx: Float): Modifier = pointerInput(state, padPx) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val w = state.segW
        val n = state.count
        if (w <= 0f || n < 1) return@awaitEachGesture

        state.pressed = true
        val startX = down.position.x - padPx
        val left = state.x
        val onThumb = startX >= left && startX <= left + w
        val grab = if (onThumb) startX - left - w / 2f else 0f
        val maxX = w * (n - 1)
        val slop = viewConfiguration.touchSlop
        var moved = false

        val completed = drag(down.id) { change ->
            val x = change.position.x - padPx
            if (!moved && abs(x - startX) > slop) moved = true
            if (moved) {
                state.dragX = (x - w / 2f - grab).coerceIn(0f, maxX)
                change.consume()
            }
        }

        state.pressed = false
        val index = when {
            !completed -> state.selected
            moved -> (state.x / w).roundToInt()
            else -> floor(startX / w).toInt()
        }.coerceIn(0, n - 1)

        state.settle(index)
        if (completed && index != state.selected) state.onSelect(index)
    }
}
