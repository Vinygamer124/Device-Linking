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

/**
 * Bộ thành phần dùng chung theo phong cách iOS 26 "Liquid Glass": nền Grouped một màu, thẻ bo rất tròn không viền,
 * kính blur (Haze) cho tab bar nổi, mini player, nút tròn nổi, thanh tiêu đề nhỏ; công tắc xanh lá; nhấn = co nhẹ
 * bằng spring, không ripple.
 *
 * Tên hàm/lớp "Glass*" và [WdsSwitch] được giữ nguyên để các màn hình đang gọi không phải đổi; các trường cũ của
 * [GlassPalette] (ink, inkSoft, line, card, cardHigh, accent, ok...) vẫn còn và ánh xạ sang màu iOS.
 */
@Immutable
class GlassPalette(
    val dark: Boolean,
    val bg: Color,
    val card: Color,
    val cardHigh: Color,
    val line: Color,
    val ink: Color,
    val inkSoft: Color,
    val onInk: Color,
    val accent: Color,
    val accentSoft: Color,
    val ok: Color,
    // Màu hệ thống iOS
    val blue: Color,
    val green: Color,
    val orange: Color,
    val red: Color,
    val purple: Color,
    val teal: Color,
    val pink: Color,
    val indigo: Color,
    val yellow: Color,
    val cardElevated: Color,
    val inkTertiary: Color,
    /** Nền nút "primary": xanh đủ đậm để chữ trắng đạt 4.5:1. */
    val blueFill: Color,
) {
    /**
     * Màu chữ cùng tông với [c] nhưng đủ 4.5:1 (WCAG AA) trên nền thẻ, hoặc trên nền thẻ pha [c] ở [tintAlpha].
     * Dùng cho chữ/icon màu hệ thống đặt trên nền sáng, nơi xanh/cam/xanh lá gốc của iOS không đủ tương phản.
     */
    fun readable(c: Color, tintAlpha: Float = 0f): Color {
        val base = if (dark) card else bg
        val over = if (tintAlpha > 0f) c.copy(alpha = tintAlpha).compositeOver(base) else base
        return c.ensureContrast(over)
    }

    /** Nền ô icon tô màu (kiểu Cài đặt iOS): đủ đậm để glyph trắng đạt 3:1. */
    fun iconFill(c: Color): Color = c
}

@Composable
fun rememberGlassPalette(): GlassPalette {
    val c = Ios.colors
    return remember(c) {
        GlassPalette(
            dark = c.dark,
            bg = c.background,
            card = c.card,
            cardHigh = c.fill,
            line = c.separator,
            ink = c.label,
            inkSoft = c.secondaryLabel,
            onInk = c.onAccent,
            accent = c.blue,
            accentSoft = c.blue.copy(alpha = if (c.dark) 0.22f else 0.14f),
            ok = c.green,
            blue = c.blue,
            green = c.green,
            orange = c.orange,
            red = c.red,
            purple = c.purple,
            teal = c.teal,
            pink = c.pink,
            indigo = c.indigo,
            yellow = c.yellow,
            cardElevated = c.cardElevated,
            inkTertiary = c.tertiaryLabel,
            blueFill = c.blue,
        )
    }
}

/** Haze của màn hình đang vẽ: các lớp phủ nổi (tab bar, nút tròn, thanh tiêu đề...) lấy nền blur từ đây. */
val LocalHazeState = staticCompositionLocalOf<HazeState?> { null }

/** Khoảng đệm cuối danh sách = chiều cao tab bar nổi (+ mini player nếu có) + inset thanh điều hướng. */
val LocalBottomBarPadding = compositionLocalOf { 0.dp }

private val TITLE_BAR_HEIGHT = 52.dp
private val NAV_HEIGHT = 62.dp

/** Khoảng đệm đầu danh sách: thanh trạng thái + thanh tiêu đề nhỏ (tiêu đề lớn nằm ngay dưới). */
@Composable
fun glassTopInset(): Dp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + TITLE_BAR_HEIGHT

