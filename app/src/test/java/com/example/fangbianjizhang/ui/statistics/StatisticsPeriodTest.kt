package com.example.fangbianjizhang.ui.statistics

import com.example.fangbianjizhang.data.local.db.dao.CategoryTotal
import com.example.fangbianjizhang.domain.model.Budget
import com.example.fangbianjizhang.domain.model.BudgetHistory
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.repository.DailySummary
import org.junit.Assert.assertEquals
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
        val expense = DailySummary(midnight - 1, 12_00, 0, emptyList())
        val income = DailySummary(midnight, 0, 50_00, emptyList())
        val initial = annualTrend(listOf(expense, income), la)
        assertEquals(12, initial.size)
        assertEquals(MonthTotals(1, 0, 12_00), initial.first())
        assertEquals(MonthTotals(2, 50_00, 0), initial[1])
        val edited = annualTrend(listOf(expense.copy(dayTimestamp = midnight, totalExpense = 20_00)), la)
        assertEquals(MonthTotals(1, 0, 0), edited.first())
        assertEquals(MonthTotals(2, 0, 20_00), edited[1])
        assertEquals(0L, edited.sumOf { it.income })
    }
}
