package com.wds.storage.ui.files

import android.content.*
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.outlined.List
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.wds.storage.database.FileEntity
import com.wds.storage.database.FileStatus
import com.wds.storage.ui.common.*
import java.io.File
import java.util.zip.*
import kotlinx.coroutines.*

/** Ẩn tab bar khi đang ở trong một vị trí. */
object FilesChrome { var hidden by mutableStateOf(false) }

private val TAGS = listOf("Đỏ" to Color(0xFFFF3B30), "Cam" to Color(0xFFFF9500), "Vàng" to Color(0xFFFFCC00),
    "Lục" to Color(0xFF34C759), "Lam" to Color(0xFF007AFF), "Tím" to Color(0xFFAF52DE))

private val EN = mapOf("Dán" to "Paste", "Huỷ" to "Cancel", "Đồng ý" to "OK", "Không có kết quả" to "No Results", "Không tìm thấy gì. Hãy thử từ khoá khác." to "There were no results. Try a new search.", "Thư mục này đang trống." to "This folder is empty.", "mục đã chọn" to "selected", "mục" to "items", "Bỏ thẻ" to "Remove Tag", "Sao chép" to "Copy", "Thư mục mới với mục đã chọn" to "New Folder with Selection", "Tên" to "Name", "Ngày" to "Date", "Kích thước" to "Size", "Đỏ" to "Red", "Cam" to "Orange", "Vàng" to "Yellow", "Lục" to "Green", "Lam" to "Blue", "Tím" to "Purple", "Gần đây" to "Recents", "Đã xoá gần đây" to "Recently Deleted", "Duyệt" to "Browse", "Vị trí" to "Locations", "Thẻ" to "Tags", "Thư mục" to "Folder", "Tìm kiếm" to "Search", "Không có mục nào" to "No Items", "Quay lại" to "Back", "Tuỳ chọn" to "Options", "Xoá chữ" to "Clear", "Đổi tên thư mục" to "Rename Folder", "Đóng" to "Close", "Lưu" to "Save", "Tạo" to "Create", "Gốc" to "Root", "Mở bằng" to "Open With", "Tạo tệp" to "Create File", "Mở" to "Open", "Thư mục mới" to "New Folder", "Tệp văn bản mới" to "New Text File", "Tải tệp lên" to "Upload Files", "Chọn" to "Select", "Xong" to "Done", "Biểu tượng" to "Icons", "Danh sách" to "List", "Khôi phục" to "Recover", "Xoá vĩnh viễn" to "Delete Permanently", "Mở bằng…" to "Open With…", "Nén" to "Compress", "Giải nén" to "Uncompress", "Tải về" to "Download", "Đổi tên" to "Rename", "Thông tin" to "Get Info", "Xoá" to "Delete", "quá 200 tệp" to "more than 200 files", "không đủ chỗ trống" to "not enough space")
private fun tr(vi: String) = if (com.wds.storage.Loc.language() == "vi") vi else EN[vi] ?: vi
private val MENU_ICONS = mapOf("Dán" to Icons.Outlined.ContentPaste, "Thư mục mới" to Icons.Outlined.CreateNewFolder, "Tệp văn bản mới" to Icons.Outlined.NoteAdd, "Tải tệp lên" to Icons.Outlined.Upload, "Chọn" to Icons.Outlined.CheckCircle, "Xong" to Icons.Outlined.Check, "Biểu tượng" to Icons.Outlined.GridView, "Danh sách" to Icons.Outlined.List, "Khôi phục" to Icons.Outlined.Restore, "Xoá vĩnh viễn" to Icons.Outlined.DeleteForever, "Mở bằng…" to Icons.Outlined.OpenInNew, "Nén" to Icons.Outlined.FolderZip, "Giải nén" to Icons.Outlined.Unarchive, "Tải về" to Icons.Outlined.Download, "Đổi tên" to Icons.Outlined.Edit, "Thông tin" to Icons.Outlined.Info, "Xoá" to Icons.Outlined.Delete)

