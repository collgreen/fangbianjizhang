package com.example.fangbianjizhang.ui.statistics

import com.example.fangbianjizhang.data.local.db.dao.CategoryTotal
import com.example.fangbianjizhang.domain.model.BudgetHistory
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.model.EffectiveBudget
import com.example.fangbianjizhang.domain.repository.DailySummary
import com.example.fangbianjizhang.util.DateUtils
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset

enum class PeriodType(val label: String) { MONTH("月度"), YEAR("年度"), CUSTOM("自定义") }

data class StatisticsPeriod(
    val today: LocalDate = LocalDate.now(),
    val month: YearMonth = YearMonth.from(today),
    val type: PeriodType = PeriodType.MONTH,
    val custom: ClosedRange<LocalDate>? = null,
    val zone: ZoneId = ZoneId.systemDefault()
) {
    val dates: ClosedRange<LocalDate> = when (type) {
        PeriodType.MONTH -> month.atDay(1)..month.atEndOfMonth()
        PeriodType.YEAR -> LocalDate.of(month.year, 1, 1)..LocalDate.of(month.year, 12, 31)
        PeriodType.CUSTOM -> requireNotNull(custom)
    }
    val bounds = DateUtils.dateRange(dates.start, dates.endInclusive, zone)

    fun shift(step: Long): StatisticsPeriod {
        val next = when (type) {
            PeriodType.MONTH -> month.plusMonths(step)
            PeriodType.YEAR -> month.plusYears(step)
            PeriodType.CUSTOM -> return this
        }
        return copy(month = minOf(next, YearMonth.from(today)))
    }

    fun refresh(date: LocalDate, newZone: ZoneId): StatisticsPeriod {
        val current = YearMonth.from(date)
        val selected = if (month == YearMonth.from(today)) current else minOf(month, current)
        return copy(today = date, month = selected, zone = newZone)
    }

    fun budget(history: BudgetHistory): EffectiveBudget {
        if (type == PeriodType.MONTH) return history.at(month)
        if (type == PeriodType.YEAR) return totalBudget(history.yearly(month.year))
        // 不将整月预算套用到不足整月的自定义区间，也不自行按天摊销。
        val first = YearMonth.from(dates.start)
        val last = YearMonth.from(dates.endInclusive)
        if (dates.start.dayOfMonth != 1 || dates.endInclusive != last.atEndOfMonth()) return EffectiveBudget()
        if (first == last) return history.at(first)
        val total = generateSequence(first) { it.plusMonths(1) }.takeWhile { it <= last }.sumOf { history.at(it).total }
        return totalBudget(total)
    }

    private fun totalBudget(total: Long) = if (total > 0) EffectiveBudget(BudgetMode.TOTAL, total) else EffectiveBudget()
}

/** Material 日期选择器使用 UTC 零点表示日历日，查询边界才使用本地时区。 */
internal fun LocalDate.toPickerMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
internal fun pickerDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

/** -1 留给未分类。手续费是独立支出，没有可展开的下级分类。 */
internal fun expenseCategories(categories: List<CategoryTotal>, fee: Long): List<CategoryTotal> =
    if (fee == 0L) categories
    else (categories + CategoryTotal(-2, "转账手续费", "", fee)).sortedByDescending { it.total }

data class MonthTotals(val month: Int, val income: Long, val expense: Long)

internal fun annualTrend(days: List<DailySummary>, zone: ZoneId): List<MonthTotals> {
    val byMonth = days.groupBy { Instant.ofEpochMilli(it.dayTimestamp).atZone(zone).monthValue }
    return (1..12).map { month ->
        val entries = byMonth[month].orEmpty()
        MonthTotals(month, entries.sumOf { it.totalIncome }, entries.sumOf { it.totalExpense })
    }
}
