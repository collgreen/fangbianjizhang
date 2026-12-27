package com.example.fangbianjizhang.ui.statistics

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fangbianjizhang.ui.home.CalendarRefresh
import com.example.fangbianjizhang.data.local.db.dao.TransferFlowStat
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.ui.theme.ExpenseRed
import com.example.fangbianjizhang.ui.theme.IncomeGreen
import com.example.fangbianjizhang.ui.theme.WarningOrange
import com.example.fangbianjizhang.util.AmountFormatter
import java.util.Locale

@Composable
fun StatisticsScreen(viewModel: StatisticsViewModel = hiltViewModel()) {
    CalendarRefresh(viewModel::refreshDate)
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val expandedIds by viewModel.expandedCategories.collectAsStateWithLifecycle()

    if (state.isLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { PeriodSelector(state.period, viewModel) }
        item { SummaryRow(state) }
        item { ReportComparison(state) }
        if (state.report.trend.isNotEmpty()) {
            item { PeriodTrend(state) }
        }
        item { TypeToggle(state.statType, viewModel::setStatType) }
        if (state.statType == StatType.TRANSFER) {
            if (state.transferStats.isNotEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        PieChart(
                            slices = state.transferStats.map { it.total.toFloat() },
                            labels = state.transferStats.map { transferFlowLabel(it) }
                        )
                    }
                }
            }
            item { TransferRanking(state.transferStats) }
        } else {
            item { CategoryTrend(state) }
            if (state.categoryStats.isNotEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        PieChart(
                            slices = state.categoryStats.map { it.total.toFloat() },
                            labels = state.categoryStats.map { it.category_name }
                        )
                    }
                }
            }
            item { CategoryRanking(state, expandedIds, viewModel) }
        }
    }
}

private fun transferFlowLabel(flow: TransferFlowStat): String =
    "${flow.from_account_name}→${flow.to_account_name ?: "?"}"

@Composable
private fun TransferRanking(stats: List<TransferFlowStat>) {
    val total = stats.sumOf { it.total }
    val feeTotal = stats.sumOf { it.fee_total }
    val count = stats.sumOf { it.count }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("转账流向", style = MaterialTheme.typography.titleSmall)
                Text(
                    buildString {
                        append("共${count}笔 ${AmountFormatter.toDisplayWithSymbol(total)}")
                        if (feeTotal > 0) append("  手续费 ${AmountFormatter.toDisplayWithSymbol(feeTotal)}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(10.dp))
            if (stats.isEmpty()) {
                Text("所选期间暂无转账记录", style = MaterialTheme.typography.bodySmall)
            }
            stats.forEachIndexed { i, flow ->
                val pct = if (total > 0) flow.total * 100f / total else 0f
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${i + 1}. ${flow.from_account_name} → ${flow.to_account_name ?: "?"}",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            buildString {
                                append("${flow.count}笔")
                                if (flow.fee_total > 0) {
                                    append(" · 手续费 ${AmountFormatter.toDisplayWithSymbol(flow.fee_total)}")
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        "${AmountFormatter.toDisplayWithSymbol(flow.total)}  ${String.format(Locale.ROOT, "%.0f%%", pct)}",
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                LinearProgressIndicator(
                    progress = { (pct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                )
            }
        }
    }
}

@Composable
private fun PeriodSelector(period: StatisticsPeriod, vm: StatisticsViewModel) {
    var choosingDates by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            PeriodType.entries.forEachIndexed { index, type ->
                SegmentedButton(
                    selected = period.type == type,
                    onClick = {
                        if (type == PeriodType.CUSTOM) choosingDates = true else vm.changePeriod(type)
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, PeriodType.entries.size)
                ) { Text(type.label) }
            }
        }
        if (period.type == PeriodType.CUSTOM) {
            TextButton(onClick = { choosingDates = true }) {
                Text("${period.dates.start} 至 ${period.dates.endInclusive}")
            }
        } else {
            val yearly = period.type == PeriodType.YEAR
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { vm.shiftPeriod(-1) }) { Text("◀") }
                Text(
                    if (yearly) "${period.month.year}年报" else "${period.month.year}年${period.month.monthValue}月报",
                    style = MaterialTheme.typography.headlineSmall
                )
                TextButton(
                    onClick = { vm.shiftPeriod(1) },
                    enabled = period.dates.endInclusive < period.today
                ) { Text("▶") }
            }
        }
    }
    if (choosingDates) {
        RangeDialog(period, onDismiss = { choosingDates = false }) { start, end ->
            vm.selectDates(pickerDate(start), pickerDate(end))
            choosingDates = false
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RangeDialog(period: StatisticsPeriod, onDismiss: () -> Unit, onSelect: (Long, Long) -> Unit) {
    val picker = rememberDateRangePickerState(
        initialSelectedStartDateMillis = period.custom?.start?.toPickerMillis(),
        initialSelectedEndDateMillis = period.custom?.endInclusive?.toPickerMillis(),
        initialDisplayedMonthMillis = (period.custom?.start ?: period.month.atDay(1)).toPickerMillis()
    )
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) { Text("取消") }
                    Text("自定义日期范围", style = MaterialTheme.typography.titleMedium)
                    val start = picker.selectedStartDateMillis
                    val end = picker.selectedEndDateMillis
                    TextButton(enabled = start != null && end != null, onClick = {
                        if (start != null && end != null) onSelect(start, end)
                    }) { Text("确定") }
                }
                DateRangePicker(state = picker, modifier = Modifier.weight(1f), title = null)
            }
        }
    }
}