@Composable
private fun Badge(m: Modifier) = Icon(Icons.Filled.CheckCircle, null,
    m.size(22.dp).background(Color.White, androidx.compose.foundation.shape.CircleShape), Color(0xFF007AFF))

@Composable
internal fun FilesBrowser(
    vm: FilesViewModel, groups: List<FileGroup>,
    onOpen: (FileRow) -> Unit, onUpload: () -> Unit, onDownload: (FileEntity) -> Unit,
    onInfo: (FileEntity) -> Unit, onDelete: (FileEntity) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val meta = remember { MetaStore.also { it.init(ctx) } }
    meta.version
    val targets by vm.targets.collectAsState()
    var query by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    var clip by remember { mutableStateOf<List<FileEntity>>(emptyList()) }
    var bulk by remember { mutableStateOf(false) }
    var dev by remember { mutableStateOf<String?>(null) }
    var tag by remember { mutableStateOf<String?>(null) }
    var path by remember { mutableStateOf("") }
    var list by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>?>(null) }
    var sort by remember { mutableStateOf("Tên") }
    var renaming by remember { mutableStateOf<FileEntity?>(null) }
    val autoRemote by vm.autoRemote.collectAsState()
    var naming by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var folderRename by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Pair<FileEntity, String>?>(null) }
    val mine = groups.flatMap { g -> g.rows }
    // Chỉ tệp do CHÍNH máy này gửi (bảng files cục bộ). Không nhận danh sách từ máy khác, nên máy kia không thấy,
    // không đổi tên và không xoá được gì ở đây, và ngược lại.
    val every = mine.map { r ->
        val n = meta.get("m:${r.file.fileId}")
        if (n.isEmpty()) r else r.copy(file = r.file.copy(originalName = n))
    }
    val all = every.filter { meta.get("x:${it.file.fileId}").isEmpty() }
    val names = (targets.filter { !it.isLocal }.associate { it.id to it.name } + groups.associate { it.deviceId to it.deviceName })
        .let { m -> every.associate { it.file.storageDeviceId to it.deviceName } + m }
    val inside = dev != null || tag != null
    var fsDevice by rememberSaveable { mutableStateOf<String?>(null) }
    fsDevice?.let { id ->
        FsBrowser(id) { fsDevice = null }
        return
    }

    fun back() {
        selected = null
        if (path.isNotEmpty()) path = path.substringBeforeLast('/', "") else { dev = null; tag = null }
    }
    BackHandler(inside) { back() }
    DisposableEffect(inside) { FilesChrome.hidden = inside; onDispose { FilesChrome.hidden = false } }

    /** Lấy bản rõ của tệp (tải về bộ đệm nếu ở máy khác). */
    suspend fun local(f: FileEntity) = vm.previews.open(f) {}.getOrThrow()
    fun task(label: String, block: suspend () -> Unit) = scope.launch {
        busy = label
        runCatching { block() }.onFailure { vm.message.value = "${tr(label)}: ${it.message}" }
        busy = null
    }
    fun made(name: String) = File(File(ctx.cacheDir, "made/${System.nanoTime()}").apply { mkdirs() }, name)
    fun add(file: File, device: String, folder: String) {
        meta.put("n:$device/${file.name}", folder)
        vm.uploadAll(listOf(Uri.fromFile(file)), device)
    }
    fun openWith(f: FileEntity) = task("Mở bằng") {
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.share", local(f))
        val i = Intent(Intent.ACTION_VIEW).setDataAndType(uri, f.mimeType).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, tr("Mở bằng")))
    }
    fun zip(files: List<FileEntity>) = task("Nén") {
        val first = files.first()
        val out = made(if (files.size == 1) first.originalName.substringBeforeLast('.') + ".zip" else "Luu_tru.zip")
        val sources = files.map { it.originalName to local(it) }
        withContext(Dispatchers.IO) {
            ZipOutputStream(out.outputStream()).use { z ->
                val used = mutableSetOf<String>()
                sources.forEach { (n, src) ->
                    z.putNextEntry(ZipEntry(if (used.add(n)) n else "${used.size}_$n"))
                    src.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
            }
        }
        add(out, first.storageDeviceId, meta.folderOf(first))
        selected = null
    }
    fun unzip(f: FileEntity) = task("Giải nén") {
        val src = local(f)
        val root = listOf(meta.folderOf(f), f.originalName.substringBeforeLast('.')).filter { it.isNotEmpty() }.joinToString("/")
        meta.addFolder(f.storageDeviceId, root)
        val out = withContext(Dispatchers.IO) {
            var total = 0L
            ZipFile(src).use { z ->
                val entries = z.entries().toList().filter { !it.isDirectory }
                require(entries.size <= 200) { tr("quá 200 tệp") }
                entries.mapNotNull { e ->
                    val parts = e.name.split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
                    if (parts.isEmpty()) return@mapNotNull null
                    total += e.size.coerceAtLeast(0)
                    require(total < ctx.cacheDir.usableSpace / 2) { tr("không đủ chỗ trống") }
                    var folder = root
                    parts.dropLast(1).forEach { folder += "/$it"; meta.addFolder(f.storageDeviceId, folder) }
                    val file = made(parts.last())
                    z.getInputStream(e).use { i -> file.outputStream().use { i.copyTo(it) } }
                    file to folder
                }
            }
        }
        out.forEach { (file, folder) -> add(file, f.storageDeviceId, folder) }
    }

    fun isText(f: FileEntity) = f.size < 200_000 &&
        f.originalName.substringAfterLast('.').lowercase() in setOf("txt", "md", "json", "csv", "log", "xml")
    fun edit(f: FileEntity) = task("Mở") {
        val src = local(f)
        editing = f to withContext(Dispatchers.IO) { src.readText() }
    }

    val trash = "Đã xoá gần đây"
    fun ask(title: String, run: () -> Unit) { confirm = title to run }
    fun picked() = every.map { it.file }.filter { it.fileId in selected.orEmpty() }
    fun paste(device: String, folder: String) = task("Dán") {
        val taken = all.filter { it.file.storageDeviceId == device }.map { it.file.originalName }.toMutableSet()
        clip.forEach { f ->
            var name = f.originalName
            var i = 2
            while (!taken.add(name)) {
                val ext = f.originalName.substringAfterLast('.', "")
                name = f.originalName.substringBeforeLast('.') + " " + i++ + if (ext.isEmpty()) "" else ".$ext"
            }
            val src = local(f)
            val copy = made(name)
            withContext(Dispatchers.IO) { src.copyTo(copy, true) }
            add(copy, device, folder)
        }
    }

    val shown = (if (tag == trash) every.filter { meta.get("x:${it.file.fileId}").isNotEmpty() } else all).filter { r ->
        when {
            query.isNotBlank() -> (dev == null || r.file.storageDeviceId == dev) && r.file.originalName.contains(query.trim(), true)
            tag == "Gần đây" || tag == trash -> true
            tag != null -> meta.get("t:${r.file.fileId}") == tag
            else -> r.file.storageDeviceId == dev && meta.folderOf(r.file) == path
        }
    }
        .let { l -> when {
            tag == "Gần đây" -> l.sortedByDescending { it.file.createdAt }.take(30)
            sort == "Ngày" -> l.sortedByDescending { it.file.createdAt }
            sort == "Kích thước" -> l.sortedByDescending { it.file.size }
            else -> l.sortedBy { it.file.originalName.lowercase() }
        } }
    val folders = if (dev == null) emptyList() else meta.folders(dev!!).filter {
        if (query.isBlank()) it.substringBeforeLast('/', "") == path
        else it.substringAfterLast('/').contains(query.trim(), true)
    }.sorted()
    val title = tag?.let { tr(it) } ?: if (path.isNotEmpty()) path.substringAfterLast('/') else dev?.let { names[it] } ?: tr("Duyệt")

    GlassScreen(overlay = {
        GlassTitleBar(title = title, progress = { 1f },
            leading = { if (inside) GlassIconButton(Icons.Filled.ChevronLeft, tr("Quay lại"), onClick = { back() }) },
            trailing = {
                Box {
                    GlassIconButton(Icons.Filled.MoreHoriz, tr("Tuỳ chọn"), onClick = { menu = true })
                    GlassDropdownMenu(menu, { menu = false }) {
                        @Composable fun item(t: String, run: () -> Unit) =
                            DropdownMenuItem(text = { Text(tr(t)) }, leadingIcon = { MENU_ICONS[t]?.let { Icon(it, null) } }, onClick = { menu = false; run() })
                        if (dev != null) {
                            item("Thư mục mới") { naming = "folder" }
                            item("Tệp văn bản mới") { naming = "file" }
                        }
                        item("Tải tệp lên") { onUpload() }
                        if (dev != null && clip.isNotEmpty()) item("Dán") { paste(dev!!, path) }
                        if (inside) item(if (selected == null) "Chọn" else "Xong") { selected = if (selected == null) emptySet() else null }
                        listOf("Tên", "Ngày", "Kích thước").forEach { k ->
                            DropdownMenuItem(text = { Text(tr(k)) },
                                leadingIcon = { Icon(if (sort == k) Icons.Outlined.Check else Icons.Outlined.SwapVert, null) },
                                onClick = { menu = false; sort = k })
                        }
                        item(if (list) "Biểu tượng" else "Danh sách") { list = !list }
                    }
                }
            })
        LiquidBox(
            Modifier.align(Alignment.TopCenter).padding(start = 16.dp, end = 16.dp, top = glassTopInset() + 6.dp).fillMaxWidth().height(48.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, null)
                Box(Modifier.weight(1f).padding(start = 10.dp)) {
                    if (query.isEmpty()) Text(tr("Tìm kiếm"), color = Color.Gray)
                    androidx.compose.foundation.text.BasicTextField(
                        query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = LocalContentColor.current),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(Color(0xFF007AFF)),
                    )
                }
                if (query.isNotEmpty()) Icon(Icons.Filled.Close, tr("Xoá chữ"), Modifier.clickable { query = "" })
            }
        }
        val count = selected?.size ?: 0
        if (count > 0) LiquidBox(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp).fillMaxWidth().height(56.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            val trashed = tag == "Đã xoá gần đây"
            Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("$count " + tr("mục đã chọn"), Modifier.weight(1f).padding(start = 12.dp))
                if (trashed) TextButton({ picked().forEach { meta.put("x:${it.fileId}", "") }; selected = null }) { Text(tr("Khôi phục")) }
                else {
                    IconButton({
                        ask(tr("Xoá") + " $count " + tr("mục") + "?") {
                            picked().forEach { meta.put("x:${it.fileId}", "1") }; selected = null
                        }
                    }) { Icon(Icons.Outlined.Delete, tr("Xoá"), tint = Color(0xFFFF3B30)) }
                    Box {
                        IconButton({ bulk = true }) { Icon(Icons.Filled.MoreHoriz, tr("Tuỳ chọn")) }
                        GlassDropdownMenu(bulk, { bulk = false }) {
                            @Composable fun row(t: String, icon: androidx.compose.ui.graphics.vector.ImageVector, run: () -> Unit) =
                                DropdownMenuItem(text = { Text(t) }, leadingIcon = { Icon(icon, null) }, onClick = { bulk = false; run() })
                            Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                TAGS.forEach { (n, c) ->
                                    Icon(Icons.Filled.Circle, tr(n), Modifier.size(24.dp).clickable {
                                        picked().forEach { meta.put("t:${it.fileId}", n) }; bulk = false; selected = null
                                    }, tint = c)
                                }
                            }
                            row(tr("Bỏ thẻ"), Icons.Outlined.LabelOff) { picked().forEach { meta.put("t:${it.fileId}", "") }; selected = null }
                            val stored = picked().filter { it.status == FileStatus.STORED }
                            if (stored.isNotEmpty()) row(tr("Sao chép") + " (${stored.size})", Icons.Outlined.ContentCopy) { clip = stored; selected = null }
                            dev?.let { d ->
                                if (picked().all { it.storageDeviceId == d }) {
                                    row(tr("Thư mục mới với mục đã chọn"), Icons.Outlined.CreateNewFolder) { naming = "group" }
                                    meta.folders(d).plus("").filter { it != path }.forEach { to ->
                                        row("→ " + to.ifEmpty { tr("Gốc") }, Icons.Outlined.DriveFileMove) {
                                            picked().forEach { meta.put("f:${it.fileId}", to) }; selected = null
                                        }
                                    }
                                }
                            }
                            if (stored.isNotEmpty()) row(tr("Nén") + " (${stored.size})", Icons.Outlined.FolderZip) {
                                ask(tr("Nén") + " ${stored.size} " + tr("mục") + "?") { zip(stored) }
                            }
                        }
                    }
                }
            }
        }
    }) {
        AnimatedContent(dev ?: tag, label = "location",
            transitionSpec = { (if (com.wds.storage.ui.theme.DisplayPrefs.reduceMotion) fadeIn() else slideInHorizontally { it / 4 } + fadeIn()) togetherWith fadeOut() }) { key ->
            LazyVerticalGrid(
                GridCells.Fixed(if (key == null || list) 1 else 3), Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp, glassTopInset() + 68.dp, 16.dp, LocalBottomBarPadding.current + 32.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                fun full(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }
                busy?.let { full { Text("${tr(it)}…") } }
                vm.message.value?.let { full { Text(it, color = MaterialTheme.colorScheme.error) } }
                if (key == null && query.isBlank()) {
                    full { Text(tr("Vị trí"), style = MaterialTheme.typography.titleLarge) }
                    full {
                        GlassCard(Modifier.fillMaxWidth()) {
                            Line(Icons.Outlined.Schedule, tr("Gần đây"), "") { tag = "Gần đây" }
                            Line(Icons.Outlined.Delete, tr(trash), "") { tag = trash }
                            names.forEach { (id, name) ->
                                Line(Icons.Filled.PhoneAndroid, name, "${all.count { it.file.storageDeviceId == id }}") { dev = id; path = "" }
                            }
                        }
                    }
                    full { FsLocations { fsDevice = it } }
                    full { Text(tr("Thẻ"), style = MaterialTheme.typography.titleLarge) }
                    full {
                        GlassCard(Modifier.fillMaxWidth()) {
                            TAGS.forEach { (n, c) -> Line(Icons.Filled.Circle, tr(n), "", c) { tag = n } }
                        }
                    }
                } else {
                    items(folders, key = { "d$it" }) { d ->
                        Entry(list, Icons.Filled.Folder, d.substringAfterLast('/'), tr("Thư mục"), Color(0xFF4FB3F6),
                            onLong = { folderRename = d }) { path = d }
                    }
                    items(shown, key = { it.file.fileId }) { r ->
                        val f = r.file
                        var actions by remember { mutableStateOf(false) }
                        val color = TAGS.firstOrNull { it.first == meta.get("t:${f.fileId}") }?.second
                        val isZip = f.originalName.endsWith(".zip", true)
                        val thumb by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, f.fileId, f.status, autoRemote) {
                            if (f.status == FileStatus.STORED && vm.previews.isMedia(f))
                                value = vm.previews.thumbnail(f, autoRemote)?.asImageBitmap()
                        }
                        Box {
                            val on = selected?.contains(f.fileId) == true
                            Entry(list,
                                if (f.status == "REMOTE") Icons.Outlined.Cloud else if (isZip) Icons.Filled.FolderZip else Icons.Filled.Description,
                                f.originalName, formatBytes(f.size), color ?: Color(0xFF8E8E93),
                                onLong = { actions = true }, thumb = thumb, on = on,
                            ) {
                                val s = selected
                                if (s != null) selected = if (on) s - f.fileId else s + f.fileId else if (tag == trash) actions = true else if (isText(f) && f.status == FileStatus.STORED) edit(f) else onOpen(r)
                            }
                            GlassDropdownMenu(actions, { actions = false }) {
                                @Composable fun item(t: String, run: () -> Unit) =
                                    DropdownMenuItem(text = { Text(tr(t)) }, leadingIcon = { MENU_ICONS[t]?.let { Icon(it, null) } }, onClick = { actions = false; run() })
                                if (tag == trash) {
                                    item("Khôi phục") { meta.put("x:${f.fileId}", "") }
                                    if (f.status != "REMOTE") item("Xoá vĩnh viễn") { onDelete(f) }
                                } else {
                                if (f.status == FileStatus.STORED) {
                                    item("Mở bằng…") { openWith(f) }
                                    item("Nén") { ask(tr("Nén") + " “${f.originalName}”?") { zip(listOf(f)) } }
                                    if (isZip) item("Giải nén") { unzip(f) }
                                    item("Tải về") { onDownload(f) }
                                }
                                item("Đổi tên") { renaming = f }
                                if (f.status != "REMOTE") item("Thông tin") { onInfo(f) }
                                meta.folders(f.storageDeviceId).plus("").filter { it != meta.folderOf(f) }.forEach { d ->
                                    DropdownMenuItem(text = { Text("→ " + d.ifEmpty { tr("Gốc") }) },
                                        leadingIcon = { Icon(Icons.Outlined.DriveFileMove, null) },
                                        onClick = { actions = false; meta.put("f:${f.fileId}", d) })
                                }
                                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    TAGS.forEach { (n, c) ->
                                        Icon(Icons.Filled.Circle, n, Modifier.size(24.dp).clickable {
                                            meta.put("t:${f.fileId}", if (color == c) "" else n); actions = false
                                        }, tint = c)
                                    }
                                }
                                item("Xoá") { ask(tr("Xoá") + " “${f.originalName}”?") { meta.put("x:${f.fileId}", "1") } }
                                }
                            }
                        }
                    }
                    if (folders.isEmpty() && shown.isEmpty()) full {
                        Column(Modifier.fillMaxWidth().padding(top = 180.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            val searching = query.isNotBlank()
                            Text(tr(if (searching) "Không có kết quả" else "Không có mục nào"), style = MaterialTheme.typography.titleLarge,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                            Text(tr(if (searching) "Không tìm thấy gì. Hãy thử từ khoá khác." else "Thư mục này đang trống."),
                                color = Color.Gray, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        }
                    }
                }
            }
        }
    }

    renaming?.let { f ->
        var name by remember { mutableStateOf(f.originalName) }
        GlassAlertDialog(onDismissRequest = { renaming = null }, title = { Text(tr("Đổi tên")) },
            text = { OutlinedTextField(name, { name = it.replace("/", "") }, singleLine = true) },
            confirmButton = {
                TextButton({
                    val n = name.trim()
                    if (n.isNotEmpty() && n != "." && n != "..") {
                        meta.put("m:${f.fileId}", n)
                        if (f.status != "REMOTE") vm.rename(f, n)
                    }
                    renaming = null
                }) { Text(tr("Lưu")) }
            })
    }

    folderRename?.let { old ->
        var name by remember { mutableStateOf(old.substringAfterLast('/')) }
        GlassAlertDialog(onDismissRequest = { folderRename = null }, title = { Text(tr("Đổi tên thư mục")) },
            text = { OutlinedTextField(name, { name = it.replace("/", "") }, singleLine = true) },
            confirmButton = {
                TextButton({
                    val n = name.trim()
                    val d = dev
                    val new = if ('/' in old) old.substringBeforeLast('/') + "/" + n else n
                    if (d != null && n.isNotEmpty() && n != "." && n != ".." && new !in meta.folders(d)) meta.renameFolder(d, old, new, every.map { it.file })
                    folderRename = null
                }) { Text(tr("Lưu")) }
            })
    }

    editing?.let { (f, original) ->
        var body by remember(f.fileId) { mutableStateOf(original) }
        GlassAlertDialog(onDismissRequest = { editing = null }, title = { Text(f.originalName) },
            text = { OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth().height(320.dp)) },
            dismissButton = { TextButton({ editing = null }) { Text(tr("Đóng")) } },
            confirmButton = {
                TextButton({
                    if (body != original && body.isNotEmpty()) task("Lưu") {
                        val file = made(f.originalName).apply { writeText(body) }
                        add(file, f.storageDeviceId, meta.folderOf(f))
                        // Bản cũ vào thùng rác để không mất dữ liệu nếu tải lên lỗi.
                        meta.put("x:${f.fileId}", "1")
                    }
                    editing = null
                }) { Text(tr("Lưu")) }
            })
    }

    confirm?.let { (title, run) ->
        GlassAlertDialog(onDismissRequest = { confirm = null }, title = { Text(title) },
            dismissButton = { TextButton({ confirm = null }) { Text(tr("Huỷ")) } },
            confirmButton = { TextButton({ confirm = null; run() }) { Text(tr("Đồng ý")) } })
    }

    naming?.let { kind ->
        var name by remember { mutableStateOf("") }
        GlassAlertDialog(onDismissRequest = { naming = null },
            title = { Text(tr(if (kind == "file") "Tệp văn bản mới" else "Thư mục mới")) },
            text = { OutlinedTextField(name, { name = it.replace("/", "") }, singleLine = true) },
            confirmButton = {
                TextButton({
                    val d = dev
                    val n = name.trim()
                    if (d != null && n.isNotEmpty() && n != "." && n != "..") {
                        val full = if (path.isEmpty()) n else "$path/$n"
                        if (kind == "folder") meta.addFolder(d, full)
                        else if (kind == "group") {
                            meta.addFolder(d, full)
                            picked().forEach { meta.put("f:${it.fileId}", full) }
                            selected = null
                        }
                        else task("Tạo tệp") {
                            val file = made(if ('.' in n) n else "$n.txt").apply { writeText("\n") }
                            add(file, d, path)
                        }
                    }
                    naming = null
                }) { Text(tr("Tạo")) }
            })
    }
}

