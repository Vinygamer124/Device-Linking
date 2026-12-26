package io.github.liquidglass.internal

import android.view.View
import android.view.ViewTreeObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.liquidglass.LiquidGlassStyle
import kotlin.math.max
import kotlin.math.min

/** One more neighbour, in the pane's own pixels. */
internal data class PeerBox(
    val x: Float = 0f,
    val y: Float = 0f,
    val halfWidth: Float = 0f,
    val halfHeight: Float = 0f,
    val radius: Float = 0f,
)

/** The neighbours a pane is merging with, in the pane's own pixels. All zero when it stands alone. */
internal data class MergeShape(
    val k: Float = 0f,
    val x: Float = 0f,
    val y: Float = 0f,
    val halfWidth: Float = 0f,
    val halfHeight: Float = 0f,
    val radius: Float = 0f,
    val shadow: Float = 0f,
    val shadowSpread: Float = 0f,
    val pad: Float = 0f,
    /** Second and third neighbour. */
    val more: List<PeerBox> = emptyList(),
)

/** Blend width: two surfaces join when their gap drops below about half of this. */
private val Margin = 24.dp

@Stable
internal class MergeMember {
    var shape by mutableStateOf(MergeShape())
    val padded by derivedStateOf { shape.pad > 0f }
    var coordinates: LayoutCoordinates? = null
    var bounds = Rect.Zero
    var radius = 0f
    var root: View? = null
    var anchor: Modifier = Modifier

    fun measure() {
        val c = coordinates?.takeIf { it.isAttached } ?: run { bounds = Rect.Zero; return }
        // Includes the graphics layer transforms of the ancestors (drag, stretch, press).
        bounds = Rect(c.localToWindow(Offset.Zero), c.localToWindow(Offset(c.size.width.toFloat(), c.size.height.toFloat())))
    }
}

private val members = mutableListOf<MergeMember>()

private fun gap(a: Rect, ra: Float, b: Rect, rb: Float): Float {
    // Distance between the rounded rectangles, measured between their straight cores.
    val dx = max(max((b.left + rb) - (a.right - ra), (a.left + ra) - (b.right - rb)), 0f)
    val dy = max(max((b.top + rb) - (a.bottom - ra), (a.top + ra) - (b.bottom - rb)), 0f)
    return kotlin.math.sqrt(dx * dx + dy * dy) - ra - rb
}

private const val MAX_PEERS = 3

/** The closest panes within reach, nearest first. */
private fun neighbours(member: MergeMember, k: Float): List<MergeMember> {
    val own = member.bounds
    return members.mapNotNull { other ->
        if (other === member || other.root !== member.root || other.bounds.width < 1f) return@mapNotNull null
        // A card and the button inside it stay separate.
        if (other.bounds.contains(own.center) || own.contains(other.bounds.center)) return@mapNotNull null
        val g = gap(own, member.radius, other.bounds, other.radius)
        if (g < k * 0.75f) other to g else null
    }.sortedBy { it.second }.take(MAX_PEERS).map { it.first }
}

@Composable
internal fun rememberMergeMember(enabled: Boolean, style: LiquidGlassStyle, cornerRadius: Dp): MergeMember {
    val initialPad = with(LocalDensity.current) { kotlin.math.round(Margin.toPx()) }
    val member = remember { MergeMember().also { m -> if (enabled) m.shape = MergeShape(pad = initialPad); m.anchor = Modifier.onGloballyPositioned { m.coordinates = it } } }
    val view = LocalView.current
    val density = LocalDensity.current
    val currentStyle by rememberUpdatedState(style)
    val currentRadius by rememberUpdatedState(cornerRadius)

    DisposableEffect(enabled, view, density) {
        if (!enabled) return@DisposableEffect onDispose { }
        member.root = view
        members += member
        val listener = ViewTreeObserver.OnPreDrawListener {
            member.measure()
            update(member, currentStyle, with(density) { currentRadius.toPx() }, view.resources.displayMetrics.density)
            true
        }
        view.viewTreeObserver.addOnPreDrawListener(listener)
        onDispose {
            view.viewTreeObserver.removeOnPreDrawListener(listener)
            members -= member
            member.shape = MergeShape()
        }
    }
    return member
}

private fun update(member: MergeMember, style: LiquidGlassStyle, cornerPx: Float, density: Float) {
    val own = member.bounds
    val c = member.coordinates
    if (own.width < 1f || own.height < 1f || c == null || !c.isAttached) return
    member.radius = min(cornerPx, min(own.width, own.height) / 2f)
    val k = io.github.liquidglass.LiquidGlassPerf.mergeDp * density
    // Both panes must pick each other, or only half of a neck would be painted.
    val peers = neighbours(member, k).filter { member in neighbours(it, k) }
    // Lề luôn cố định: liên kết/tách không đổi kích thước TextureView, tránh giật một khung hình.
    val pad = kotlin.math.round(Margin.value * density)
    val shadow = style.shadowColor.alpha * 0.5f
    val spread = min(style.shadowRadius.value, Margin.value) * density
    member.shape = if (peers.isEmpty()) {
        MergeShape(shadow = shadow, shadowSpread = spread, pad = pad)
    } else {
        // Window pixels -> the pane's unscaled pixels.
        val sx = own.width / c.size.width
        val sy = own.height / c.size.height
        val boxes = peers.map { peer ->
            val other = peer.bounds
            PeerBox(
                x = (other.center.x - own.left) / sx,
                y = (other.center.y - own.top) / sy,
                halfWidth = other.width / 2f / sx,
                halfHeight = other.height / 2f / sy,
                radius = peer.radius / sx,
            )
        }
        val first = boxes.first()
        MergeShape(
            k = k,
            x = first.x,
            y = first.y,
            halfWidth = first.halfWidth,
            halfHeight = first.halfHeight,
            radius = first.radius,
            shadow = shadow,
            shadowSpread = spread,
            pad = pad,
            more = boxes.drop(1),
        )
    }
}
