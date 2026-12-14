package com.wds.storage.update

/**
 * So sánh phiên bản giữa tag của GitHub Release và bản đang cài. Thuần Kotlin (không dùng Android) nên kiểm thử đơn vị được.
 *
 * Hai kiểu tag được hiểu:
 *  - `build-123`: số build do CI đánh (GITHUB_RUN_NUMBER), khớp versionCode của APK → so số với versionCode đang cài.
 *    Đây là kiểu workflow của dự án đang dùng.
 *  - `v1.4`, `1.4.2`: phiên bản dạng số chấm → so với versionName đang cài.
 * Tag không thuộc kiểu nào (vd. `latest`, `nightly`) thì coi như không so sánh được và KHÔNG báo có bản mới.
 */
object UpdateVersion {
    private val BUILD_TAG = Regex("^build-(\\d{1,9})$")
    private val DOTTED = Regex("^v?(\\d+(?:\\.\\d+){0,3})")

    fun buildOf(tag: String): Long? = BUILD_TAG.find(tag.trim())?.groupValues?.get(1)?.toLongOrNull()

    fun parseDotted(v: String): List<Int>? {
        val m = DOTTED.find(v.trim()) ?: return null
        val parts = m.groupValues[1].split('.').map { it.toIntOrNull() ?: return null }
        return parts
    }

    /** <0 nếu a < b, 0 nếu bằng, >0 nếu a > b; thiếu phần nào coi là 0 (1.4 == 1.4.0). */
    fun compareDotted(a: List<Int>, b: List<Int>): Int {
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    fun isNewer(tag: String, installedName: String, installedCode: Long): Boolean {
        buildOf(tag)?.let { return it > installedCode }
        val remote = parseDotted(tag) ?: return false
        val local = parseDotted(installedName) ?: return false
        return compareDotted(remote, local) > 0
    }
}
