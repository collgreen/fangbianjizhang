package com.example.fangbianjizhang.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.ui.home.DisplaySettings
import com.example.fangbianjizhang.ui.theme.LedgerRow
import java.time.Year
import com.example.fangbianjizhang.util.AmountFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetSettingScreen(
    onBack: () -> Unit,
    viewModel: BudgetSettingViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmChange by remember { mutableStateOf(false) }
    if (confirmChange) {
        AlertDialog(
            onDismissRequest = { confirmChange = false },
            title = { Text("更改预算模式？") },
            text = { Text("月预算从本月开始生效，年预算仅用于今年。保存将替换已更改的预算设置。") },
            confirmButton = {
                TextButton(onClick = { confirmChange = false; viewModel.save() }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { confirmChange = false }) { Text("取消") } }
        )
    }

    LaunchedEffect(state.saved) {
        if (state.saved) onBack()
    }

    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            viewModel.clearError()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("预算设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                },
                actions = {
                    TextButton(
                        enabled = !state.loading && !state.saving && state.page != BudgetPage.BALANCE,
                        onClick = {
                            if (state.changesMode) {
                                confirmChange = true
                            } else viewModel.save()
                        }
                    ) { Text("保存") }
                }
            )
        }
    ) { padding ->
        if (state.loading || state.saving) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        Column(Modifier.padding(padding).fillMaxSize()) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                BudgetPage.entries.forEachIndexed { index, page ->
                    SegmentedButton(
                        selected = state.page == page,
                        onClick = { viewModel.selectPage(page) },
                        shape = SegmentedButtonDefaults.itemShape(index, BudgetPage.entries.size)
                    ) { Text(page.label) }
                }
            }
            key(state.page) {
                if (state.page == BudgetPage.BALANCE) AnnualBalances(state.month.year, viewModel)
                else BudgetForm(state, viewModel::edit)
            }
        }
    }
}

@Composable
private fun BudgetForm(state: BudgetSettingUiState, edit: (BudgetDraft) -> Unit) {
    val yearly = state.page == BudgetPage.YEAR
    val draft = state.draft
    val period = if (yearly) "全年" else "每月"
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Text(
                if (yearly) "${state.month.year} 年预算" else "${state.month.year} 年 ${state.month.monthValue} 月预算",
                style = MaterialTheme.typography.titleMedium
            )
            Text(
                if (yearly) "仅用于今年，不分摊到各月。年总额优先。分类年预算替代同类的月预算合计，其他分类按月汇总；若月预算设的是总额，分类年费会另加。"
                else "月预算从本月起沿用，按各月生效金额汇总到年度。每年只交一次的费用可在年预算中填写。",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!yearly) {
                val previous = state.previousBudget
                val label = if (previous.mode == BudgetMode.NONE) "未设置预算"
                else "${previous.mode.displayName(false)} ${AmountFormatter.toDisplayWithSymbol(previous.total)}"
                Option("承接上月（$label）", draft.inherit) { edit(draft.copy(inherit = true)) }
            }
            BudgetMode.entries.forEach { mode ->
                Option(mode.displayName(yearly), !draft.inherit && draft.mode == mode) {
                    edit(draft.copy(mode = mode, inherit = false))
                }
            }
        }
        if (draft.inherit) return@LazyColumn
        if (draft.mode == BudgetMode.TOTAL) {
            item {
                BudgetField("${period}总预算（元）", draft.totalBudget) { edit(draft.copy(totalBudget = it)) }
            }
        }
        if (draft.mode == BudgetMode.PER_CATEGORY) {
            items(state.categories, key = { it.id }) { cat ->
                BudgetField("${cat.name}（$period）", draft.categoryBudgets[cat.id].orEmpty()) {
                    edit(draft.copy(categoryBudgets = draft.categoryBudgets + (cat.id to it)))
                }
            }
        }
    }
}

@Composable
private fun Option(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton, onClick = onClick)
        .heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        RadioButton(selected, onClick = null, modifier = Modifier.padding(horizontal = 12.dp))
        Text(label, Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun BudgetField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true, modifier = Modifier.fillMaxWidth()
    )
}

