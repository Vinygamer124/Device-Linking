package com.wds.storage.ui.files

import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.layout.statusBarsPadding
import kotlin.math.abs
import com.wds.storage.ui.theme.motion
import kotlin.math.roundToInt
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.layout.layout
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import com.wds.storage.R
import com.wds.storage.Loc
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.ui.composed
import android.os.SystemClock
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalDensity
import com.wds.storage.ui.common.GlassConfig
import com.wds.storage.ui.common.GlassFab
import com.wds.storage.ui.common.GlassIconButton
import com.wds.storage.ui.common.GlassLargeTitle
import com.wds.storage.ui.common.GlassScreen
import com.wds.storage.ui.common.GlassTitleBar
import com.wds.storage.ui.common.LocalBottomBarPadding
import com.wds.storage.ui.common.glassTopInset
import com.wds.storage.ui.common.iosClickable
import com.wds.storage.ui.common.liquidGlass
import com.wds.storage.ui.common.rememberGlassPalette
import com.wds.storage.ui.theme.Ios
import com.wds.storage.ui.common.GlassAlertDialog
import com.wds.storage.ui.common.GlassTextButton
import com.wds.storage.ui.common.GlassPrimaryButton
import com.wds.storage.ui.common.GlassCard
import com.wds.storage.ui.common.GlassDropdownMenu
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import com.wds.storage.ui.common.LiquidBox
import com.wds.storage.ui.common.LocalGlassState
import com.wds.storage.ui.common.LocalGlassInk
import io.github.liquidglass.liquidGlassSource
import io.github.liquidglass.rememberLiquidGlassState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import androidx.lifecycle.viewModelScope
import com.wds.storage.AppContainer
import com.wds.storage.database.DeviceEntity
import com.wds.storage.database.FileEntity
import com.wds.storage.database.FileStatus
import com.wds.storage.database.ReplicaState
import com.wds.storage.transfer.TransferEngine
import com.wds.storage.ui.common.BrandAvatar
import com.wds.storage.ui.common.Brand
import com.wds.storage.ui.common.StatusDot
import com.wds.storage.ui.common.brandOf
import com.wds.storage.ui.common.ConfirmWithPin
import com.wds.storage.ui.common.EmptyState
import com.wds.storage.ui.common.OpenMultipleDocumentsRW
import com.wds.storage.ui.common.FileCategory
import com.wds.storage.ui.common.appViewModel
import com.wds.storage.ui.common.formatBytes
import com.wds.storage.ui.common.formatDate
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Trình xem toàn màn hình: ảnh (chụm để phóng) và video, có nút trước/sau giữa các ảnh/video cùng thiết bị. */
@Composable
internal fun MediaViewer(files: List<FileEntity>, startIndex: Int, vm: FilesViewModel, onClose: () -> Unit) {
    var index by remember { mutableIntStateOf(startIndex) }
    val file = files[index.coerceIn(0, files.lastIndex)]
    var progress by remember(file.fileId) { mutableFloatStateOf(0f) }
    var error by remember(file.fileId) { mutableStateOf<String?>(null) }
    var path by remember(file.fileId) { mutableStateOf<File?>(null) }
    var retry by remember { mutableIntStateOf(0) }

    // Vuốt trái/phải để chuyển tệp: nội dung bám theo ngón tay, qua ngưỡng thì đổi.
    var dragX by remember { mutableFloatStateOf(0f) }
    val threshold = with(LocalDensity.current) { 72.dp.toPx() }
    val onDrag by rememberUpdatedState<(Float) -> Unit> { d ->
        // Ở hai đầu danh sách thì kéo nặng tay hơn.
        val edge = (index == 0 && dragX + d > 0) || (index == files.lastIndex && dragX + d < 0)
        dragX += if (edge) d * 0.3f else d
    }
    val onDragEnd by rememberUpdatedState<(Boolean) -> Unit> { commit ->
        if (commit && dragX > threshold && index > 0) index--
        else if (commit && dragX < -threshold && index < files.lastIndex) index++
        dragX = 0f
    }
    val swipe = remember {
        Modifier.pointerInput(Unit) {
            detectHorizontalDragGestures(
                onDragEnd = { onDragEnd(true) },
                onDragCancel = { onDragEnd(false) },
            ) { change, d -> change.consume(); onDrag(d) }
        }
    }

    val context = LocalContext.current
    val activity = remember(context) { generateSequence(context) { (it as? ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull() }
    var landscape by remember { mutableStateOf(false) }
    DisposableEffect(activity) {
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    val rotate = {
        landscape = !landscape
        activity?.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    LaunchedEffect(file.fileId, retry) {
        error = null
        path = null
        progress = 0f
        vm.previews.open(file) { progress = it }.fold(
            onSuccess = { path = it },
            onFailure = { error = it.message ?: Loc.t(R.string.couldn_t_open_the_file) },
        )
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val glass = rememberLiquidGlassState()
        val backdropColor = Ios.colors.mediaBackdrop
        Surface(Modifier.fillMaxSize(), color = Ios.colors.mediaBackdrop) {
            Box(Modifier.fillMaxSize()) {
                val p = path
                val err = error
                val video = p != null && vm.previews.kindOf(file) != FileCategory.IMAGE
                // Nội dung là nguồn khúc xạ của nút kính; video tự có điều khiển riêng nên không chụp.
                Box(Modifier.fillMaxSize().then(if (video || !GlassConfig.LIQUID_BETA) Modifier else Modifier.liquidGlassSource(glass, { drawRect(backdropColor) }))) {
                Box(Modifier.fillMaxSize().graphicsLayer { translationX = dragX }.then(if (p == null) swipe else Modifier)) {
                when {
                    p != null && vm.previews.kindOf(file) == FileCategory.IMAGE -> ZoomableImage(p, vm, { onDrag(it) }, { onDragEnd(it) })
                    p != null -> VideoPlayer(
                        p, file.originalName, if (files.size > 1) "${index + 1}/${files.size}" else null, onClose,
                        onRotate = rotate, swipe = swipe,
                    )
                    err != null -> Column(
                        Modifier.align(Alignment.Center).padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(err, color = Ios.colors.onMedia, textAlign = TextAlign.Center)
                        GlassPrimaryButton(onClick = { retry++ }) { Text(Loc.t(R.string.try_again)) }
                    }
                    else -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(progress = { progress })
                        Text(
                            Loc.t(R.string.decrypting, (progress * 100).toInt()),
                            color = Ios.colors.onMedia, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }
                }
                }

                // A playing video draws the same bar itself, over its own glass.
                if (!video) MediaTopBar(
                    glass, file.originalName, if (files.size > 1) "${index + 1}/${files.size}" else null, onClose, rotate,
                    Modifier.align(Alignment.TopStart).statusBarsPadding().padding(16.dp),
                )
            }
        }
    }
}

@Composable
private fun ZoomableImage(file: File, vm: FilesViewModel, onDrag: (Float) -> Unit, onDragEnd: (Boolean) -> Unit) {
    val drag by rememberUpdatedState(onDrag)
    val dragEnd by rememberUpdatedState(onDragEnd)
    var bmp by remember(file.path) { mutableStateOf<ImageBitmap?>(null) }
    var failed by remember(file.path) { mutableStateOf(false) }
    var scale by remember(file.path) { mutableFloatStateOf(1f) }
    var offset by remember(file.path) { mutableStateOf(Offset.Zero) }
    LaunchedEffect(file.path) {
        val b = vm.previews.decodeForScreen(file)
        if (b == null) failed = true else bmp = b.asImageBitmap()
    }
    Box(
        Modifier.fillMaxSize().pointerInput(file.path) {
            // Một ngón khi chưa phóng to = vuốt chuyển tệp; hai ngón hoặc đã phóng to = thu phóng/kéo ảnh.
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var total = Offset.Zero
                var swiping = false
                var multi = false
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.count { it.pressed } > 1) {
                        multi = true
                        if (swiping) { swiping = false; dragEnd(false) }
                    }
                    val pan = event.calculatePan()
                    if (multi || scale > 1f) {
                        scale = (scale * event.calculateZoom()).coerceIn(1f, 6f)
                        offset = if (scale == 1f) Offset.Zero else offset + pan
                    } else {
                        total += pan
                        if (!swiping && abs(total.x) > viewConfiguration.touchSlop && abs(total.x) > abs(total.y)) swiping = true
                        if (swiping) drag(pan.x)
                    }
                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                } while (event.changes.any { it.pressed })
                if (swiping) dragEnd(true)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        bmp?.let {
            Image(
                it, contentDescription = null, contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().graphicsLayer(
                    scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y,
                ),
            )
        }
        if (failed) Text(Loc.t(R.string.couldn_t_read_this_image), color = Ios.colors.onMedia)
    }
}
