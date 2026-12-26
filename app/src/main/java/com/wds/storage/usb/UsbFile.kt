package com.wds.storage.usb

import android.app.PendingIntent
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbAccessory
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import com.wds.storage.Loc
import com.wds.storage.R
import com.wds.storage.WdsApplication
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Gửi tệp thẳng qua cáp bằng Android Open Accessory, không cần mạng. Máy "chủ" (thấy tên máy kia) gửi,
 * máy "phụ kiện" nhận. Mọi gói đều đúng [CHUNK] byte (đệm số 0) để không bao giờ kẹt vì gói ngắn.
 */
object UsbFile {
    private const val CHUNK = 16 * 1024
    private const val MAGIC = 0x444C4631 // "DLF1"
    private const val GOOGLE = 0x18D1
    private val ACCESSORY_PIDS = 0x2D00..0x2D01

    val status = MutableStateFlow("")
    @Volatile var relay: CableRelay? = null
        private set
    @Volatile var busy = false
        private set
    @Volatile private var receiving = false

    private fun say(id: Int, vararg args: Any) {
        status.value = Loc.t(id, *args)
    }

    private fun permissionIntent(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 0, Intent("com.wds.storage.USB_PERMISSION").setPackage(ctx.packageName),
        if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0,
    )

    private fun isAccessory(d: UsbDevice) = d.vendorId == GOOGLE && d.productId in ACCESSORY_PIDS

    private fun allow(ctx: Context, m: UsbManager, d: UsbDevice) {
        if (m.hasPermission(d)) return
        m.requestPermission(d, permissionIntent(ctx))
        repeat(60) {
            Thread.sleep(500)
            if (m.hasPermission(d)) return
        }
        error(Loc.t(R.string.uf_denied))
    }

    /** Đưa máy kia sang chế độ phụ kiện (nếu chưa) rồi trả về thiết bị mới. */
    private fun accessoryDevice(ctx: Context, m: UsbManager, restart: Boolean): UsbDevice {
        if (!restart) m.deviceList.values.firstOrNull(::isAccessory)?.let { return it }
        val d = m.deviceList.values.firstOrNull() ?: error(Loc.t(R.string.uf_no_device))
        allow(ctx, m, d)
        val c = m.openDevice(d) ?: error(Loc.t(R.string.uf_no_device))
        try {
            val version = ByteArray(2)
            if (c.controlTransfer(0xC0, 51, 0, 0, version, 2, 1000) < 2 || version[0] < 1) error(Loc.t(R.string.uf_unsupported))
            listOf("WDS", "DeviceLinking", "Device Linking", "1", "https://github.com", "1").forEachIndexed { i, s ->
                val b = (s + "\u0000").toByteArray()
                c.controlTransfer(0x40, 52, 0, i, b, b.size, 1000)
            }
            c.controlTransfer(0x40, 53, 0, 0, null, 0, 1000)
        } finally {
            c.close()
        }
        Thread.sleep(1_500) // đợi máy kia ngắt rồi nối lại
        repeat(40) {
            Thread.sleep(500)
            m.deviceList.values.firstOrNull(::isAccessory)?.let { return it }
        }
        error(Loc.t(R.string.uf_unsupported))
    }

    private fun newRelay(ctx: Context, read: (ByteArray) -> Unit, write: (ByteArray) -> Unit): CableRelay {
        val app = (ctx.applicationContext as WdsApplication).container
        return CableRelay(app.settings.deviceId, { app.server.port }, read, write) { id, port ->
            app.usb.onCable(id, port)
            say(R.string.uf_linked)
        }
    }