private fun BudgetMode.displayName(yearly: Boolean) = when (this) {
    BudgetMode.NONE -> if (yearly) "仅汇总月预算" else "从本月停用"
    BudgetMode.TOTAL -> "总额预算"
    BudgetMode.PER_CATEGORY -> "分类预算"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AnnualBalanceScreen(
    initialYear: Int,
    onBack: () -> Unit,
    onSetBudget: () -> Unit,
    viewModel: BudgetSettingViewModel = hiltViewModel()
) {
    val context = LocalContext.current
    // 从隐藏金额的首页打开时，临时查看不会更改首页的隐私开关。
    var hidden by remember { mutableStateOf(DisplaySettings(context).value.hidden) }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("年度预算余额") },
            navigationIcon = {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
            },
            actions = { TextButton(onClick = onSetBudget) { Text("设置预算") } }
        )
    }) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            if (hidden) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Button(onClick = { hidden = false }) { Text("仅在本页显示金额") }
                }
            } else {
                AnnualBalances(initialYear, viewModel)
            }
        }
    }
}

@Composable
private fun AnnualBalances(initialYear: Int, viewModel: BudgetSettingViewModel) {
    val currentYear = Year.now().value
    var year by rememberSaveable(initialYear) { mutableIntStateOf(initialYear.coerceIn(1, currentYear)) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        TextButton(enabled = year > 1, onClick = { year-- }) { Text("上一年") }
        Text("$year 年", style = MaterialTheme.typography.titleMedium)
        TextButton(enabled = year < currentYear, onClick = { year++ }) { Text("下一年") }
    }
    key(year) {
        val balances by remember(year) { viewModel.balances(year) }.collectAsStateWithLifecycle(initialValue = null)
        val overview = balances
        val rows = overview?.categories
        LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                if (overview != null && overview.total > 0) {
                    val remaining = overview.total - overview.spent
                    val over = remaining < 0
                    Text(if (over) "全年超出预算 " + AmountFormatter.toDisplayWithSymbol(-remaining)
                        else "全年预算剩余 " + AmountFormatter.toDisplayWithSymbol(remaining),
                        color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.headlineSmall)
                    LedgerRow(Modifier.padding(vertical = 6.dp)) {
                        Text("全年预算 " + AmountFormatter.toDisplayWithSymbol(overview.total))
                        Text("全年支出 " + AmountFormatter.toDisplayWithSymbol(overview.spent))
                    }
                    val note = when {
                        overview.hasAnnualLimit -> "按年总额计算，月分类额度仅供参考。"
                        overview.monthlyLumpSum > 0L -> "含未分配到分类的月总额 " +
                            AmountFormatter.toDisplayWithSymbol(overview.monthlyLumpSum) + "，其余为分类预算。"
                        else -> "同一分类优先使用年预算，其余按月汇总。"
                    }
                    Text(note, style = MaterialTheme.typography.bodyMedium)
                } else if (overview != null) {
                    Text("当前年份未设置预算", style = MaterialTheme.typography.titleMedium)
                    Text("全年支出 " + AmountFormatter.toDisplayWithSymbol(overview.spent))
                }
                Text("全年支出含转账手续费，一级分类支出含子分类。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (rows == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else if (rows.isEmpty()) item { Text("暂无支出分类") }
            else items(rows, key = { it.id }) { row ->
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(row.label, style = MaterialTheme.typography.titleSmall)
                    val budget = row.budget?.let { AmountFormatter.toDisplayWithSymbol(it) } ?: "未设置"
                    Text("年预算 $budget · 已支出 ${AmountFormatter.toDisplayWithSymbol(row.spent)}",
                        style = MaterialTheme.typography.bodyMedium)
                    row.remaining?.let { amount ->
                        val over = amount < 0
                        Text(if (over) "超支 ${AmountFormatter.toDisplayWithSymbol(-amount)}"
                            else "剩余 ${AmountFormatter.toDisplayWithSymbol(amount)}",
                            color = if (over) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.titleMedium)
                    }
                    HorizontalDivider(Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}
