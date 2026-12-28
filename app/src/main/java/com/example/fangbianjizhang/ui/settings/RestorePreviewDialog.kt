package com.example.fangbianjizhang.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.example.fangbianjizhang.domain.repository.LedgerCounts
import com.example.fangbianjizhang.domain.repository.RestorePlan
import java.text.DateFormat
import java.util.Date

private fun LedgerCounts.description() =
    "$accounts 个账户，$categories 个分类，$transactions 笔流水，$budgets 条预算，$templates 个定期模板，$calibrations 条校准记录，$netAssetSnapshots 个净资产快照"

@Composable
internal fun RestorePreviewDialog(plan: RestorePlan, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    var confirming by remember(plan) { mutableStateOf(false) }
    val format = remember(plan) { DateFormat.getDateTimeInstance() }
    val date = format.format(Date(plan.exportedAt))
    val changes = plan.upgradeSchedule
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn)
    ) {
        Surface(
            Modifier.padding(16.dp).widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(0.94f),
            shape = MaterialTheme.shapes.extraLarge
        ) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text(if (changes != null) "恢复升级前的整个账本？" else "恢复整个账本？",
                    Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
                LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    item {
                        val notice = if (changes != null) "正常升级无需恢复。" else ""
                        Text("${notice}当前账本将被完整替换，不会与备份合并。请先核对校准金额和新增流水。",
                            color = MaterialTheme.colorScheme.error)
                    }
                    item { Text("当前账本\n${plan.current.description()}") }
                    item { Text("备份于 $date\n${plan.incoming.description()}") }
                    item { Text("数量包括已删除记录。恢复前会在本机保留当前账本的副本，仅保留最近一次。") }
                    items(plan.warnings) { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (!changes.isNullOrEmpty()) {
                        item { Text("以下定期扣款将跳过已到期的各期，不会补扣。请核对后按需手动补记。") }
                        items(changes) { change ->
                            Text("${change.name}\n原定 ${format.format(Date(change.due))}\n下一期 ${format.format(Date(change.next))}")
                        }
                    }
                    item {
                        Text("逐项差异（${plan.differences.size}）· 当前 → 备份", style = MaterialTheme.typography.titleMedium)
                    }
                    if (plan.differences.isEmpty()) {
                        item { Text("备份与当前账本的业务数据一致。") }
                    } else {
                        items(plan.differences) { difference -> Text(difference, style = MaterialTheme.typography.bodyMedium) }
                    }
                }
                HorizontalDivider()
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    TextButton(onClick = { confirming = true }) { Text("下一步") }
                }
            }
        }
    }
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            title = { Text("确认替换当前账本？") },
            text = {
                Text("将恢复 $date 的备份。当前账本中未包含在备份里的流水和校准将会丢失。确认前请核对差异，必要时先导出当前账本。",
                    Modifier.verticalScroll(rememberScrollState()))
            },
            confirmButton = {
                TextButton(onClick = onConfirm) { Text("替换并恢复", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text("返回核对") } }
        )
    }
}
