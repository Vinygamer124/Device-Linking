package com.wds.storage.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

/**
 * Ghi lỗi crash và phát hiện crash liên tục ([LIMIT] lần trong [WINDOW_MS]): tự tắt làm mờ trực tiếp và mở [CrashActivity].
 * Crash Java/Kotlin bắt bằng UncaughtExceptionHandler. Crash native (RenderThread, driver GPU) không đi qua handler,
 * nên đọc lại từ hệ thống ở lần mở sau (Android 11+).
 */
object CrashLog {
    private const val LIMIT = 2
    private const val WINDOW_MS = 5 * 60_000L
    private const val MAX_CHARS = 40_000

    private fun prefs(c: Context) = c.getSharedPreferences("wds_crash", Context.MODE_PRIVATE)
    private fun file(c: Context) = File(c.filesDir, "crash_log.txt")

    fun read(c: Context): String = runCatching { file(c).readText() }.getOrDefault("")

    fun clear(c: Context) {
        file(c).delete()
        prefs(c).edit().remove("times").putBoolean("pending", false).commit()
    }

    /** Gọi trong Application.attachBaseContext, chỉ ở tiến trình chính. */
    fun install(app: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            val looping = runCatching {
                val now = System.currentTimeMillis()
                append(app, now, "Java/Kotlin, thread ${thread.name}", error.stackTraceToString())
                count(app, now)
            }.getOrDefault(false)
            if (looping && runCatching { open(app) }.isSuccess) {
                Process.killProcess(Process.myPid())
                exitProcess(10)
            }
            previous?.uncaughtException(thread, error)
        }
    }

    /** true nếu lần mở này cần hiện nhật ký (chỉ trả true một lần). */
    fun consumePending(c: Context): Boolean {
        runCatching { collectNative(c) }
        val pending = prefs(c).getBoolean("pending", false)
        if (pending) prefs(c).edit().putBoolean("pending", false).commit()
        return pending
    }

    fun open(c: Context) {
        c.startActivity(Intent(c, CrashActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun collectNative(c: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        val am = c.getSystemService(ActivityManager::class.java)
        val seen = prefs(c).getLong("seen", 0L)
        val exits = am.getHistoricalProcessExitReasons(c.packageName, 0, 10)
            .filter {
                it.timestamp > seen && it.processName == c.packageName &&
                    it.reason == ApplicationExitInfo.REASON_CRASH_NATIVE
            }
            .sortedBy { it.timestamp }
        for (e in exits) {
            // Tombstone (Android 12+) là protobuf nhị phân: chỉ giữ các đoạn chữ đọc được.
            val trace = runCatching {
                e.traceInputStream?.use { s -> s.readBytes().toString(Charsets.ISO_8859_1) }
            }.getOrNull().orEmpty()
            val words = Regex("[ -~]{4,}").findAll(trace).joinToString("\n") { it.value }.take(8_000)
            append(c, e.timestamp, "Native", "${e.description.orEmpty()} (status ${e.status})\n$words")
            prefs(c).edit().putLong("seen", e.timestamp).commit()
            // Lỗi cũ hơn cửa sổ thời gian chỉ ghi lại, không tính là đang crash liên tục.
            if (System.currentTimeMillis() - e.timestamp < WINDOW_MS) count(c, e.timestamp)
        }
    }

    private fun append(c: Context, time: Long, kind: String, body: String) {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(time))
        val app = c.packageManager.getPackageInfo(c.packageName, 0).versionName
        val entry = "=== $stamp | $kind\n${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} " +
            "(API ${Build.VERSION.SDK_INT}), app $app, live blur=${liveBlur(c)}\n${body.take(12_000)}\n\n"
        file(c).writeText((entry + read(c)).take(MAX_CHARS)) // mới nhất ở trên
    }

    private fun count(c: Context, time: Long): Boolean {
        val times = prefs(c).getString("times", "").orEmpty().split(',')
            .mapNotNull { it.toLongOrNull() }
            .filter { kotlin.math.abs(time - it) < WINDOW_MS } + time
        val looping = times.size >= LIMIT
        prefs(c).edit().putString("times", if (looping) "" else times.joinToString(","))
            .apply { if (looping) putBoolean("pending", true) }.commit()
        if (looping) {
            c.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).edit().putBoolean("live_blur_v2", false).commit()
        }
        return looping
    }

    private fun liveBlur(c: Context) =
        c.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).getBoolean("live_blur_v2", false)
}