/** Nền Grouped một màu. Mọi màn hình nằm trên nó. */
@Composable
fun GlassBackground(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val p = rememberGlassPalette()
    // Nền chuyển màu rất nhẹ (xanh, tím, ngọc) để kính có thứ mà phản chiếu.
    Box(modifier.fillMaxSize().drawBehind { paintGlassBackground(p) }) { content() }
}

/**
 * Nền Grouped + ba vệt màu rất nhẹ. Vẽ cả ở [GlassBackground] lẫn bên trong nguồn kính của từng màn hình: nguồn phải
 * có nền đục, nếu không nền trong suốt bị làm mờ thành màu ĐEN (nút tối thui khi dùng giao diện sáng).
 */
fun androidx.compose.ui.graphics.drawscope.DrawScope.paintGlassBackground(p: GlassPalette) {
    val a = if (p.dark) 0.16f else 0.20f
    fun glow(color: Color, x: Float, y: Float) = Brush.radialGradient(
        listOf(color.copy(alpha = a), Color.Transparent),
        center = Offset(size.width * x, size.height * y),
        radius = size.width * 0.95f,
    )
    drawRect(p.bg)
    drawRect(glow(p.blue, 0f, 0f))
    drawRect(glow(p.purple, 1f, 0.28f))
    drawRect(glow(p.teal, 0f, 0.82f))
}

/** Phản hồi chạm kiểu iOS: co nhẹ bằng spring (dampingRatio 0.7) và mờ đi một chút khi nhấn, không ripple. */
fun Modifier.iosClickable(
    enabled: Boolean = true,
    pressScale: Float = 0.96f,
    onClick: () -> Unit,
): Modifier = composed {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val s by animateFloatAsState(
        if (pressed && enabled) pressScale else 1f,
        motion(spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium)),
        label = "press",
    )
    this
        .graphicsLayer {
            scaleX = s
            scaleY = s
            alpha = if (pressed && enabled) 0.85f else 1f
        }
        .clickable(interactionSource = source, indication = null, enabled = enabled, onClick = onClick)
}

/** Widget/thẻ xuất hiện bằng fade + scale nhỏ theo spring (dampingRatio 0.7). */
fun Modifier.popIn(): Modifier = composed {
    val a = remember { Animatable(if (GlassConfig.allowPop()) 0f else 1f) }
    LaunchedEffect(Unit) { if (a.value < 1f) a.animateTo(1f, motion(spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow))) }
    this.graphicsLayer {
        val v = a.value
        alpha = v.coerceIn(0f, 1f)
        scaleX = 0.94f + 0.06f * v
        scaleY = 0.94f + 0.06f * v
    }
}

/**
 * Vật liệu kính: blur phía sau (Haze, API 31+) + lớp phủ trong + viền sáng mảnh 0.75dp dạng gradient
 * (sáng ở mép trên/trái, mờ dần về dưới/phải) + bóng đổ mềm. API < 31 hoặc không có [LocalHazeState]
 * (hộp thoại, vùng ngoài màn hình) thì rơi về nền bán trong suốt alpha 0.85, không blur.
 */
fun Modifier.liquidGlass(
    shape: Shape = RoundedCornerShape(28.dp),
    tint: Color = Color.Unspecified,
    shadowElevation: Dp = 8.dp,
): Modifier = composed {
    val c = Ios.colors
    val backdrop = LocalBackdrop.current
    // Android 13+: RuntimeShader (GlassLens). Thấp hơn: cùng công thức, tính bằng CPU.
    if (GlassConfig.LIVE_BLUR && backdrop != null) {
        @Suppress("NAME_SHADOWING")
        val tint = if (tint != Color.Unspecified) tint else c.cardElevated.copy(alpha = 0.85f * GlassConfig.OPACITY)
        val base = this
            .shadow(shadowElevation, shape, clip = false, ambientColor = c.shadow.copy(alpha = 0.14f), spotColor = c.shadow.copy(alpha = 0.22f))
            .clip(shape)
        return@composed if (Build.VERSION.SDK_INT >= 33) base.glassLens(backdrop, shape, c.cardElevated, tint)
        else if (Build.VERSION.SDK_INT >= 31) base.gpuLens(backdrop, shape, c.cardElevated, tint)
        else base.cpuLens(backdrop, shape, c.cardElevated, tint)
    }
    val tintColor = if (tint != Color.Unspecified) tint else c.glassTint.copy(alpha = if (c.dark) 0.72f else 0.75f)
    val edge = Brush.linearGradient(
        colors = listOf(c.glassEdgeHi, c.glassEdgeLo, c.glassEdgeLo, c.glassEdgeHi),
        start = Offset.Zero,
        end = Offset.Infinite,
    )
    this
        .shadow(
            elevation = shadowElevation,
            shape = shape,
            clip = false,
            ambientColor = c.shadow.copy(alpha = 0.14f),
            spotColor = c.shadow.copy(alpha = 0.22f),
        )
        .clip(shape)
        .liquidSurface(tint)
        .border(1.dp, edge, shape)
}

