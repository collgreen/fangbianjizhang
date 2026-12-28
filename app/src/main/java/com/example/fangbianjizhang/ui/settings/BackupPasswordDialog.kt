package com.example.fangbianjizhang.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

@Composable
internal fun BackupExportOptions(onChoose: (Boolean) -> Unit, onDismiss: () -> Unit) {
    var encrypted by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("导出账本备份") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    Modifier.fillMaxWidth().toggleable(encrypted, role = Role.Switch) { encrypted = it },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("用密码加密", Modifier.weight(1f))
                    Switch(checked = encrypted, onCheckedChange = null)
                }
                if (encrypted) {
                    Text("选择保存位置后设置密码。请妥善保管，忘记密码将无法恢复这份备份。")
                } else {
                    Text("任何能打开这个 JSON 文件的人都能看到完整账本。请选择安全的保存位置。",
                        color = MaterialTheme.colorScheme.error)
                }
                Text("此选项仅用于本次导出。定期本地备份仍不加密。", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = { onChoose(encrypted) }) { Text(if (encrypted) "选择保存位置" else "导出未加密备份") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
internal fun BackupPasswordDialog(
    creating: Boolean,
    error: String?,
    onSubmit: (String) -> Unit,
    onDismiss: () -> Unit
) {
    var password by remember { mutableStateOf("") }
    var repeated by remember { mutableStateOf("") }
    fun clear() {
        password = ""
        repeated = ""
    }
    val cancel = { clear(); onDismiss() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { clear() }
    val mismatch = creating && repeated.isNotEmpty() && repeated != password
    val valid = !creating || (password.length >= 8 && password.isNotBlank() && repeated == password)
    AlertDialog(
        onDismissRequest = cancel,
        properties = DialogProperties(dismissOnClickOutside = false, securePolicy = SecureFlagPolicy.SecureOn),
        title = { Text(if (creating) "设置备份密码" else "预览账本备份") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                if (creating) {
                    Text("至少 8 个字符。密码无法找回，应用不会保存密码。取消后所选位置可能留下空文件。")
                } else {
                    Text("加密备份请输入原密码，支持旧版。未加密的 JSON 请留空。预览不会修改账本。")
                }
                // 输入框及其内部编辑状态均不写入系统保存的页面状态。
                CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
                    PasswordField("备份密码", password, if (creating) ImeAction.Next else ImeAction.Done) { password = it }
                    if (creating) {
                        PasswordField("再次输入密码", repeated, ImeAction.Done, mismatch) { repeated = it }
                        if (mismatch) Text("两次输入的密码不一致", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = {
                onSubmit(password)
                clear()
            }) { Text(if (creating) "加密并导出" else "核对并预览") }
        },
        dismissButton = { TextButton(onClick = cancel) { Text("取消") } }
    )
}

@Composable
private fun PasswordField(
    label: String,
    value: String,
    action: ImeAction,
    isError: Boolean = false,
    onValueChange: (String) -> Unit
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = action),
        isError = isError
    )
}
