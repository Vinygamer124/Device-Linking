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

@Composable
fun FilesScreen() {
    val vm: FilesViewModel = appViewModel()
    val ctx = LocalContext.current
    val rows by vm.rows.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    var collapsed by remember { mutableStateOf<Set<String>>(emptySet()) }
    /** Nhóm đang chạy hiệu ứng đóng; xong mới gỡ thẻ khỏi danh sách. */
    var closing by remember { mutableStateOf<Set<String>>(emptySet()) }
    closing.forEach { id ->
        key(id) {
            LaunchedEffect(Unit) {
                delay(COLLAPSE_MS)
                collapsed = collapsed + id
                closing = closing - id
            }
        }
    }
    /** deviceId -> lúc vừa mở nhóm; chỉ thẻ hiện ra ngay sau đó mới chạy hiệu ứng (cuộn tới sau thì không). */
    val expandedAt = remember { mutableMapOf<String, Long>() }
    val grid by vm.grid.collectAsStateWithLifecycle()
    val autoRemote by vm.autoRemote.collectAsStateWithLifecycle()
    /** (danh sách fileId có thể xem, vị trí đang xem) */
    var viewer by remember { mutableStateOf<Pair<List<String>, Int>?>(null) }
    val query by vm.query.collectAsStateWithLifecycle()
    val cat by vm.category.collectAsStateWithLifecycle()
    val targets by vm.targets.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()

    var pickedUris by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var downloadFile by remember { mutableStateOf<FileEntity?>(null) }
    var deleteFile by remember { mutableStateOf<FileEntity?>(null) }
    var detailId by remember { mutableStateOf<String?>(null) }
    /** (fileId, nguồn, di chuyển?) khi đang chọn thiết bị đích cho sao chép/di chuyển. */
    var picker by remember { mutableStateOf<Triple<String, String, Boolean>?>(null) }
    var removeReplica by remember { mutableStateOf<Pair<String, ReplicaView>?>(null) }
    val checks by vm.checks.collectAsStateWithLifecycle()
    val verifying by vm.verifying.collectAsStateWithLifecycle()

    val openLauncher = rememberLauncherForActivityResult(OpenMultipleDocumentsRW()) { uris ->
        if (uris.isNotEmpty()) {
            uris.forEach { uri ->
                // Giữ quyền đọc để tiếp tục truyền sau khi app bị đóng.
                runCatching {
                    ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                // Quyền ghi: cần để xóa tệp gốc sau khi truyền và xác minh (nếu nguồn không cho thì bỏ qua).
                runCatching {
                    ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                }
            }
            pickedUris = uris
        }
    }
    val createLauncher = rememberLauncherForActivityResult(CreateDocWithMime()) { uri ->
        val f = downloadFile
        if (uri != null && f != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            vm.download(f.fileId, uri)
        }
        downloadFile = null
    }

    val pal = rememberGlassPalette()
    var searchOpen by remember { mutableStateOf(false) }
    var filterMenu by remember { mutableStateOf(false) }
    val searchFocus = remember { FocusRequester() }
    LaunchedEffect(searchOpen) { if (searchOpen) searchFocus.requestFocus() }

    val gridState = rememberLazyStaggeredGridState()
    val thresholdPx = with(LocalDensity.current) { 36.dp.toPx() }
    val titleProgress = {
        if (gridState.firstVisibleItemIndex > 0) 1f else (gridState.firstVisibleItemScrollOffset / thresholdPx).coerceIn(0f, 1f)
    }

    FilesBrowser(
        vm, groups,
        onOpen = { r ->
            if (r.file.status == FileStatus.STORED) {
                val media = rows.map { it.file }.filter { it.status == FileStatus.STORED && vm.previews.isMedia(it) }.map { it.fileId }
                val i = media.indexOf(r.file.fileId)
                if (i >= 0) viewer = media to i else detailId = r.file.fileId
            }
        },
        onUpload = { openLauncher.launch(arrayOf("*/*")) },
        onDownload = { downloadFile = it; createLauncher.launch(it.originalName to it.mimeType) },
        onInfo = { detailId = it.fileId },
        onDelete = { deleteFile = it },
    )

    viewer?.let { (ids, start) ->
        val files = ids.mapNotNull { id -> rows.firstOrNull { it.file.fileId == id }?.file }
        if (files.isEmpty()) {
            viewer = null
        } else {
            MediaViewer(files, start.coerceIn(0, files.lastIndex), vm) { viewer = null }
        }
    }

    if (pickedUris.isNotEmpty()) {
        val uris = pickedUris
        GlassAlertDialog(
            onDismissRequest = { pickedUris = emptyList() },
            title = { Text(if (uris.size == 1) Loc.t(R.string.which_device_should_store_the_file) else Loc.t(R.string.which_device_should_store_files, uris.size)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val remote = targets.filter { !it.isLocal }
                    if (remote.isEmpty()) Text(Loc.t(R.string.no_phone_is_online_to_store))
                    remote.forEach { d ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                vm.uploadAll(uris, d.id)
                                pickedUris = emptyList()
                            }.padding(vertical = 8.dp),
                        ) {
                            Column {
                                Text(if (d.isLocal) Loc.t(R.string.this_device, d.name) else d.name)
                                Text(Loc.t(R.string.free, formatBytes(d.freeBytes)), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { GlassTextButton(onClick = { pickedUris = emptyList() }) { Text(Loc.t(R.string.cancel_2)) } },
        )
    }

    val detail = rows.firstOrNull { it.file.fileId == detailId }
    if (detail != null) {
        val f = detail.file
        val results = checks[f.fileId].orEmpty().associateBy { it.deviceId }
        val stored = detail.replicas.count { it.state == ReplicaState.STORED }
        GlassAlertDialog(
            onDismissRequest = { detailId = null },
            title = { Text(Loc.t(R.string.storage_location, f.originalName)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        Loc.t(R.string.stored_size_on_each_device_encrypted, formatBytes(f.blobSize)),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    detail.replicas.forEach { rep ->
                        GlassCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(8.dp)) {
                                Text(
                                    rep.deviceName + if (rep.primary) Loc.t(R.string.primary) else "",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                val stateText = when (rep.state) {
                                    ReplicaState.STORED -> Loc.t(R.string.stored)
                                    ReplicaState.PENDING -> Loc.t(R.string.copying)
                                    else -> Loc.t(R.string.missing_corrupted)
                                }
                                Text(
                                    "$stateText · ${if (rep.online) "online" else "offline"}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                results[rep.deviceId]?.let {
                                    Text(
                                        Loc.t(R.string.check, it.detail),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (it.ok == false) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                if (rep.state == ReplicaState.STORED) {
                                    Row {
                                        GlassTextButton(onClick = { picker = Triple(f.fileId, rep.deviceId, true); detailId = null }) {
                                            Text(Loc.t(R.string.move))
                                        }
                                        GlassTextButton(onClick = { picker = Triple(f.fileId, rep.deviceId, false); detailId = null }) {
                                            Text(Loc.t(R.string.copy))
                                        }
                                        if (stored > 1) {
                                            GlassTextButton(onClick = { removeReplica = f.fileId to rep; detailId = null }) {
                                                Text(Loc.t(R.string.delete_this_copy))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (verifying == f.fileId) {
                        Text(Loc.t(R.string.checking), style = MaterialTheme.typography.labelMedium)
                    } else {
                        Row {
                            GlassTextButton(onClick = { vm.verify(f.fileId, false) }) { Text(Loc.t(R.string.quick_check)) }
                            GlassTextButton(onClick = { vm.verify(f.fileId, true) }) { Text(Loc.t(R.string.deep_check)) }
                        }
                    }
                }
            },
            confirmButton = { GlassTextButton(onClick = { detailId = null }) { Text(Loc.t(R.string.close)) } },
        )
    }

    picker?.let { (fileId, sourceId, move) ->
        val existing = rows.firstOrNull { it.file.fileId == fileId }?.replicas
            ?.filter { it.state == ReplicaState.STORED }?.map { it.deviceId }.orEmpty()
        GlassAlertDialog(
            onDismissRequest = { picker = null },
            title = { Text(if (move) Loc.t(R.string.move_to_which_device) else Loc.t(R.string.copy_to_which_device)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val options = targets.filter { it.id != sourceId && it.id !in existing }
                    if (options.isEmpty()) Text(Loc.t(R.string.no_other_online_device_is_missing))
                    options.forEach { d ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                vm.replicate(fileId, d.id, move, sourceId)
                                picker = null
                            }.padding(vertical = 8.dp),
                        ) {
                            Column {
                                Text(if (d.isLocal) Loc.t(R.string.this_device, d.name) else d.name)
                                Text(Loc.t(R.string.free, formatBytes(d.freeBytes)), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Text(
                        Loc.t(R.string.if_both_the_source_and_target),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {},
            dismissButton = { GlassTextButton(onClick = { picker = null }) { Text(Loc.t(R.string.cancel_2)) } },
        )
    }

    removeReplica?.let { (fileId, rep) ->
        ConfirmWithPin(
            title = Loc.t(R.string.delete_the_copy_on, rep.deviceName),
            message = Loc.t(R.string.the_remaining_copies_are_kept),
            onDismiss = { removeReplica = null },
            onConfirm = { vm.removeReplica(fileId, rep.deviceId); removeReplica = null },
        )
    }

    deleteFile?.let { f ->
        ConfirmWithPin(
            title = Loc.t(R.string.delete_3, f.originalName),
            message = Loc.t(R.string.the_data_will_be_deleted_from),
            onDismiss = { deleteFile = null },
            onConfirm = { vm.delete(f.fileId); deleteFile = null },
        )
    }
}

/** Nút tìm kiếm và nút tải lên. Khi mở, mảnh kính tìm kiếm dài ra về phía nút phải; icon tải lên xoay và đổi thành X. */
@Composable
private fun SearchDock(
    open: Boolean,
    query: String,
    focus: FocusRequester,
    onQuery: (String) -> Unit,
    onOpen: () -> Unit,
    onClose: () -> Unit,
    onUpload: () -> Unit,
    modifier: Modifier,
) {
    val pal = rememberGlassPalette()
    val progress = remember { Animatable(if (open) 1f else 0f) }
    LaunchedEffect(open) {
        progress.animateTo(if (open) 1f else 0f, motion(spring(dampingRatio = if (open) 0.68f else 0.82f, stiffness = if (open) 320f else 380f)))
    }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(open) { if (!open) focusManager.clearFocus() }
    BoxWithConstraints(modifier.fillMaxWidth().height(56.dp)) {
        val closedW = 56.dp
        val openW = maxWidth - 56.dp - 10.dp
        val p = progress.value
        // Cho phép nảy quá đích một chút nhưng không đè lên nút phải.
        val width = (closedW + (openW - closedW) * p).coerceIn(closedW, openW + 4.dp)
        com.wds.storage.ui.common.LiquidBox(
            Modifier.width(width).height(56.dp)
                // Chuỗi modifier phải giữ nguyên khi mở/đóng, nếu không bộ bắt cử chỉ kéo bị đứt.
                .clickable(enabled = !open, onClick = onOpen),
            overChildren = true,
        ) {
            val ink = com.wds.storage.ui.common.LocalGlassInk.current ?: pal.ink
            Row(
                Modifier.fillMaxSize().padding(start = 15.dp, end = 15.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Filled.Search, contentDescription = Loc.t(R.string.search), tint = ink, modifier = Modifier.size(26.dp).graphicsLayer {
                    // Kính lúp vung một nhịp theo thanh đang dãn, rồi về đúng chỗ.
                    val swing = kotlin.math.sin(progress.value.coerceIn(0f, 1f) * Math.PI.toFloat())
                    translationX = 10.dp.toPx() * swing
                    rotationZ = -30f * swing
                    scaleX = 1f - 0.12f * swing
                    scaleY = scaleX
                })
                // Giữ ô nhập trong lúc thu lại để chữ mờ dần thay vì biến mất ngay.
                if (open || progress.value > 0.05f) {
                    BasicTextField(
                        value = query,
                        onValueChange = onQuery,
                        modifier = Modifier.weight(1f).focusRequester(focus)
                            .graphicsLayer {
                                alpha = ((progress.value - 0.35f) / 0.65f).coerceIn(0f, 1f)
                                translationX = 24.dp.toPx() * (1f - progress.value.coerceIn(0f, 1f))
                            },
                        enabled = open,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = pal.ink),
                        cursorBrush = SolidColor(pal.blue),
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) {
                                    Text(Loc.t(R.string.search), style = MaterialTheme.typography.bodyLarge, color = pal.inkSoft, maxLines = 1)
                                }
                                inner()
                            }
                        },
                    )
                }
            }
        }
        com.wds.storage.ui.common.LiquidBox(
            Modifier.align(Alignment.CenterEnd).size(56.dp)
                .iosClickable(pressScale = 1.08f, onClick = if (open) onClose else onUpload),
            contentAlignment = Alignment.Center,
        ) {
            val ink = com.wds.storage.ui.common.LocalGlassInk.current ?: pal.ink
            Icon(
                Icons.Filled.Upload,
                contentDescription = if (open) null else Loc.t(R.string.upload),
                tint = ink,
                modifier = Modifier.size(26.dp).graphicsLayer {
                    val t = progress.value.coerceIn(0f, 1f)
                    alpha = (1f - t * 2f).coerceIn(0f, 1f)
                    rotationZ = 90f * t
                    scaleX = 1f - 0.5f * t
                    scaleY = scaleX
                },
            )
            Icon(
                Icons.Filled.Close,
                contentDescription = if (open) Loc.t(R.string.close_search) else null,
                tint = ink,
                modifier = Modifier.size(26.dp).graphicsLayer {
                    val t = progress.value.coerceIn(0f, 1f)
                    alpha = (t * 2f - 1f).coerceIn(0f, 1f)
                    rotationZ = -90f * (1f - t)
                    scaleX = 0.5f + 0.5f * t
                    scaleY = scaleX
                },
            )
        }
    }
}

/** Đầu mỗi nhóm: huy hiệu hãng, tên máy, số tệp/dung lượng; bấm để thu gọn/mở. */
@Composable
private fun DeviceHeader(g: FileGroup, collapsed: Boolean, modifier: Modifier, onToggle: () -> Unit) {
    val turn by animateFloatAsState(if (collapsed) 0f else 180f, motion(spring(dampingRatio = 0.7f, stiffness = 400f)), label = "chevron")
    Row(
        modifier.fillMaxWidth().iosClickable(onClick = onToggle).padding(top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BrandAvatar(g.brand, 36.dp)
        Column(Modifier.weight(1f)) {
            Text(
                if (g.isLocal) Loc.t(R.string.this_device, g.deviceName) else g.deviceName,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                Loc.t(R.string.files_2, g.brand.name, g.rows.size, formatBytes(g.bytes)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        StatusDot(g.online)
        Icon(
            Icons.Filled.KeyboardArrowDown,
            contentDescription = if (collapsed) Loc.t(R.string.expand_group) else Loc.t(R.string.collapse_group),
            modifier = Modifier.graphicsLayer { rotationZ = turn },
        )
    }
}

internal const val THUMB_DEBOUNCE_MS = 120L
private const val EXPAND_WINDOW_MS = 350L
private const val COLLAPSE_MS = 260L

/** Thẻ trượt xuống, phóng nhẹ và rõ dần khi nhóm vừa mở; khi đóng thì co lại, trượt lên và mờ dần. */
private fun Modifier.expandIn(index: Int, expandedAt: Long?, closing: Boolean): Modifier = composed {
    val anim = remember {
        val fresh = expandedAt != null && SystemClock.uptimeMillis() - expandedAt < EXPAND_WINDOW_MS
        Animatable(if (fresh) 0f else 1f)
    }
    val height = remember { Animatable(1f) }
    LaunchedEffect(closing) {
        if (closing) {
            launch { anim.animateTo(0f, motion(tween(COLLAPSE_MS.toInt() - 60))) }
            height.animateTo(0f, motion(tween(COLLAPSE_MS.toInt(), easing = FastOutSlowInEasing)))
        } else {
            launch { height.animateTo(1f, motion(spring(dampingRatio = 0.9f, stiffness = 400f))) }
            if (anim.value < 1f) {
                delay(minOf(index, 6) * 35L)
                anim.animateTo(1f, motion(spring(dampingRatio = 0.75f, stiffness = 320f)))
            }
        }
    }
    layout { measurable, constraints ->
        val card = measurable.measure(constraints)
        layout(card.width, (card.height * height.value.coerceIn(0f, 1f)).roundToInt()) { card.place(0, 0) }
    }.graphicsLayer {
        val v = anim.value
        alpha = v.coerceIn(0f, 1f)
        translationY = (1f - v) * -24.dp.toPx()
        scaleX = 0.9f + 0.1f * v
        scaleY = scaleX
    }
}
