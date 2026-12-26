package com.wds.storage.ui.theme

import android.content.Context
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.util.Calendar
import kotlinx.coroutines.delay

enum class AutoStyle { SYSTEM, SUN, CUSTOM }

/** Lịch cho chế độ "Tự động". Giờ lưu dạng số phút tính từ 0:00. */
object ThemeSchedule {
    var style by mutableStateOf(AutoStyle.SYSTEM); private set
    var lightAt by mutableStateOf(7 * 60); private set
    var darkAt by mutableStateOf(22 * 60); private set

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("wds_theme", Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val p = prefs(ctx)
        style = AutoStyle.entries.firstOrNull { it.name == p.getString("auto", null) } ?: AutoStyle.SYSTEM
        lightAt = p.getInt("lightAt", 7 * 60)
        darkAt = p.getInt("darkAt", 22 * 60)
    }

    fun set(ctx: Context, style: AutoStyle = this.style, lightAt: Int = this.lightAt, darkAt: Int = this.darkAt) {
        this.style = style; this.lightAt = lightAt; this.darkAt = darkAt
        prefs(ctx).edit().putString("auto", style.name).putInt("lightAt", lightAt).putInt("darkAt", darkAt).apply()
    }

    fun isDark(now: Int, light: Int, dark: Int): Boolean =
        if (light <= dark) now < light || now >= dark else now >= dark && now < light
}

private fun nowMinutes() = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }

@Composable
fun rememberAutoDark(): Boolean {
    val ctx = LocalContext.current
    remember(ctx) { ThemeSchedule.load(ctx) }
    val system = isSystemInDarkTheme()
    val now by produceState(nowMinutes()) {
        while (true) { value = nowMinutes(); delay(10_000) }
    }
    return when (ThemeSchedule.style) {
        AutoStyle.SYSTEM -> system
        // Mặt trời lặn/mọc: xấp xỉ 18:00 và 06:00, không dùng vị trí.
        AutoStyle.SUN -> ThemeSchedule.isDark(now, 6 * 60, 18 * 60)
        AutoStyle.CUSTOM -> ThemeSchedule.isDark(now, ThemeSchedule.lightAt, ThemeSchedule.darkAt)
    }
}
