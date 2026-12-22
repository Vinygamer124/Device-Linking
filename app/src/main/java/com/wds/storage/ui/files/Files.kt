package com.wds.storage.ui.files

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
import com.wds.storage.ui.common.dockGlass
import com.wds.storage.ui.common.blobGesture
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
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.material.icons.filled.ChevronLeft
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

data class ReplicaView(
    val deviceId: String,
    val deviceName: String,
    val state: String,
    val online: Boolean,
    val primary: Boolean,
)

data class FileRow(val file: FileEntity, val deviceName: String, val replicas: List<ReplicaView>)

/** Các tệp có bản chính nằm trên cùng một thiết bị. */
data class FileGroup(
    val deviceId: String,
    val deviceName: String,
    val brand: Brand,
    val isLocal: Boolean,
    val online: Boolean,
    val rows: List<FileRow>,
) {
    val bytes: Long get() = rows.sumOf { it.file.size }
}

@OptIn(ExperimentalCoroutinesApi::class)
class FilesViewModel(private val c: AppContainer) : ViewModel() {
    val query = MutableStateFlow("")
    val category = MutableStateFlow(FileCategory.ALL)
    val message = MutableStateFlow<String?>(null)
    val grid = MutableStateFlow(true)
    val previews get() = c.previews

    /** Có được tự tải thumbnail từ máy khác ở mạng hiện tại không (theo cài đặt Wi-Fi/dữ liệu di động). */
    val autoRemote: StateFlow<Boolean> = combine(c.network.state, c.settings.settings) { net, s ->
        !net.cellular || (!s.wifiOnly && s.thumbsOnMobile)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    val rows: StateFlow<List<FileRow>> = combine(
        query.flatMapLatest { c.fileDao.search(escapeLike(it.trim())) },
        category,
        c.deviceRepository.devices,
        c.db.replicaDao().observeAll(),
    ) { files, cat, devices, replicas ->
        val byId = devices.associateBy { it.id }
        val byFile = replicas.groupBy { it.fileId }
        files
            .filter { cat == FileCategory.ALL || FileCategory.of(it.mimeType) == cat }
            .map { f ->
                val views = byFile[f.fileId].orEmpty().map { r ->
                    val d = byId[r.deviceId]
                    ReplicaView(
                        r.deviceId, d?.name ?: Loc.t(R.string.removed_device), r.state,
                        d != null && (d.isLocal || d.isOnline), r.deviceId == f.storageDeviceId,
                    )
                }.sortedByDescending { it.primary }
                FileRow(f, byId[f.storageDeviceId]?.name ?: Loc.t(R.string.removed_device), views)
            }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Tệp gom theo thiết bị lưu bản chính: máy này lên đầu, còn lại theo tên. */
    val groups: StateFlow<List<FileGroup>> = combine(rows, c.deviceRepository.devices) { list, devices ->
        val byId = devices.associateBy { it.id }
        list.groupBy { it.file.storageDeviceId }
            .map { (id, rs) ->
                val d = byId[id]
                FileGroup(
                    deviceId = id,
                    deviceName = d?.name ?: Loc.t(R.string.removed_device),
                    brand = if (d != null) brandOf(d.name, d.isLocal) else brandOf("", false),
                    isLocal = d?.isLocal == true,
                    online = d != null && (d.isLocal || d.isOnline),
                    rows = rs,
                )
            }
            .sortedWith(compareByDescending<FileGroup> { it.isLocal }.thenBy { it.deviceName.lowercase() })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Thiết bị có thể chọn làm nơi lưu: máy này và các thiết bị đang online. */
    val targets: StateFlow<List<DeviceEntity>> = c.deviceRepository.devices
        .map { list -> list.filter { it.isLocal || it.isOnline } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Đưa lần lượt từng tệp vào hàng đợi (TransferEngine tự giới hạn số tệp chạy song song). */
    fun uploadAll(uris: List<Uri>, deviceId: String) = viewModelScope.launch {
        val errors = mutableListOf<String>()
        for (uri in uris) {
            c.transferEngine.enqueueUpload(uri, deviceId).exceptionOrNull()?.let { errors += it.message ?: Loc.t(R.string.unknown_error) }
        }
        message.value = when {
            errors.isEmpty() -> null
            uris.size == 1 -> errors.first()
            else -> Loc.t(R.string.files_couldn_t_be_uploaded, errors.size, uris.size, errors.first())
        }
    }

    fun download(fileId: String, dest: Uri) = viewModelScope.launch {
        message.value = c.transferEngine.enqueueDownload(fileId, dest).exceptionOrNull()?.message
    }

    /** Kết quả kiểm tra gần nhất, theo fileId. */
    val checks = MutableStateFlow<Map<String, List<TransferEngine.ReplicaCheck>>>(emptyMap())
    val verifying = MutableStateFlow<String?>(null)

    fun replicate(fileId: String, targetId: String, move: Boolean, sourceId: String) = viewModelScope.launch {
        message.value = c.transferEngine.enqueueReplicate(fileId, targetId, move, sourceId).exceptionOrNull()?.message
    }

    fun removeReplica(fileId: String, deviceId: String) = viewModelScope.launch {
        message.value = c.transferEngine.removeReplica(fileId, deviceId).exceptionOrNull()?.message
    }

    fun verify(fileId: String, deep: Boolean) = viewModelScope.launch {
        verifying.value = fileId
        try {
            checks.value = checks.value + (fileId to c.transferEngine.verifyFile(fileId, deep))
        } finally {
            verifying.value = null
        }
    }

    fun delete(fileId: String) = viewModelScope.launch {
        val r = c.transferEngine.deleteFile(fileId)
        message.value = r.exceptionOrNull()?.message
        if (r.isSuccess) c.previews.evict(fileId)
    }

    private fun escapeLike(s: String) =
        s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
}

/** Chọn nơi lưu tệp tải về, đặt sẵn tên và loại tệp gốc. Input: (tên, mime). */
private class CreateDocWithMime : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.second)
            .putExtra(Intent.EXTRA_TITLE, input.first)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}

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

    GlassScreen(
        overlay = {
            GlassTitleBar(
                title = Loc.t(R.string.files),
                progress = titleProgress,
                trailing = {
                    Box {
                        GlassIconButton(Icons.Filled.FilterList, Loc.t(R.string.filter_and_view), onClick = { filterMenu = true })
                        GlassDropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }, gapBelow = 12.dp) {
                            FileCategory.entries.forEach { c ->
                                DropdownMenuItem(
                                    text = { Text(c.label) },
                                    leadingIcon = { if (cat == c) Icon(Icons.Filled.Check, contentDescription = null) },
                                    onClick = { vm.category.value = c; filterMenu = false },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (grid) Loc.t(R.string.list_view) else Loc.t(R.string.card_view)) },
                                leadingIcon = {
                                    Icon(if (grid) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView, contentDescription = null)
                                },
                                onClick = { vm.grid.value = !grid; filterMenu = false },
                            )
                        }
                    }
                },
            )
            // Nút tròn nổi ở góc dưới: Tìm kiếm bên trái, Tải lên bên phải. Mở tìm kiếm thì kính chảy dài thành ô nhập.
            SearchDock(
                open = searchOpen,
                query = query,
                focus = searchFocus,
                onQuery = { vm.query.value = it },
                onOpen = { searchOpen = true },
                onClose = { vm.query.value = ""; searchOpen = false },
                onUpload = { openLauncher.launch(arrayOf("*/*")) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 16.dp, end = 16.dp, bottom = LocalBottomBarPadding.current + 20.dp),
            )
        },
    ) {
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(if (grid) 2 else 1),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp, glassTopInset(), 16.dp, LocalBottomBarPadding.current + 100.dp),
            verticalItemSpacing = 12.dp,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "title", span = StaggeredGridItemSpan.FullLine) { GlassLargeTitle(Loc.t(R.string.files)) }
            message?.let { m ->
                item(key = "message", span = StaggeredGridItemSpan.FullLine) { Text(m, color = MaterialTheme.colorScheme.error) }
            }
            if (rows.isEmpty()) {
                item(key = "empty", span = StaggeredGridItemSpan.FullLine) {
                    EmptyState(Loc.t(R.string.no_files_yet_tap_the_upload))
                }
            }
            groups.forEach { g ->
                val isCollapsed = g.deviceId in collapsed
                item(key = "device-${g.deviceId}", span = StaggeredGridItemSpan.FullLine) {
                    DeviceHeader(g, isCollapsed || g.deviceId in closing, Modifier.animateItem(fadeInSpec = null)) {
                        when {
                            isCollapsed -> {
                                expandedAt[g.deviceId] = SystemClock.uptimeMillis()
                                collapsed = collapsed - g.deviceId
                            }
                            g.deviceId in closing -> closing = closing - g.deviceId
                            else -> closing = closing + g.deviceId
                        }
                    }
                }
                if (isCollapsed) return@forEach

                // Bấm: ảnh/video mở trình xem (duyệt qua các ảnh/video cùng thiết bị), tệp khác mở chi tiết vị trí.
                val viewable = g.rows.filter { it.file.status == FileStatus.STORED && vm.previews.isMedia(it.file) }
                fun openFile(r: FileRow) {
                    if (r.file.status != FileStatus.STORED) return
                    val i = viewable.indexOfFirst { it.file.fileId == r.file.fileId }
                    if (i >= 0) viewer = viewable.map { it.file.fileId } to i else detailId = r.file.fileId
                }
                fun download(f: FileEntity) {
                    downloadFile = f
                    createLauncher.launch(f.originalName to f.mimeType)
                }

                itemsIndexed(g.rows, key = { _, it -> it.file.fileId }, contentType = { _, _ -> "file" }) { i, r ->
                    Box(Modifier.animateItem(fadeInSpec = null).expandIn(i, expandedAt[g.deviceId], g.deviceId in closing)) {
                    if (grid) {
                        FileNoteCard(
                            r, vm, autoRemote,
                            onOpen = { openFile(r) },
                            onDownload = { download(r.file) },
                            onLocation = { detailId = r.file.fileId },
                            onDelete = { deleteFile = r.file },
                        )
                    } else {
                        GlassCard(Modifier.fillMaxWidth()) {
                            Box(Modifier.padding(12.dp)) {
                                FileListRow(
                                    r, vm, autoRemote,
                                    onOpen = { openFile(r) },
                                    onDownload = { download(r.file) },
                                    onLocation = { detailId = r.file.fileId },
                                    onDelete = { deleteFile = r.file },
                                )
                            }
                        }
                    }
                    }
                }
            }
        }
    }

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
        progress.animateTo(if (open) 1f else 0f, spring(dampingRatio = if (open) 0.62f else 0.72f, stiffness = if (open) 320f else 380f))
    }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    LaunchedEffect(open) { if (!open) focusManager.clearFocus() }
    val left = remember { com.wds.storage.ui.common.Blob() }
    val right = remember { com.wds.storage.ui.common.Blob() }
    BoxWithConstraints(modifier.fillMaxWidth().height(56.dp)) {
        val total = maxWidth
        val closedW = 56.dp
        val openW = maxWidth - 56.dp - 10.dp
        val p = progress.value
        // Cho phép nảy quá đích một chút nhưng không đè lên nút phải.
        val width = (closedW + (openW - closedW) * p).coerceIn(closedW, openW + 8.dp)
        fun nudge() = kotlin.math.sin(progress.value.coerceIn(0f, 1f) * Math.PI.toFloat()) * 5f
        // Đọc progress ngay lúc vẽ để kính không bao giờ dùng bề rộng của khung hình cũ.
        fun leftRect(d: Float) = left.shape(
            androidx.compose.ui.geometry.Rect(0f, 0f, (closedW + (openW - closedW) * progress.value).coerceIn(closedW, openW + 8.dp).value * d, 56f * d), d,
        )
        fun rightRect(d: Float) = right.shape(
            androidx.compose.ui.geometry.Rect((total.value - 56f - nudge()) * d, 0f, (total.value - nudge()) * d, 56f * d), d,
        )
        val density = androidx.compose.ui.platform.LocalDensity.current.density
        // Đang chuyển càng nhanh thì tầm hút càng lớn, cầu chất lỏng càng dày.
        Box(
            Modifier.fillMaxSize().dockGlass(::leftRect, ::rightRect) {
                (18f + (kotlin.math.abs(progress.velocity) * 5f).coerceAtMost(16f)) * density
            },
        )
        Box(
            Modifier.width(width).height(56.dp)
                .graphicsLayer { translationX = left.pull.value.x; translationY = left.pull.value.y }
                .then(if (open) Modifier else Modifier.clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null, onClick = onOpen,
                ))
                .blobGesture(left),
        ) {
            val ink = pal.ink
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
        Box(
            Modifier.align(Alignment.CenterEnd).size(56.dp)
                .graphicsLayer {
                    translationX = right.pull.value.x - nudge() * this.density
                    translationY = right.pull.value.y
                }
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null, onClick = if (open) onClose else onUpload,
                )
                .blobGesture(right),
            contentAlignment = Alignment.Center,
        ) {
            val ink = pal.ink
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
    val turn by animateFloatAsState(if (collapsed) 0f else 180f, spring(dampingRatio = 0.7f, stiffness = 400f), label = "chevron")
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

private const val THUMB_DEBOUNCE_MS = 120L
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
            launch { anim.animateTo(0f, tween(COLLAPSE_MS.toInt() - 60)) }
            height.animateTo(0f, tween(COLLAPSE_MS.toInt(), easing = FastOutSlowInEasing))
        } else {
            launch { height.animateTo(1f, spring(dampingRatio = 0.9f, stiffness = 400f)) }
            if (anim.value < 1f) {
                delay(minOf(index, 6) * 35L)
                anim.animateTo(1f, spring(dampingRatio = 0.75f, stiffness = 320f))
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

/** Trình xem toàn màn hình: ảnh (chụm để phóng) và video, có nút trước/sau giữa các ảnh/video cùng thiết bị. */
@Composable
private fun MediaViewer(files: List<FileEntity>, startIndex: Int, vm: FilesViewModel, onClose: () -> Unit) {
    var index by remember { mutableIntStateOf(startIndex) }
    val file = files[index.coerceIn(0, files.lastIndex)]
    var progress by remember(file.fileId) { mutableFloatStateOf(0f) }
    var error by remember(file.fileId) { mutableStateOf<String?>(null) }
    var path by remember(file.fileId) { mutableStateOf<File?>(null) }
    var retry by remember { mutableIntStateOf(0) }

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
                Box(Modifier.fillMaxSize().then(if (video) Modifier else Modifier.liquidGlassSource(glass, { drawRect(backdropColor) }))) {
                when {
                    p != null && vm.previews.kindOf(file) == FileCategory.IMAGE -> ZoomableImage(p, vm)
                    p != null -> VideoPlayer(
                        p, file.originalName, if (files.size > 1) "${index + 1}/${files.size}" else null, onClose,
                        onPrevious = if (index > 0) ({ index-- }) else null,
                        onNext = if (index < files.lastIndex) ({ index++ }) else null,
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

                // A playing video brings its own glass title and transport buttons.
                if (!video) Row(
                    Modifier.fillMaxWidth().align(Alignment.TopStart).background(Ios.colors.mediaScrim).padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = Loc.t(R.string.close), tint = Ios.colors.onMedia) }
                    Text(
                        file.originalName, color = Ios.colors.onMedia, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f),
                    )
                    if (files.size > 1) {
                        Text("${index + 1}/${files.size}", color = Ios.colors.onMedia, style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(end = 12.dp))
                    }
                }
                if (!video && files.size > 1) CompositionLocalProvider(LocalGlassState provides glass) {
                    if (index > 0) ViewerArrow(
                        Icons.Filled.ChevronLeft, Loc.t(R.string.previous),
                        Modifier.align(Alignment.CenterStart).padding(start = 12.dp),
                    ) { index-- }
                    if (index < files.lastIndex) ViewerArrow(
                        Icons.Filled.ChevronRight, Loc.t(R.string.next_label),
                        Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                    ) { index++ }
                }
            }
        }
    }
}

/** Nút tròn Liquid Glass chuyển ảnh trước/sau. */
@Composable
private fun ViewerArrow(icon: ImageVector, label: String, modifier: Modifier, onClick: () -> Unit) {
    val ink = rememberGlassPalette().ink
    LiquidBox(modifier.size(52.dp).iosClickable(pressScale = 1.15f, onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = label, tint = LocalGlassInk.current ?: ink, modifier = Modifier.size(32.dp))
    }
}

@Composable
private fun ZoomableImage(file: File, vm: FilesViewModel) {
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
            detectTransformGestures { _, pan, zoom, _ ->
                scale = (scale * zoom).coerceIn(1f, 6f)
                offset = if (scale == 1f) Offset.Zero else offset + pan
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
