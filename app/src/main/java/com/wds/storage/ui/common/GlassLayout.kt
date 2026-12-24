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
            Box(Modifier.fillMaxSize().then(if (!GlassConfig.LIQUID_BETA || (Build.VERSION.SDK_INT >= 33 && GlassConfig.LIVE_BLUR)) Modifier.haze(state) else Modifier)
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
