package com.example.fangbianjizhang.ui.statistics

import com.example.fangbianjizhang.data.local.db.dao.CategoryTotal
import com.example.fangbianjizhang.domain.model.Budget
import com.example.fangbianjizhang.domain.model.BudgetHistory
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.data.local.db.dao.ReportEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class StatisticsPeriodTest {
    private val la = ZoneId.of("America/Los_Angeles")
    private val period = StatisticsPeriod(today = LocalDate.of(2026, 12, 27), zone = la)

    @Test
    fun `picker preserves calendar days and includes the entire DST transition day`() {
        val date = LocalDate.of(2026, 3, 8)
        assertEquals(date, pickerDate(date.toPickerMillis()))
        val selection = period.copy(type = PeriodType.CUSTOM, custom = date..date)
        val (first, last) = selection.bounds
        assertEquals(Instant.parse("2026-03-08T08:00:00Z"), Instant.ofEpochMilli(first))
        assertEquals(Instant.parse("2026-03-09T06:59:59.999Z"), Instant.ofEpochMilli(last))
    }

    @Test
    fun `year and custom ranges share budget history across stops and calendar boundaries`() {
        val history = BudgetHistory(listOf(
            Budget(amount = 100_00, yearMonth = "2025-12"),
            Budget(amount = 0, yearMonth = "2026-02"),
            Budget(amount = 500_00, categoryId = 1L, yearMonth = "2026-03")
        ))
        val year = period.copy(type = PeriodType.YEAR)
        assertEquals(5100_00L, year.budget(history).total)
        assertEquals(100_00L, year.shift(-1).budget(history).total)
        assertEquals(YearMonth.of(2026, 12), year.shift(1).month)
        val start = LocalDate.of(2025, 12, 1)
        val last = LocalDate.of(2026, 2, 28)
        val selection = period.copy(type = PeriodType.CUSTOM, custom = start..last)
        assertEquals(200_00L, selection.budget(history).total)
        assertEquals(BudgetMode.NONE, selection.copy(custom = start.plusDays(1)..last).budget(history).mode)
    }

    @Test
    fun `full calendar ranges use annual limits without changing monthly budgets`() {
        val history = BudgetHistory(listOf(
            Budget(amount = 100_00, yearMonth = "2026-01"),
            Budget(amount = 800_00, yearMonth = "2026")
        ))
        val year = period.copy(type = PeriodType.YEAR)
        val custom = period.copy(type = PeriodType.CUSTOM, custom = year.dates)
        assertEquals(800_00L, year.budget(history).total)
        assertEquals(year.budget(history), custom.budget(history))
        assertEquals(100_00L, period.budget(history).total)
    }

    @Test
    fun `fee gets its own ranked expense and is counted even with no normal expenses`() {
        val food = CategoryTotal(7, "餐饮", "", 10_00)
        val categories = expenseCategories(listOf(food), 2_00)
        assertEquals(12_00L, categories.sumOf { it.total })
        assertEquals("转账手续费", categories.last().category_name)
        assertEquals(2_00L, expenseCategories(emptyList(), 2_00).single().total)
        assertEquals(listOf(food), expenseCategories(listOf(food), 0))
    }

    @Test
    fun `trend uses local month and moves edited expenses without dropping zero months`() {
        val midnight = Instant.parse("2026-02-01T08:00:00Z").toEpochMilli()
        val expense = ReportEntry(midnight - 1, "EXPENSE", 12_00, 1, "餐饮", "")
        val income = ReportEntry(midnight, "INCOME", 50_00, 2, "工资", "")
        val year = period.copy(type = PeriodType.YEAR)
        val initial = year.report(listOf(expense, income)).trend
        assertEquals(12, initial.size)
        assertEquals(12_00L, initial.first().totals.expense)
        assertEquals(0L, initial.first().totals.income)
        assertEquals(50_00L, initial[1].totals.income)
        assertEquals(0L, initial[1].totals.expense)
        val edited = year.report(listOf(expense.copy(timestamp = midnight, amount = 20_00))).trend
        assertEquals(0L, edited.first().totals.expense)
        assertEquals(20_00L, edited[1].totals.expense)
        assertEquals(0L, edited.sumOf { it.totals.income })
    }

    @Test
    fun `comparisons use whole months across years and leap days`() {
        val january = period.copy(month = YearMonth.of(2025, 1)).comparisons()
        assertEquals(LocalDate.of(2024, 12, 1)..LocalDate.of(2024, 12, 31), january.first().dates)
        assertEquals(LocalDate.of(2024, 1, 1)..LocalDate.of(2024, 1, 31), january.last().dates)
        val feb = period.copy(month = YearMonth.of(2025, 2)).comparisons()
        assertEquals(LocalDate.of(2024, 2, 29), feb.last().dates.endInclusive)
        val leap = LocalDate.of(2024, 2, 29)
        val day = period.copy(type = PeriodType.CUSTOM, custom = leap..leap).comparisons()
        assertEquals(leap.minusDays(1)..leap.minusDays(1), day.first().dates)
        assertEquals(LocalDate.of(2023, 2, 28), day.last().dates.start)
        assertTrue(day.last().adjustedLeapDay)
        val lastYear = period.copy(type = PeriodType.YEAR).comparisons().single()
        assertEquals(LocalDate.of(2025, 1, 1)..LocalDate.of(2025, 12, 31), lastYear.dates)
    }

    @Test
    fun `custom periods use calendar days across DST and avoid overlapping year comparisons`() {
        val start = LocalDate.of(2026, 3, 9)
        val selected = period.copy(type = PeriodType.CUSTOM, custom = start..start.plusDays(1))
        val comparison = selected.comparisons().first()
        assertEquals(start.minusDays(2)..start.minusDays(1), comparison.dates)
        val prior = ReportEntry(selected.bounds.first - 1, "EXPENSE", 1, -1, "未分类", "")
        val result = selected.report(listOf(prior, prior.copy(timestamp = selected.bounds.first, amount = 5)))
        assertEquals(1L, result.comparisons.first().totals.expense)
        assertEquals(5L, result.current.expense)
        assertTrue(result.comparisons.last().totals.empty)
        assertEquals("环比", selected.copy(custom = start..start.plusYears(2)).comparisons().single().label)
    }

    @Test
    fun `income expenses and categories reconcile to cents by month and year`() {
        val month = period.copy(month = YearMonth.of(2024, 2))
        val start = month.bounds.first
        val last = month.bounds.second
        val expense = ReportEntry(start, "EXPENSE", 30_01, 1, "餐饮", "")
        val rows = listOf(
            expense, expense.copy(timestamp = last, amount = 3_02),
            ReportEntry(last, "TRANSFER", 1, -1, "未分类", ""),
            ReportEntry(last, "INCOME", 100_05, -1, "未分类", ""),
            expense.copy(timestamp = start - 1, amount = 20_00),
            expense.copy(timestamp = last + 1, amount = 99_00)
        )
        val report = month.report(rows)
        assertTrue(report.trend.isEmpty())
        assertEquals(20_00L, report.comparisons.first().totals.expense)
        assertEquals(33_04L, report.current.expense)
        assertEquals(100_05L, report.current.income)
        assertEquals(1L, report.current.categoryAmount(StatType.EXPENSE, -2))
        assertEquals(33_03L, report.current.categoryAmount(StatType.EXPENSE, 1))
        val year = month.copy(type = PeriodType.YEAR).report(rows)
        assertEquals(report.current.expense, year.trend[1].totals.expense)
        assertEquals(report.current.income, year.trend[1].totals.income)
        assertEquals(year.current.expense, year.trend.sumOf { it.totals.expense })
        assertEquals(year.current.income, year.trend.sumOf { it.totals.income })
        assertEquals(152_04L, year.current.expense)
    }

    @Test
    fun `pie labels preserve small shares and distinguish a sole category`() {
        assertEquals("0%", shareLabel(0f))
        assertEquals("<0.1%", shareLabel(1f / 10000))
        assertEquals("33.3%", shareLabel(1f / 3))
        assertEquals("25%", shareLabel(0.25f))
        assertEquals(">99.9%", shareLabel(9999f / 10000))
        assertEquals("100%", shareLabel(1f))
    }

    @Test
    fun `change distinguishes missing and zero and rounds without losing direction`() {
        assertEquals("— 对比期无收支记录", changeLabel(100, 0, true))
        assertEquals("— 本期无收支记录", changeLabel(0, 100, false, currentEmpty = true))
        assertEquals("— 基数为零", changeLabel(100, 0, false))
        assertEquals("减 100.0%", changeLabel(0, 1, false))
        assertEquals("持平", changeLabel(10, 10, false))
        assertEquals("增 33.3%", changeLabel(4, 3, false))
        assertEquals("增 <0.1%", changeLabel(100_01, 100_00, false))
    }
}
