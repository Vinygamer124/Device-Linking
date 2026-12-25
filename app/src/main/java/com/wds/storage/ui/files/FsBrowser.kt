package com.wds.storage.ui.files

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.wds.storage.Loc
import com.wds.storage.WdsApplication
import com.wds.storage.database.DeviceEntity
import com.wds.storage.fs.*
import com.wds.storage.ui.common.*
import kotlinx.coroutines.*

private val MEDIA = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "bmp", "mp4", "mkv", "webm", "3gp", "mov")

private fun s(vi: String, en: String) = if (Loc.language() == "vi") vi else en

private class Clip(val device: String, val items: List<Pair<String, FsEntry>>, val move: Boolean)
private var clipboard by mutableStateOf<Clip?>(null)
private val thumbs = android.util.LruCache<String, androidx.compose.ui.graphics.ImageBitmap>(150)
/** Danh sách thư mục đã xem: vào lại hiện ngay, sau đó tự làm mới ngầm. */
private val listings = android.util.LruCache<String, List<FsEntry>>(200)
private val thumbGate = kotlinx.coroutines.sync.Semaphore(3)

/** Các dòng "Bộ nhớ trong" trong tab Tệp, kèm công tắc cho phép máy đã ghép xem máy này. */
@Composable
internal fun FsLocations(onOpen: (String) -> Unit) {
    val app = LocalContext.current.applicationContext as WdsApplication
    val devices by app.container.db.deviceDao().observeAll().collectAsState(emptyList<DeviceEntity>())
    val allowed by app.container.settings.fsAllowed.collectAsState()
    val consent = rememberOwnerConsent()
    val access = rememberStorageRequest()
    val ctx = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(s("Bộ nhớ trong", "Internal Storage"), style = MaterialTheme.typography.titleLarge)
        GlassCard(Modifier.fillMaxWidth()) {
            Line(Icons.Filled.Smartphone, s("Máy này", "This phone"), "") { onOpen("") }
            devices.filter { !it.isLocal && it.fingerprint != null }.forEach { d ->
                Line(Icons.Filled.PhoneAndroid, d.name, "") { onOpen(d.id) }
                val fp = d.fingerprint ?: return@forEach
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(s("Cho máy này xem và sửa bộ nhớ của tôi", "Let it view and edit my storage"),
                        Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    Switch(fp in allowed, { on ->
                        if (!on) app.container.settings.setFsAllowed(fp, false)
                        else consent {
                            app.container.settings.setFsAllowed(fp, true)
                            if (!hasStorageAccess(ctx)) access()
                        }
                    })
                }
            }
        }
    }
}

@Composable
private fun rememberStorageRequest(): () -> Unit {
    val ctx = LocalContext.current
    val legacy = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { FsQueue.changes++ }
    return {
        if (Build.VERSION.SDK_INT >= 30) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${ctx.packageName}")))
        } else legacy.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
}