/** Thẻ phẳng bo tròn, không viền. [tint] được bỏ qua (giữ tham số để không đổi nơi gọi). */
@Suppress("UNUSED_PARAMETER")
fun Modifier.glass(
    shape: Shape = RoundedCornerShape(28.dp),
    tint: Color = Color.Unspecified,
): Modifier = composed {
    val p = rememberGlassPalette()
    this
        .clip(shape)
        .background(p.card.copy(alpha = 0.82f))
}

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
    val trackW = 51.dp
    val trackH = 31.dp
    val pad = 2.dp
    val thumbD = trackH - pad * 2
    val travel = with(density) { (trackW - pad * 2 - thumbD).toPx() }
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
                .width(thumbD + 5.dp * widenAnim)
                .height(thumbD),
        )
    }
}

data class GlassNavItem(val route: String, val label: String, val icon: ImageVector)

/** Nút tròn kính đứng riêng bên phải tab bar (Ghép nối / Tìm kiếm). */
class GlassNavAction(val icon: ImageVector, val label: String, val onClick: () -> Unit)

/**
 * Tab bar nổi kiểu Liquid Glass: viên thuốc kính cách đáy 12dp, lề ngang 16dp. Viên chọn là MỘT viên sáng trượt giữa
 * các mục: chạm vào mục để trượt sang, hoặc giữ rồi kéo qua lại như tab bar iOS 26 (viên phình lên khi giữ, việc
 * chuyển tab chỉ xảy ra khi thả tay). [action] là nút tròn kính tách riêng bên phải.
 */
@Composable
fun GlassNavBar(
    items: List<GlassNavItem>,
    selectedRoute: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    action: GlassNavAction? = null,
) {
    val metrics = androidx.compose.ui.platform.LocalContext.current.resources.displayMetrics
    val shortSide = minOf(metrics.widthPixels, metrics.heightPixels).toFloat()
    androidx.compose.runtime.CompositionLocalProvider(
        androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(shortSide / 393f, 1f),
    ) { GlassNavBarContent(items, selectedRoute, onSelect, modifier, action) }
}

