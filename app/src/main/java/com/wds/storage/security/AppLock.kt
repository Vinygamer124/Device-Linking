package com.wds.storage.security

import android.app.Activity
import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import com.wds.storage.R
import com.wds.storage.Loc

/**
 * Khoá ứng dụng bằng khoá màn hình của máy (vân tay/khuôn mặt nếu hệ thống cho, hoặc PIN/mẫu hình).
 * Đây là khoá GIAO DIỆN: khoá mã hoá không gắn với xác thực, để truyền tệp nền vẫn chạy.
 */
object AppLock {
    private const val GRACE_MS = 60_000L

    @Volatile private var unlocked = false
    @Volatile private var leftAt = 0L
    @Volatile private var started = 0
    private var isEnabled: () -> Boolean = { false }

    /** null nếu máy chưa đặt khoá màn hình. */
    @Suppress("DEPRECATION")
    fun credentialIntent(c: Context): Intent? =
        c.getSystemService(KeyguardManager::class.java)
            ?.createConfirmDeviceCredentialIntent(Loc.t(R.string.app_lock), null)

    fun markUnlocked() {
        unlocked = true
        leftAt = SystemClock.elapsedRealtime()
    }

    fun isLocked(c: Context): Boolean {
        if (!isEnabled()) return false
        // Chủ máy đã bỏ khoá màn hình: không còn gì để xác thực, không tự khoá mình ở ngoài.
        if (c.getSystemService(KeyguardManager::class.java)?.isDeviceSecure != true) return false
        if (unlocked && started == 0 && SystemClock.elapsedRealtime() - leftAt > GRACE_MS) unlocked = false
        return !unlocked
    }

    fun install(app: Application, enabled: () -> Boolean) {
        isEnabled = enabled
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) {
                val locked = a !is LockActivity && isLocked(a)
                started++
                if (enabled()) a.window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                if (locked) a.startActivity(Intent(a, LockActivity::class.java))
            }

            override fun onActivityStopped(a: Activity) {
                started--
                if (started == 0) leftAt = SystemClock.elapsedRealtime()
            }

            override fun onActivityCreated(a: Activity, s: Bundle?) = Unit
            override fun onActivityResumed(a: Activity) = Unit
            override fun onActivityPaused(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, s: Bundle) = Unit
            override fun onActivityDestroyed(a: Activity) = Unit
        })
    }
}

/** Màn hình che phía trên trong lúc chờ xác thực; nội dung bên dưới được giữ nguyên trạng thái. */
class LockActivity : ComponentActivity() {
    private val auth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == RESULT_OK) {
            AppLock.markUnlocked()
            finish()
        } else {
            moveTaskToBack(true)
        }
    }
    private var asking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        asking = savedInstanceState?.getBoolean("asking") ?: false
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                moveTaskToBack(true)
            }
        })
    }

    override fun onResume() {
        super.onResume()
        if (!AppLock.isLocked(this)) return finish()
        if (asking) return
        val intent = AppLock.credentialIntent(this) ?: return finish()
        asking = true
        auth.launch(intent)
    }

    override fun onStop() {
        super.onStop()
        // Quay lại sau khi rời đi thì hỏi lại.
        if (!isChangingConfigurations) asking = false
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("asking", asking)
    }
}
