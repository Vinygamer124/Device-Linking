package com.wds.storage.device

import com.wds.storage.R
import com.wds.storage.Loc
import com.wds.storage.network.PairChannel
import com.wds.storage.network.jsonOf
import com.wds.storage.security.Crypto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

sealed interface HostState {
    data object Idle : HostState
    data class Active(val qrUri: String, val expiresAt: Long) : HostState
    data class PinChallenge(val peerName: String, val code: String) : HostState
    data class PinVerify(val peerName: String) : HostState
    data class Confirm(val peerName: String) : HostState
    data class Success(val peerName: String) : HostState
    data class Failed(val reason: String) : HostState
}

private class HostSession(val secret: ByteArray, val expiresAt: Long) {
    val used = AtomicBoolean(false)
}

/**
 * Ghép nối hai chế độ trên cùng kênh mutual TLS, mỗi chế độ xác thực cả hai chiều:
 *
 * QR  : mã QR mang dấu vân tay của máy chủ (client pin được ngay) và bí mật 128 bit dùng một lần.
 *       Client chứng minh đã quét QR bằng HMAC gắn với cả hai dấu vân tay.
 * PIN : so khớp mã số có cam kết (kiểu Numeric Comparison của Bluetooth). Máy chủ cam kết Na trước,
 *       client gửi Nb, máy chủ mở Na; mã 6 số = H(fpHost, fpClient, Na, Nb). Kẻ chen giữa có hai
 *       dấu vân tay khác nhau ở hai phía nên mã hai phía lệch nhau (xác suất lọt 1/10^6 mỗi lần).
 *       Máy chủ chỉ chấp nhận khi client gửi HMAC chứng minh người dùng đã nhập đúng mã; tối đa
 *       3 lần sai rồi khóa 60 giây.
 */
/** Những gì ghép nối cần từ phần còn lại của app. */
interface PairingEnv {
    val fingerprint: String
    val deviceId: String
    val deviceName: String
    val confirmPairing: Boolean
    fun lanAddresses(): List<String>
    fun qrUri(payload: QrPayload): String
    fun now(): Long
    suspend fun addPaired(id: String, name: String, fingerprint: String, host: String?, port: Int)
}

interface PairingConnector {
    val remoteEnabled: Boolean
    suspend fun connect(host: String, port: Int, fingerprint: String): PairChannel
    suspend fun connectRemote(deviceId: String, fingerprint: String): PairChannel
}