@Composable
private fun GlassNavBarContent(
    items: List<GlassNavItem>,
    selectedRoute: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    action: GlassNavAction? = null,
) {
    val liquid = LocalGlassState.current
    if (GlassConfig.LIQUID_BETA && liquid != null) {
        LiquidNavBar(liquid, items, selectedRoute, onSelect, modifier, action)
        return
    }
    val p = rememberGlassPalette()
    val c = Ios.colors
    val density = androidx.compose.ui.platform.LocalDensity.current
    val padDp = 4.dp
    val padPx = with(density) { padDp.toPx() }
    val selectedIndex = items.indexOfFirst { it.route == selectedRoute }.coerceAtLeast(0)
    val state = rememberSlideState(items.size, selectedIndex) { i -> onSelect(items[i].route) }
    val pillScale by animateFloatAsState(if (state.pressed) 1.08f else 1f, motion(spring(dampingRatio = 0.7f, stiffness = 600f)), label = "pillScale")
    val pillBoost by animateFloatAsState(if (state.pressed) 1.6f else 1f, animationSpec = motion(spring()), label = "pillBoost")
    val labels = androidx.compose.ui.graphics.rememberGraphicsLayer()
    val press by animateFloatAsState(if (state.pressed) 1f else 0f, motion(spring(dampingRatio = 0.7f, stiffness = 500f)), label = "navBubble")
    Row(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp)
            .elastic(stretch = false)
            .drawBehind {
                if (action == null || state.segW <= 0f) return@drawBehind
                // càng kéo giọt về gần nút, cầu nối càng dày
                val near = (state.x / (state.segW * (items.size - 1)).coerceAtLeast(1f)).coerceIn(0f, 1f)
                val k = (press * ((near - 0.5f) * 2f)).coerceIn(0f, 1f)
                if (k <= 0.01f) return@drawBehind
                val right = size.width - NAV_HEIGHT.toPx() + 6.dp.toPx()
                val left = right - 18.dp.toPx()
                val mid = (left + right) / 2
                val cy = size.height / 2
                val end = 19.dp.toPx() * k
                val neck = 11.dp.toPx() * k * k
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(left, cy - end)
                    quadraticTo(mid, cy - neck, right, cy - end)
                    lineTo(right, cy + end)
                    quadraticTo(mid, cy + neck, left, cy + end)
                    close()
                }
                drawPath(path, c.cardElevated.copy(alpha = 0.85f))
            },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).graphicsLayer { val k = 1f + 0.035f * press; scaleX = k; scaleY = k }.glassBubble(labels, { state.x }, { state.segW }, { press }, padPx, c.cardElevated, p.blue)) {
        LiquidBox(
            Modifier
                .fillMaxWidth()
                .height(NAV_HEIGHT)
                .onSizeChanged { state.segW = ((it.width - 2 * padPx) / items.size).coerceAtLeast(0f) }
                .slideSelect(state, padPx),
            inner = Modifier.padding(padDp),
        ) {
            if (state.segW > 0f) {
                Box(
                    Modifier
                        .offset { androidx.compose.ui.unit.IntOffset(state.x.toInt(), 0) }
                        .width(with(density) { state.segW.toDp() })
                        .fillMaxHeight()
                        .graphicsLayer { scaleX = pillScale; scaleY = pillScale }
                        .clip(CircleShape)
                        .background(c.glassSelected.copy(alpha = (c.glassSelected.alpha * pillBoost).coerceAtMost(1f))),
                )
            }
            val visual = state.visualIndex
            Row(
                Modifier.fillMaxSize().drawWithContent {
                    recordSafe(labels) { this@drawWithContent.drawContent() }
                    drawLayer(labels)
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items.forEachIndexed { i, it0 ->
                    val active = i == visual
                    val fg by animateColorAsState(if (active && !state.pressed) p.blue else p.ink, spring(stiffness = 700f), label = "tabFg")
                    val scale by animateFloatAsState(1f, spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMedium), label = "tabScale")
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            it0.icon,
                            contentDescription = it0.label,
                            tint = fg,
                            modifier = Modifier.size(24.dp).graphicsLayer { scaleX = scale; scaleY = scale },
                        )
                        Text(
                            it0.label,
                            color = fg,
                            fontSize = 10.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        }
        if (action != null) {
            LiquidBox(
                Modifier.size(NAV_HEIGHT).iosClickable(pressScale = 1.15f, onClick = action.onClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(action.icon, contentDescription = action.label, tint = p.ink, modifier = Modifier.size(26.dp))
            }
        }
    }
}

/**
 * Tab bar bản beta: dùng thẳng [io.github.liquidglass.components.LiquidGlassNavigationBar] của thư viện, nên cách kéo
 * giống hệt: giữ để viên kính phình lên, kéo thì giãn theo tốc độ, thả ra thì hít vào tab gần nhất rồi mới chuyển tab.
 */
@Composable
private fun LiquidNavBar(
    state: io.github.liquidglass.LiquidGlassState,
    items: List<GlassNavItem>,
    selectedRoute: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier,
    action: GlassNavAction?,
) {
    val p = rememberGlassPalette()
    val c = Ios.colors
    val o = GlassConfig.OPACITY
    var bounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val inverted = rememberBackdropInverted(state, c.dark) { bounds }
    val dark = c.dark != inverted
    val ink = if (inverted) (if (dark) Color.White else Color.Black) else p.ink
    val style = LiquidGlassStyle.Regular.copy(
        blurRadius = ((2f + 10f * o) * GlassConfig.BLUR * 2f).dp,
        tint = if (dark) Color(0xFF0B0D14).copy(alpha = 0.25f + 0.45f * o) else Color.White.copy(alpha = 0.30f + 0.45f * o),
        shadowRadius = 8.dp,
        contentColor = ink,
    )
    val navItems = remember(items) {
        items.map { item ->
            io.github.liquidglass.components.LiquidGlassNavigationItem(item.label) { tint ->
                Icon(item.icon, contentDescription = item.label, tint = tint, modifier = Modifier.size(24.dp))
            }
        }
    }
    val selected = items.indexOfFirst { it.route == selectedRoute }.coerceAtLeast(0)
    Row(
        modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        io.github.liquidglass.components.LiquidGlassNavigationBar(
            state = state,
            items = navItems,
            selectedIndex = selected,
            onSelect = { i -> onSelect(items[i].route) },
            modifier = Modifier.weight(1f)
                .onGloballyPositioned { bounds = it.boundsInWindow() },
            style = style,
            selectedColor = p.blue,
            labelStyle = MaterialTheme.typography.labelSmall,
        )
        if (action != null) {
            LiquidBox(
                Modifier.size(NAV_HEIGHT).iosClickable(pressScale = 1.06f, onClick = action.onClick),
                contentAlignment = Alignment.Center,
            ) {
                Icon(action.icon, contentDescription = action.label, tint = LocalGlassInk.current ?: p.ink, modifier = Modifier.size(26.dp))
            }
        }
    }
}

/** Thanh nổi phía trên tab bar (kiểu mini player): tiến trình truyền đang chạy, chạm để mở tab Truyền. */
@Composable
fun GlassMiniPlayer(
    title: String,
    subtitle: String,
    progress: Float,
    onPause: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = rememberGlassPalette()
    LiquidBox(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(56.dp)
            .iosClickable(pressScale = 0.98f, onClick = onClick),
        elevation = 10.dp,
    ) {
    Row(
        Modifier.fillMaxSize().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { progress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxSize(),
                color = p.readable(p.blue),
                trackColor = p.cardHigh,
                strokeWidth = 3.dp,
            )
            Icon(Icons.Filled.SwapVert, contentDescription = null, tint = p.readable(p.blue), modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = p.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = p.inkSoft, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.size(40.dp).iosClickable(onClick = onPause).clip(CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Pause, contentDescription = Loc.t(R.string.pause), tint = p.ink, modifier = Modifier.size(24.dp))
        }
    }
    }
}

/** Nút tròn kính nhỏ ở thanh tiêu đề (lọc, "+", "Sửa"...). [tint] mặc định là màu chữ. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = Color.Unspecified,
) {
    val p = rememberGlassPalette()
    
    LiquidBox(
        modifier.size(44.dp).iosClickable(pressScale = 1.15f, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = contentDescription, tint = if (tint == Color.Unspecified) LocalGlassInk.current ?: p.ink else tint, modifier = Modifier.size(22.dp))
    }
}

/** Nút tròn nổi ở góc dưới (Tìm kiếm bên trái, Thêm/Soạn bên phải). primary = nền đặc màu chữ, như nút Soạn của Notes. */
@Composable
fun GlassFab(
    icon: ImageVector,
    contentDescription: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    primary: Boolean = false,
) {
    val p = rememberGlassPalette()
    val base = modifier.size(56.dp)
    if (primary) {
        Box(
            base
                .shadow(12.dp, CircleShape, clip = false, ambientColor = p.ink.copy(alpha = 0.2f), spotColor = p.ink.copy(alpha = 0.3f))
                .iosClickable(onClick = onClick)
                .glassFill(CircleShape, p.ink.copy(alpha = 1f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = contentDescription, tint = p.bg, modifier = Modifier.size(26.dp))
        }
    } else {
        LiquidBox(base.iosClickable(pressScale = 1.15f, onClick = onClick), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = contentDescription, tint = LocalGlassInk.current ?: p.ink, modifier = Modifier.size(26.dp))
        }
    }
}

/**
 * Segmented control kiểu iOS: rãnh xám, viên trượt sáng. Chạm vào ô để chuyển bằng spring, hoặc giữ viên trượt và kéo
 * qua lại (viên bám theo ngón tay, phình nhẹ khi giữ, thả ra thì hít vào ô gần nhất).
 */
@Composable
fun GlassSegmented(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = rememberGlassPalette()
    val c = Ios.colors
    val density = androidx.compose.ui.platform.LocalDensity.current
    val padDp = 3.dp
    val padPx = with(density) { padDp.toPx() }
    val state = rememberSlideState(options.size, selected, onSelect)
    val press by animateFloatAsState(if (state.pressed) 1f else 0f, motion(spring(dampingRatio = 0.7f, stiffness = 500f)), label = "segBubble")
    Box(
        modifier
            .fillMaxWidth()
            .height(40.dp)
            .clip(CircleShape)
            .background(p.cardHigh)
            .onSizeChanged { state.segW = ((it.width - 2 * padPx) / options.size).coerceAtLeast(0f) }
            .slideSelect(state, padPx),
    ) {
        val visual = state.visualIndex
        Row(
            // Toạ độ vẽ = toạ độ rãnh vì padding đặt sau.
            Modifier.fillMaxSize().drawWithContent {
                if (state.segW <= 0f) {
                    drawContent()
                    return@drawWithContent
                }
                val k = press.coerceIn(0f, 1f)
                // Giọt không bao giờ vượt ra ngoài rãnh: phình vào phần lề, hai đầu bị chặn lại.
                val margin = padPx - 2.dp.toPx() * k
                val w = (state.segW * (1f + 0.08f * k)).coerceAtMost(size.width - margin * 2)
                val h = size.height - margin * 2
                val left = (padPx + state.x + state.segW / 2 - w / 2).coerceIn(margin, size.width - margin - w)
                val corner = androidx.compose.ui.geometry.CornerRadius(h / 2)
                val lens = androidx.compose.ui.graphics.Path().apply {
                    addRoundRect(androidx.compose.ui.geometry.RoundRect(left, margin, left + w, margin + h, corner))
                }
                drawRoundRect(
                    Color.Black.copy(alpha = 0.10f), Offset(left, margin + 1.dp.toPx()),
                    androidx.compose.ui.geometry.Size(w, h), corner,
                )
                drawPath(lens, c.segmentThumb)
                drawPath(
                    lens, (if (c.dark) Color.White else Color.Black).copy(alpha = if (c.dark) 0.10f + 0.20f * k else 0.06f + 0.12f * k),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                )
                clipPath(lens, androidx.compose.ui.graphics.ClipOp.Difference) { this@drawWithContent.drawContent() }
                clipPath(lens) {
                    val zoom = 1f + 0.10f * k
                    scale(zoom, zoom, Offset(left + w / 2, size.height / 2)) { this@drawWithContent.drawContent() }
                }
            }.padding(padDp),
        ) {
            options.forEachIndexed { i, label ->
                val active = i == visual
                val color by animateColorAsState(if (active) p.ink else p.inkSoft, spring(stiffness = 700f), label = "segLabel")
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                    Text(
                        label,
                        color = color,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

/** Nhãn đầu nhóm kiểu iOS: chữ nhỏ, màu phụ, đứng trên thẻ. */
@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    val p = rememberGlassPalette()
    Text(
        text,
        modifier = modifier.padding(horizontal = 4.dp),
        color = p.inkSoft,
        style = MaterialTheme.typography.bodySmall,
        fontWeight = FontWeight.SemiBold,
    )
}

/** Nhóm inset kiểu Cài đặt iOS: một thẻ bo 28dp chứa nhiều hàng, ngăn bằng [GlassDivider]. */
@Composable
fun GlassGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    GlassCard(modifier.fillMaxWidth(), content = content)
}

/** Vạch ngăn thụt đầu dòng (mặc định 58dp = bề rộng ô icon + lề, hoặc 16dp nếu hàng không có icon). */
@Composable
fun GlassDivider(modifier: Modifier = Modifier, inset: Dp = 58.dp) {
    val p = rememberGlassPalette()
    Box(modifier.padding(start = inset).fillMaxWidth().height(0.5.dp).background(p.line))
}

/** Hàng trong [GlassGroup]: ô icon tô màu bo 8dp (glyph trắng), tiêu đề, phụ đề, phần cuối (công tắc, chữ, mũi tên). */
@Composable
fun GlassRow(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    iconTint: Color = Color.Unspecified,
    subtitle: String? = null,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val p = rememberGlassPalette()
    val tile = p.iconFill(if (iconTint == Color.Unspecified) p.blue else iconTint)
    val base = if (onClick != null) modifier.fillMaxWidth().iosClickable(pressScale = 0.99f, onClick = onClick) else modifier.fillMaxWidth()
    Row(
        base.heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (icon != null) {
            Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(tile), contentAlignment = Alignment.Center) {
                Icon(icon, contentDescription = null, tint = p.onInk, modifier = Modifier.size(18.dp))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = p.ink)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodySmall, color = p.inkSoft)
        }
        trailing?.invoke()
    }
}

/** Tiêu đề lớn 34sp, đứng làm mục đầu của danh sách để tự cuộn đi; [GlassTitleBar] hiện tiêu đề nhỏ thay thế. */
@Composable
fun GlassLargeTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        title,
        modifier = modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 4.dp, bottom = 8.dp),
        style = MaterialTheme.typography.headlineLarge,
        color = Ios.colors.label,
    )
}

