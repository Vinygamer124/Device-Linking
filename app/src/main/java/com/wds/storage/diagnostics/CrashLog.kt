package com.wds.storage.diagnostics

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Ghi log crash vào files/crash.log. Crash lặp (2 lần trong 60 giây) thì tự tắt làm mờ trực tiếp để app mở lại được,
 * và trên Android 10+ chép thêm một bản ra thư mục Download.
 */
object CrashLog {
    private const val PREFS = "wds_crash"
    private const val WINDOW_MS = 60_000L
    private const val MAX_CHARS = 60_000

    private fun file(ctx: Context) = File(ctx.filesDir, "crash.log")

    fun exists(ctx: Context): Boolean = file(ctx).length() > 0

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                append(app, "Java crash, thread ${thread.name}\n${error.stackTraceToString()}")
                onCrash(app, System.currentTimeMillis())
            }
            previous?.uncaughtException(thread, error)
        }
        // Crash native (RenderThread, driver GPU...) không đi qua handler trên: đọc lại lý do thoát ở lần mở sau.
        if (Build.VERSION.SDK_INT >= 30) runCatching { readExits(app) }
    }

    @androidx.annotation.RequiresApi(30)
    private fun readExits(ctx: Context) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val seen = prefs.getLong("exit_seen", 0L)
        val exits = ctx.getSystemService(ActivityManager::class.java)
            .getHistoricalProcessExitReasons(ctx.packageName, 0, 10)
            .filter { it.timestamp > seen }
            .sortedBy { it.timestamp }
        for (e in exits) {
            if (e.reason == ApplicationExitInfo.REASON_CRASH_NATIVE || e.reason == ApplicationExitInfo.REASON_ANR) {
                append(ctx, "Exit reason=${e.reason} status=${e.status} process=${e.processName} at ${Date(e.timestamp)}\n${e.description.orEmpty()}")
                if (e.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) onCrash(ctx, e.timestamp)
            }
        }
        exits.lastOrNull()?.let { prefs.edit().putLong("exit_seen", it.timestamp).apply() }
    }

    private fun onCrash(ctx: Context, at: Long) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val repeated = at - prefs.getLong("last", 0L) in 0..WINDOW_MS
        prefs.edit().putLong("last", at).commit()
        if (!repeated) return
        ctx.getSharedPreferences("wds_theme", Context.MODE_PRIVATE).edit().putBoolean("live_blur_v2", false).commit()
        append(ctx, "Repeated crash: live blur turned off")
        if (Build.VERSION.SDK_INT >= 29) runCatching { copyToDownloads(ctx) }
    }

    @androidx.annotation.RequiresApi(29)
    private fun copyToDownloads(ctx: Context) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "wds-crash-${System.currentTimeMillis()}.txt")
            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        }
        val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(file(ctx).readBytes()) }
    }

    @Synchronized
    private fun append(ctx: Context, text: String) {
        val f = file(ctx)
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val entry = "==== $time | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) | " +
            "${Build.MANUFACTURER} ${Build.MODEL}\n$text\n\n"
        f.writeText(((if (f.exists()) f.readText() else "") + entry).takeLast(MAX_CHARS))
    }

    fun share(ctx: Context) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, file(ctx).readText())
        ctx.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
