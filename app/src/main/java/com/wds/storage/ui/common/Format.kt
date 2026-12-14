package com.wds.storage.ui.common

import androidx.annotation.StringRes
import com.wds.storage.R
import com.wds.storage.Loc
import java.text.DateFormat
import java.util.Date
import java.util.Locale

fun formatBytes(bytes: Long?): String {
    if (bytes == null) return "—"
    if (bytes < 1024) return "$bytes B"
    val units = arrayOf("KB", "MB", "GB", "TB")
    var v = bytes.toDouble()
    var i = -1
    do {
        v /= 1024
        i++
    } while (v >= 1024 && i < units.lastIndex)
    return String.format(Locale.getDefault(), "%.1f %s", v, units[i])
}

fun formatSpeed(bps: Long): String = if (bps <= 0) "—" else "${formatBytes(bps)}/s"

fun formatEta(remainingBytes: Long, bps: Long): String {
    if (bps <= 0 || remainingBytes <= 0) return "—"
    val s = remainingBytes / bps
    return when {
        s < 60 -> "${s}s"
        s < 3600 -> "${s / 60}p ${s % 60}s"
        else -> "${s / 3600}g ${(s % 3600) / 60}p"
    }
}

/** "5 phút trước", "Hôm qua"... theo ngôn ngữ máy. */
fun formatRelative(ts: Long): String =
    android.text.format.DateUtils.getRelativeTimeSpanString(
        ts, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS,
    ).toString()

fun formatDate(ts: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(ts))

enum class FileCategory(@StringRes val labelRes: Int) {
    ALL(R.string.all), VIDEO(R.string.video), IMAGE(R.string.photos), DOCUMENT(R.string.documents), OTHER(R.string.other);

    val label: String get() = Loc.t(labelRes)

    companion object {
        fun of(mime: String): FileCategory = when {
            mime.startsWith("video/") -> VIDEO
            mime.startsWith("image/") -> IMAGE
            mime == "application/pdf" || mime.startsWith("text/") ||
                mime.contains("document") || mime.contains("msword") ||
                mime.contains("spreadsheet") || mime.contains("presentation") -> DOCUMENT
            else -> OTHER
        }
    }
}