@Composable
internal fun FsBrowser(deviceId: String, onExit: () -> Unit) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as WdsApplication
    var path by remember { mutableStateOf("") }
    var device by remember { mutableStateOf<DeviceEntity?>(null) }
    var fs by remember { mutableStateOf<Fs?>(null) }
    var entries by remember { mutableStateOf<List<FsEntry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    var refresh by remember { mutableStateOf(0) }
    var naming by remember { mutableStateOf<Pair<FsEntry?, String>?>(null) }
    var deleting by remember { mutableStateOf<List<String>?>(null) }
    var query by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Set<String>?>(null) }
    var opening by remember { mutableStateOf<String?>(null) }
    var percent by remember { mutableStateOf(0) }
    var openJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val access = rememberStorageRequest()

    fun back() {
        if (selected != null) { selected = null; return }
        if (query.isNotEmpty()) { query = ""; return }
        if (path.isEmpty()) onExit() else path = path.substringBeforeLast('/', "")
    }
    fun go(to: String) { path = to; query = ""; selected = null }
    fun open(e: FsEntry) {
        val f = fs ?: return
        val full = join(path, e.name)
        openJob?.cancel()
        opening = e.name
        percent = 0
        error = null
        openJob = scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    if (f is LocalFs) f.fileOf(full) else {
                        val dir = java.io.File(app.cacheDir, "fs_open/$deviceId/${full.hashCode()}-${e.time}-${e.size}").apply { mkdirs() }
                        val out = java.io.File(dir, e.name.substringAfterLast('/'))
                        if (out.length() != e.size || !out.exists()) {
                            // Mỗi lần tải dùng tệp tạm riêng; đứt giữa chừng thì tự tải lại.
                            val part = java.io.File.createTempFile("dl-", ".part", dir)
                            try {
                                var attempt = 0
                                while (true) {
                                    try {
                                        f.read(full) { input ->
                                            part.outputStream().use { output ->
                                                val buf = ByteArray(64 * 1024)
                                                var total = 0L
                                                while (true) {
                                                    ensureActive()
                                                    val n = input.read(buf)
                                                    if (n < 0) break
                                                    output.write(buf, 0, n)
                                                    total += n
                                                    percent = (total * 100 / maxOf(1L, e.size)).toInt().coerceAtMost(100)
                                                }
                                            }
                                        }
                                        break
                                    } catch (io: java.io.IOException) {
                                        if (++attempt >= 3) throw io
                                        delay(500)
                                    }
                                }
                                if (!part.renameTo(out)) throw java.io.IOException("write_failed")
                            } finally {
                                part.delete()
                            }
                        }
                        out
                    }
                }
                val type = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "*/*"
                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.share", file)
                val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                ctx.startActivity(Intent.createChooser(view, s("Mở bằng", "Open with")))
            } catch (ex: CancellationException) {
                throw ex
            } catch (ex: Exception) {
                error = fsError(ex)
            }
            opening = null
        }
    }
    BackHandler { back() }
    DisposableEffect(Unit) { FilesChrome.hidden = true; onDispose { FilesChrome.hidden = false } }

    LaunchedEffect(deviceId) {
        FsQueue.kick(app)
        if (deviceId.isEmpty()) fs = LocalFs(app)
        else app.container.db.deviceDao().get(deviceId)?.let { device = it; fs = RemoteFs(app.container.dialer, it) { app.container.db.deviceDao().get(deviceId) } }
    }
    // Đọc lại khi vừa quay về từ màn hình cấp quyền.
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = androidx.lifecycle.LifecycleEventObserver { _, ev -> if (ev == androidx.lifecycle.Lifecycle.Event.ON_RESUME) refresh++ }
        owner.lifecycle.addObserver(o)
        onDispose { owner.lifecycle.removeObserver(o) }
    }
    var shownPath by remember { mutableStateOf("") }
    LaunchedEffect(fs, path, query, refresh, FsQueue.changes) {
        val f = fs ?: return@LaunchedEffect
        val key = "$path\n$query"
        val cacheKey = "$deviceId\n$key"
        if (shownPath != key) { entries = listings.get(cacheKey); shownPath = key }
        if (query.isNotBlank()) delay(500)
        error = null
        try {
            entries = withContext(Dispatchers.IO) { if (query.isBlank()) f.list(path) else f.search(path, query.trim()) }
                .sortedWith(compareBy<FsEntry> { !it.dir }.thenBy { it.name.lowercase() })
                .also { listings.put(cacheKey, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Mất mạng tạm thời thì giữ danh sách cũ; bị thu quyền thì xoá.
            if (e.message == "not_allowed") { listings.evictAll(); entries = null }
            error = fsError(e)
        }
    }

    val title = if (path.isNotEmpty()) path.substringAfterLast('/')
        else device?.name ?: s("Máy này", "This phone")
    GlassScreen(overlay = {
        GlassTitleBar(title = title, progress = { 1f },
            leading = { GlassIconButton(Icons.Filled.ChevronLeft, s("Quay lại", "Back"), onClick = { back() }) },
            trailing = {
                Box {
                    GlassIconButton(Icons.Filled.MoreHoriz, s("Tuỳ chọn", "Options"), onClick = { menu = true })
                    GlassDropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(s("Thư mục mới", "New Folder")) }, onClick = { menu = false; naming = null to "" })
                        DropdownMenuItem(text = { Text(s("Làm mới", "Refresh")) }, onClick = { menu = false; refresh++ })
                        DropdownMenuItem(text = { Text(if (selected == null) s("Chọn", "Select") else s("Xong", "Done")) },
                            onClick = { menu = false; selected = if (selected == null) emptySet() else null })
                        if (selected != null) DropdownMenuItem(text = { Text(s("Chọn tất cả", "Select All")) },
                            onClick = { menu = false; selected = entries.orEmpty().map { it.name }.toSet() })
                        val c = clipboard
                        if (c != null && error == null) DropdownMenuItem(
                            text = { Text(s("Dán ", "Paste ") + c.items.size + s(" mục", " items")) },
                            onClick = {
                                menu = false
                                FsQueue.add(app, c.items.map { (from, e) -> FsJob(c.device, from, e.dir, e.size, deviceId, path, c.move) })
                                if (c.move) clipboard = null
                            })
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
                    if (query.isEmpty()) Text(s("Tìm kiếm", "Search"), color = Color.Gray)
                    androidx.compose.foundation.text.BasicTextField(
                        query, { query = it; selected = null }, Modifier.fillMaxWidth(), singleLine = true,
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = LocalContentColor.current),
                        cursorBrush = androidx.compose.ui.graphics.SolidColor(Color(0xFF007AFF)),
                    )
                }
                if (query.isNotEmpty()) Icon(Icons.Filled.Close, s("Xoá chữ", "Clear"), Modifier.clickable { query = "" })
            }
        }
        val picked = entries.orEmpty().filter { selected?.contains(it.name) == true }
        fun take(move: Boolean) {
            clipboard = Clip(deviceId, picked.map { join(path, it.name) to it }, move)
            selected = null
        }
        if (picked.isNotEmpty()) LiquidBox(
            Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp).fillMaxWidth().height(56.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${picked.size}", Modifier.weight(1f))
                TextButton({ take(false) }) { Text(s("Sao chép", "Copy")) }
                TextButton({ take(true) }) { Text(s("Di chuyển", "Move")) }
                TextButton({ deleting = picked.map { join(path, it.name) } }) { Text(s("Xoá", "Delete"), color = Color(0xFFFF3B30)) }
            }
        }
    }) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp, glassTopInset() + 68.dp, 16.dp, LocalBottomBarPadding.current + 32.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            opening?.let { name ->
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(s("Đang mở ", "Opening ") + name + " · $percent%", Modifier.weight(1f))
                        TextButton({ openJob?.cancel(); opening = null }) { Text(s("Huỷ", "Cancel")) }
                    }
                }
            }
            if (FsQueue.status != null || FsQueue.pending > 0) item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text((FsQueue.status ?: s("Đang chờ", "Waiting")) + " (${FsQueue.pending})", Modifier.weight(1f))
                    if (FsQueue.pending > 0) TextButton({ FsQueue.kick(app) }) { Text(s("Tiếp tục", "Resume")) }
                    TextButton({ FsQueue.cancel(app) }) { Text(s("Huỷ", "Cancel")) }
                }
            }
            error?.let { msg ->
                item {
                    Text(msg, color = MaterialTheme.colorScheme.error)
                    if (deviceId.isEmpty() && !hasStorageAccess(ctx)) TextButton({ access() }) { Text(s("Cấp quyền", "Grant access")) }
                }
            }
            if (entries == null && error == null) item { FsPlaceholder(s("Đang tải…", "Loading…"), "") }
            if (entries?.isEmpty() == true) item {
                if (query.isBlank()) FsPlaceholder(s("Không có mục nào", "No Items"), s("Thư mục này đang trống.", "This folder is empty."))
                else FsPlaceholder(s("Không có kết quả", "No Results"), s("Không tìm thấy gì. Hãy thử từ khoá khác.", "There were no results. Try a new search."))
            }
            items(entries.orEmpty(), key = { it.name }) { e ->
                var actions by remember { mutableStateOf(false) }
                val full = join(path, e.name)
                val thumbKey = "$deviceId:$full:${e.time}:${e.size}"
                val thumb by produceState(thumbs.get(thumbKey), thumbKey, fs) {
                    val f = fs
                    val ext = e.name.substringAfterLast('.').lowercase()
                    if (value == null && f != null && !e.dir && ext in MEDIA) value = withContext(Dispatchers.IO) {
                        thumbGate.acquire()
                        try {
                            f.thumb(full)?.let { android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size) }
                                ?.asImageBitmap()?.also { thumbs.put(thumbKey, it) }
                        } catch (ex: CancellationException) {
                            throw ex
                        } catch (ex: Exception) {
                            null
                        } finally {
                            thumbGate.release()
                        }
                    }
                }
                Box {
                    val on = selected?.contains(e.name) == true
                    val kind = if (e.dir) s("Thư mục", "Folder") else formatBytes(e.size)
                    val parent = e.name.substringBeforeLast('/', "")
                    Entry(true, if (e.dir) Icons.Filled.Folder else Icons.Filled.Description,
                        e.name.substringAfterLast('/'), if (parent.isEmpty()) kind else "$kind · $parent",
                        if (e.dir) Color(0xFF4FB3F6) else Color(0xFF8E8E93),
                        onLong = { actions = true }, thumb = thumb, on = on,
                    ) {
                        val sel = selected
                        if (sel != null) selected = if (on) sel - e.name else sel + e.name
                        else if (e.dir) go(full) else open(e)
                    }
                    GlassDropdownMenu(actions, { actions = false }) {
                        @Composable fun item(t: String, run: () -> Unit) =
                            DropdownMenuItem(text = { Text(t) }, onClick = { actions = false; run() })
                        item(s("Chọn", "Select")) { selected = (selected ?: emptySet()) + e.name }
                        item(s("Sao chép", "Copy")) { clipboard = Clip(deviceId, listOf(full to e), false) }
                        item(s("Di chuyển", "Move")) { clipboard = Clip(deviceId, listOf(full to e), true) }
                        item(s("Đổi tên", "Rename")) { naming = e to e.name.substringAfterLast('/') }
                        item(s("Xoá", "Delete")) { deleting = listOf(full) }
                    }
                }
            }
        }
    }

    naming?.let { (old, start) ->
        var name by remember { mutableStateOf(start) }
        GlassAlertDialog(onDismissRequest = { naming = null },
            title = { Text(if (old == null) s("Thư mục mới", "New Folder") else s("Đổi tên", "Rename")) },
            text = { OutlinedTextField(name, { name = it.replace("/", "") }, singleLine = true) },
            confirmButton = {
                TextButton({
                    val f = fs
                    val n = name.trim()
                    val dir = path
                    if (f != null && n.isNotEmpty() && n != "." && n != ".." && n != old?.name?.substringAfterLast('/')) scope.launch(Dispatchers.IO) {
                        try {
                            if (old == null) f.mkdir(join(dir, n)) else {
                                val from = join(dir, old.name)
                                f.rename(from, join(from.substringBeforeLast('/', ""), n))
                            }
                            FsQueue.changes++
                        } catch (e: Exception) { FsQueue.status = fsError(e) }
                    }
                    naming = null
                }) { Text("OK") }
            })
    }

    deleting?.let { paths ->
        GlassAlertDialog(onDismissRequest = { deleting = null },
            title = { Text(s("Xoá vĩnh viễn ", "Permanently delete ") + paths.size + s(" mục?", " items?")) },
            dismissButton = { TextButton({ deleting = null }) { Text(s("Huỷ", "Cancel")) } },
            confirmButton = {
                TextButton({
                    val f = fs
                    if (f != null) scope.launch(Dispatchers.IO) {
                        try { paths.forEach { f.delete(it) } } catch (e: Exception) { FsQueue.status = fsError(e) }
                        FsQueue.changes++
                    }
                    selected = null
                    deleting = null
                }) { Text(s("Xoá", "Delete")) }
            })
    }
}

@Composable
private fun FsPlaceholder(title: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(top = 180.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        if (detail.isNotEmpty()) Text(detail, color = Color.Gray, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    }
}
