package com.wds.storage.iroh

/**
 * Khai báo JNI tới thư viện Rust `libwds_iroh.so` (thư mục iroh-bridge/, dựa trên Iroh 1.5.0).
 * Mọi hàm đều CHẶN: chỉ gọi từ luồng IO. Lỗi mạng ném IOException (kết nối: ConnectException,
 * quá hạn: SocketTimeoutException).
 */
object IrohNative {
    init {
        System.loadLibrary("wds_iroh")
    }

    @JvmStatic external fun nativeIdFromSecret(secret: ByteArray): String
    @JvmStatic external fun nativeStart(secret: ByteArray, port: Int): String
    @JvmStatic external fun nativeWaitOnline(timeoutMs: Int): Boolean
    @JvmStatic external fun nativeShutdown()

    @JvmStatic external fun nativeAccept(): Long
    @JvmStatic external fun nativeConnect(id: String, hint: String, timeoutMs: Int): Long
    @JvmStatic external fun nativeRemoteId(conn: Long): String
    @JvmStatic external fun nativeHasIpPath(conn: Long): Boolean
    @JvmStatic external fun nativeCloseConn(conn: Long)

    @JvmStatic external fun nativeOpenBi(conn: Long): Long
    @JvmStatic external fun nativeAcceptBi(conn: Long, timeoutMs: Int): Long
    @JvmStatic external fun nativeRead(stream: Long, buf: ByteArray, off: Int, len: Int, timeoutMs: Int): Int
    @JvmStatic external fun nativeWrite(stream: Long, buf: ByteArray, off: Int, len: Int)
    @JvmStatic external fun nativeCloseStream(stream: Long)
}
