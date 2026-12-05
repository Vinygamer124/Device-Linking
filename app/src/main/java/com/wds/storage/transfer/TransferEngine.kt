package com.wds.storage.transfer

import android.content.ContentResolver
import android.net.Uri
import android.os.SystemClock
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import com.wds.storage.database.DeviceDao
import com.wds.storage.database.FileDao
import com.wds.storage.database.FileEntity
import com.wds.storage.database.FileStatus
import com.wds.storage.database.TransferDao
import com.wds.storage.database.TransferDirection
import com.wds.storage.database.TransferEntity
import com.wds.storage.database.TransferState
import com.wds.storage.database.ReplicaDao
import com.wds.storage.database.ReplicaEntity
import com.wds.storage.database.ReplicaState
import com.wds.storage.device.DeviceRepository
import com.wds.storage.device.SettingsStore
import com.wds.storage.network.Frames
import com.wds.storage.network.NetworkMonitor
import com.wds.storage.storage.FilePlainSink
import com.wds.storage.rendezvous.PeerDialer
import com.wds.storage.security.Crypto
import com.wds.storage.security.TlsIdentity
import com.wds.storage.storage.CodecFactory
import com.wds.storage.storage.BlobException
import com.wds.storage.storage.BlobStat
import com.wds.storage.storage.BlobStore
import com.wds.storage.storage.HashingPlainSink
import com.wds.storage.storage.HashingPlainSource
import com.wds.storage.storage.PlainSource
import com.wds.storage.storage.UriPlain
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.EOFException
import java.io.IOException
import java.net.SocketException
import java.io.InputStream
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLHandshakeException

/**
 * Hàng đợi truyền file. Mỗi lần chạy:
 *  - luôn bắt đầu bằng stat/offset thực tế của phía lưu trữ nên resume đúng sau khi mất mạng hoặc app bị kill;
 *  - stream theo khung 128 KiB, không bao giờ giữ cả file trong RAM;
 *  - băm SHA-256 ngay trong lúc stream (container ở máy lưu trữ, plaintext ở chủ sở hữu);
 *  - tự thử lại tối đa 3 lần khi lỗi mạng.
 */