@Composable
private fun PeriodTrend(state: StatisticsUiState) {
    val yearly = state.period.type == PeriodType.YEAR
    var expanded by rememberSaveable(yearly) { mutableStateOf(yearly) }
    val trend = state.report.trend
    val largest = trend.maxOf { maxOf(it.totals.income, it.totals.expense) }.coerceAtLeast(1)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(if (yearly) "月度趋势 · 按全年 12 个月计算月均" else "每日收支",
                    Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "收起" else "展开")
            }
            if (yearly) {
                Text("月均收入 ${AmountFormatter.toDisplayWithSymbol((state.totalIncome + 6) / 12)}",
                    style = MaterialTheme.typography.bodySmall, color = IncomeGreen)
                Text("月均支出 ${AmountFormatter.toDisplayWithSymbol((state.totalExpense + 6) / 12)}",
                    style = MaterialTheme.typography.bodySmall, color = ExpenseRed)
            }
            if (expanded) trend.forEach { point ->
                val row = point.totals
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(point.label, Modifier.width(38.dp), style = MaterialTheme.typography.bodySmall)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        LinearProgressIndicator(
                            progress = { row.income.toFloat() / largest },
                            color = IncomeGreen,
                            modifier = Modifier.fillMaxWidth().height(5.dp)
                        )
                        LinearProgressIndicator(
                            progress = { row.expense.toFloat() / largest },
                            color = ExpenseRed,
                            modifier = Modifier.fillMaxWidth().height(5.dp)
                        )
                    }
                    Column(Modifier.padding(start = 10.dp), horizontalAlignment = Alignment.End) {
                        Text("收 ${AmountFormatter.toDisplayWithSymbol(row.income)}", color = IncomeGreen,
                            style = MaterialTheme.typography.labelSmall)
                        Text("支 ${AmountFormatter.toDisplayWithSymbol(row.expense)}", color = ExpenseRed,
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun SummaryRow(state: StatisticsUiState) {
    val balance = state.totalIncome - state.totalExpense
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("收入", style = MaterialTheme.typography.labelMedium)
                Text(AmountFormatter.toDisplayWithSymbol(state.totalIncome), color = IncomeGreen, fontWeight = FontWeight.SemiBold)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("支出", style = MaterialTheme.typography.labelMedium)
                Text(AmountFormatter.toDisplayWithSymbol(state.totalExpense), color = ExpenseRed, fontWeight = FontWeight.SemiBold)
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("结余", style = MaterialTheme.typography.labelMedium)
                Text(AmountFormatter.toDisplayWithSymbol(balance), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun TypeToggle(current: StatType, onSelect: (StatType) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        StatType.entries.forEachIndexed { i, type ->
            if (i > 0) Spacer(Modifier.width(8.dp))
            FilterChip(
                selected = current == type,
                onClick = { onSelect(type) },
                label = { Text(type.label) }
            )
        }
    }
}

@Composable
private fun CategoryRanking(
    state: StatisticsUiState,
    expandedIds: Set<Long>,
    viewModel: StatisticsViewModel
) {
    val total = state.categoryStats.sumOf { it.total }
    val isExpense = state.statType == StatType.EXPENSE
    val hasBudget = isExpense && state.budgetMode != BudgetMode.NONE && state.totalBudget > 0
    Card(Modifier.fillMaxWidth()) {
        Column(
            Modifier.padding(14.dp).animateContentSize(spring(stiffness = Spring.StiffnessLow))
        ) {
            Text("分类排行", style = MaterialTheme.typography.titleSmall)

            if (hasBudget) {
                Spacer(Modifier.height(8.dp))
                BudgetOverview(totalBudget = state.totalBudget, totalSpent = state.totalExpense)
            }

            Spacer(Modifier.height(10.dp))
            if (state.categoryStats.isEmpty()) {
                Text("暂无数据", style = MaterialTheme.typography.bodySmall)
            }
            state.categoryStats.forEachIndexed { i, cat ->
                val pct = if (total > 0) cat.total * 100f / total else 0f
                val canExpand = cat.category_id > 0
                val isExpanded = canExpand && expandedIds.contains(cat.category_id)
                val catBudget = if (isExpense && state.budgetMode == BudgetMode.PER_CATEGORY)
                    state.categoryBudgets[cat.category_id] else null
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .clickable(enabled = canExpand) { viewModel.toggleCategoryExpand(cat.category_id) }
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}. ${cat.category_name}", style = MaterialTheme.typography.bodyMedium)
                        if (canExpand) Icon(
                            if (isExpanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        "${AmountFormatter.toDisplayWithSymbol(cat.total)}  ${String.format(Locale.ROOT, "%.0f%%", pct)}",
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                LinearProgressIndicator(
                    progress = { (pct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp))
                )
                if (catBudget != null && catBudget > 0) {
                    CategoryBudgetRow(spent = cat.total, budget = catBudget)
                }
                if (isExpanded) {
                    SubCategoryList(cat.category_id, cat.total, viewModel)
                }
            }
        }
    }
}

@Composable
private fun BudgetOverview(totalBudget: Long, totalSpent: Long) {
    val remaining = totalBudget - totalSpent
    val ratio = totalSpent.toFloat() / totalBudget
    val progressColor = when {
        ratio > 1f -> ExpenseRed
        ratio > 0.8f -> WarningOrange
        else -> MaterialTheme.colorScheme.primary
    }
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("总预算", style = MaterialTheme.typography.labelMedium)
            Text(AmountFormatter.toDisplayWithSymbol(totalBudget), style = MaterialTheme.typography.labelMedium)
        }
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { ratio.coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            color = progressColor,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                "已用 ${AmountFormatter.toDisplayWithSymbol(totalSpent)}",
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                if (remaining >= 0) "剩余 ${AmountFormatter.toDisplayWithSymbol(remaining)}"
                else "超支 ${AmountFormatter.toDisplayWithSymbol(-remaining)}",
                style = MaterialTheme.typography.bodySmall,
                color = if (remaining >= 0) MaterialTheme.colorScheme.primary else ExpenseRed
            )
        }
    }
}

@Composable
private fun CategoryBudgetRow(spent: Long, budget: Long) {
    val remaining = budget - spent
    val ratio = spent.toFloat() / budget
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(
            "预算 ${AmountFormatter.toDisplayWithSymbol(budget)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            if (remaining >= 0) "剩余 ${AmountFormatter.toDisplayWithSymbol(remaining)}"
            else "超支 ${AmountFormatter.toDisplayWithSymbol(-remaining)}",
            style = MaterialTheme.typography.bodySmall,
            color = when {
                ratio > 1f -> ExpenseRed
                ratio > 0.8f -> WarningOrange
                else -> MaterialTheme.colorScheme.primary
            }
        )
    }
}

@Composable
private fun SubCategoryList(parentId: Long, parentTotal: Long, viewModel: StatisticsViewModel) {
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    // remember 固定 Flow 实例：否则每次重组都新建 Flow、重启 Room 订阅；
    val statsFlow = remember(parentId, ui.period, ui.statType) {
        viewModel.getSubCategoryStats(parentId, ui.period, ui.statType)
    }
    val subCategories by statsFlow.collectAsStateWithLifecycle(initialValue = emptyList())

    if (subCategories.isEmpty()) {
        Text(
            "  暂无子分类数据",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, top = 4.dp, bottom = 4.dp)
        )
    } else {
        Column(Modifier.padding(start = 24.dp, top = 4.dp, bottom = 4.dp)) {
            subCategories.forEach { sub ->
                val subPct = if (parentTotal > 0) sub.total * 100f / parentTotal else 0f
                Row(
                    Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        "${sub.category_icon} ${sub.category_name}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "${AmountFormatter.toDisplayWithSymbol(sub.total)}  ${String.format(Locale.ROOT, "%.0f%%", subPct)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                LinearProgressIndicator(
                    progress = { (subPct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(1.5.dp)),
                    color = MaterialTheme.colorScheme.tertiary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerLow
                )
            }
        }
    }
}
