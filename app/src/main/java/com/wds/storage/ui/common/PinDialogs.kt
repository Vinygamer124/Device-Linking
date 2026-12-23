package com.wds.storage.ui.common

import com.wds.storage.R
import com.wds.storage.Loc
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

private fun waitMessage(ms: Long) = Loc.t(R.string.try_again_in_seconds, (ms + 999) / 1000)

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
    confirmLabel: String = Loc.t(R.string.delete_2),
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
            error = Loc.t(R.string.locked) + waitMessage(lock.lockedForMs())
        } else if (lock.verify(pin)) {
            onConfirm()
        } else {
            pin = ""
            val w = lock.lockedForMs()
            error = if (w > 0) Loc.t(R.string.wrong_pin_wait, waitMessage(w)) else Loc.t(R.string.wrong_pin)
        }
    }

    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(message)
                if (needPin) PinField(pin, Loc.t(R.string.enter_pin), error) { pin = it; error = null }
            }
        },
        confirmButton = { GlassTextButton(onClick = { submit() }, enabled = !needPin || PinLock.valid(pin)) { Text(confirmLabel) } },
        dismissButton = { GlassTextButton(onClick = onDismiss) { Text(Loc.t(R.string.cancel_2)) } },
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
            error = Loc.t(R.string.locked) + waitMessage(lock.lockedForMs())
        } else if (hasOld && !lock.verify(old)) {
            error = Loc.t(R.string.incorrect_old_pin)
        } else if (!PinLock.valid(a)) {
            error = Loc.t(R.string.pin_must_be_digits, PinLock.MIN_LEN, PinLock.MAX_LEN)
        } else if (a != b) {
            error = Loc.t(R.string.the_two_entries_don_t_match)
        } else {
            lock.set(a)
            onDone()
        }
    }

    GlassAlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (hasOld) Loc.t(R.string.change_pin) else Loc.t(R.string.set_pin)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (hasOld) PinField(old, Loc.t(R.string.current_pin), null) { old = it; error = null }
                PinField(a, Loc.t(R.string.new_pin_digits, PinLock.MIN_LEN, PinLock.MAX_LEN), null) { a = it; error = null }
                PinField(b, Loc.t(R.string.re_enter_new_pin), error) { b = it; error = null }
                Text(
                    Loc.t(R.string.if_you_forget_the_pin_the),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { GlassTextButton(onClick = { submit() }) { Text(Loc.t(R.string.save)) } },
        dismissButton = { GlassTextButton(onClick = onDismiss) { Text(Loc.t(R.string.cancel_2)) } },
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
            error = Loc.t(R.string.locked) + waitMessage(lock.lockedForMs())
        } else if (lock.verify(pin)) {
            onUnlocked()
        } else {
            pin = ""
            val w = lock.lockedForMs()
            error = if (w > 0) Loc.t(R.string.wrong_pin_wait, waitMessage(w)) else Loc.t(R.string.wrong_pin)
        }
    }

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(Loc.t(R.string.manage_storage), style = MaterialTheme.typography.headlineMedium)
        Text(Loc.t(R.string.enter_your_pin_to_continue))
        PinField(pin, Loc.t(R.string.pin), error) { pin = it; error = null }
        GlassPrimaryButton(onClick = { submit() }, enabled = PinLock.valid(pin)) { Text(Loc.t(R.string.unlock)) }
        GlassTonalButton(onClick = onCancel) { Text(Loc.t(R.string.cancel_2)) }
    }
}
