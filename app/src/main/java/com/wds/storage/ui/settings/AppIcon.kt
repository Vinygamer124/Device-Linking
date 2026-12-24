package com.wds.storage.ui.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.wds.storage.R

/** Biểu tượng trên màn hình chính. Trạng thái được Android lưu theo từng activity-alias nên không cần lưu thêm. */
enum class AppIcon(val alias: String, val label: Int, val background: Int, val foreground: Int) {
    BLUE("com.wds.storage.IconBlue", R.string.app_icon_blue, R.drawable.ic_launcher_blue_background, R.drawable.ic_launcher_blue_foreground),
    DARK("com.wds.storage.IconDark", R.string.app_icon_dark, R.drawable.ic_launcher_dark_background, R.drawable.ic_launcher_dark_foreground),
    CLEAR("com.wds.storage.IconClear", R.string.app_icon_clear, R.drawable.ic_launcher_clear_background, R.drawable.ic_launcher_clear_foreground);

    private fun component(c: Context) = ComponentName(c.packageName, alias)

    companion object {
        fun current(c: Context): AppIcon = entries.firstOrNull {
            c.packageManager.getComponentEnabledSetting(it.component(c)) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } ?: BLUE

        /** Bật mẫu mới TRƯỚC rồi mới tắt các mẫu khác, để không lúc nào app mất lối mở trên màn hình chính. */
        fun set(c: Context, icon: AppIcon) {
            (listOf(icon) + entries.filter { it != icon }).forEach {
                c.packageManager.setComponentEnabledSetting(
                    it.component(c),
                    if (it == icon) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
            }
        }
    }
}