@Composable
internal fun Line(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, info: String,
                 tint: Color = Color(0xFF007AFF), onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().iosClickable(onClick = onClick).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = tint)
        Text(name, Modifier.weight(1f).padding(start = 14.dp))
        Text(info)
        Icon(Icons.Filled.ChevronRight, null, tint = Color.Gray)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Entry(list: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, info: String,
                  tint: Color, onLong: () -> Unit = {}, thumb: androidx.compose.ui.graphics.ImageBitmap? = null, on: Boolean = false, onClick: () -> Unit) {
    val m = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLong).padding(8.dp)
    if (list) Row(m, verticalAlignment = Alignment.CenterVertically) {
        Box { Art(icon, tint, thumb, 36); if (on) Badge(Modifier.align(Alignment.BottomEnd)) }
        Column(Modifier.padding(start = 12.dp)) { Text(name); Text(info, style = MaterialTheme.typography.bodySmall) }
    } else Column(m, horizontalAlignment = Alignment.CenterHorizontally) {
        Box { Art(icon, tint, thumb, 72); if (on) Badge(Modifier.align(Alignment.BottomEnd)) }
        Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
        Text(info, style = MaterialTheme.typography.bodySmall, color = Color.Gray)
    }
}

@Composable
private fun Art(icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color,
                thumb: androidx.compose.ui.graphics.ImageBitmap?, size: Int) {
    if (thumb == null) Icon(icon, null, Modifier.size(size.dp), tint)
    else Image(thumb, null, Modifier.size(size.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)),
        contentScale = androidx.compose.ui.layout.ContentScale.Crop)
}
