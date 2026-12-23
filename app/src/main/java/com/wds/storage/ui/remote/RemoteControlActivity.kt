package com.wds.storage.ui.remote

import com.wds.storage.R
import com.wds.storage.Loc
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.wds.storage.ui.theme.WdsTheme

/**
 * Màn hình điều khiển toàn màn hình THẬT: ẩn thanh hệ thống, giữ sáng màn hình, cho phép xoay, và GHIM màn hình
 * (startLockTask) để cử chỉ vuốt của người xem (vuốt từ trên xuống, vuốt lên về Home, vuốt từ cạnh để Back, đa nhiệm)
 * không thoát được khỏi phiên. Chỉ nút "Thoát" trong thanh công cụ mới bỏ ghim và đóng màn hình này.
 * Ngoài ra loại trừ cử chỉ hệ thống ở hai cạnh để vuốt sát mép không bị hệ thống nuốt (Android 10+).
 */
class RemoteControlActivity : ComponentActivity() {
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(newBase)
        com.wds.storage.ui.theme.DisplayPrefs.overrideFor(newBase)?.let(::applyOverrideConfiguration)
    }

    private var wifi: WifiManager.WifiLock? = null
    private var pinAsked = false
    /** Đã từng ghim thành công: nếu bị tuột (mở khoá, cử chỉ bỏ ghim) thì ghim lại. Người dùng từ chối từ đầu thì không ép. */
    private var wasPinned = false
    private var exiting = false
    private val repin = Runnable {
        if (exiting || isFinishing || !hasWindowFocus()) return@Runnable
        val am = getSystemService(ActivityManager::class.java)
        if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) {
            wasPinned = true
        } else if (wasPinned) {
            runCatching { startLockTask() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val deviceId = intent.getStringExtra(EXTRA_DEVICE_ID)
        if (deviceId == null) {
            finish()
            return
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (Build.VERSION.SDK_INT >= 28) {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            window.attributes = lp
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        enterImmersive()
        excludeSystemGestures()
        val mode = intent.getStringExtra(EXTRA_MODE) ?: "video"
        setContent { WdsTheme { RemoteControlScreen(deviceId, mode, onExit = { exit() }) } }
    }

    override fun onStart() {
        super.onStart()
        @Suppress("DEPRECATION")
        val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
        wifi = applicationContext.getSystemService(WifiManager::class.java)
            .createWifiLock(mode, "wds:remote-ui").apply { setReferenceCounted(false); acquire() }
    }

    override fun onResume() {
        super.onResume()
        pinScreen()
    }

    override fun onStop() {
        wifi?.let { if (it.isHeld) it.release() }
        wifi = null
        super.onStop()
    }

    override fun onDestroy() {
        unpinScreen()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        window.decorView.removeCallbacks(repin)
        if (hasFocus) {
            enterImmersive()
            window.decorView.postDelayed(repin, REPIN_DELAY_MS)
        }
    }

    /** Thoát có chủ ý: bỏ ghim rồi đóng. Đây là đường thoát duy nhất do app cung cấp. */
    private fun exit() {
        exiting = true
        window.decorView.removeCallbacks(repin)
        unpinScreen()
        finish()
    }

    private fun enterImmersive() {
        val c = WindowCompat.getInsetsController(window, window.decorView)
        c.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        c.hide(WindowInsetsCompat.Type.systemBars())
    }

    /** Xin hệ thống ghim màn hình. Lần đầu Android hỏi xác nhận; nếu tính năng bị tắt thì nhắc người dùng bật. */
    private fun pinScreen() {
        if (pinAsked) return
        pinAsked = true
        try {
            val am = getSystemService(ActivityManager::class.java)
            if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) return
            val enabled = Settings.System.getInt(contentResolver, "lock_to_app_enabled", 0) == 1
            if (!enabled) {
                Toast.makeText(
                    this,
                    Loc.t(R.string.to_fully_lock_the_screen_settings),
                    Toast.LENGTH_LONG,
                ).show()
            }
            startLockTask()
        } catch (_: Exception) {
            // Máy không hỗ trợ ghim: vẫn chạy ở chế độ toàn màn hình thường.
        }
    }

    private fun unpinScreen() {
        try {
            val am = getSystemService(ActivityManager::class.java)
            if (am.lockTaskModeState != ActivityManager.LOCK_TASK_MODE_NONE) stopLockTask()
        } catch (_: Exception) {
            // Chưa ghim hoặc không phải do app này ghim.
        }
    }

    /** Hệ thống chỉ cho loại trừ tối đa ~200dp mỗi cạnh; phần vượt tự bị cắt. */
    private fun excludeSystemGestures() {
        if (Build.VERSION.SDK_INT < 29) return
        val v = window.decorView
        v.addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            v.systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t))
        }
    }

    companion object {
        private const val REPIN_DELAY_MS = 600L
        private const val EXTRA_DEVICE_ID = "device_id"
        private const val EXTRA_MODE = "mode"

        /** [mode]: "video" (xem hình thật, cần máy kia ghi màn hình) hoặc "tree" (khung dây, không ghi màn hình). */
        fun intent(ctx: Context, deviceId: String, mode: String = "video"): Intent =
            Intent(ctx, RemoteControlActivity::class.java).putExtra(EXTRA_DEVICE_ID, deviceId).putExtra(EXTRA_MODE, mode)
    }
}
