package com.wds.storage.ui.files

import android.content.*
import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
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

/** Thư mục và thẻ chỉ là nhãn lưu trên máy này, không đổi dữ liệu trên thiết bị lưu tệp. */
private class Meta(ctx: Context) {
    private val p = ctx.getSharedPreferences("files_meta", 0)
    var version by mutableIntStateOf(0)
    fun get(k: String) = p.getString(k, "").orEmpty()
    fun put(k: String, v: String) { p.edit().putString(k, v).apply(); version++ }
    fun folders(dev: String) = p.getStringSet("d:$dev", emptySet()).orEmpty()
    fun addFolder(dev: String, path: String) { p.edit().putStringSet("d:$dev", folders(dev) + path).apply(); version++ }
    fun renameFolder(dev: String, old: String, new: String) {
        fun move(v: String) = if (v == old || v.startsWith("$old/")) new + v.removePrefix(old) else v
        val e = p.edit().putStringSet("d:$dev", folders(dev).map { move(it) }.toSet())
        p.all.forEach { (k, v) -> if ((k.startsWith("f:") || k.startsWith("n:$dev/")) && v is String) e.putString(k, move(v)) }
        e.apply(); version++
    }
    fun folderOf(f: FileEntity) = p.getString("f:${f.fileId}", null) ?: get("n:${f.storageDeviceId}/${f.originalName}")
}

