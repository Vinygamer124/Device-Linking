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

private fun iconFor(kind: FileCategory): ImageVector = when (kind) {
    FileCategory.IMAGE -> Icons.Filled.Photo
    FileCategory.VIDEO -> Icons.Filled.Movie
    FileCategory.DOCUMENT -> Icons.Filled.Description
    else -> Icons.AutoMirrored.Filled.InsertDriveFile
}

/** Một dòng tệp tối giản: thumbnail vuông, tên, dung lượng · ngày, menu ⋮. */
@Composable
private fun FileListRow(
    r: FileRow,
    vm: FilesViewModel,
    autoRemote: Boolean,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onLocation: () -> Unit,
    onDelete: () -> Unit,
) {
    val f = r.file
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).iosClickable(onClick = onOpen).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FileThumb(r, vm, autoRemote, Modifier.size(56.dp))
        Column(Modifier.weight(1f)) {
            Text(f.originalName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val extra = r.replicas.count { !it.primary && it.state == ReplicaState.STORED }
            Text(
                if (f.status == FileStatus.STORED) {
                    "${formatBytes(f.size)} · ${formatDate(f.createdAt)}" + if (extra > 0) Loc.t(R.string.copies, extra) else ""
                } else Loc.t(R.string.uploading_see_the_transfers_tab),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Tệp mới nào cũng được mã hóa nên chỉ báo khi gặp tệp cũ chưa mã hóa.
            if (f.encryptionInfo?.contains("aes-256-gcm") != true) {
                Text(Loc.t(R.string.not_encrypted_old_file), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
        FileMenu(f.status == FileStatus.STORED, LocalContentColor.current, onDownload, onLocation, onDelete)
    }
}

/** Thẻ tệp kiểu Notes: ngày, tiêu đề đậm, xem trước ảnh bo tròn bên trong, dung lượng. Cao thấp tùy nội dung (lưới so le). */
@Composable
private fun FileNoteCard(
    r: FileRow,
    vm: FilesViewModel,
    autoRemote: Boolean,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onLocation: () -> Unit,
    onDelete: () -> Unit,
) {
    val f = r.file
    val p = rememberGlassPalette()
    val kind = FileCategory.of(f.mimeType)
    val bmp = rememberThumb(r, vm, autoRemote)
    GlassCard(Modifier.fillMaxWidth().iosClickable(pressScale = 0.97f, onClick = onOpen)) {
        Column(Modifier.padding(start = 18.dp, top = 14.dp, end = 10.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(formatDate(f.createdAt), style = MaterialTheme.typography.labelSmall, color = p.inkSoft)
                    Text(
                        f.originalName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = p.ink,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                FileMenu(f.status == FileStatus.STORED, p.inkSoft, onDownload, onLocation, onDelete, Modifier.size(32.dp))
            }
            val b = bmp
            Box(Modifier.padding(end = 8.dp)) {
                if (b != null) {
                    val ratio = (b.width.toFloat() / b.height.coerceAtLeast(1)).coerceIn(0.8f, 1.5f)
                    Image(
                        b, contentDescription = null,
                        modifier = Modifier.fillMaxWidth().aspectRatio(ratio).clip(RoundedCornerShape(20.dp)),
                        contentScale = ContentScale.Crop,
                    )
                } else {
                    Box(
                        Modifier.fillMaxWidth().height(64.dp).clip(RoundedCornerShape(20.dp)).background(p.cardHigh),
                        contentAlignment = Alignment.Center,
                    ) { Icon(iconFor(kind), contentDescription = null, tint = p.inkSoft) }
                }
                if (kind == FileCategory.VIDEO) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).padding(8.dp).size(22.dp).clip(CircleShape).background(Ios.colors.mediaScrim),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Ios.colors.onMedia, modifier = Modifier.size(16.dp)) }
                }
            }
            val extra = r.replicas.count { !it.primary && it.state == ReplicaState.STORED }
            Text(
                if (f.status == FileStatus.STORED) {
                    formatBytes(f.size) + if (extra > 0) Loc.t(R.string.copies, extra) else ""
                } else Loc.t(R.string.uploading_see_the_transfers_tab),
                style = MaterialTheme.typography.bodySmall,
                color = p.inkSoft,
            )
            // Tệp mới nào cũng được mã hóa nên chỉ báo khi gặp tệp cũ chưa mã hóa.
            if (f.encryptionInfo?.contains("aes-256-gcm") != true) {
                Text(Loc.t(R.string.not_encrypted_old_file), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** Tự tạo thumbnail khi tệp truy cập được; tệp ở máy khác chỉ tự tải khi mạng hiện tại cho phép ([autoRemote]). */
@Composable
private fun rememberThumb(r: FileRow, vm: FilesViewModel, autoRemote: Boolean): ImageBitmap? {
    val file = r.file
    val reachable = r.replicas.any { it.state == ReplicaState.STORED && it.online }
    var bmp by remember(file.fileId) { mutableStateOf<ImageBitmap?>(vm.previews.peek(file.fileId)?.asImageBitmap()) }
    LaunchedEffect(file.fileId, file.status, reachable, autoRemote) {
        if (bmp == null && file.status == FileStatus.STORED && vm.previews.isMedia(file)) {
            // Chờ một nhịp: ô nào bị cuộn qua nhanh sẽ rời màn hình (huỷ effect) trước khi tốn công giải mã/tải.
            delay(THUMB_DEBOUNCE_MS)
            vm.previews.thumbnail(file, allowNetwork = autoRemote && reachable)?.let { bmp = it.asImageBitmap() }
        }
    }
    return bmp
}

/**
 * Thumbnail (ảnh/video) hoặc biểu tượng theo loại tệp. Tự tạo thumbnail khi tệp truy cập được:
 * tệp ở máy khác chỉ tự tải khi mạng hiện tại cho phép ([autoRemote]); không thì hiện biểu tượng,
 * bấm vào để xem (trình xem sẽ tải tệp).
 */
@Composable
private fun FileThumb(r: FileRow, vm: FilesViewModel, autoRemote: Boolean, modifier: Modifier) {
    val file = r.file
    val kind = FileCategory.of(file.mimeType)
    val bmp = rememberThumb(r, vm, autoRemote)
    Box(
        modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        val b = bmp
        if (b != null) {
            Image(b, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(iconFor(kind), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (kind == FileCategory.VIDEO) {
            Box(
                Modifier.align(Alignment.BottomEnd).padding(4.dp).size(18.dp).clip(CircleShape)
                    .background(Ios.colors.mediaScrim),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Ios.colors.onMedia, modifier = Modifier.size(14.dp)) }
        }
    }
}

@Composable
private fun FileMenu(
    stored: Boolean,
    tint: Color,
    onDownload: () -> Unit,
    onLocation: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menuOpen = true }, modifier = modifier) {
            Icon(Icons.Filled.MoreVert, contentDescription = Loc.t(R.string.options), tint = tint)
        }
        GlassDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            if (stored) {
                DropdownMenuItem(text = { Text(Loc.t(R.string.download)) }, onClick = { menuOpen = false; onDownload() })
                DropdownMenuItem(text = { Text(Loc.t(R.string.storage_location_2)) }, onClick = { menuOpen = false; onLocation() })
            }
            DropdownMenuItem(
                text = { Text(Loc.t(R.string.delete_2), color = MaterialTheme.colorScheme.error) },
                onClick = { menuOpen = false; onDelete() },
            )
        }
    }
}
