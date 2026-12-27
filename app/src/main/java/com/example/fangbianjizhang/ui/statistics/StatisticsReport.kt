package com.example.fangbianjizhang.ui.statistics

import com.example.fangbianjizhang.data.local.db.dao.CategoryTotal
import com.example.fangbianjizhang.data.local.db.dao.ReportEntry
import com.example.fangbianjizhang.data.local.db.dao.TransactionDao
import com.example.fangbianjizhang.util.DateUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import javax.inject.Inject

/** 收支、排行和趋势共用一批有效流水。金额到展示百分比前都以分计算。 */
internal data class ReportTotals(
    val incomes: List<CategoryTotal> = emptyList(),
    val expenses: List<CategoryTotal> = emptyList()
) {
    val income = incomes.sumOf { it.total }
    val expense = expenses.sumOf { it.total }
    val empty = incomes.isEmpty() && expenses.isEmpty()

    fun categories(type: StatType) = when (type) {
        StatType.INCOME -> incomes
        StatType.EXPENSE -> expenses
        StatType.TRANSFER -> emptyList()
    }

    fun categoryAmount(type: StatType, id: Long) = categories(type).find { it.category_id == id }?.total ?: 0L
}

internal data class Comparison(val period: ComparisonPeriod, val totals: ReportTotals)
internal data class TrendPoint(val label: String, val totals: ReportTotals)
internal data class StatisticsReport(
    val current: ReportTotals = ReportTotals(),
    val comparisons: List<Comparison> = emptyList(),
    val trend: List<TrendPoint> = emptyList()
)

internal fun changeLabel(current: Long, base: Long, baseEmpty: Boolean, currentEmpty: Boolean = false): String {
    if (baseEmpty) return "— 对比期无收支记录"
    if (currentEmpty) return "— 本期无收支记录"
    if (base == 0L) return "— 基数为零"
    if (current == base) return "持平"
    val delta = BigDecimal.valueOf(current - base).abs().movePointRight(2)
        .divide(BigDecimal.valueOf(base), 1, RoundingMode.HALF_UP)
    val rate = if (delta.signum() == 0) "<0.1" else delta.toPlainString()
    return (if (current > base) "增 " else "减 ") + "$rate%"
}

private fun List<ReportEntry>.totals(): ReportTotals {
    fun categories(type: String) = filter { it.type == type }.groupBy { it.categoryId }.map { (id, rows) ->
        val first = rows.first()
        CategoryTotal(id, first.categoryName, first.categoryIcon, rows.sumOf { it.amount })
    }.sortedByDescending { it.total }
    val fee = sumOf { if (it.type == "TRANSFER") it.amount else 0L }
    return ReportTotals(categories("INCOME"), expenseCategories(categories("EXPENSE"), fee))
}

internal fun StatisticsPeriod.report(entries: List<ReportEntry>): StatisticsReport {
    val current = entries.filter { it.timestamp in bounds.first..bounds.second }
    val comparisons = comparisons().map { reference ->
        val (start, end) = DateUtils.dateRange(reference.dates.start, reference.dates.endInclusive, zone)
        Comparison(reference, entries.filter { it.timestamp in start..end }.totals())
    }
    if (type == PeriodType.CUSTOM) return StatisticsReport(current.totals(), comparisons)
    val yearly = type == PeriodType.YEAR
    val grouped = current.groupBy {
        val date = Instant.ofEpochMilli(it.timestamp).atZone(zone)
        if (yearly) date.monthValue else date.dayOfMonth
    }
    val count = if (yearly) 12 else month.lengthOfMonth()
    val trend = (1..count).map { index ->
        TrendPoint(if (yearly) "${index}月" else "${index}日", grouped[index].orEmpty().totals())
    }
    return StatisticsReport(current.totals(), comparisons, trend)
}

class StatsRepo @Inject constructor(private val dao: TransactionDao) {
    internal fun report(period: StatisticsPeriod): Flow<StatisticsReport> {
        val (start, end) = period.bounds
        val windows = period.comparisons().map { DateUtils.dateRange(it.dates.start, it.dates.endInclusive, period.zone) }
        val (previousStart, previousEnd) = windows.first()
        val (yearStart, yearEnd) = windows.last()
        return dao.getReportEntries(start, end, previousStart, previousEnd, yearStart, yearEnd)
            .map { period.report(it) }
            .flowOn(Dispatchers.Default)
    }
}
