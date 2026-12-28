package com.example.fangbianjizhang.ui.settings

import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.fangbianjizhang.domain.repository.AutoBackupFrequency
import java.text.DateFormat
import java.util.Date

private val AutoBackupFrequency.label: String
    get() = when (this) {
        AutoBackupFrequency.OFF -> "关闭"
        AutoBackupFrequency.DAILY -> "每日"
        AutoBackupFrequency.WEEKLY -> "每周"
    }

@Composable
internal fun AutoBackupItem(state: AutoBackupUiState, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp)) {
        Text("定期本地备份", style = MaterialTheme.typography.bodyLarge)
        val status = state.status
        if (!state.readFailed) {
            Text(
                status?.let { "${it.frequency.label} · ${it.copies.size} 份有效副本" } ?: "正在核验副本…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        val error = if (state.readFailed) "无法读取本地备份状态" else status?.lastError
        error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun AutoBackupDialog(
    state: AutoBackupUiState,
    onFrequency: (AutoBackupFrequency) -> Unit,
    onCreate: () -> Unit,
    onPreview: (String) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("定期本地备份") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("副本未加密，仅保存在本机应用私有目录。卸载或清除应用数据会删除副本，换机前请另行导出账本备份。")
                val status = state.status
                if (state.readFailed) {
                    Text("无法读取本地备份状态，请稍后重试。", color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onRetry) { Text("重试") }
                } else if (status == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AutoBackupFrequency.entries.forEach { frequency ->
                            FilterChip(
                                selected = frequency == status.frequency,
                                onClick = { if (frequency != status.frequency) onFrequency(frequency) },
                                label = { Text(frequency.label) }
                            )
                        }
                    }
                    Text("开启一个周期后由系统安排首次备份，也可立即创建。仅保留最近 7 份有效副本，关闭后仍保留已有副本。",
                        style = MaterialTheme.typography.bodySmall)
                    status.lastError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    OutlinedButton(onClick = onCreate, modifier = Modifier.fillMaxWidth()) { Text("立即创建本地副本") }
                    if (status.copies.isEmpty()) {
                        Text("暂无有效副本")
                    } else {
                        Text("选择副本预览，确认后才会替换账本。", style = MaterialTheme.typography.labelLarge)
                        val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM)
                        val context = LocalContext.current
                        status.copies.forEachIndexed { index, copy ->
                            TextButton(onClick = { onPreview(copy.id) }, modifier = Modifier.fillMaxWidth()) {
                                val size = Formatter.formatShortFileSize(context, copy.sizeBytes)
                                val prefix = if (index == 0) "最新 · " else ""
                                Text("$prefix${format.format(Date(copy.exportedAt))} · $size")
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("完成") } }
    )
}