/**
 * Thanh tiêu đề nhỏ nằm đè lên đầu màn hình, trong suốt: [progress] (0..1) là mức đã cuộn qua tiêu đề lớn; khi lên tới 1
 * thì nền kính blur, vạch mảnh và tiêu đề nhỏ ở giữa hiện dần ("collapsing large title"). [leading]/[trailing] luôn hiện.
 * Đặt trong phần `overlay` của [GlassScreen] để có [LocalHazeState].
 */
@Composable
fun GlassTitleBar(
    title: String,
    progress: () -> Float,
    modifier: Modifier = Modifier,
    leading: @Composable RowScope.() -> Unit = {},
    trailing: @Composable RowScope.() -> Unit = {},
) {
    val p = rememberGlassPalette()
    val haze = LocalHazeState.current
    val blur = GlassConfig.LIVE_BLUR && haze != null && Build.VERSION.SDK_INT >= 33
    val backdrop = LocalBackdrop.current
    val cpu = GlassConfig.LIVE_BLUR && backdrop != null && Build.VERSION.SDK_INT < 33
    var bounds by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    val dark = Ios.colors.dark
    val inverted = rememberBackdropInverted(if (GlassConfig.LIQUID_BETA) LocalGlassState.current else null, dark) { bounds }
    val flipped = if (dark) Color.White else Color.Black
    val barColor = if (inverted) flipped else p.bg
    val titleInk = if (inverted) (if (dark) Color.Black else Color.White) else p.ink
    Box(modifier.fillMaxWidth().onGloballyPositioned { bounds = it.boundsInWindow() }) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = progress().coerceIn(0f, 1f) }
                .then(
                    if (blur) Modifier.hazeChild(haze!!) { blurRadius = 32.dp; backgroundColor = barColor }.background(barColor.copy(alpha = 0.72f))
                    else if (cpu) Modifier.cpuFrost(backdrop!!, barColor.copy(alpha = 0.72f))
                    else Modifier.background(barColor.copy(alpha = 0.92f)),
                ),
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(0.5.dp)
                .graphicsLayer { alpha = progress().coerceIn(0f, 1f) }
                .background(p.line),
        )
        Box(
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .height(TITLE_BAR_HEIGHT)
                .padding(horizontal = 12.dp),
        ) {
            Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically, content = leading)
            Text(
                title,
                modifier = Modifier.align(Alignment.Center).graphicsLayer { alpha = ((progress() - 0.85f) / 0.15f).coerceIn(0f, 1f) },
                style = MaterialTheme.typography.titleMedium,
                color = titleInk,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                Modifier.align(Alignment.CenterEnd),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                content = trailing,
            )
        }
    }
}

