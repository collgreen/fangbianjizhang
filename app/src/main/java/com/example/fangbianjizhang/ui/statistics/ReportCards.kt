package com.example.fangbianjizhang.ui.statistics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.fangbianjizhang.ui.theme.ExpenseRed
import com.example.fangbianjizhang.ui.theme.IncomeGreen
import com.example.fangbianjizhang.util.AmountFormatter

@Composable
internal fun ReportComparison(state: StatisticsUiState) {
    val period = state.period
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("收支对比", style = MaterialTheme.typography.titleSmall)
            if (period.today < period.dates.endInclusive) {
                Caption("本期尚未结束，按所选全期的已记账金额对比")
            }
            if (state.report.current.empty) Caption("本期无收支记录")
            if (state.report.comparisons.singleOrNull()?.period?.label == "环比") {
                Caption("去年同期与本期重叠，仅显示环比")
            }
            state.report.comparisons.forEach { (reference, totals) ->
                Text(
                    "${reference.label} · ${reference.dates.start} 至 ${reference.dates.endInclusive}",
                    Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelMedium
                )
                if (reference.adjustedLeapDay) Caption("闰日 2 月 29 日按去年 2 月 28 日对比")
                ComparisonLine("收入", state.totalIncome, totals.income, state.report.current.empty, totals.empty)
                ComparisonLine("支出", state.totalExpense, totals.expense, state.report.current.empty, totals.empty)
            }
            Caption("支出含转账手续费，收支不含转账和借贷本金。")
        }
    }
}

@Composable
private fun ComparisonLine(label: String, current: Long, base: Long, currentEmpty: Boolean, baseEmpty: Boolean) {
    val change = changeLabel(current, base, baseEmpty, currentEmpty)
    val amount = if (baseEmpty) "" else "${AmountFormatter.toDisplayWithSymbol(base)}  ·  "
    Caption("$label $amount$change")
}

@Composable
private fun Caption(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun CategoryTrend(state: StatisticsUiState) {
    val report = state.report
    val type = state.statType
    val categories = remember(report, type) {
        // 只在上期出现的分类也可选，避免漏掉本期归零的项目。
        (state.categoryStats + report.comparisons.flatMap { it.totals.categories(type) }).distinctBy { it.category_id }
    }
    if (categories.isEmpty()) return
    var selected by rememberSaveable(type, state.period.dates) { mutableStateOf<Long?>(null) }
    val category = categories.find { it.category_id == selected } ?: categories.first()
    val id = category.category_id
    val current = report.current.categoryAmount(type, id)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("分类趋势 · ${type.label}", style = MaterialTheme.typography.titleSmall)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(categories, key = { it.category_id }) { item ->
                    FilterChip(
                        selected = item.category_id == id,
                        onClick = { selected = item.category_id },
                        label = { Text(item.category_name) }
                    )
                }
            }
            Text("${category.category_name} · 本期 ${AmountFormatter.toDisplayWithSymbol(current)}",
                style = MaterialTheme.typography.bodyMedium)
            report.comparisons.forEach { (reference, totals) ->
                val base = totals.categoryAmount(type, id)
                ComparisonLine(reference.label, current, base, report.current.empty, totals.empty)
            }
            if (report.trend.isNotEmpty() && current > 0L) {
                val amounts = remember(report, type, id) {
                    report.trend.map { it.label to it.totals.categoryAmount(type, id) }
                }
                val largest = amounts.maxOf { it.second }.coerceAtLeast(1)
                val color = if (type == StatType.EXPENSE) ExpenseRed else IncomeGreen
                Caption(if (state.period.type == PeriodType.YEAR) "每月金额 · 左右滑动" else "每日金额 · 左右滑动")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(amounts) { (label, amount) ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(AmountFormatter.toDisplayWithSymbol(amount), style = MaterialTheme.typography.labelSmall)
                            Box(Modifier.height(56.dp), contentAlignment = Alignment.BottomCenter) {
                                Box(Modifier.width(16.dp).height(56.dp * (amount.toFloat() / largest)).background(color))
                            }
                            Caption(label)
                        }
                    }
                }
            }
        }
    }
}
