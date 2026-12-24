package com.wds.storage.ui.common

import android.app.Activity
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.wds.storage.Loc
import com.wds.storage.R
import com.wds.storage.security.AppLock

/**
 * Mọi thao tác MỞ quyền (cho máy khác xem/điều khiển/định vị) phải qua khoá màn hình của chủ máy, để người mượn máy
 * vài phút không bật lén được. Tắt quyền thì không cần. Máy chưa đặt khoá màn hình thì không mở quyền được.
 */
@Composable
fun rememberOwnerConsent(): (() -> Unit) -> Unit {
    val ctx = LocalContext.current
    val pending = remember { mutableStateOf<(() -> Unit)?>(null) }
    val auth = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) pending.value?.invoke()
        pending.value = null
    }
    return { action ->
        val intent = AppLock.credentialIntent(ctx)
        if (intent == null) {
            Toast.makeText(ctx, Loc.t(R.string.consent_needs_screen_lock), Toast.LENGTH_LONG).show()
        } else {
            pending.value = action
            auth.launch(intent)
        }
    }
}