/**
 * Khung màn hình: [body] (danh sách cuộn) là nguồn blur, [overlay] (thanh tiêu đề, nút tròn nổi...) là anh em của nó
 * nên được cung cấp [LocalHazeState] và blur đúng phần nội dung chạy xuyên bên dưới. Tránh đặt lớp phủ kính bên trong
 * [body]: Haze không blur phần tử nằm trong chính nguồn của nó.
 */
@Composable
fun GlassScreen(
    overlay: @Composable BoxScope.() -> Unit = {},
    body: @Composable () -> Unit,
) {
    val state = remember { HazeState() }
    val backdrop = rememberBackdrop()
    val glass = rememberLiquidGlassState()
    val p = rememberGlassPalette()
    val paintBg: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit = { paintGlassBackground(p) }
    // LocalMenuGlass / LocalMenuBackdrop chỉ dành cho cửa sổ nổi (menu, hộp thoại): chúng không nằm trong nguồn nên
    // dùng được cả từ thân màn hình.
    CompositionLocalProvider(LocalMenuGlass provides glass, LocalMenuBackdrop provides backdrop) {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().then(if (Build.VERSION.SDK_INT >= 33 && GlassConfig.LIVE_BLUR) Modifier.haze(state) else Modifier)
                .then(if (GlassConfig.LIVE_BLUR) Modifier.backdropSource(backdrop) else Modifier)
                .then(if (GlassConfig.LIQUID_BETA) Modifier.liquidGlassSource(glass, paintBg) else Modifier)) { body() }
            CompositionLocalProvider(LocalHazeState provides state, LocalBackdrop provides backdrop, LocalGlassState provides glass) { overlay() }
        }
    }
}

