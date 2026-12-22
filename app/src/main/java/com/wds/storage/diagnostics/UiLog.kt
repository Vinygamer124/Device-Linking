package com.wds.storage.diagnostics

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.wds.storage.ui.common.GlassConfig
import io.github.liquidglass.LiquidGlassDiagnostics
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tự xuất log giao diện: cấu hình kính, trạng thái từng LiquidGlassState, cây View và cây semantics (chữ + khung của
 * từng phần tử đã compose). Ghi vào files/ui.log và chép sang Download/wds-ui-latest.txt (Android 10+), ghi đè mỗi lần.
 */
object UiLog {
    private const val MAX_CHARS = 80_000
    private var downloadUri: Uri? = null
    private var lastAt = 0L

    private fun file(ctx: Context) = File(ctx.filesDir, "ui.log")

    /** Gọi từ luồng chính. Bỏ qua nếu vừa ghi trong 800ms. */
    fun dump(view: View, reason: String) {
        val now = System.currentTimeMillis()
        if (now - lastAt < 800) return
        lastAt = now
        runCatching {
            val ctx = view.context.applicationContext
            val text = build(view, reason)
            val f = file(ctx)
            f.writeText(((if (f.exists()) f.readText() else "") + text).takeLast(MAX_CHARS))
            if (Build.VERSION.SDK_INT >= 29) runCatching { copyToDownloads(ctx, f.readBytes()) }
        }
    }

    private fun build(view: View, reason: String): String {
        val sb = StringBuilder()
        val time = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        sb.appendLine("==== $time | $reason | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) | ${Build.MANUFACTURER} ${Build.MODEL}")
        sb.appendLine("Config: LIQUID_BETA=${GlassConfig.LIQUID_BETA} LIVE_BLUR=${GlassConfig.LIVE_BLUR} OPACITY=${GlassConfig.OPACITY}")
        sb.appendLine("Window: ${view.width}x${view.height} density=${view.resources.displayMetrics.density}")
        sb.append(LiquidGlassDiagnostics.dump())
        sb.appendLine("Views:")
        viewTree(view.rootView, 0, sb, intArrayOf(0))
        sb.appendLine("Semantics:")
        runCatching {
            val owner = findOwner(view)
            if (owner == null) sb.appendLine("  (không tìm thấy semanticsOwner)")
            else semantics(owner.unmergedRootSemanticsNode, 0, sb, intArrayOf(0))
        }.onFailure { sb.appendLine("  lỗi: $it") }
        sb.appendLine()
        return sb.toString()
    }

    private fun viewTree(v: View, depth: Int, sb: StringBuilder, count: IntArray) {
        if (count[0]++ > 150 || depth > 12) return
        sb.appendLine(
            "  ${"  ".repeat(depth)}${v.javaClass.simpleName} ${v.width}x${v.height} @(${v.left},${v.top}) " +
                "vis=${v.visibility} alpha=${v.alpha}",
        )
        if (v is ViewGroup) for (i in 0 until v.childCount) viewTree(v.getChildAt(i), depth + 1, sb, count)
    }

    private fun findOwner(v: View): SemanticsOwner? {
        runCatching {
            val m = v.javaClass.getMethod("getSemanticsOwner")
            return m.invoke(v) as? SemanticsOwner
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) findOwner(v.getChildAt(i))?.let { return it }
        return null
    }

    private fun semantics(n: SemanticsNode, depth: Int, sb: StringBuilder, count: IntArray) {
        if (count[0]++ > 400 || depth > 40) return
        val text = n.config.getOrNull(SemanticsProperties.Text)?.joinToString("|") { it.text }
        val b = n.boundsInWindow
        // Chỉ in nút có chữ hoặc có kích thước, để log gọn.
        if (text != null || depth < 6) {
            sb.appendLine(
                "  ${"  ".repeat(minOf(depth, 12))}[${b.left.toInt()},${b.top.toInt()} ${b.width.toInt()}x${b.height.toInt()}]" +
                    (if (text != null) " \"${text.take(40)}\"" else ""),
            )
        }
        n.children.forEach { semantics(it, depth + 1, sb, count) }
    }

    @androidx.annotation.RequiresApi(29)
    private fun copyToDownloads(ctx: Context, bytes: ByteArray) {
        var uri = downloadUri
        if (uri == null) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, "wds-ui-latest.txt")
                put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
            downloadUri = uri
        }
        ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) }
    }
}
