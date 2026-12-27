package com.example.fangbianjizhang.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.example.fangbianjizhang.domain.model.ThemeMode
import com.example.fangbianjizhang.domain.repository.LedgerCounts
import com.example.fangbianjizhang.ui.navigation.Routes
import java.text.DateFormat
import java.util.Date

@Composable
fun SettingsScreen(
    navController: NavController,
    viewModel: SettingsViewModel = hiltViewModel(),
    updateViewModel: UpdateViewModel = hiltViewModel(),
    checkRequested: Boolean = false,
    onCheckHandled: () -> Unit = {}
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val updateState by updateViewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(checkRequested) {
        if (checkRequested) {
            updateViewModel.checkUpdate()
            onCheckHandled()
        }
    }
    val backup by viewModel.backup.collectAsStateWithLifecycle()
    var showThemeDialog by remember { mutableStateOf(false) }
    var showCurrencyDialog by remember { mutableStateOf(false) }
    var showAboutDialog by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        uri?.let(viewModel::exportJson)
    }

    val csvLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri -> uri?.let(viewModel::exportCsv) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri?.let(viewModel::preview)
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        item { SectionHeader("功能") }
        item { SettingsItem("账户管理") { navController.navigate(Routes.ACCOUNT_MANAGE) } }
        item { SettingsItem("分类管理") { navController.navigate(Routes.CATEGORY_MANAGE) } }
        item { SettingsItem("预算设置") { navController.navigate(Routes.BUDGET_SETTING) } }
        item { SettingsItem("定期扣款") { navController.navigate(Routes.RECURRING_MANAGE) } }

        item { SectionHeader("通用") }
        item {
            SettingsItem("主题", state.theme.displayName()) {
                showThemeDialog = true
            }
        }
        item { SettingsItem("货币符号", state.currencySymbol) { showCurrencyDialog = true } }
        // "每月起始日"设置暂未在统计口径中实现，先移除入口避免"设了不生效"的误导

        item { SectionHeader("数据") }
        item { SettingsItem("导出账本备份") { exportLauncher.launch("fangbianjizhang_backup.json") } }
        item { SettingsItem("导出全部流水（CSV）") { csvLauncher.launch("fangbianjizhang_transactions.csv") } }
        item { SettingsItem("从备份恢复整个账本") { importLauncher.launch(arrayOf("application/json")) } }
        if (backup.recovery.hasUpgradeSnapshot) {
            item { SettingsItem("预览升级前快照", "正常升级无需恢复", onClick = viewModel::previewUpgradeSnapshot) }
        }
        if (backup.recovery.hasPrevious) {
            item { SettingsItem("恢复上一次的账本") { viewModel.preview() } }
        }
        if (backup.recovery.preferencesPending) {
            item { SettingsItem("重试恢复设置", onClick = viewModel::retryPreferences) }
        }

        item { SectionHeader("其他") }
        item {
            Row(
                Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("自动检查更新")
                Switch(
                    checked = state.autoCheckUpdate,
                    onCheckedChange = { viewModel.setAutoCheckUpdate(it) }
                )
            }
        }
        item { SettingsItem("手动检查更新") { updateViewModel.checkUpdate() } }
        item { SettingsItem("关于", "v${updateViewModel.currentVersion}") { showAboutDialog = true } }
    }

    if (showThemeDialog) {
        ThemeDialog(
            current = state.theme,
            onSelect = { viewModel.setTheme(it); showThemeDialog = false },
            onDismiss = { showThemeDialog = false }
        )
    }

    if (showCurrencyDialog) {
        CurrencyDialog(
            current = state.currencySymbol,
            onSelect = { viewModel.setCurrency(it); showCurrencyDialog = false },
            onDismiss = { showCurrencyDialog = false }
        )
    }

    BackupDialogs(backup, viewModel)

    if (showAboutDialog) {
        AboutDialog(
            version = updateViewModel.currentVersion,
            onDismiss = { showAboutDialog = false }
        )
    }

    UpdateDialog(updateState, updateViewModel)
}

private fun LedgerCounts.description() =
    "$accounts 个账户，$categories 个分类，$transactions 笔流水，$budgets 条预算，$templates 个定期模板，$calibrations 条校准记录，$netAssetSnapshots 个净资产快照"

