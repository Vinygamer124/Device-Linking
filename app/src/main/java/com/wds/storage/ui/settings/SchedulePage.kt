package com.wds.storage.ui.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.wds.storage.ui.common.*
import com.wds.storage.ui.theme.AutoStyle
import com.wds.storage.ui.theme.Ios
import com.wds.storage.ui.theme.ThemeSchedule

internal fun clock(m: Int) = "%02d:%02d".format(m / 60, m % 60)

internal fun autoLabel(vi: Boolean) = when (ThemeSchedule.style) {
    AutoStyle.SYSTEM -> if (vi) "Theo hệ thống" else "System"
    AutoStyle.SUN -> if (vi) "Tối đến sáng" else "Sunset to sunrise"
    AutoStyle.CUSTOM -> "${clock(ThemeSchedule.lightAt)} – ${clock(ThemeSchedule.darkAt)}"
}

@Composable
internal fun SchedulePage(onClose: () -> Unit) {
    val ctx = LocalContext.current
    val vi = com.wds.storage.Loc.language() == "vi"
    var editing by rememberSaveable { mutableStateOf(0) } // 0: đóng, 1: giờ sáng, 2: giờ tối
    FullScreenPage(onClose, spacing = 16.dp) { close ->
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            GlassButton(onClick = close) { Text("‹") }
            Text(if (vi) "Tùy chọn" else "Options", style = MaterialTheme.typography.titleLarge)
        }
        GlassGroup {
            listOf(
                AutoStyle.SYSTEM to if (vi) "Theo hệ thống" else "Follow system",
                AutoStyle.SUN to if (vi) "Mặt trời lặn đến mọc (18:00 – 06:00)" else "Sunset to sunrise (18:00 – 06:00)",
                AutoStyle.CUSTOM to if (vi) "Lịch trình tùy chỉnh" else "Custom schedule",
            ).forEachIndexed { i, (style, label) ->
                if (i > 0) GlassDivider(inset = 16.dp)
                GlassRow(title = label, onClick = { ThemeSchedule.set(ctx, style = style) }, trailing = {
                    if (ThemeSchedule.style == style) Icon(Icons.Filled.Check, null, tint = Ios.colors.blue)
                })
            }
        }
        AnimatedVisibility(ThemeSchedule.style == AutoStyle.CUSTOM) {
            GlassGroup {
                TimeRow(if (vi) "Sáng" else "Light", ThemeSchedule.lightAt, editing == 1, { editing = if (editing == 1) 0 else 1 }) {
                    ThemeSchedule.set(ctx, lightAt = it)
                }
                GlassDivider(inset = 16.dp)
                TimeRow(if (vi) "Tối" else "Dark", ThemeSchedule.darkAt, editing == 2, { editing = if (editing == 2) 0 else 2 }) {
                    ThemeSchedule.set(ctx, darkAt = it)
                }
            }
        }
    }
}

@Composable
private fun TimeRow(label: String, value: Int, open: Boolean, onToggle: () -> Unit, onChange: (Int) -> Unit) {
    val latest by rememberUpdatedState(value)
    GlassRow(title = label, onClick = onToggle, trailing = {
        Text(
            clock(value),
            Modifier.background(Ios.colors.fill, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
            color = if (open) Ios.colors.blue else Ios.colors.label,
        )
    })
    AnimatedVisibility(open) {
        Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.Center) {
            Box(Modifier.padding(horizontal = 16.dp).fillMaxWidth().height(40.dp).background(Ios.colors.fill, RoundedCornerShape(10.dp)))
            Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                Wheel(24, value / 60) { onChange(it * 60 + latest % 60) }
                Wheel(60, value % 60) { onChange(latest / 60 * 60 + it) }
            }
        }
    }
}

/** Bánh xe chọn số kiểu iPhone: cuộn vòng, tự bắt vào giữa, các số xa tâm nghiêng và mờ đi. */
@Composable
private fun Wheel(count: Int, selected: Int, onSelect: (Int) -> Unit) {
    val state = rememberLazyListState(initialFirstVisibleItemIndex = count * 100 + selected - 2)
    val latest by rememberUpdatedState(onSelect)
    val center by remember {
        derivedStateOf {
            val info = state.layoutInfo
            val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2
            info.visibleItemsInfo.minByOrNull { kotlin.math.abs(it.offset + it.size / 2 - mid) }?.index
        }
    }
    LaunchedEffect(state.isScrollInProgress) {
        if (!state.isScrollInProgress) center?.let { if (it % count != selected) latest(it % count) }
    }
    LazyColumn(
        Modifier.width(64.dp).height(200.dp),
        state = state,
        flingBehavior = rememberSnapFlingBehavior(state),
    ) {
        items(count * 200) { i ->
            Box(
                Modifier.fillMaxWidth().height(40.dp).graphicsLayer {
                    val info = state.layoutInfo
                    val item = info.visibleItemsInfo.firstOrNull { it.index == i } ?: return@graphicsLayer
                    val mid = (info.viewportStartOffset + info.viewportEndOffset) / 2f
                    val d = ((item.offset + item.size / 2f - mid) / (item.size * 2.5f)).coerceIn(-1f, 1f)
                    rotationX = -65f * d
                    alpha = 1f - 0.75f * kotlin.math.abs(d)
                },
                contentAlignment = Alignment.Center,
            ) { Text("%02d".format(i % count), style = MaterialTheme.typography.titleLarge) }
        }
    }
}
