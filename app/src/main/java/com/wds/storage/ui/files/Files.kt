package com.wds.storage.ui.files

import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.KeyboardArrowUp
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
                        r.deviceId, d?.name ?: "Thiết bị đã xóa", r.state,
                        d != null && (d.isLocal || d.isOnline), r.deviceId == f.storageDeviceId,
                    )
                }.sortedByDescending { it.primary }
                FileRow(f, byId[f.storageDeviceId]?.name ?: "Thiết bị đã xóa", views)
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
                    deviceName = d?.name ?: "Thiết bị đã xóa",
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
            c.transferEngine.enqueueUpload(uri, deviceId).exceptionOrNull()?.let { errors += it.message ?: "Lỗi không xác định" }
        }
        message.value = when {
            errors.isEmpty() -> null
            uris.size == 1 -> errors.first()
            else -> "${errors.size}/${uris.size} tệp không tải lên được: ${errors.first()}"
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
                title = "Tệp",
                progress = titleProgress,
                trailing = {
                    Box {
                        GlassIconButton(Icons.Filled.FilterList, "Lọc và cách xem", onClick = { filterMenu = true })
                        GlassDropdownMenu(expanded = filterMenu, onDismissRequest = { filterMenu = false }) {
                            FileCategory.entries.forEach { c ->
                                DropdownMenuItem(
                                    text = { Text(c.label) },
                                    leadingIcon = { if (cat == c) Icon(Icons.Filled.Check, contentDescription = null) },
                                    onClick = { vm.category.value = c; filterMenu = false },
                                )
                            }
                            DropdownMenuItem(
                                text = { Text(if (grid) "Xem dạng danh sách" else "Xem dạng thẻ") },
                                leadingIcon = {
                                    Icon(if (grid) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView, contentDescription = null)
                                },
                                onClick = { vm.grid.value = !grid; filterMenu = false },
                            )
                        }
                    }
                },
            )
            // Nút tròn nổi ở góc dưới: Tìm kiếm bên trái, Tải lên bên phải. Mở tìm kiếm thì thành một thanh kính dài.
            Row(
                Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, bottom = LocalBottomBarPadding.current + 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (searchOpen) {
                    Row(
                        Modifier.weight(1f).height(56.dp).liquidGlass(CircleShape).padding(horizontal = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Filled.Search, contentDescription = null, tint = pal.inkSoft)
                        BasicTextField(
                            value = query,
                            onValueChange = { vm.query.value = it },
                            modifier = Modifier.weight(1f).focusRequester(searchFocus),
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(color = pal.ink),
                            cursorBrush = SolidColor(pal.blue),
                            decorationBox = { inner ->
                                Box(contentAlignment = Alignment.CenterStart) {
                                    if (query.isEmpty()) Text("Tìm kiếm", style = MaterialTheme.typography.bodyLarge, color = pal.inkSoft)
                                    inner()
                                }
                            },
                        )
                    }
                    GlassFab(Icons.Filled.Close, "Đóng tìm kiếm", onClick = { vm.query.value = ""; searchOpen = false })
                } else {
                    GlassFab(Icons.Filled.Search, "Tìm kiếm", onClick = { searchOpen = true })
                    Spacer(Modifier.weight(1f))
                    GlassFab(Icons.Filled.Upload, "Tải lên", onClick = { openLauncher.launch(arrayOf("*/*")) }, primary = true)
                }
            }
        },
    ) {
        LazyVerticalStaggeredGrid(
            columns = StaggeredGridCells.Fixed(if (grid) 2 else 1),
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp, glassTopInset(), 16.dp, LocalBottomBarPadding.current + 88.dp),
            verticalItemSpacing = 12.dp,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "title", span = StaggeredGridItemSpan.FullLine) { GlassLargeTitle("Tệp") }
            message?.let { m ->
                item(key = "message", span = StaggeredGridItemSpan.FullLine) { Text(m, color = MaterialTheme.colorScheme.error) }
            }
            if (rows.isEmpty()) {
                item(key = "empty", span = StaggeredGridItemSpan.FullLine) {
                    EmptyState("Chưa có tệp nào. Bấm nút tải lên ở góc dưới để chọn một hoặc nhiều tệp.")
                }
            }
            groups.forEach { g ->
                val isCollapsed = g.deviceId in collapsed
                item(key = "device-${g.deviceId}", span = StaggeredGridItemSpan.FullLine) {
                    DeviceHeader(g, isCollapsed) {
                        collapsed = if (isCollapsed) collapsed - g.deviceId else collapsed + g.deviceId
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

                items(g.rows, key = { it.file.fileId }, contentType = { "file" }) { r ->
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
            title = { Text(if (uris.size == 1) "Lưu tệp vào thiết bị nào?" else "Lưu ${uris.size} tệp vào thiết bị nào?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val remote = targets.filter { !it.isLocal }
                    if (remote.isEmpty()) Text("Chưa có điện thoại nào online để lưu. Hãy ghép nối và bật máy kia.")
                    remote.forEach { d ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                vm.uploadAll(uris, d.id)
                                pickedUris = emptyList()
                            }.padding(vertical = 8.dp),
                        ) {
                            Column {
                                Text(if (d.isLocal) "${d.name} (máy này)" else d.name)
                                Text("Còn trống: ${formatBytes(d.freeBytes)}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { GlassTextButton(onClick = { pickedUris = emptyList() }) { Text("Hủy") } },
        )
    }

    val detail = rows.firstOrNull { it.file.fileId == detailId }
    if (detail != null) {
        val f = detail.file
        val results = checks[f.fileId].orEmpty().associateBy { it.deviceId }
        val stored = detail.replicas.count { it.state == ReplicaState.STORED }
        GlassAlertDialog(
            onDismissRequest = { detailId = null },
            title = { Text("Vị trí lưu: ${f.originalName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Kích thước lưu trên mỗi máy: ${formatBytes(f.blobSize)} (đã mã hóa). " +
                            "Tải xuống sẽ lấy từ bản sao đang online, ưu tiên bản chính.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    detail.replicas.forEach { rep ->
                        GlassCard(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(8.dp)) {
                                Text(
                                    rep.deviceName + if (rep.primary) " (bản chính)" else "",
                                    style = MaterialTheme.typography.titleSmall,
                                )
                                val stateText = when (rep.state) {
                                    ReplicaState.STORED -> "Đã lưu"
                                    ReplicaState.PENDING -> "Đang chép"
                                    else -> "Mất/hỏng"
                                }
                                Text(
                                    "$stateText · ${if (rep.online) "online" else "offline"}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                results[rep.deviceId]?.let {
                                    Text(
                                        "Kiểm tra: ${it.detail}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (it.ok == false) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                                if (rep.state == ReplicaState.STORED) {
                                    Row {
                                        GlassTextButton(onClick = { picker = Triple(f.fileId, rep.deviceId, true); detailId = null }) {
                                            Text("Di chuyển")
                                        }
                                        GlassTextButton(onClick = { picker = Triple(f.fileId, rep.deviceId, false); detailId = null }) {
                                            Text("Sao chép")
                                        }
                                        if (stored > 1) {
                                            GlassTextButton(onClick = { removeReplica = f.fileId to rep; detailId = null }) {
                                                Text("Xóa bản này")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (verifying == f.fileId) {
                        Text("Đang kiểm tra…", style = MaterialTheme.typography.labelMedium)
                    } else {
                        Row {
                            GlassTextButton(onClick = { vm.verify(f.fileId, false) }) { Text("Kiểm tra nhanh") }
                            GlassTextButton(onClick = { vm.verify(f.fileId, true) }) { Text("Kiểm tra sâu") }
                        }
                    }
                }
            },
            confirmButton = { GlassTextButton(onClick = { detailId = null }) { Text("Đóng") } },
        )
    }

    picker?.let { (fileId, sourceId, move) ->
        val existing = rows.firstOrNull { it.file.fileId == fileId }?.replicas
            ?.filter { it.state == ReplicaState.STORED }?.map { it.deviceId }.orEmpty()
        GlassAlertDialog(
            onDismissRequest = { picker = null },
            title = { Text(if (move) "Di chuyển tới thiết bị nào?" else "Sao chép tới thiết bị nào?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val options = targets.filter { it.id != sourceId && it.id !in existing }
                    if (options.isEmpty()) Text("Không có thiết bị online nào khác chưa giữ bản sao.")
                    options.forEach { d ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                vm.replicate(fileId, d.id, move, sourceId)
                                picker = null
                            }.padding(vertical = 8.dp),
                        ) {
                            Column {
                                Text(if (d.isLocal) "${d.name} (máy này)" else d.name)
                                Text("Còn trống: ${formatBytes(d.freeBytes)}", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Text(
                        "Nếu cả nguồn và đích đều là máy khác, hai máy đó phải đã ghép nối với nhau; " +
                            "dữ liệu sẽ chuyển thẳng giữa chúng.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {},
            dismissButton = { GlassTextButton(onClick = { picker = null }) { Text("Hủy") } },
        )
    }

    removeReplica?.let { (fileId, rep) ->
        ConfirmWithPin(
            title = "Xóa bản sao trên ${rep.deviceName}?",
            message = "Các bản sao còn lại được giữ nguyên.",
            onDismiss = { removeReplica = null },
            onConfirm = { vm.removeReplica(fileId, rep.deviceId); removeReplica = null },
        )
    }

    deleteFile?.let { f ->
        ConfirmWithPin(
            title = "Xóa \"${f.originalName}\"?",
            message = "Dữ liệu sẽ bị xóa khỏi tất cả thiết bị đang giữ bản sao. Không thể hoàn tác.",
            onDismiss = { deleteFile = null },
            onConfirm = { vm.delete(f.fileId); deleteFile = null },
        )
    }
}

/** Đầu mỗi nhóm: huy hiệu hãng, tên máy, số tệp/dung lượng; bấm để thu gọn/mở. */
@Composable
private fun DeviceHeader(g: FileGroup, collapsed: Boolean, onToggle: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().iosClickable(onClick = onToggle).padding(top = 8.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        BrandAvatar(g.brand, 36.dp)
        Column(Modifier.weight(1f)) {
            Text(
                if (g.isLocal) "${g.deviceName} (máy này)" else g.deviceName,
                style = MaterialTheme.typography.titleSmall,
            )
            Text(
                "${g.brand.name} · ${g.rows.size} tệp · ${formatBytes(g.bytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        StatusDot(g.online)
        Icon(
            if (collapsed) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
            contentDescription = if (collapsed) "Mở nhóm" else "Thu gọn nhóm",
        )
    }
}

private const val THUMB_DEBOUNCE_MS = 120L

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
                    "${formatBytes(f.size)} · ${formatDate(f.createdAt)}" + if (extra > 0) " · +$extra bản sao" else ""
                } else "Đang tải lên (xem tab Truyền)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Tệp mới nào cũng được mã hóa nên chỉ báo khi gặp tệp cũ chưa mã hóa.
            if (f.encryptionInfo?.contains("aes-256-gcm") != true) {
                Text("Chưa mã hóa (tệp cũ)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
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
                    formatBytes(f.size) + if (extra > 0) " · +$extra bản sao" else ""
                } else "Đang tải lên (xem tab Truyền)",
                style = MaterialTheme.typography.bodySmall,
                color = p.inkSoft,
            )
            // Tệp mới nào cũng được mã hóa nên chỉ báo khi gặp tệp cũ chưa mã hóa.
            if (f.encryptionInfo?.contains("aes-256-gcm") != true) {
                Text("Chưa mã hóa (tệp cũ)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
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
            Icon(Icons.Filled.MoreVert, contentDescription = "Tùy chọn", tint = tint)
        }
        GlassDropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            if (stored) {
                DropdownMenuItem(text = { Text("Tải xuống") }, onClick = { menuOpen = false; onDownload() })
                DropdownMenuItem(text = { Text("Vị trí lưu") }, onClick = { menuOpen = false; onLocation() })
            }
            DropdownMenuItem(
                text = { Text("Xóa", color = MaterialTheme.colorScheme.error) },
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
            onFailure = { error = it.message ?: "Không mở được tệp" },
        )
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = Ios.colors.mediaBackdrop) {
            Box(Modifier.fillMaxSize()) {
                val p = path
                val err = error
                when {
                    p != null && vm.previews.kindOf(file) == FileCategory.IMAGE -> ZoomableImage(p, vm)
                    p != null -> VideoPlayer(p)
                    err != null -> Column(
                        Modifier.align(Alignment.Center).padding(32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(err, color = Ios.colors.onMedia, textAlign = TextAlign.Center)
                        GlassPrimaryButton(onClick = { retry++ }) { Text("Thử lại") }
                    }
                    else -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(progress = { progress })
                        Text(
                            "Đang giải mã ${(progress * 100).toInt()}%",
                            color = Ios.colors.onMedia, style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                }

                Row(
                    Modifier.fillMaxWidth().align(Alignment.TopStart).background(Ios.colors.mediaScrim).padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Đóng", tint = Ios.colors.onMedia) }
                    Text(
                        file.originalName, color = Ios.colors.onMedia, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f),
                    )
                    if (files.size > 1) {
                        Text("${index + 1}/${files.size}", color = Ios.colors.onMedia, style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(end = 12.dp))
                    }
                }
                if (files.size > 1) {
                    if (index > 0) IconButton(onClick = { index-- }, modifier = Modifier.align(Alignment.CenterStart)) {
                        Icon(Icons.Filled.ChevronLeft, contentDescription = "Trước", tint = Ios.colors.onMedia, modifier = Modifier.size(36.dp))
                    }
                    if (index < files.lastIndex) IconButton(onClick = { index++ }, modifier = Modifier.align(Alignment.CenterEnd)) {
                        Icon(Icons.Filled.ChevronRight, contentDescription = "Sau", tint = Ios.colors.onMedia, modifier = Modifier.size(36.dp))
                    }
                }
            }
        }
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
        if (failed) Text("Không đọc được ảnh này", color = Ios.colors.onMedia)
    }
}
