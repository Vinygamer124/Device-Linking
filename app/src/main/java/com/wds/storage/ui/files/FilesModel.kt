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

    fun rename(file: FileEntity, name: String) = viewModelScope.launch {
        c.fileDao.upsert(file.copy(originalName = name))
    }

    fun delete(fileId: String) = viewModelScope.launch {
        val r = c.transferEngine.deleteFile(fileId)
        message.value = r.exceptionOrNull()?.message
        if (r.isSuccess) {
            c.previews.evict(fileId)
        }
    }

    private fun escapeLike(s: String) =
        s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
}

/** Chọn nơi lưu tệp tải về, đặt sẵn tên và loại tệp gốc. Input: (tên, mime). */
internal class CreateDocWithMime : ActivityResultContract<Pair<String, String>, Uri?>() {
    override fun createIntent(context: Context, input: Pair<String, String>): Intent =
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(input.second)
            .putExtra(Intent.EXTRA_TITLE, input.first)

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? =
        if (resultCode == Activity.RESULT_OK) intent?.data else null
}