class PairingManager(
    private val env: PairingEnv,
    private val connector: PairingConnector,
    private val serverPort: () -> Int,
) {
    private val _host = MutableStateFlow<HostState>(HostState.Idle)
    val hostState: StateFlow<HostState> = _host

    @Volatile private var session: HostSession? = null
    @Volatile private var active: HostState.Active? = null
    @Volatile private var pendingConfirm: CompletableDeferred<Boolean>? = null
    @Volatile private var pendingVerify: CompletableDeferred<String?>? = null
    @Volatile private var lockedUntil = 0L
    private val pinBusy = AtomicBoolean(false)
    private val failures = AtomicInteger(0)

    // ---------------------------------------------------------------- Phía chủ (hiển thị QR / mã PIN)

    fun startHosting() {
        val now = env.now()
        if (now < lockedUntil) {
            _host.value = HostState.Failed(Loc.t(R.string.too_many_wrong_attempts_try_again, (lockedUntil - now) / 1000 + 1))
            return
        }
        val port = serverPort()
        val addrs = env.lanAddresses()
        if (port == 0 || addrs.isEmpty()) {
            _host.value = HostState.Failed(Loc.t(R.string.no_lan_wi_fi_connection_or))
            return
        }
        failures.set(0)
        val secret = Crypto.random(16)
        val expires = now + QR_TTL_MS
        session = HostSession(secret, expires)
        val uri = env.qrUri(QrPayload(env.deviceId, env.deviceName, addrs, port, env.fingerprint, secret))
        val a = HostState.Active(uri, expires)
        active = a
        _host.value = a
    }

    fun stopHosting() {
        session = null
        active = null
        pendingConfirm?.complete(false)
        pendingVerify?.complete(null)
        _host.value = HostState.Idle
    }

    fun respondConfirm(accept: Boolean) {
        pendingConfirm?.complete(accept)
    }

    /** Chủ máy nhập mã đang hiện trên máy xin ghép; null = hủy. */
    fun submitPeerCode(code: String?) {
        pendingVerify?.complete(code)
    }

    private fun restoreActive() {
        _host.value = if (session != null) (active ?: HostState.Idle) else HostState.Idle
    }

    private fun registerFailure() {
        if (failures.incrementAndGet() >= MAX_FAILURES) {
            lockedUntil = env.now() + LOCK_MS
            session = null
            active = null
            _host.value = HostState.Failed(Loc.t(R.string.too_many_wrong_attempts_generate_a))
        } else {
            restoreActive()
        }
    }

    private fun deny(conn: PairChannel, reason: String) {
        runCatching { conn.send(jsonOf("t" to "pair_fail", "reason" to reason)) }
    }

    private fun cleanName(s: String) = s.trim().take(64).ifEmpty { Loc.t(R.string.device) }

    private suspend fun accept(conn: PairChannel, id: String, name: String, port: Int) {
        env.addPaired(id, name, conn.peerFingerprint, conn.remoteAddress, if (conn.remoteAddress == null) 0 else port)
        conn.send(jsonOf("t" to "pair_ok", "id" to env.deviceId, "name" to env.deviceName))
        session = null
        active = null
        _host.value = HostState.Success(name)
    }

    /** Yêu cầu ghép nối bằng QR từ máy khác. */
    suspend fun handleQr(conn: PairChannel, msg: JSONObject) {
        val s = session
        if (s == null || env.now() > s.expiresAt) return deny(conn, Loc.t(R.string.the_qr_code_has_expired))
        val peerId = msg.getString("id")
        val peerName = cleanName(msg.getString("name"))
        val nb = Crypto.unb64(msg.getString("nb"))
        val mac = Crypto.unb64(msg.getString("mac"))
        val expected = Crypto.qrMac(s.secret, env.fingerprint, conn.peerFingerprint, nb)
        if (!Crypto.equal(expected, mac)) {
            registerFailure()
            return deny(conn, Loc.t(R.string.authentication_failed))
        }
        if (env.confirmPairing) {
            val d = CompletableDeferred<Boolean>()
            pendingConfirm = d
            _host.value = HostState.Confirm(peerName)
            val ok = withTimeoutOrNull(CONFIRM_TIMEOUT_MS) { d.await() } == true
            pendingConfirm = null
            if (!ok) {
                restoreActive()
                return deny(conn, Loc.t(R.string.rejected))
            }
        }
        if (session !== s || !s.used.compareAndSet(false, true)) return deny(conn, Loc.t(R.string.the_code_has_already_been_used))
        accept(conn, peerId, peerName, msg.optInt("port", 0))
    }

    /** Yêu cầu ghép nối bằng PIN từ máy khác. */
    suspend fun handlePin(conn: PairChannel, msg: JSONObject) {
        val s = session ?: return deny(conn, Loc.t(R.string.this_device_isn_t_in_pairing))
        if (env.now() > s.expiresAt) return deny(conn, Loc.t(R.string.the_qr_code_has_expired))
        if (env.now() < lockedUntil) return deny(conn, Loc.t(R.string.temporarily_locked))
        if (!pinBusy.compareAndSet(false, true)) return deny(conn, Loc.t(R.string.busy_handling_another_request))
        try {
            val peerId = msg.getString("id")
            val peerName = cleanName(msg.getString("name"))
            val fpHost = env.fingerprint
            val fpClient = conn.peerFingerprint

            val na = Crypto.random(16)
            conn.send(jsonOf("t" to "pin_commit", "commit" to Crypto.b64(Crypto.pinCommit(na, fpHost, fpClient))))

            val r1 = conn.receive()
            if (r1.optString("t") != "pin_nonce") return deny(conn, Loc.t(R.string.wrong_sequence))
            val nb = Crypto.unb64(r1.getString("nb"))
            conn.send(jsonOf("t" to "pin_reveal", "na" to Crypto.b64(na)))

            val code = Crypto.pinCode(fpHost, fpClient, na, nb)
            _host.value = HostState.PinChallenge(peerName, code)
            conn.setTimeout(PIN_ENTRY_TIMEOUT_MS)

            val r2 = conn.receive()
            if (r2.optString("t") != "pin_confirm") {
                registerFailure()
                return
            }
            val expected = Crypto.pinConfirmMac(code, na, nb, fpHost, fpClient)
            if (!Crypto.equal(expected, Crypto.unb64(r2.getString("mac")))) {
                registerFailure()
                return deny(conn, Loc.t(R.string.codes_don_t_match))
            }
            // MAC ở trên KHÔNG chứng minh người dùng đã thấy mã: bên xin ghép tự tính được mã. Chỉ chấp nhận khi
            // chủ máy này nhập đúng mã đang hiện trên máy kia.
            val d = CompletableDeferred<String?>()
            pendingVerify = d
            _host.value = HostState.PinVerify(peerName)
            conn.send(jsonOf("t" to "pin_verify"))
            val typed = withTimeoutOrNull(PIN_ENTRY_TIMEOUT_MS.toLong()) { d.await() }
            pendingVerify = null
            if (typed == null) return deny(conn, Loc.t(R.string.rejected))
            if (typed.trim() != Crypto.pinReverseCode(fpHost, fpClient, na, nb)) {
                registerFailure()
                return deny(conn, Loc.t(R.string.codes_don_t_match))
            }
            if (session !== s || !s.used.compareAndSet(false, true)) return deny(conn, Loc.t(R.string.the_code_has_already_been_used))
            accept(conn, peerId, peerName, msg.optInt("port", 0))
        } finally {
            pendingVerify = null
            pinBusy.set(false)
            if (_host.value is HostState.PinChallenge || _host.value is HostState.PinVerify) restoreActive()
        }
    }

    // ---------------------------------------------------------------- Phía khách (quét QR / nhập PIN)

    /** Ghép nối bằng cách quét QR của máy kia. Trả về tên thiết bị. */
    suspend fun pairWithQr(raw: String): Result<String> = withContext(Dispatchers.IO) {
        try {
            val p = QrPayload.parse(raw) ?: return@withContext Result.failure(IllegalArgumentException(Loc.t(R.string.invalid_qr_code)))
            if (p.deviceId == env.deviceId) {
                return@withContext Result.failure(IllegalArgumentException(Loc.t(R.string.can_t_pair_with_this_device)))
            }
            var lastError: Exception? = null; val errs = mutableListOf<String>()
            // Thử các địa chỉ LAN trong mã QR; không được thì (nếu đã cấu hình) đi qua rendezvous (null = từ xa).
            for (h in p.hosts + (if (connector.remoteEnabled) listOf<String?>(null) else emptyList())) {
                val conn = try {
                    if (h != null) connector.connect(h, p.port, p.fingerprint) else connector.connectRemote(p.deviceId, p.fingerprint)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e; errs.add("${h ?: "rendezvous"}: ${e.javaClass.simpleName}: ${e.message}")
                    continue
                }
                return@withContext conn.use { c ->
                    val nb = Crypto.random(16)
                    val mac = Crypto.qrMac(p.secret, p.fingerprint, env.fingerprint, nb)
                    c.send(
                        jsonOf(
                            "t" to "pair_qr", "id" to env.deviceId,
                            "name" to env.deviceName,
                            "port" to serverPort(), "nb" to Crypto.b64(nb), "mac" to Crypto.b64(mac),
                        )
                    )
                    c.setTimeout(CONFIRM_TIMEOUT_MS.toInt() + 5_000) // chờ người dùng bên kia bấm chấp nhận
                    val r = c.receive()
                    if (r.optString("t") != "pair_ok" || r.optString("id") != p.deviceId) {
                        Result.failure(IllegalStateException(r.optString("reason", Loc.t(R.string.rejected))))
                    } else {
                        val name = cleanName(r.optString("name", p.name))
                        env.addPaired(p.deviceId, name, c.peerFingerprint, h, if (h == null) 0 else p.port)
                        Result.success(name)
                    }
                }
            }
            Result.failure(IllegalStateException(if (errs.isEmpty()) Loc.t(R.string.couldn_t_connect_to_the_device) else errs.joinToString("\n")))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Ghép nối bằng PIN với thiết bị tìm thấy qua NSD. askCode hiển thị ô nhập mã cho người dùng
     * và trả về mã họ nhập (null nếu hủy).
     */
    suspend fun pairWithPin(
        host: String,
        port: Int,
        expectedId: String,
        /** EndpointId của máy chủ (NSD quảng bá). Iroh bắt buộc biết khóa để gọi; mã PIN vẫn chống kẻ chen giữa. */
        endpointId: String,
        askCode: suspend () -> String?,
        /** Hiện mã chiều ngược để người dùng nhập vào máy kia. */
        showCode: (String) -> Unit,
    ): Result<String> = withContext(Dispatchers.IO) {
        try {
            connector.connect(host, port, endpointId).use { c ->
                val fpHost = c.peerFingerprint
                val fpClient = env.fingerprint
                c.send(
                    jsonOf(
                        "t" to "pair_pin_begin", "id" to env.deviceId,
                        "name" to env.deviceName, "port" to serverPort(),
                    )
                )
                val r1 = c.receive()
                if (r1.optString("t") != "pin_commit") {
                    return@use Result.failure<String>(IllegalStateException(r1.optString("reason", Loc.t(R.string.rejected))))
                }
                val commit = Crypto.unb64(r1.getString("commit"))
                val nb = Crypto.random(16)
                c.send(jsonOf("t" to "pin_nonce", "nb" to Crypto.b64(nb)))
                val r2 = c.receive()
                if (r2.optString("t") != "pin_reveal") {
                    return@use Result.failure<String>(IllegalStateException(r2.optString("reason", Loc.t(R.string.rejected))))
                }
                val na = Crypto.unb64(r2.getString("na"))
                if (!Crypto.equal(commit, Crypto.pinCommit(na, fpHost, fpClient))) {
                    c.send(jsonOf("t" to "pin_abort"))
                    return@use Result.failure<String>(SecurityException(Loc.t(R.string.invalid_commitment_the_pairing_may_have)))
                }
                val code = Crypto.pinCode(fpHost, fpClient, na, nb)
                val typed = askCode()?.trim()
                if (typed == null || typed != code) {
                    c.send(jsonOf("t" to "pin_abort"))
                    return@use Result.failure<String>(
                        SecurityException(if (typed == null) Loc.t(R.string.cancelled) else Loc.t(R.string.codes_don_t_match))
                    )
                }
                c.send(jsonOf("t" to "pin_confirm", "mac" to Crypto.b64(Crypto.pinConfirmMac(code, na, nb, fpHost, fpClient))))
                var r3 = c.receive()
                if (r3.optString("t") == "pin_verify") {
                    showCode(Crypto.pinReverseCode(fpHost, fpClient, na, nb))
                    c.setTimeout(PIN_ENTRY_TIMEOUT_MS + 5_000)
                    r3 = c.receive()
                }
                if (r3.optString("t") != "pair_ok" || r3.optString("id") != expectedId) {
                    return@use Result.failure<String>(IllegalStateException(r3.optString("reason", Loc.t(R.string.rejected))))
                }
                val name = cleanName(r3.optString("name"))
                env.addPaired(expectedId, name, fpHost, host, port)
                Result.success(name)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private companion object {
        const val QR_TTL_MS = 120_000L
        const val CONFIRM_TIMEOUT_MS = 30_000L
        const val PIN_ENTRY_TIMEOUT_MS = 60_000
        const val MAX_FAILURES = 3
        const val LOCK_MS = 60_000L
    }
}
