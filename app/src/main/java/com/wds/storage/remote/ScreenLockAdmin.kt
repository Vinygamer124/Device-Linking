package com.wds.storage.remote

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.wds.storage.Loc
import com.wds.storage.R

/**
 * Quyền quản trị thiết bị CHỈ với chính sách khoá màn hình (force-lock): tắt màn hình không cần trợ năng hay Shizuku.
 * Chủ máy bật một lần, giữ nguyên qua khởi động lại. Muốn gỡ app phải tắt quyền này trước.
 */
class ScreenLockAdmin : DeviceAdminReceiver() {
    companion object {
        private fun component(ctx: Context) = ComponentName(ctx, ScreenLockAdmin::class.java)

        private fun manager(ctx: Context) = ctx.getSystemService(DevicePolicyManager::class.java)

        fun isActive(ctx: Context): Boolean = manager(ctx)?.isAdminActive(component(ctx)) == true

        /** Phải mở từ Activity (không kèm FLAG_ACTIVITY_NEW_TASK). */
        fun enableIntent(ctx: Context): Intent = Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component(ctx))
            .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, Loc.t(R.string.admin_lock_explain))

        fun disable(ctx: Context) {
            runCatching { manager(ctx)?.removeActiveAdmin(component(ctx)) }
        }

        fun lock(ctx: Context): Boolean = isActive(ctx) && runCatching { manager(ctx)!!.lockNow() }.isSuccess
    }
}