class TransferEngine(
    private val scope: CoroutineScope,
    private val resolver: ContentResolver,
    private val fileDao: FileDao,
    private val transferDao: TransferDao,
    private val deviceDao: DeviceDao,
    private val replicaDao: ReplicaDao,
    private val repo: DeviceRepository,
    private val dialer: PeerDialer,
    private val blobs: BlobStore,
    private val codecs: CodecFactory,
    private val identity: TlsIdentity,
    private val settings: SettingsStore,
    private val network: NetworkMonitor,
) {
    private val jobs = ConcurrentHashMap<String, Job>()
    private val previewLocks = ConcurrentHashMap<String, Mutex>()
    private val permits = Semaphore(MAX_PARALLEL)

    // ------------------------------------------------------------------ API

    suspend fun enqueueUpload(uri: Uri, deviceId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val src = UriPlain(resolver, uri)
            val size = src.length()
            if (size <= 0) throw IOException("Tệp rỗng hoặc không xác định được kích thước")
            val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
            } ?: "tep"
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            val target = deviceDao.get(deviceId) ?: throw IOException("Không tìm thấy thiết bị đích")

            val fileId = UUID.randomUUID().toString()
            val codec = codecs.forNewFile(fileId, size) // AES-256-GCM, DEK mới cho mỗi tệp
            val blobSize = codec.containerSize(size)
            if (!target.isLocal) {
                target.freeBytes?.let { if (blobSize > it) throw IOException("Thiết bị đích không đủ dung lượng") }
            }
            val now = System.currentTimeMillis()
            val file = FileEntity(
                fileId = fileId, originalName = name, size = size, mimeType = mime,
                sha256 = null, createdAt = now, storageDeviceId = deviceId, status = FileStatus.PENDING,
                encryptionInfo = codec.infoJson(), blobId = UUID.randomUUID().toString(),
                blobSize = blobSize, blobSha256 = null,
            )
            fileDao.upsert(file)
            replicaDao.upsert(ReplicaEntity(fileId, deviceId, ReplicaState.PENDING, now))
            val t = TransferEntity(
                id = UUID.randomUUID().toString(), fileId = file.fileId, displayName = name,
                direction = TransferDirection.UPLOAD, state = TransferState.QUEUED,
                totalBytes = blobSize, transferredBytes = 0, speedBps = 0, createdAt = now, updatedAt = now,
                deviceId = deviceId, uri = uri.toString(),
            )
            transferDao.upsert(t)
            launchTransfer(t.id)
        }
    }

    suspend fun enqueueDownload(fileId: String, dest: Uri): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val file = fileDao.get(fileId) ?: throw IOException("Không tìm thấy tệp")
            if (file.status != FileStatus.STORED) throw IOException("Tệp chưa tải lên xong")
            val now = System.currentTimeMillis()
            val t = TransferEntity(
                id = UUID.randomUUID().toString(), fileId = fileId, displayName = file.originalName,
                direction = TransferDirection.DOWNLOAD, state = TransferState.QUEUED,
                totalBytes = file.blobSize, transferredBytes = 0, speedBps = 0, createdAt = now, updatedAt = now,
                deviceId = pickReplica(file, null), uri = dest.toString(),
            )
            transferDao.upsert(t)
            launchTransfer(t.id)
        }
    }

    suspend fun pause(id: String) {
        val t = transferDao.get(id) ?: return
        if (t.state in TransferState.terminal) return
        transferDao.setState(id, TransferState.PAUSED, now()) // đặt trạng thái trước rồi mới hủy job
        jobs[id]?.cancel()
    }

    /** Tiếp tục từ chỗ dừng; cũng dùng để thử lại giao dịch FAILED. */
    suspend fun resume(id: String) {
        val t = transferDao.get(id) ?: return
        if (t.state != TransferState.PAUSED && t.state != TransferState.FAILED && t.state != TransferState.WAITING) return
        transferDao.setState(id, TransferState.QUEUED, now())
        launchTransfer(id)
    }

    suspend fun cancel(id: String) {
        val t = transferDao.get(id) ?: return
        // FAILED vẫn cho hủy để dọn upload dở; COMPLETED/CANCELED thì không còn gì để hủy.
        if (t.state == TransferState.COMPLETED || t.state == TransferState.CANCELED) return
        transferDao.setState(id, TransferState.CANCELED, now())
        jobs[id]?.let { it.cancel(); it.join() }
        val file = fileDao.get(t.fileId)
        when (t.direction) {
            TransferDirection.UPLOAD -> {
                // Dọn blob dở trên máy đích (nếu không tới được, blob dở sẽ tự bị dọn sau 24 giờ).
                runCatching { withEndpoint(t.deviceId) { it.delete(file?.blobId ?: "") } }
                replicaDao.deleteForFile(t.fileId)
                fileDao.delete(t.fileId)
                runCatching { afterChange(t.deviceId) }
            }
            TransferDirection.COPY, TransferDirection.MOVE -> {
                // Chỉ dọn bản sao ĐÍCH đang dở; bản nguồn và các bản đã lưu giữ nguyên.
                val dst = replicaDao.forFile(t.fileId).firstOrNull { it.deviceId == t.targetDeviceId }
                if (file != null && dst != null && dst.state != ReplicaState.STORED) {
                    runCatching { withEndpoint(t.targetDeviceId) { it.delete(file.blobId) } }
                    replicaDao.delete(t.fileId, t.targetDeviceId)
                    runCatching { afterChange(t.targetDeviceId) }
                }
            }
        }
    }

    suspend fun clearFinished() = transferDao.clearFinished()

    /** Xóa file: xóa blob trên MỌI máy đang giữ bản sao rồi mới xóa metadata, để không mồ côi dữ liệu. */
    suspend fun deleteFile(fileId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val f = fileDao.get(fileId) ?: return@runCatching
            for (tid in transferDao.idsForFile(fileId)) {
                transferDao.setState(tid, TransferState.CANCELED, now())
                jobs[tid]?.cancel()
            }
            val failed = mutableListOf<String>()
            for (r in replicaDao.forFile(fileId)) {
                try {
                    withEndpoint(r.deviceId) { it.delete(f.blobId) }
                    replicaDao.delete(fileId, r.deviceId)
                    afterChange(r.deviceId)
                } catch (e: IOException) {
                    failed += deviceName(r.deviceId)
                }
            }
            if (failed.isNotEmpty()) {
                throw IOException(
                    "Chưa xóa được bản sao trên: ${failed.joinToString()}. Hãy bật các thiết bị đó và thử lại " +
                        "(các bản đã xóa được thì không còn)."
                )
            }
            transferDao.deleteForFile(fileId)
            fileDao.delete(fileId)
        }
    }

    /**
     * Tạo giao dịch sao chép (move = false) hoặc di chuyển (move = true) bản sao của file sang targetDeviceId.
     * Nguồn mặc định là bản sao ưu tiên (chính, đang online). Chủ sở hữu chỉ điều phối: nếu cả nguồn lẫn đích
     * đều là máy khác thì hai máy lưu trữ tự chuyển blob cho nhau, dữ liệu không đi qua máy này.
     */
    suspend fun enqueueReplicate(
        fileId: String, targetDeviceId: String, move: Boolean, sourceDeviceId: String? = null,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val file = fileDao.get(fileId) ?: throw IOException("Không tìm thấy tệp")
            if (file.status != FileStatus.STORED) throw IOException("Tệp chưa tải lên xong")
            val replicas = replicaDao.forFile(fileId)
            val source = sourceDeviceId ?: pickReplica(file, null)
            if (replicas.none { it.deviceId == source && it.state == ReplicaState.STORED }) {
                throw IOException("Thiết bị nguồn không có bản sao hợp lệ của tệp")
            }
            if (source == targetDeviceId) throw IOException("Nguồn và đích là cùng một thiết bị")
            if (replicas.any { it.deviceId == targetDeviceId && it.state == ReplicaState.STORED }) {
                throw IOException("Thiết bị đích đã có bản sao của tệp này")
            }
            val busy = transferDao.idsForFile(fileId).mapNotNull { transferDao.get(it) }.any {
                (it.direction == TransferDirection.COPY || it.direction == TransferDirection.MOVE) &&
                    it.state !in TransferState.terminal
            }
            if (busy) throw IOException("Tệp đang được sao chép/di chuyển, hãy chờ xong")
            val target = deviceDao.get(targetDeviceId) ?: throw IOException("Không tìm thấy thiết bị đích")
            if (!target.isLocal) {
                target.freeBytes?.let { if (file.blobSize > it) throw IOException("Thiết bị đích không đủ dung lượng") }
            }
            val now = now()
            replicaDao.upsert(ReplicaEntity(fileId, targetDeviceId, ReplicaState.PENDING, now))
            val t = TransferEntity(
                id = UUID.randomUUID().toString(), fileId = fileId, displayName = file.originalName,
                direction = if (move) TransferDirection.MOVE else TransferDirection.COPY,
                state = TransferState.QUEUED, totalBytes = file.blobSize, transferredBytes = 0, speedBps = 0,
                createdAt = now, updatedAt = now, deviceId = source, uri = "", targetDeviceId = targetDeviceId,
            )
            transferDao.upsert(t)
            launchTransfer(t.id)
        }
    }

    /** Xóa MỘT bản sao (giữ ít nhất một bản; muốn xóa hết thì xóa tệp). */
    suspend fun removeReplica(fileId: String, deviceId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val f = fileDao.get(fileId) ?: throw IOException("Không tìm thấy tệp")
            val replicas = replicaDao.forFile(fileId)
            val remaining = replicas.filter { it.deviceId != deviceId && it.state == ReplicaState.STORED }
            if (remaining.isEmpty()) throw IOException("Đây là bản sao hợp lệ duy nhất. Hãy xóa tệp nếu muốn bỏ hẳn")
            try {
                withEndpoint(deviceId) { it.delete(f.blobId) }
            } catch (e: BlobException) {
                throw IOException(blobMessage(e.code))
            } catch (e: IOException) {
                throw IOException("Không kết nối được thiết bị nên chưa xóa được bản sao. Hãy bật thiết bị đó và thử lại.")
            }
            replicaDao.delete(fileId, deviceId)
            if (f.storageDeviceId == deviceId) fileDao.upsert(f.copy(storageDeviceId = remaining.first().deviceId))
            afterChange(deviceId)
        }
    }

    /** Kết quả kiểm tra một bản sao: ok = null nghĩa là không liên lạc được. */
    data class ReplicaCheck(val deviceId: String, val ok: Boolean?, val detail: String)

    /**
     * Kiểm tra sức khỏe các bản sao.
     *  - Nhanh: hỏi máy lưu trữ blob còn tồn tại, hoàn chỉnh và đúng kích thước không.
     *  - Sâu (deep): máy lưu trữ băm lại toàn bộ blob trên đĩa và so với SHA-256 đã ghi nhận
     *    (phát hiện hỏng ngầm; blob rất lớn có thể vượt thời gian chờ 120 giây).
     * Bản sao hỏng/mất được đánh dấu MISSING; bản sao không liên lạc được giữ nguyên trạng thái.
     */
    suspend fun verifyFile(fileId: String, deep: Boolean): List<ReplicaCheck> = withContext(Dispatchers.IO) {
        val f = fileDao.get(fileId) ?: return@withContext emptyList()
        val out = mutableListOf<ReplicaCheck>()
        for (r in replicaDao.forFile(fileId)) {
            val check = try {
                withEndpoint(r.deviceId) { ep ->
                    val st = ep.stat(f.blobId)
                    when {
                        !st.exists -> ReplicaCheck(r.deviceId, false, "Máy lưu trữ không còn blob")
                        !st.complete || st.size != f.blobSize || st.length != f.blobSize ->
                            ReplicaCheck(r.deviceId, false, "Blob dở dang hoặc sai kích thước")
                        deep && !ep.verify(f.blobId) -> ReplicaCheck(r.deviceId, false, "SHA-256 trên đĩa không khớp: blob bị hỏng")
                        else -> ReplicaCheck(r.deviceId, true, if (deep) "Toàn vẹn (đã băm lại)" else "Có mặt, đủ kích thước")
                    }
                }
            } catch (e: BlobException) {
                ReplicaCheck(r.deviceId, false, blobMessage(e.code))
            } catch (e: IOException) {
                ReplicaCheck(r.deviceId, null, "Không liên lạc được thiết bị")
            }
            when (check.ok) {
                true -> if (r.state != ReplicaState.STORED && fileDao.get(fileId)?.status == FileStatus.STORED) {
                    replicaDao.setState(fileId, r.deviceId, ReplicaState.STORED, now())
                }
                false -> replicaDao.setState(fileId, r.deviceId, ReplicaState.MISSING, now())
                null -> {}
            }
            out += check
        }
        out
    }

    /** Thiết bị nên tải từ đó: bản sao STORED, ưu tiên online rồi tới bản chính; bỏ qua exclude (vừa lỗi). */
    private suspend fun pickReplica(file: FileEntity, exclude: String?): String {
        val stored = replicaDao.forFile(file.fileId).filter { it.state == ReplicaState.STORED }.map { it.deviceId }
        if (stored.isEmpty()) return file.storageDeviceId
        val devices = deviceDao.get(settings.deviceId)?.let { listOf(it) }.orEmpty() + stored.mapNotNull { deviceDao.get(it) }
        val online = devices.associate { it.id to (it.isLocal || it.isOnline) }
        val ordered = stored.sortedWith(
            compareByDescending<String> { online[it] == true }
                .thenByDescending { it == settings.deviceId }
                .thenByDescending { it == file.storageDeviceId }
        )
        return ordered.firstOrNull { it != exclude } ?: ordered.first()
    }

    private suspend fun deviceName(id: String) = deviceDao.get(id)?.name ?: "thiết bị lạ"

    /**
     * Sau khi nhập bản sao lưu khóa trên máy mới: nhận lại quyền sở hữu các blob trên mọi máy lưu trữ
     * (cần đã ghép nối lại với các máy đó). Trả về tóm tắt kết quả.
     */
    suspend fun claimAll(): String = withContext(Dispatchers.IO) {
        val files = fileDao.all().filter { it.status == FileStatus.STORED }.associateBy { it.fileId }
        val targets = replicaDao.all()
            .filter { it.state == ReplicaState.STORED && it.deviceId != settings.deviceId && it.fileId in files }
        var ok = 0
        var denied = 0
        var unreachable = 0
        for ((deviceId, group) in targets.groupBy { it.deviceId }) {
            try {
                withEndpoint(deviceId) { ep ->
                    for (r in group) {
                        val f = files.getValue(r.fileId)
                        val secret = try { codecs.fromFile(f).claimSecret() } catch (e: IOException) { null }
                        if (secret == null) { denied++; continue }
                        try {
                            ep.claim(f.blobId, secret)
                            ok++
                        } catch (e: BlobException) {
                            denied++
                        }
                    }
                }
            } catch (e: IOException) {
                unreachable += group.size
            }
        }
        "Nhận lại quyền: $ok bản sao thành công, $denied bị từ chối, $unreachable bản sao chưa liên lạc được máy lưu trữ " +
            "(hãy ghép nối lại và bật thiết bị đó rồi thử lại)."
    }

    /** Tạm dừng mọi giao dịch đang chạy/chờ (nút "Dừng" trên thông báo nền). */
    suspend fun pauseAll() {
        for (t in transferDao.unfinished()) pause(t.id)
    }

    /**
     * Chạy lại các giao dịch đang WAITING. force = true (vừa có mạng trở lại): thử ngay.
     * Ngược lại chỉ thử khi mọi thiết bị liên quan đang online và đã chờ ≥ 20 giây kể từ lần lỗi trước,
     * tránh vòng lặp dồn dập. Quá 24 giờ kể từ lúc tạo thì chuyển FAILED.
     */
    suspend fun resumeWaiting(force: Boolean) {
        if (blockedByNetworkPolicy()) return // đang dùng dữ liệu di động mà người dùng chỉ cho Wi-Fi
        for (t in transferDao.waiting()) {
            if (jobs.containsKey(t.id)) continue
            if (now() - t.createdAt > WAIT_LIMIT_MS) {
                transferDao.fail(t.id, "Hết 24 giờ chờ thiết bị kết nối lại", now())
                continue
            }
            var cur = t
            if (t.direction == TransferDirection.DOWNLOAD) {
                val file = fileDao.get(t.fileId)
                if (file != null) {
                    val pick = pickReplica(file, null)
                    if (pick != t.deviceId) {
                        transferDao.setDevice(t.id, pick)
                        cur = t.copy(deviceId = pick)
                    }
                }
            }
            if (!force) {
                if (now() - t.updatedAt < MIN_WAIT_MS) continue
                val ids = listOf(cur.deviceId, cur.targetDeviceId).filter { it.isNotEmpty() }
                if (!ids.all { isReachable(it) }) continue
            }
            transferDao.setState(t.id, TransferState.QUEUED, now())
            launchTransfer(t.id)
        }
    }

    private suspend fun isReachable(deviceId: String): Boolean {
        if (deviceId == settings.deviceId) return true
        return deviceDao.get(deviceId)?.isOnline == true
    }

    /** Lỗi do mạng/thiết bị tạm vắng: đáng chờ. Lỗi dữ liệu hay quyền thì không. */
    private fun isNetworkFailure(e: Exception) =
        e is SocketException || e is EOFException || e is SocketTimeoutException ||
            e is java.net.UnknownHostException || e is DeviceUnreachableException ||
            (e is BlobException && e.code == "target_unreachable")

    /** Chạy lại các giao dịch bị ngắt do app bị tắt giữa chừng. */
    suspend fun recover() {
        for (t in transferDao.unfinished()) {
            transferDao.setState(t.id, TransferState.QUEUED, now())
            launchTransfer(t.id)
        }
    }

    // ------------------------------------------------------------------ Điều phối

    private fun now() = System.currentTimeMillis()

    /** Cài đặt "chỉ Wi-Fi" đang bật và máy đang dùng dữ liệu di động. */
    private fun blockedByNetworkPolicy() = settings.settings.value.wifiOnly && network.isCellularNow()

    /** Bản sao sẽ dùng để xem trước nằm trên máy khác (cần mạng)? */
    suspend fun sourceIsRemote(file: FileEntity): Boolean = pickReplica(file, null) != settings.deviceId

    /**
     * Giải mã tệp về [dest] (thường là bộ nhớ đệm) để xem trước, không qua hàng đợi Truyền.
     * Đã có sẵn dest thì dùng lại. Nguồn ở máy khác mà đang bị chặn dữ liệu di động thì báo lỗi.
     */
    suspend fun fetchToFile(fileId: String, dest: java.io.File, onProgress: (Long, Long) -> Unit = { _, _ -> }): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                previewLocks.computeIfAbsent(fileId) { Mutex() }.withLock {
                    if (dest.exists() && dest.length() > 0) return@runCatching
                    val file = fileDao.get(fileId) ?: throw IOException("Không tìm thấy tệp")
                    if (file.status != FileStatus.STORED) throw IOException("Tệp chưa tải lên xong")
                    val source = pickReplica(file, null)
                    if (source != settings.deviceId && blockedByNetworkPolicy()) {
                        throw IOException("Đang dùng dữ liệu di động. Bật \"Truyền tệp bằng dữ liệu di động\" trong Cài đặt hoặc nối Wi-Fi.")
                    }
                    val codec = codecs.fromFile(file)
                    dest.parentFile?.mkdirs()
                    val tmp = java.io.File(dest.path + ".part")
                    try {
                        val digest = MessageDigest.getInstance("SHA-256")
                        withEndpoint(source) { ep ->
                            ep.openDownload(file.blobId, 0).use { dl ->
                                if (dl.size != file.blobSize) throw IOException("Kích thước blob trên máy lưu trữ không khớp metadata")
                                val decoder = codec.decoder(HashingPlainSink(FilePlainSink(tmp), digest), file.size, 0)
                                var received = 0L
                                decoder.use { out ->
                                    val buf = ByteArray(Frames.SIZE)
                                    while (true) {
                                        currentCoroutineContext().ensureActive()
                                        val n = dl.read(buf)
                                        if (n < 0) break
                                        out.write(buf, 0, n)
                                        received += n
                                        onProgress(received, file.blobSize)
                                    }
                                }
                                if (received != file.blobSize) throw IOException("Nhận thiếu dữ liệu")
                            }
                        }
                        val expected = file.sha256
                        if (expected != null && Crypto.hex(digest.digest()) != expected) throw IntegrityException()
                        if (!tmp.renameTo(dest)) throw IOException("Không ghi được bộ nhớ đệm xem trước")
                    } finally {
                        if (tmp.exists()) tmp.delete()
                    }
                }
            }.onFailure { if (it is CancellationException) throw it }
        }

    private fun launchTransfer(id: String) {
        if (jobs.containsKey(id)) return
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            try {
                permits.withPermit { runTransfer(id) }
            } finally {
                withContext(NonCancellable) {
                    transferDao.get(id)?.let { runCatching { deviceDao.setSpeed(it.deviceId, 0) } }
                }
            }
        }
        if (jobs.putIfAbsent(id, job) != null) {
            job.cancel()
            return
        }
        job.invokeOnCompletion { jobs.remove(id, job) }
        job.start()
    }

    private suspend fun runTransfer(id: String) {
        var attempt = 0
        while (true) {
            val t = transferDao.get(id) ?: return
            if (t.state == TransferState.PAUSED || t.state in TransferState.terminal) return
            if (blockedByNetworkPolicy()) {
                transferDao.wait(id, "Chờ Wi-Fi (đang tắt truyền bằng dữ liệu di động)", now())
                return
            }
            transferDao.setState(id, TransferState.RUNNING, now())
            try {
                when (t.direction) {
                    TransferDirection.UPLOAD -> upload(t)
                    TransferDirection.DOWNLOAD -> download(t)
                    else -> replicate(t)
                }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive() // bị pause/cancel làm socket đóng: không coi là lỗi
                Log.w(TAG, "Giao dịch ${t.id} lỗi: ${e.javaClass.simpleName}: ${e.message}")
                val retryable = e is IOException && e !is BlobException && e !is SSLHandshakeException
                if (retryable && attempt < MAX_RETRIES) {
                    attempt++
                    if (t.direction == TransferDirection.DOWNLOAD) rotateReplica(t)
                    transferDao.setState(id, TransferState.QUEUED, now())
                    delay(RETRY_DELAY_MS * attempt)
                    continue
                }
                if (isNetworkFailure(e) && now() - t.createdAt < WAIT_LIMIT_MS) {
                    transferDao.wait(id, "Chờ kết nối lại: " + humanMessage(e), now())
                    return
                }
                transferDao.fail(id, humanMessage(e), now())
                return
            }
        }
    }

    // ------------------------------------------------------------------ Upload

    private suspend fun upload(t: TransferEntity) {
        val file = fileDao.get(t.fileId) ?: throw IOException("Mất metadata của tệp")
        val codec = codecs.fromFile(file)
        val src = UriPlain(resolver, Uri.parse(t.uri))
        val plainSize = file.size
        if (src.length() != plainSize) throw IOException("Tệp nguồn đã thay đổi kích thước")
        val containerSize = file.blobSize

        // 1. Hỏi máy đích đã nhận được bao nhiêu (kết nối ngắn, trước khi băm lại phần đã gửi).
        var stat: BlobStat = withEndpoint(t.deviceId) { it.stat(file.blobId) }
        if (stat.exists && stat.size != containerSize) {
            withEndpoint(t.deviceId) { it.delete(file.blobId) }
            stat = BlobStat(false, false, 0, 0)
        }
        val start = if (stat.complete) containerSize else codec.alignResume(stat.length)
        val plainStart = codec.plainOffsetFor(start)

        // 2. Nạp lại phần đã gửi vào hai bộ băm để kết quả cuối cùng bao phủ toàn bộ dữ liệu.
        val containerDigest = MessageDigest.getInstance("SHA-256")
        val plainDigest = MessageDigest.getInstance("SHA-256")
        if (start > 0) {
            codec.encode(src, plainSize, 0).use { feed(containerDigest, it, start) }
            src.openRead(0).use { feed(plainDigest, it, plainStart) }
        }

        // 3. Stream phần còn lại.
        val meter = Meter(t, start)
        meter.update(start, force = true)
        var blobHex = ""
        withEndpoint(t.deviceId) { ep ->
            ep.openUpload(file.blobId, containerSize, start, codec.claimSecret()?.let { Crypto.sha256Hex(it) }).use { up ->
                val input = DigestInputStream(
                    codec.encode(HashingPlainSource(src, plainDigest, plainStart), plainSize, start),
                    containerDigest,
                )
                var sent = start
                // Đường ống: một bên đọc + mã hóa + băm, một bên ghi ra mạng, chạy song song thay vì nối đuôi nhau.
                input.use { inp ->
                    coroutineScope {
                        val q = Channel<ByteArray>(PIPE_DEPTH)
                        val writer = launch(Dispatchers.IO) {
                            for (chunk in q) {
                                up.write(chunk, 0, chunk.size)
                                sent += chunk.size
                                meter.update(sent)
                            }
                        }
                        try {
                            val buf = ByteArray(Frames.SIZE)
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = inp.read(buf)
                                if (n < 0) break
                                q.send(buf.copyOf(n))
                            }
                            q.close()
                        } catch (e: Throwable) {
                            q.cancel()
                            throw e
                        }
                        writer.join()
                    }
                }
                if (sent != containerSize) throw IOException("Dữ liệu nguồn không đủ, tệp có thể đã bị thay đổi")
                blobHex = Crypto.hex(containerDigest.digest())
                up.finish(blobHex)
            }
        }
        val plainHex = Crypto.hex(plainDigest.digest())
        fileDao.upsert(
            file.copy(sha256 = plainHex, blobSha256 = blobHex, status = FileStatus.STORED)
        )
        replicaDao.upsert(ReplicaEntity(file.fileId, t.deviceId, ReplicaState.STORED, now()))
        transferDao.complete(t.id, containerSize, now())
        if (settings.settings.value.autoDeleteSource) {
            deleteSourceIfVerified(t, file, plainHex)?.let { transferDao.setMessage(t.id, it) }
        }
        afterChange(t.deviceId)
    }

    /**
     * Xóa tệp gốc ở máy này, nhưng CHỈ khi chắc chắn bản ở máy đích nguyên vẹn:
     *  1. máy đích báo blob đã hoàn tất, đúng kích thước;
     *  2. máy đích băm lại toàn bộ blob trên đĩa của họ và khớp SHA-256 đã ghi nhận (kiểm tra sâu);
     *  3. tệp gốc vẫn y nguyên (băm lại ra đúng SHA-256 lúc gửi).
     * Trả null nếu đã xóa; ngược lại trả lý do tệp gốc được giữ lại (hiện ở dòng thông báo của giao dịch).
     */
    private suspend fun deleteSourceIfVerified(t: TransferEntity, file: FileEntity, plainHex: String): String? {
        val uri = Uri.parse(t.uri)
        try {
            val stat = withEndpoint(t.deviceId) { it.stat(file.blobId) }
            if (!stat.exists || !stat.complete || stat.size != file.blobSize || stat.length != file.blobSize) {
                return "Giữ lại tệp gốc: máy đích chưa xác nhận đủ dữ liệu"
            }
            if (!withEndpoint(t.deviceId) { it.verify(file.blobId) }) {
                return "Giữ lại tệp gốc: kiểm tra sâu ở máy đích không khớp"
            }
            val src = UriPlain(resolver, uri)
            if (src.length() != file.size) return "Giữ lại tệp gốc: tệp gốc đã đổi kích thước"
            val md = MessageDigest.getInstance("SHA-256")
            src.openRead(0).use { feed(md, it, file.size) }
            if (!Crypto.equal(Crypto.str(Crypto.hex(md.digest())), Crypto.str(plainHex))) {
                return "Giữ lại tệp gốc: tệp gốc đã bị sửa trong lúc truyền"
            }
            val deleted = runCatching { DocumentsContract.deleteDocument(resolver, uri) }.getOrDefault(false) ||
                runCatching { resolver.delete(uri, null, null) > 0 }.getOrDefault(false)
            return if (deleted) null else "Đã gửi và xác minh xong, nhưng không xóa được tệp gốc (nguồn không cho quyền ghi)"
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return "Giữ lại tệp gốc: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    // ------------------------------------------------------------------ Sao chép / di chuyển

    private suspend fun replicate(t: TransferEntity) {
        val file = fileDao.get(t.fileId) ?: throw IOException("Mất metadata của tệp")
        val src = t.deviceId
        val dst = t.targetDeviceId
        val move = t.direction == TransferDirection.MOVE
        val claimHash = codecs.fromFile(file).claimSecret()?.let { Crypto.sha256Hex(it) }
        val self = settings.deviceId

        val meter = Meter(t, 0)
        meter.update(0, force = true)
        if (src == self || dst == self) {
            // Một đầu là máy này: dữ liệu đi qua máy này (chỉ một chặng mạng).
            withEndpoint(src) { s ->
                withEndpoint(dst) { d ->
                    BlobCopier.copy(s, d, file.blobId, claimHash) { meter.update(it) }
                }
            }
        } else {
            // Cả hai là máy lưu trữ khác: máy này chỉ điều phối. Cấp cho máy nguồn quyền ghi đúng blob này
            // (kèm SHA-256 mong đợi) rồi bảo nguồn đẩy thẳng sang đích.
            val srcFp = deviceDao.get(src)?.fingerprint ?: throw IOException("Chưa biết thiết bị nguồn")
            withEndpoint(dst) { it.grant(file.blobId, file.blobSize, file.blobSha256 ?: "", claimHash, srcFp) }
            withEndpoint(src) { it.push(file.blobId, dst) { bytes -> meter.update(bytes) } }
        }
        replicaDao.upsert(ReplicaEntity(file.fileId, dst, ReplicaState.STORED, now()))
        if (move) {
            if (file.storageDeviceId == src) fileDao.upsert(file.copy(storageDeviceId = dst))
            withEndpoint(src) { it.delete(file.blobId) } // lỗi ở đây: giao dịch FAILED, "Tiếp tục" sẽ thử xóa lại
            replicaDao.delete(file.fileId, src)
        }
        transferDao.complete(t.id, file.blobSize, now())
        afterChange(src)
        afterChange(dst)
    }

    /** Khi tải lỗi mạng: lần thử sau đổi sang bản sao khác (nếu có) thay vì cố mãi một máy. */
    private suspend fun rotateReplica(t: TransferEntity) {
        val file = fileDao.get(t.fileId) ?: return
        val next = pickReplica(file, t.deviceId)
        if (next != t.deviceId) transferDao.setDevice(t.id, next)
    }

    // ------------------------------------------------------------------ Download

    private suspend fun download(t: TransferEntity) {
        val file = fileDao.get(t.fileId) ?: throw IOException("Mất metadata của tệp")
        val codec = codecs.fromFile(file)
        val dest = UriPlain(resolver, Uri.parse(t.uri))

        var start = codec.alignResume(minOf(t.transferredBytes, file.blobSize))
        var plainStart = codec.plainOffsetFor(start)
        if (start > 0 && dest.length() < plainStart) { // đích đã bị xóa/cắt: tải lại từ đầu
            start = 0
            plainStart = 0
        }
        val plainDigest = MessageDigest.getInstance("SHA-256")
        if (plainStart > 0) dest.openRead(0).use { feed(plainDigest, it, plainStart) }

        val meter = Meter(t, start)
        meter.update(start, force = true)
        withEndpoint(t.deviceId) { ep ->
            ep.openDownload(file.blobId, start).use { dl ->
                if (dl.size != file.blobSize) throw IOException("Kích thước blob trên máy lưu trữ không khớp metadata")
                val decoder = codec.decoder(HashingPlainSink(dest, plainDigest), file.size, start)
                var received = start
                decoder.use { out ->
                    val buf = ByteArray(Frames.SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = dl.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        received += n
                        meter.update(received)
                    }
                }
                if (received != file.blobSize) throw IOException("Nhận thiếu dữ liệu")
            }
        }
        val expected = file.sha256
        if (expected != null && Crypto.hex(plainDigest.digest()) != expected) {
            transferDao.updateProgress(t.id, 0, 0, now()) // lần sau tải lại từ đầu
            throw IntegrityException()
        }
        transferDao.complete(t.id, file.blobSize, now())
    }

    // ------------------------------------------------------------------ Tiện ích

    private class DeviceUnreachableException(msg: String) : IOException(msg)

    private class IntegrityException : IOException("SHA-256 không khớp: dữ liệu tải về bị hỏng")

    private suspend fun afterChange(deviceId: String) {
        repo.refreshLocal()
        if (deviceId != settings.deviceId) repo.refreshStatus(deviceId)
    }

    private fun feed(md: MessageDigest, input: InputStream, bytes: Long) {
        val buf = ByteArray(256 * 1024)
        var left = bytes
        while (left > 0) {
            val n = input.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (n < 0) throw IOException("Tệp nguồn ngắn hơn lúc bắt đầu truyền")
            md.update(buf, 0, n)
            left -= n
        }
    }

    private suspend fun openEndpoint(deviceId: String): BlobEndpoint {
        if (deviceId == settings.deviceId) return LocalBlobEndpoint(blobs, identity.fingerprint)
        val d = deviceDao.get(deviceId) ?: throw IOException("Thiết bị không còn trong danh sách")
        val conn = dialer.connect(d) // LAN trước, rồi đục NAT, rồi relay qua rendezvous
        conn.setTimeout(DATA_TIMEOUT_MS)
        return RemoteBlobEndpoint(conn)
    }

    /**
     * Mở endpoint, chạy block, và đảm bảo socket bị đóng ngay khi giao dịch bị hủy/tạm dừng
     * (đọc/ghi socket chặn không tự dừng theo coroutine).
     */
    private suspend fun <T> withEndpoint(deviceId: String, block: suspend (BlobEndpoint) -> T): T {
        val ep = openEndpoint(deviceId)
        try {
            return coroutineScope {
                val closer = launch(Dispatchers.IO) {
                    try { awaitCancellation() } finally { ep.close() }
                }
                try { block(ep) } finally { closer.cancel() }
            }
        } finally {
            ep.close()
        }
    }

    /** Ghi tiến trình và tốc độ (trung bình trượt) vào DB tối đa 2 lần mỗi giây. */
    private inner class Meter(private val t: TransferEntity, startBytes: Long) {
        private var lastT = SystemClock.elapsedRealtime()
        private var lastB = startBytes
        private var speed = 0.0

        suspend fun update(bytes: Long, force: Boolean = false) {
            val nowMs = SystemClock.elapsedRealtime()
            val dt = nowMs - lastT
            if (!force && dt < 500) return
            if (dt > 0 && bytes >= lastB) {
                val inst = (bytes - lastB) * 1000.0 / dt
                speed = if (speed == 0.0) inst else speed * 0.7 + inst * 0.3
            }
            lastT = nowMs
            lastB = bytes
            transferDao.updateProgress(t.id, bytes, speed.toLong(), now())
            deviceDao.setSpeed(t.deviceId, speed.toLong())
        }
    }

    private fun blobMessage(code: String) = when (code) {
        "no_space" -> "Thiết bị đích không đủ dung lượng"
        "forbidden" -> "Thiết bị lưu trữ từ chối: blob thuộc về chủ sở hữu khác"
        "hash_mismatch" -> "SHA-256 không khớp, dữ liệu bị hỏng khi truyền. Hãy thử lại"
        "not_found" -> "Máy lưu trữ không còn blob này"
        "not_ready" -> "Blob chưa nhận xong"
        "size_mismatch" -> "Kích thước blob trên máy lưu trữ không khớp"
        "not_paired" -> "Thiết bị kia không còn tin cậy máy này. Hãy ghép nối lại"
        "auth_failed" -> "Giải mã thất bại: dữ liệu bị sửa, bị hỏng hoặc sai khóa"
        "bad_header" -> "Blob có header không hợp lệ hoặc thừa dữ liệu"
        "target_unknown" -> "Hai máy lưu trữ chưa được ghép nối với nhau. Hãy ghép nối chúng (hoặc sao chép qua máy này)"
        "target_unreachable" -> "Máy nguồn không kết nối được tới máy đích (khác mạng hoặc đang tắt)"
        "unsupported" -> "Thao tác không được hỗ trợ ở máy này"
        "no_claim" -> "Blob này không hỗ trợ nhận lại quyền sở hữu (tệp không mã hóa từ Giai đoạn 3)"
        else -> "Lỗi từ thiết bị lưu trữ: $code"
    }

    private fun humanMessage(e: Exception): String = when (e) {
        is BlobException -> blobMessage(e.code)
        is SocketTimeoutException -> "Hết thời gian chờ thiết bị"
        is SSLHandshakeException -> "Không xác thực được thiết bị (chứng chỉ không khớp hoặc bị từ chối)"
        is ConnectException -> "Không kết nối được tới thiết bị"
        else -> e.message ?: e.javaClass.simpleName
    }

    private companion object {
        const val TAG = "TransferEngine"
        const val MAX_PARALLEL = 2
        const val PIPE_DEPTH = 16 // số khung (128 KiB) đệm giữa luồng đọc/mã hóa/băm và luồng ghi mạng
        const val MAX_RETRIES = 3
        const val RETRY_DELAY_MS = 2_000L
        const val DATA_TIMEOUT_MS = 120_000
        const val WAIT_LIMIT_MS = 24L * 60 * 60 * 1000
        const val MIN_WAIT_MS = 20_000L
    }
}
