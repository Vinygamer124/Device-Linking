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

internal val TITLE_BAR_HEIGHT = 52.dp
internal val NAV_HEIGHT = 62.dp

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
    val haze = LocalHazeState.current
    // Liquid Glass tắt: làm mờ thường (Haze). Đàn hồi do elastic() lo nên không đổi.
    if (!GlassConfig.LIQUID_BETA && haze != null) return@composed this
        .shadow(shadowElevation, shape, clip = false, ambientColor = c.shadow.copy(alpha = 0.14f), spotColor = c.shadow.copy(alpha = 0.22f))
        .clip(shape)
        .hazeChild(haze) { blurRadius = 24.dp; backgroundColor = c.background }
        .background(c.cardElevated.copy(alpha = if (Build.VERSION.SDK_INT >= 32) 0.60f else 0.95f))
    // Không có nguồn làm mờ (thân màn hình): nền phẳng, không viền phản quang kiểu kính.
    if (!GlassConfig.LIQUID_BETA) return@composed this
        .shadow(shadowElevation, shape, clip = false, ambientColor = c.shadow.copy(alpha = 0.14f), spotColor = c.shadow.copy(alpha = 0.22f))
        .clip(shape)
        .background(if (tint != Color.Unspecified) tint else c.cardElevated.copy(alpha = 0.96f))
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