@Composable
internal fun FilesBrowser(
    vm: FilesViewModel, groups: List<FileGroup>,
    onOpen: (FileRow) -> Unit, onUpload: () -> Unit, onDownload: (FileEntity) -> Unit,
    onInfo: (FileEntity) -> Unit, onDelete: (FileEntity) -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val meta = remember { Meta(ctx) }
    meta.version
    val targets by vm.targets.collectAsState()
    val query by vm.query.collectAsState()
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
    val every = groups.flatMap { it.rows }
    val all = every.filter { meta.get("x:${it.file.fileId}").isEmpty() }
    val names = (targets.associate { it.id to it.name } + groups.associate { it.deviceId to it.deviceName })
    val inside = dev != null || tag != null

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
        runCatching { block() }.onFailure { vm.message.value = "$label lỗi: ${it.message}" }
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
        ctx.startActivity(Intent.createChooser(i, "Mở bằng"))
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
                require(entries.size <= 200) { "quá 200 tệp" }
                entries.mapNotNull { e ->
                    val parts = e.name.split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
                    if (parts.isEmpty()) return@mapNotNull null
                    total += e.size.coerceAtLeast(0)
                    require(total < ctx.cacheDir.usableSpace / 2) { "không đủ chỗ trống" }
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

    var shot by rememberSaveable { mutableStateOf("") }
    var scanTo by rememberSaveable { mutableStateOf("") }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) task("Quét") {
            val pdf = made("Quet_${System.currentTimeMillis()}.pdf")
            withContext(Dispatchers.IO) {
                val bmp = vm.previews.decodeForScreen(File(shot)) ?: error("không đọc được ảnh")
                val doc = android.graphics.pdf.PdfDocument()
                val page = doc.startPage(android.graphics.pdf.PdfDocument.PageInfo.Builder(bmp.width, bmp.height, 1).create())
                page.canvas.drawBitmap(bmp, 0f, 0f, null)
                doc.finishPage(page)
                pdf.outputStream().use { doc.writeTo(it) }
                doc.close()
                File(shot).delete()
            }
            add(pdf, scanTo.substringBefore('|'), scanTo.substringAfter('|'))
        }
    }
    fun capture() {
        val file = File(ctx.cacheDir, "preview/scan.jpg").apply { parentFile?.mkdirs() }
        shot = file.path
        runCatching { camera.launch(FileProvider.getUriForFile(ctx, "${ctx.packageName}.share", file)) }
            .onFailure { vm.message.value = "Không mở được máy ảnh: ${it.message}" }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) capture() }
    fun scan(device: String) {
        scanTo = "$device|$path"
        val declared = ctx.packageManager.getPackageInfo(ctx.packageName, android.content.pm.PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.contains(android.Manifest.permission.CAMERA) == true
        if (declared && ctx.checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            permission.launch(android.Manifest.permission.CAMERA) else capture()
    }
    fun isText(f: FileEntity) = f.size < 200_000 &&
        f.originalName.substringAfterLast('.').lowercase() in setOf("txt", "md", "json", "csv", "log", "xml")
    fun edit(f: FileEntity) = task("Mở") {
        val src = local(f)
        editing = f to withContext(Dispatchers.IO) { src.readText() }
    }

    val trash = "Đã xoá gần đây"
    val shown = (if (tag == trash) every.filter { meta.get("x:${it.file.fileId}").isNotEmpty() } else all).filter { r ->
        when {
            query.isNotBlank() -> dev == null || r.file.storageDeviceId == dev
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
    val folders = if (dev == null || query.isNotBlank()) emptyList() else meta.folders(dev!!)
        .filter { it.substringBeforeLast('/', "") == path }.sorted()
    val title = tag ?: if (path.isNotEmpty()) path.substringAfterLast('/') else dev?.let { names[it] } ?: "Duyệt"

    GlassScreen(overlay = {
        GlassTitleBar(title = title, progress = { 1f },
            leading = { if (inside) GlassIconButton(Icons.Filled.ChevronLeft, "Quay lại", onClick = { back() }) },
            trailing = {
                Box {
                    GlassIconButton(Icons.Filled.MoreHoriz, "Tuỳ chọn", onClick = { menu = true })
                    GlassDropdownMenu(menu, { menu = false }) {
                        @Composable fun item(t: String, run: () -> Unit) =
                            DropdownMenuItem(text = { Text(t) }, onClick = { menu = false; run() })
                        if (dev != null) {
                            item("Thư mục mới") { naming = "folder" }
                            item("Tệp văn bản mới") { naming = "file" }
                            item("Quét tài liệu") { scan(dev!!) }
                        }
                        item("Tải tệp lên") { onUpload() }
                        if (inside) item(if (selected == null) "Chọn" else "Xong") { selected = if (selected == null) emptySet() else null }
                        listOf("Tên", "Ngày", "Kích thước").forEach { k ->
                            item((if (sort == k) "✓ " else "") + "Xếp theo " + k.lowercase()) { sort = k }
                        }
                        item(if (list) "Biểu tượng" else "Danh sách") { list = !list }
                    }
                }
            })
        LiquidBox(
            Modifier.align(Alignment.BottomCenter).padding(horizontal = 20.dp)
                .padding(bottom = if (inside) 16.dp else LocalBottomBarPadding.current + 12.dp)
                .then(if (inside) Modifier.navigationBarsPadding() else Modifier).imePadding()
                .fillMaxWidth().height(52.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(Modifier.padding(horizontal = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, null)
                Box(Modifier.weight(1f).padding(start = 10.dp)) {
                    if (query.isEmpty()) Text("Tìm kiếm", color = Color.Gray)
                    androidx.compose.foundation.text.BasicTextField(
                        query, { vm.query.value = it }, Modifier.fillMaxWidth(), singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = LocalContentColor.current),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(Color(0xFF007AFF)),
                    )
                }
                if (query.isNotEmpty()) Icon(Icons.Filled.Close, "Xoá chữ", Modifier.clickable { vm.query.value = "" })
            }
        }
    }) {
        AnimatedContent(dev ?: tag, label = "location",
            transitionSpec = { (slideInHorizontally { it / 4 } + fadeIn()) togetherWith fadeOut() }) { key ->
            LazyVerticalGrid(
                GridCells.Fixed(if (key == null || list) 1 else 3), Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp, glassTopInset() + 8.dp, 16.dp, LocalBottomBarPadding.current + 90.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                fun full(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }
                busy?.let { full { Text("$it…") } }
                vm.message.value?.let { full { Text(it, color = MaterialTheme.colorScheme.error) } }
                if (key == null && query.isBlank()) {
                    full { Text("Vị trí", style = MaterialTheme.typography.titleLarge) }
                    full {
                        GlassCard(Modifier.fillMaxWidth()) {
                            Line(Icons.Filled.Schedule, "Gần đây", "") { tag = "Gần đây" }
                            Line(Icons.Filled.Delete, trash, "") { tag = trash }
                            names.forEach { (id, name) ->
                                Line(Icons.Filled.PhoneAndroid, name, "${all.count { it.file.storageDeviceId == id }}") { dev = id; path = "" }
                            }
                        }
                    }
                    full { Text("Thẻ", style = MaterialTheme.typography.titleLarge) }
                    full {
                        GlassCard(Modifier.fillMaxWidth()) {
                            TAGS.forEach { (n, c) -> Line(Icons.Filled.Circle, n, "", c) { tag = n } }
                        }
                    }
                } else {
                    items(folders, key = { "d$it" }) { d ->
                        Entry(list, Icons.Filled.Folder, d.substringAfterLast('/'), "Thư mục", Color(0xFF4FB3F6),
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
                                if (on) Icons.Filled.CheckCircle else if (isZip) Icons.Filled.FolderZip else Icons.Filled.Description,
                                f.originalName, formatBytes(f.size), color ?: Color(0xFF8E8E93),
                                onLong = { actions = true }, thumb = if (on) null else thumb,
                            ) {
                                val s = selected
                                if (s != null) selected = if (on) s - f.fileId else s + f.fileId else if (tag == trash) actions = true else if (isText(f) && f.status == FileStatus.STORED) edit(f) else onOpen(r)
                            }
                            GlassDropdownMenu(actions, { actions = false }) {
                                @Composable fun item(t: String, run: () -> Unit) =
                                    DropdownMenuItem(text = { Text(t) }, onClick = { actions = false; run() })
                                if (tag == trash) {
                                    item("Khôi phục") { meta.put("x:${f.fileId}", "") }
                                    item("Xoá vĩnh viễn") { onDelete(f) }
                                } else {
                                if (f.status == FileStatus.STORED) {
                                    item("Mở bằng…") { openWith(f) }
                                    item("Nén") { zip(listOf(f)) }
                                    if (isZip) item("Giải nén") { unzip(f) }
                                    item("Tải về") { onDownload(f) }
                                }
                                item("Đổi tên") { renaming = f }
                                item("Thông tin") { onInfo(f) }
                                meta.folders(f.storageDeviceId).plus("").filter { it != meta.folderOf(f) }.forEach { d ->
                                    item("Chuyển vào: ${d.ifEmpty { "Gốc" }}") { meta.put("f:${f.fileId}", d) }
                                }
                                Row(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    TAGS.forEach { (n, c) ->
                                        Icon(Icons.Filled.Circle, n, Modifier.size(24.dp).clickable {
                                            meta.put("t:${f.fileId}", if (color == c) "" else n); actions = false
                                        }, tint = c)
                                    }
                                }
                                item("Xoá") { meta.put("x:${f.fileId}", "1") }
                                }
                            }
                        }
                    }
                    if (folders.isEmpty() && shown.isEmpty()) full { Text("Không có mục nào") }
                    selected?.takeIf { it.isNotEmpty() }?.let { s ->
                        full { Button({ zip(all.map { it.file }.filter { it.fileId in s }) }) { Text("Nén ${s.size} mục") } }
                    }
                }
            }
        }
    }

    renaming?.let { f ->
        var name by remember { mutableStateOf(f.originalName) }
        GlassAlertDialog(onDismissRequest = { renaming = null }, title = { Text("Đổi tên") },
            text = { OutlinedTextField(name, { name = it.replace("/", "") }, singleLine = true) },
            confirmButton = {
                TextButton({
                    val n = name.trim()
                    if (n.isNotEmpty() && n != "." && n != "..") vm.rename(f, n)
                    renaming = null
                }) { Text("Lưu") }
            })
    }

    folderRename?.let { old ->
        var name by remember { mutableStateOf(old.substringAfterLast('/')) }
        GlassAlertDialog(onDismissRequest = { folderRename = null }, title = { Text("Đổi tên thư mục") },
            text = { OutlinedTextField(name, { name = it.replace("/", "") }, singleLine = true) },
            confirmButton = {
                TextButton({
                    val n = name.trim()
                    val d = dev
                    val new = if ('/' in old) old.substringBeforeLast('/') + "/" + n else n
                    if (d != null && n.isNotEmpty() && n != "." && n != ".." && new !in meta.folders(d)) meta.renameFolder(d, old, new)
                    folderRename = null
                }) { Text("Lưu") }
            })
    }

    editing?.let { (f, original) ->
        var body by remember(f.fileId) { mutableStateOf(original) }
        GlassAlertDialog(onDismissRequest = { editing = null }, title = { Text(f.originalName) },
            text = { OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth().height(320.dp)) },
            dismissButton = { TextButton({ editing = null }) { Text("Đóng") } },
            confirmButton = {
                TextButton({
                    if (body != original && body.isNotEmpty()) task("Lưu") {
                        val file = made(f.originalName).apply { writeText(body) }
                        add(file, f.storageDeviceId, meta.folderOf(f))
                        // Bản cũ vào thùng rác để không mất dữ liệu nếu tải lên lỗi.
                        meta.put("x:${f.fileId}", "1")
                    }
                    editing = null
                }) { Text("Lưu") }
            })
    }

    naming?.let { kind ->
        var name by remember { mutableStateOf("") }
        GlassAlertDialog(onDismissRequest = { naming = null },
            title = { Text(if (kind == "folder") "Thư mục mới" else "Tệp văn bản mới") },
            text = { OutlinedTextField(name, { name = it.replace("/", "") }, singleLine = true) },
            confirmButton = {
                TextButton({
                    val d = dev
                    val n = name.trim()
                    if (d != null && n.isNotEmpty() && n != "." && n != "..") {
                        if (kind == "folder") meta.addFolder(d, if (path.isEmpty()) n else "$path/$n")
                        else task("Tạo tệp") {
                            val file = made(if ('.' in n) n else "$n.txt").apply { writeText("\n") }
                            add(file, d, path)
                        }
                    }
                    naming = null
                }) { Text("Tạo") }
            })
    }
}

@Composable
private fun Line(icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, info: String,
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
private fun Entry(list: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, name: String, info: String,
                  tint: Color, onLong: () -> Unit = {}, thumb: androidx.compose.ui.graphics.ImageBitmap? = null, onClick: () -> Unit) {
    val m = Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLong).padding(8.dp)
    if (list) Row(m, verticalAlignment = Alignment.CenterVertically) {
        Art(icon, tint, thumb, 36)
        Column(Modifier.padding(start = 12.dp)) { Text(name); Text(info, style = MaterialTheme.typography.bodySmall) }
    } else Column(m, horizontalAlignment = Alignment.CenterHorizontally) {
        Art(icon, tint, thumb, 72)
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