    /** Máy chủ (thấy tên máy kia): nối toàn bộ app qua cáp cho tới khi rút dây. */
    fun connect(context: Context) {
        if (busy) return
        busy = true
        val ctx = context.applicationContext
        thread {
            try {
                val m = ctx.getSystemService(UsbManager::class.java)
                say(R.string.uf_connecting)
                val d = accessoryDevice(ctx, m, false)
                allow(ctx, m, d)
                val intf = d.getInterface(0)
                val ends = (0 until intf.endpointCount).map(intf::getEndpoint)
                val out = ends.first { it.direction == UsbConstants.USB_DIR_OUT }
                val inp = ends.first { it.direction == UsbConstants.USB_DIR_IN }
                val c = m.openDevice(d) ?: error(Loc.t(R.string.uf_no_device))
                try {
                    check(c.claimInterface(intf, true))
                    val r = newRelay(ctx, { buf ->
                        // Hết giờ chờ trả -1: thử lại chừng nào máy kia còn cắm.
                        var idle = 0
                        while (c.bulkTransfer(inp, buf, CHUNK, 1_000) != CHUNK) {
                            check(++idle < 30 && m.deviceList.containsKey(d.deviceName)) { Loc.t(R.string.uf_broken) }
                        }
                    }, { b -> check(c.bulkTransfer(out, b, CHUNK, 60_000) == CHUNK) { Loc.t(R.string.uf_broken) } })
                    relay = r
                    r.run()
                } finally {
                    relay = null
                    c.releaseInterface(intf)
                    c.close()
                }
            } catch (e: Exception) {
                status.value = e.message ?: e.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    fun send(context: Context, uri: Uri) {
        if (busy) return
        busy = true
        val ctx = context.applicationContext
        thread {
            try {
                var name = "file"
                var size = -1L
                ctx.contentResolver.query(uri, null, null, null, null)?.use {
                    if (it.moveToFirst()) {
                        name = it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME))
                        size = it.getLong(it.getColumnIndexOrThrow(OpenableColumns.SIZE))
                    }
                }
                require(size >= 0) { Loc.t(R.string.uf_no_size) }
                val m = ctx.getSystemService(UsbManager::class.java)
                // Lần 1 dùng kết nối sẵn có; lỗi thì khởi động lại chế độ phụ kiện và gửi lại từ đầu.
                fun attempt(restart: Boolean) {
                say(R.string.uf_connecting)
                val d = accessoryDevice(ctx, m, restart)
                allow(ctx, m, d)
                val intf = d.getInterface(0)
                val ends = (0 until intf.endpointCount).map(intf::getEndpoint)
                val out = ends.first { it.direction == UsbConstants.USB_DIR_OUT }
                val inp = ends.first { it.direction == UsbConstants.USB_DIR_IN }
                val c = m.openDevice(d) ?: error(Loc.t(R.string.uf_no_device))
                try {
                    check(c.claimInterface(intf, true))
                    fun put(b: ByteArray, wait: Int) = check(c.bulkTransfer(out, b, CHUNK, wait) == CHUNK) { Loc.t(R.string.uf_broken) }
                    val nameBytes = name.take(200).toByteArray()
                    val head = ByteBuffer.allocate(CHUNK).putInt(MAGIC).putLong(size).putInt(nameBytes.size).put(nameBytes)
                    // Chờ lâu ở gói đầu: máy kia còn phải bấm cho phép.
                    put(head.array(), 60_000)
                    val buf = ByteArray(CHUNK)
                    var sent = 0L
                    ctx.contentResolver.openInputStream(uri)!!.use { src ->
                        while (sent < size) {
                            val want = minOf(CHUNK.toLong(), size - sent).toInt()
                            var n = 0
                            while (n < want) {
                                val r = src.read(buf, n, want - n)
                                check(r > 0) { Loc.t(R.string.uf_broken) }
                                n += r
                            }
                            put(buf, 15_000)
                            sent += n
                            say(R.string.uf_sending, (sent * 100 / size).toInt())
                        }
                    }
                    val ack = ByteArray(CHUNK)
                    check(c.bulkTransfer(inp, ack, CHUNK, 30_000) > 0 && ack[0] == 1.toByte()) { Loc.t(R.string.uf_broken) }
                    say(R.string.uf_sent, name)
                } finally {
                    c.releaseInterface(intf)
                    c.close()
                }
                }
                var tries = 0
                while (true) {
                    try {
                        attempt(restart = tries > 0)
                        break
                    } catch (e: Exception) {
                        if (++tries >= 3) throw e
                        say(R.string.uf_retry, tries + 1)
                        Thread.sleep(2_000)
                    }
                }
            } catch (e: Exception) {
                status.value = e.message ?: e.javaClass.simpleName
            } finally {
                busy = false
            }
        }
    }

    /** Máy nhận: chờ tệp cho tới khi rút cáp. */
    fun receive(context: Context, accessory: UsbAccessory) {
        if (receiving) return
        receiving = true
        val ctx = context.applicationContext
        thread {
            try {
                val m = ctx.getSystemService(UsbManager::class.java)
                if (!m.hasPermission(accessory)) {
                    m.requestPermission(accessory, permissionIntent(ctx))
                    var tries = 0
                    while (!m.hasPermission(accessory) && tries++ < 60) Thread.sleep(500)
                }
                val pfd: ParcelFileDescriptor = m.openAccessory(accessory) ?: error(Loc.t(R.string.uf_denied))
                pfd.use {
                    val input = FileInputStream(it.fileDescriptor)
                    val output = FileOutputStream(it.fileDescriptor)
                    val buf = ByteArray(CHUNK)
                    fun packet() {
                        var n = 0
                        while (n < CHUNK) {
                            val r = input.read(buf, n, CHUNK - n)
                            check(r > 0)
                            n += r
                        }
                    }
                    say(R.string.uf_waiting)
                    while (true) {
                        packet()
                        val head = ByteBuffer.wrap(buf)
                        val magic = head.int
                        if (magic == CableRelay.MAGIC) {
                            // Máy chủ muốn nối cả app qua cáp.
                            val r = newRelay(ctx, { b ->
                                var n = 0
                                while (n < CHUNK) {
                                    val got = input.read(b, n, CHUNK - n)
                                    check(got > 0)
                                    n += got
                                }
                            }, { b -> output.write(b) })
                            relay = r
                            try { r.run(buf.copyOf()) } finally { relay = null }
                            break
                        }
                        // Bỏ qua phần còn sót của lần gửi hỏng cho tới đầu tệp tiếp theo.
                        if (magic != MAGIC) continue
                        val size = head.long
                        val length = head.int
                        check(size >= 0 && length in 1..800)
                        val name = String(ByteArray(length).also { b -> head.get(b) }).replace(Regex("""[\\/:*?"<>|]"""), "_")
                        save(ctx, name) { file ->
                            var got = 0L
                            while (got < size) {
                                packet()
                                val n = minOf(CHUNK.toLong(), size - got).toInt()
                                file.write(buf, 0, n)
                                got += n
                                say(R.string.uf_receiving, (got * 100 / size).toInt())
                            }
                        }
                        output.write(ByteArray(64).also { a -> a[0] = 1 })
                        say(R.string.uf_received, name)
                    }
                }
            } catch (e: Exception) {
                if (status.value.isEmpty() || !status.value.startsWith("✅")) say(R.string.uf_broken)
            } finally {
                receiving = false
            }
        }
    }

    /** Lưu vào thư mục Tải xuống; lỗi giữa chừng thì xoá tệp dở. */
    private fun save(ctx: Context, name: String, write: (OutputStream) -> Unit) {
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
            try {
                ctx.contentResolver.openOutputStream(uri)!!.use(write)
                ctx.contentResolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            } catch (e: Exception) {
                ctx.contentResolver.delete(uri, null, null)
                throw e
            }
        } else {
            val file = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "${System.currentTimeMillis()}-$name")
            try {
                file.outputStream().use(write)
            } catch (e: Exception) {
                file.delete()
                throw e
            }
        }
    }
}
