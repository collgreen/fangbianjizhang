package com.example.fangbianjizhang.ui.statistics

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.fangbianjizhang.ui.theme.ExpenseRed
import com.example.fangbianjizhang.ui.theme.IncomeGreen
import com.example.fangbianjizhang.util.AmountFormatter

@Composable
internal fun ReportComparison(state: StatisticsUiState) {
    val period = state.period
    val comparisons = state.report.comparisons
    var selected by rememberSaveable(period.dates) { mutableIntStateOf(0) }
    val (reference, totals) = comparisons.getOrNull(selected) ?: comparisons.firstOrNull() ?: return
    val current = state.report.current
    val maximum = maxOf(current.income, current.expense, totals.income, totals.expense).coerceAtLeast(1L)
    val baseLabel = if (reference.label == "环比") "上期" else "去年同期"
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("收支对比", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                if (comparisons.size == 1) {
                    Caption(reference.label)
                } else {
                    comparisons.forEachIndexed { index, comparison ->
                        FilterChip(selected = index == selected, onClick = { selected = index },
                            label = { Text(comparison.period.label) })
                    }
                }
            }
            Caption("$baseLabel · ${reference.dates.start} 至 ${reference.dates.endInclusive}")
            if (reference.adjustedLeapDay) Caption("闰日 2 月 29 日按去年 2 月 28 日对比")
            if (comparisons.size == 1 && reference.label == "环比") Caption("去年同期与本期重叠，仅显示环比")
            if (current.empty) Caption("本期无收支记录")
            if (totals.empty) Caption("${baseLabel}无收支记录")
            if (!current.empty || !totals.empty) {
                listOf(StatType.INCOME to IncomeGreen, StatType.EXPENSE to ExpenseRed).forEach { (type, color) ->
                    val income = type == StatType.INCOME
                    val amount = if (income) current.income else current.expense
                    val base = if (income) totals.income else totals.expense
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(type.label, style = MaterialTheme.typography.titleSmall)
                        if (!current.empty && !totals.empty) Caption(changeLabel(amount, base, false))
                    }
                    if (!current.empty) AmountBar("本期", amount, maximum, color)
                    if (!totals.empty) AmountBar(baseLabel, base, maximum, color.copy(alpha = 0.48f))
                }
            }
            if (period.today < period.dates.endInclusive) Caption("本期尚未结束，按所选全期的已记账金额对比")
            Caption("支出含转账手续费，收支不含转账和借贷本金。")
        }
    }
}

@Composable
private fun AmountBar(label: String, amount: Long, maximum: Long, color: Color) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.width(56.dp), style = MaterialTheme.typography.bodySmall)
        Box(Modifier.weight(1f).height(10.dp).background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth((amount.toFloat() / maximum).coerceIn(0f, 1f))
                .background(color, CircleShape))
        }
        Text(AmountFormatter.toDisplayWithSymbol(amount), Modifier.width(96.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.End, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun Caption(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
