package com.example.fangbianjizhang.ui.privacy

import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

internal val LocalProtection = staticCompositionLocalOf<AppProtection> { error("缺少隐私保护入口") }

@Composable
internal fun ProtectionSettings() {
    val protection = LocalProtection.current
    val enabled = protection.state.protection?.lock == true
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().toggleable(enabled, enabled = protection.state.pending == null, role = Role.Switch) {
                protection.authenticate(if (it) AuthAction.ENABLE else AuthAction.DISABLE)
            },
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("应用锁", Modifier.weight(1f))
            Switch(checked = enabled, onCheckedChange = null)
        }
        Text("离开应用后再次访问须验证身份。开启和关闭都要验证设备密码。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        protection.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        Column(Modifier.fillMaxWidth().clickable(onClick = protection::togglePrivacy).padding(vertical = 14.dp)) {
            Text("隐私模式")
            Text("立即隐藏全部账务页面，重启后仍隐藏。", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun ProtectionScreen(protection: AppProtection) {
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(28.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when (protection.state.page) {
                AccessPage.UNAVAILABLE -> {
                    Text("暂时无法读取保护设置", style = MaterialTheme.typography.headlineSmall)
                    Button(onClick = protection::reload) { Text("重试") }
                }
                AccessPage.LOCKED -> {
                    val available = protection.state.pending == null
                    Text("应用已锁定", style = MaterialTheme.typography.headlineSmall)
                    Button(enabled = available, onClick = { protection.authenticate(AuthAction.UNLOCK) }) {
                        Text("使用设备密码")
                    }
                    if (Build.VERSION.SDK_INT >= 28) {
                        OutlinedButton(enabled = available, onClick = {
                            protection.authenticate(AuthAction.UNLOCK, useBiometric = true)
                        }) { Text("使用生物识别") }
                    }
                }
                AccessPage.PRIVATE -> {
                    Text("隐私模式已开启", style = MaterialTheme.typography.headlineSmall)
                    Text("所有账务页面已隐藏。")
                    Button(onClick = protection::togglePrivacy) { Text("退出隐私模式") }
                }
                AccessPage.LEDGER -> Unit
            }
            protection.message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
