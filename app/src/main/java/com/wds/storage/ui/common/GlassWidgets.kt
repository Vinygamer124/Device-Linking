package com.wds.storage.ui.common

import io.github.liquidglass.internal.recordSafe
import com.wds.storage.ui.theme.motion
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.draw.drawWithCache
import com.wds.storage.R
import com.wds.storage.Loc
import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import io.github.liquidglass.liquidGlassSource
import io.github.liquidglass.LiquidGlass
import io.github.liquidglass.LiquidGlassStyle
import io.github.liquidglass.LiquidGlassDefaults
import io.github.liquidglass.rememberLiquidGlassState
import dev.chrisbanes.haze.haze
import dev.chrisbanes.haze.hazeChild
import com.wds.storage.ui.theme.Ios
import com.wds.storage.ui.theme.ensureContrast

@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(28.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    // Không đi qua Modifier.glass() (dùng composed): thẻ nằm trong danh sách cuộn nên phải rẻ nhất có thể.
    val c = Ios.colors
    Column(
        modifier.clip(shape)
            .background(c.card),
        content = content,
    )
}

/** Nút viên thuốc. primary = nền xanh chữ trắng; còn lại = kiểu "tinted" (chữ xanh trên nền xanh nhạt). */
@Composable
fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val p = rememberGlassPalette()
    val tintAlpha = if (p.dark) 0.22f else 0.14f
    val bg = if (primary) p.blueFill else p.blue.copy(alpha = tintAlpha)
    val fg = if (primary) p.onInk else p.readable(p.blue, tintAlpha)
    Row(
        modifier
            .heightIn(min = 44.dp)
            .iosClickable(enabled = enabled, onClick = onClick)
            .glassFill(CircleShape, if (enabled) bg else bg.copy(alpha = bg.alpha * 0.5f))
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        CompositionLocalProvider(LocalContentColor provides fg.copy(alpha = if (enabled) 1f else 0.5f)) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)) {
                content()
            }
        }
    }
}

/** Thay cho Button của Material: nút viên thuốc xanh đặc. */
@Composable
fun GlassPrimaryButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) = GlassButton(onClick, modifier, enabled, primary = true, content = content)

/** Thay cho OutlinedButton của Material: nút viên thuốc kiểu tinted (không viền). */
@Composable
fun GlassTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) = GlassButton(onClick, modifier, enabled, primary = false, content = content)

/** Thay cho TextButton của Material: chỉ có chữ xanh, nhấn co nhẹ. */
@Composable
fun GlassTextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val p = rememberGlassPalette()
    val fg = p.readable(p.blue)
    Row(
        modifier
            .heightIn(min = 40.dp)
            .clip(CircleShape)
            .iosClickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        CompositionLocalProvider(LocalContentColor provides fg.copy(alpha = if (enabled) 1f else 0.4f)) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)) {
                content()
            }
        }
    }
}

