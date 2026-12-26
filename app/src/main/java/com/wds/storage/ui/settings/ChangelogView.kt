package com.wds.storage.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.wds.storage.Loc
import com.wds.storage.R

/** Lấy phần của một phiên bản trong CHANGELOG.md. */
private fun section(all: String, version: String): String =
    all.lineSequence().dropWhile { it.trim() != "## $version" }.drop(1).takeWhile { !it.startsWith("## ") }.joinToString("\n")

/** Chỉ giữ ngôn ngữ đang dùng và bỏ ký hiệu markdown. */
private fun clean(text: String, vietnamese: Boolean): String {
    val vi = "**Tiếng Việt**"
    val en = "**English**"
    val part = if (vi in text && en in text) {
        if (vietnamese) text.substringAfter(vi).substringBefore(en) else text.substringAfter(en)
    } else text
    return part.lines().joinToString("\n") { line ->
        line.trim().replace("**", "").removePrefix("## ").let {
            if (it.startsWith("- ")) "• " + it.drop(2) else it.removeSurrounding("*")
        }
    }.trim()
}

@Composable
fun ChangelogView(newNotes: String?, installed: String) {
    val ctx = LocalContext.current
    val vietnamese = Loc.t(R.string.usbg_close) == "Đóng"
    val own = remember(installed) {
        runCatching { section(ctx.assets.open("CHANGELOG.md").bufferedReader().use { it.readText() }, installed) }.getOrDefault("")
    }
    val text = clean(newNotes ?: own, vietnamese)
    if (text.isEmpty()) return
    Text(Loc.t(if (newNotes != null) R.string.cl_new else R.string.cl_current), style = MaterialTheme.typography.titleSmall)
    Text(text, style = MaterialTheme.typography.bodySmall)
}