/** Thay cho AlertDialog của Material: bo 28dp, nền kính (cardElevated alpha 0.94), chữ đặt màu rõ ràng. */
@Composable
fun GlassAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
) {
    val c = Ios.colors
    AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier,
        dismissButton = dismissButton,
        title = title,
        text = text,
        shape = RoundedCornerShape(28.dp),
        containerColor = c.cardElevated.copy(alpha = 0.94f),
        titleContentColor = c.label,
        textContentColor = c.label,
        tonalElevation = 0.dp,
    )
}

/**
 * Thay cho DropdownMenu của Material: bo 20dp.
 *  - Bản beta: kính liquidglass khúc xạ nền màn hình (menu là cửa sổ riêng nên dùng [LocalMenuGlass]).
 *  - Làm mờ trực tiếp: kính khúc xạ từ [LocalMenuBackdrop].
 *  - Cả hai tắt: nền đặc bán trong, bóng mềm.
 */
@Composable
fun GlassDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    gapBelow: Dp? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = Ios.colors
    val menuGlass = LocalMenuGlass.current
    val menuBackdrop = LocalMenuBackdrop.current
    val beta = GlassConfig.LIQUID_BETA && menuGlass != null
    val live = !beta && GlassConfig.LIVE_BLUR && menuBackdrop != null
    val o = GlassConfig.OPACITY
    val style = LiquidGlassStyle.Regular.copy(
        blurRadius = (4f + 10f * o).dp,
        refractionWidth = 14.dp,
        refractionStrength = 20.dp,
        tint = if (c.dark) Color(0xFF0B0D14).copy(alpha = 0.40f + 0.35f * o)
            else Color.White.copy(alpha = 0.50f + 0.35f * o),
        shadowRadius = 0.dp,
    )
MorphMenu(
        expanded, onDismissRequest, modifier,
        state = if (beta) menuGlass else null,
        dark = c.dark,
        glass = { m, radius, inverted ->
            when {
                beta -> io.github.liquidglass.LiquidGlass(menuGlass!!, m, if (inverted) style.copy(tint = (if (c.dark) Color.White else Color(0xFF0B0D14)).copy(alpha = style.tint.alpha)) else style, cornerRadius = radius)
                live -> CompositionLocalProvider(LocalBackdrop provides menuBackdrop) {
                    Box(m.liquidGlass(RoundedCornerShape(radius), tint = c.cardElevated.copy(alpha = maxOf(0.35f, 0.9f * o)), shadowElevation = 0.dp))
                }
                else -> Box(m.background(c.cardElevated.copy(alpha = 0.96f)))
            }
        },
        gapBelow = gapBelow,
        content = content,
    )
}