@Composable
private fun BackupDialogs(state: BackupUiState, vm: SettingsViewModel) {
    state.busy?.let { progress ->
        AlertDialog(
            onDismissRequest = {}, confirmButton = {},
            text = { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(progress)
                LinearProgressIndicator(Modifier.fillMaxWidth())
            } }
        )
    }
    state.preview?.let { plan ->
        val format = DateFormat.getDateTimeInstance()
        val date = format.format(Date(plan.exportedAt))
        val changes = plan.upgradeSchedule
        AlertDialog(
            onDismissRequest = vm::dismissBackup,
            title = { Text(if (changes != null) "恢复升级前的整个账本？" else "恢复整个账本？") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (changes != null) {
                        Text("正常升级无需恢复。恢复后，快照之后新增的流水和修改将从当前账本中丢失。",
                            color = MaterialTheme.colorScheme.error)
                    }
                    Text("当前账本\n${plan.current.description()}")
                    Text("备份于 $date\n${plan.incoming.description()}")
                    Text("数量包括已删除记录。当前账本将被完整替换，不会与备份合并。")
                    Text("恢复前会在本机保留当前账本的副本，仅保留最近一次。")
                    if (!changes.isNullOrEmpty()) {
                        Text("以下定期扣款将跳过已到期的各期，不会补扣。请核对后按需手动补记。")
                        changes.forEach { change ->
                            Text("${change.name}\n原定 ${format.format(Date(change.due))}\n下一期 ${format.format(Date(change.next))}")
                        }
                    }
                    plan.warnings.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton(onClick = vm::confirmRestore) { Text("替换并恢复") } },
            dismissButton = { TextButton(onClick = vm::dismissBackup) { Text("取消") } }
        )
    }
    state.message?.let { message ->
        AlertDialog(
            onDismissRequest = vm::dismissBackup, text = { Text(message) },
            confirmButton = { TextButton(onClick = vm::dismissBackup) { Text("知道了") } }
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)
    )
}

@Composable
private fun SettingsItem(title: String, value: String = "", onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (value.isNotEmpty()) Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun ThemeDialog(current: ThemeMode, onSelect: (ThemeMode) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择主题") },
        text = {
            Column {
                ThemeMode.entries.forEach { mode ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onSelect(mode) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = mode == current, onClick = { onSelect(mode) })
                        Spacer(Modifier.width(8.dp))
                        Text(mode.displayName())
                    }
                }
            }
        },
        confirmButton = {}
    )
}

private fun ThemeMode.displayName() = when (this) {
    ThemeMode.LIGHT -> "浅色"
    ThemeMode.DARK -> "深色"
    ThemeMode.SYSTEM -> "跟随系统"
}

@Composable
private fun CurrencyDialog(current: String, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    val options = listOf("¥" to "人民币", "$" to "美元", "€" to "欧元", "£" to "英镑")
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择货币符号") },
        text = {
            Column {
                options.forEach { (symbol, name) ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onSelect(symbol) }.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = symbol == current, onClick = { onSelect(symbol) })
                        Spacer(Modifier.width(8.dp))
                        Text("$symbol $name")
                    }
                }
            }
        },
        confirmButton = {}
    )
}

@Composable
private fun AboutDialog(version: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("方便记账 v$version") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("GitHub 开源地址：")
                SelectionContainer {
                    Text(
                        "github.com/collgreen/fangbianjizhang",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    "本项目永久免费、完全开源。\n\n" +
                    "没有广告，没有会员，没有「尊贵的VIP才能记超过100笔」这种离谱操作。\n\n" +
                    "你的每一分钱都应该被好好记录，而不是先花钱买个记账App。\n\n" +
                    "如果觉得好用，给个 Star 就是最好的支持 ⭐",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("知道了") } }
    )
}

@Composable
private fun UpdateDialog(state: UpdateUiState, vm: UpdateViewModel) {
    when (state) {
        UpdateUiState.Idle -> Unit
        UpdateUiState.Checking -> AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text("正在检查更新") },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = vm::dismiss) { Text("取消") } }
        )
        UpdateUiState.Unavailable -> AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text("暂时无法检查更新") },
            text = { Text("未能获取有效的版本信息，请检查网络或稍后重试。") },
            confirmButton = { TextButton(onClick = vm::checkUpdate) { Text("重试") } },
            dismissButton = { TextButton(onClick = vm::dismiss) { Text("关闭") } }
        )
        UpdateUiState.Current -> AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text("检查更新") },
            text = { Text("当前已是最新版本") },
            confirmButton = { TextButton(onClick = vm::dismiss) { Text("确定") } }
        )
        is UpdateUiState.Available -> AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text(if (state.failed) "更新包下载或校验失败" else "发现新版本 v${state.release.version}") },
            text = {
                Text(if (state.failed) "未安装更新，请检查网络和剩余空间后重试。"
                     else "当前版本 v${vm.currentVersion}。下载并校验完成后，由你确认是否安装。")
            },
            confirmButton = { TextButton(onClick = vm::download) { Text(if (state.failed) "重新下载" else "下载更新") } },
            dismissButton = { TextButton(onClick = vm::dismiss) { Text("取消") } }
        )
        is UpdateUiState.Downloading -> AlertDialog(
            onDismissRequest = {},
            title = { Text("正在下载并校验更新") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (state.progress in 1..99) {
                        LinearProgressIndicator(progress = { state.progress / 100f }, modifier = Modifier.fillMaxWidth())
                        Text("${state.progress}%")
                    } else LinearProgressIndicator(Modifier.fillMaxWidth())
                }
            },
            confirmButton = {}
        )
        is UpdateUiState.Verified -> AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text(if (state.failed) "无法打开系统安装程序" else "更新包已通过校验") },
            text = { Text(if (state.failed) "请检查系统安装权限后重试。" else "是否安装 v${state.version}？请先保存正在编辑的记录。") },
            confirmButton = { TextButton(onClick = vm::install) { Text(if (state.failed) "重试" else "安装更新") } },
            dismissButton = { TextButton(onClick = vm::dismiss) { Text("稍后再说") } }
        )
    }
}
