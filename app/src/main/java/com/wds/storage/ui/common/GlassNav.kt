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
