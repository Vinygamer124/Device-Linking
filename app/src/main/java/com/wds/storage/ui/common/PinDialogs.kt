package com.wds.storage.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.wds.storage.WdsApplication
import com.wds.storage.security.PinLock

@Composable
fun rememberPinLock(): PinLock {
    val app = LocalContext.current.applicationContext as WdsApplication
    return app.container.pinLock
}

private fun waitMessage(ms: Long) = "Thử lại sau ${(ms + 999) / 1000} giây"

@Composable
private fun PinField(value: String, label: String, error: String?, onChange: (String) -> Unit) {
    OutlinedTextField(
        value,
        { onChange(it.filter(Char::isDigit).take(PinLock.MAX_LEN)) },
        singleLine = true,
        label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        isError = error != null,
        supportingText = { error?.let { Text(it) } },
    )
}

/** Hộp xác nhận thao tác xóa; nếu đã đặt PIN thì phải nhập đúng PIN mới thực hiện. */
@Composable
fun ConfirmWithPin(
    title: String,
    message: String,
    confirmLabel: String = "Xóa",
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val lock = rememberPinLock()
    val needPin = lock.isSet()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        if (!needPin) {
            onConfirm()
        } else if (lock.lockedForMs() > 0) {
            error = "Đang bị khóa. " + waitMessage(lock.lockedForMs())
        } else if (lock.verify(pin)) {
            onConfirm()
        } else {
            pin = ""
            val w = lock.lockedForMs()
            error = if (w > 0) "Sai PIN. " + waitMessage(w) else "Sai PIN"
        }
    }

    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(message)
                if (needPin) PinField(pin, "Nhập mã PIN", error) { pin = it; error = null }
            }
        },
        confirmButton = { GlassTextButton(onClick = { submit() }) { Text(confirmLabel) } },
        dismissButton = { GlassTextButton(onClick = onDismiss) { Text("Hủy") } },
    )
}

/** Đặt PIN mới hoặc đổi PIN (đang có PIN thì phải nhập PIN cũ). */
@Composable
fun PinSetupDialog(onDismiss: () -> Unit, onDone: () -> Unit) {
    val lock = rememberPinLock()
    val hasOld = lock.isSet()
    var old by remember { mutableStateOf("") }
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        if (hasOld && lock.lockedForMs() > 0) {
            error = "Đang bị khóa. " + waitMessage(lock.lockedForMs())
        } else if (hasOld && !lock.verify(old)) {
            error = "PIN cũ không đúng"
        } else if (!PinLock.valid(a)) {
            error = "PIN gồm ${PinLock.MIN_LEN}-${PinLock.MAX_LEN} chữ số"
        } else if (a != b) {
            error = "Hai lần nhập không khớp"
        } else {
            lock.set(a)
            onDone()
        }
    }

    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (hasOld) "Đổi mã PIN" else "Đặt mã PIN") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasOld) PinField(old, "PIN hiện tại", null) { old = it; error = null }
                PinField(a, "PIN mới (${PinLock.MIN_LEN}-${PinLock.MAX_LEN} chữ số)", null) { a = it; error = null }
                PinField(b, "Nhập lại PIN mới", error) { b = it; error = null }
                Text(
                    "Quên PIN thì không có cách khôi phục ngoài việc gỡ cài đặt app (mất dữ liệu).",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { GlassTextButton(onClick = { submit() }) { Text("Lưu") } },
        dismissButton = { GlassTextButton(onClick = onDismiss) { Text("Hủy") } },
    )
}

/** Màn hình nhập PIN toàn màn (dùng cho màn Quản lý bộ nhớ mở từ Cài đặt Android). */
@Composable
fun PinEntryScreen(onUnlocked: () -> Unit, onCancel: () -> Unit) {
    val lock = rememberPinLock()
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    fun submit() {
        if (lock.lockedForMs() > 0) {
            error = "Đang bị khóa. " + waitMessage(lock.lockedForMs())
        } else if (lock.verify(pin)) {
            onUnlocked()
        } else {
            pin = ""
            val w = lock.lockedForMs()
            error = if (w > 0) "Sai PIN. " + waitMessage(w) else "Sai PIN"
        }
    }

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Quản lý bộ nhớ", style = MaterialTheme.typography.headlineMedium)
        Text("Nhập mã PIN để tiếp tục")
        PinField(pin, "Mã PIN", error) { pin = it; error = null }
        GlassPrimaryButton(onClick = { submit() }) { Text("Mở khóa") }
        GlassTonalButton(onClick = onCancel) { Text("Hủy") }
    }
}