/** Ô thao tác: icon trong khung bo tròn phía trên, nhãn phía dưới. primary = tô xanh. */
@Composable
fun GlassTile(
    icon: ImageVector,
    label: String,
    primary: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    tint: Color = Color.Unspecified,
) {
    val p = rememberGlassPalette()
    val accent = if (tint == Color.Unspecified) p.blue else tint
    val tintAlpha = if (p.dark) 0.2f else 0.12f
    val fill = if (primary) accent.ensureContrast(p.onInk) else accent.copy(alpha = tintAlpha)
    val fg = if (primary) p.onInk else p.readable(accent, tintAlpha)
    val shape = RoundedCornerShape(20.dp)
    Column(
        modifier
            .iosClickable(onClick = onClick)
            .glassFill(shape, fill)
            .padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.padding(2.dp))
        Text(label, color = fg, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Thanh tiến độ bo tròn: rãnh xám nhạt, phần đầy mặc định cùng màu chữ (đơn sắc như iOS). */
@Composable
fun GlassProgress(progress: Float, modifier: Modifier = Modifier, color: Color = Color.Unspecified) {
    val p = rememberGlassPalette()
    val f = progress.coerceIn(0f, 1f)
    val fill = if (color == Color.Unspecified) p.ink.copy(alpha = 0.6f) else color
    Box(
        modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(CircleShape)
            .background(p.cardHigh),
    ) {
        if (f > 0f) Box(Modifier.fillMaxWidth(f).height(4.dp).clip(CircleShape).background(fill))
    }
}

/**
 * Công tắc kiểu iOS (51x31dp): rãnh xanh lá khi bật / xám khi tắt, nút tròn trắng có bóng.
 * Chạm để đổi, hoặc giữ và kéo nút qua lại; khi giữ nút phình ra như iOS. Khi vô hiệu hoá thì cả công tắc mờ đi
 * (không đổi màu từng phần), nên rãnh luôn nhìn thấy được.
 */
@Composable
fun WdsSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val modifier = modifier.elastic(enabled, stretch = false)
    val p = rememberGlassPalette()
    val c = Ios.colors
    val density = androidx.compose.ui.platform.LocalDensity.current
    // Kiểu iOS 26: rãnh dài, viên trượt hình viên thuốc.
    val trackW = 64.dp
    val trackH = 28.dp
    val pad = 2.dp
    val thumbD = trackH - pad * 2
    val thumbW = 39.dp
    val travel = with(density) { (trackW - pad * 2 - thumbW).toPx() }
    val widen = with(density) { 5.dp.toPx() }
    val scope = rememberCoroutineScope()
    val pos = remember { Animatable(if (checked) 1f else 0f) }
    var dragFrac by remember { mutableStateOf<Float?>(null) }
    var pressed by remember { mutableStateOf(false) }
    val latestChecked by rememberUpdatedState(checked)
    val latestChange by rememberUpdatedState(onCheckedChange)
    LaunchedEffect(checked) {
        if (dragFrac == null) pos.animateTo(if (checked) 1f else 0f, motion(spring(dampingRatio = 0.8f, stiffness = 500f)))
    }
    val widenAnim by animateFloatAsState(if (pressed) 1f else 0f, motion(spring(dampingRatio = 0.7f, stiffness = 600f)), label = "switchWiden")
    val frac = dragFrac ?: pos.value
    val trackColor = androidx.compose.ui.graphics.lerp(c.fill, p.green, frac.coerceIn(0f, 1f))

    val gesture = if (enabled && onCheckedChange != null) {
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                pressed = true
                val start = down.position.x
                val startFrac = pos.value
                var moved = false
                val slop = viewConfiguration.touchSlop
                val ok = drag(down.id) { ch ->
                    val dx = ch.position.x - start
                    if (!moved && kotlin.math.abs(dx) > slop) moved = true
                    if (moved) {
                        dragFrac = (startFrac + dx / travel).coerceIn(0f, 1f)
                        ch.consume()
                    }
                }
                pressed = false
                val target = when {
                    !ok -> latestChecked
                    moved -> (dragFrac ?: startFrac) >= 0.5f
                    else -> !latestChecked
                }
                val from = dragFrac ?: pos.value
                scope.launch {
                    pos.snapTo(from)
                    dragFrac = null
                    pos.animateTo(if (target) 1f else 0f, motion(spring(dampingRatio = 0.8f, stiffness = 500f)))
                }
                if (ok && target != latestChecked) latestChange?.invoke(target)
            }
        }
    } else Modifier

    val g = rememberLocalGlass()
    val paintTrack: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = { drawRect(trackColor) }
    Box(
        modifier
            .size(trackW, trackH)
            .graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .clip(CircleShape)
            .then(gesture),
    ) {
        // Rãnh là nguồn kính cục bộ của công tắc; viên trượt khúc xạ chính nó khi đang giữ.
        Box(Modifier.fillMaxSize().localGlassSource(g, paintTrack))
        GlassThumb(
            g, pressed, trackColor,
            Modifier
                .offset { androidx.compose.ui.unit.IntOffset((with(density) { pad.toPx() } + travel * frac - widen * widenAnim * frac).toInt(), with(density) { pad.toPx() }.toInt()) }
                .width(thumbW + 5.dp * widenAnim)
                .height(thumbD),
        )
    }
}
