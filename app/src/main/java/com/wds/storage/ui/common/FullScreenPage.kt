package com.wds.storage.ui.common

import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.Orientation
import kotlinx.coroutines.launch
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.Animatable
import android.view.ViewGroup
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import com.wds.storage.ui.theme.Ios

/** Hộp thoại toàn màn trượt vào từ phải như điều hướng iOS. `close` trượt ra rồi mới gọi [onClose]. */
@Composable
fun PushDialog(onClose: () -> Unit, content: @Composable (close: () -> Unit) -> Unit) {
    val offset = remember { Animatable(1f) }
    val scope = rememberCoroutineScope()
    val latestClose by rememberUpdatedState(onClose)
    val spec = spring<Float>(dampingRatio = 1f, stiffness = 380f, visibilityThreshold = 0.001f)
    val close: () -> Unit = {
        scope.launch {
            offset.animateTo(1f, spec)
            latestClose()
        }
    }
    LaunchedEffect(Unit) { offset.animateTo(0f, spec) }
    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        val view = LocalView.current
        val dark = Ios.colors.dark
        SideEffect {
            val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window.setDimAmount(0f)
            window.setWindowAnimations(0)
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
        var width by remember { mutableStateOf(1) }
        // Vuốt từ trái sang phải để quay lại: trang đi theo ngón tay. Công tắc, thanh trượt con vẫn nhận cử chỉ trước.
        val drag = rememberDraggableState { dx -> scope.launch { offset.snapTo((offset.value + dx / width).coerceIn(0f, 1f)) } }
        Box(
            Modifier.fillMaxSize()
                .onSizeChanged { width = it.width.coerceAtLeast(1) }
                .draggable(drag, Orientation.Horizontal, onDragStopped = { velocity ->
                    if (velocity > 800f || (velocity > -800f && offset.value > 0.4f)) close()
                    else scope.launch { offset.animateTo(0f, spec) }
                })
                .graphicsLayer { translationX = size.width * offset.value },
        ) { content(close) }
    }
}

/** Trang toàn màn hình: nền phủ cả cửa sổ, nội dung cuộn được nằm gọn giữa thanh trạng thái và thanh điều hướng. */
@Composable
fun FullScreenPage(onClose: () -> Unit, spacing: Dp, content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    PushDialog(onClose) { close ->
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) { content(close) }
        }
    }
}
