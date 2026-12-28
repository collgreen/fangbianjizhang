package com.example.fangbianjizhang.data.repository

import com.example.fangbianjizhang.data.local.db.entity.BudgetEntity
import com.example.fangbianjizhang.domain.model.BudgetMode
import java.time.YearMonth
import org.junit.Assert.assertEquals
import org.junit.Test

class BudgetRepositoryYearlyTest {
    private fun total(yearMonth: String, amount: Long) = BudgetEntity(
        categoryId = null, amount = amount, yearMonth = yearMonth, createdAt = 1, updatedAt = 1
    )

    private fun category(yearMonth: String, categoryId: Long, amount: Long) = BudgetEntity(
        categoryId = categoryId, amount = amount, yearMonth = yearMonth, createdAt = 1, updatedAt = 1
    )

    private fun yearly(rows: List<BudgetEntity>, year: Int): Long = rows.toHistory().yearly(year)

    @Test
    fun `mode is historical and disabling stops inheritance until reenabled`() {
        val history = listOf(
            category("2026-02", 1, 200_00),
            total("2026-01", 1000_00),
            category("2026-02", 2, 300_00),
            total("2026-03", 0),
            total("2026-04", 800_00)
        ).toHistory()
        fun month(m: Int) = history.at(YearMonth.of(2026, m))
        assertEquals(BudgetMode.TOTAL, month(1).mode)
        assertEquals(BudgetMode.PER_CATEGORY, month(2).mode)
        assertEquals(mapOf(1L to 200_00L, 2L to 300_00L), month(2).categories)
        assertEquals(BudgetMode.NONE, month(3).mode)
        assertEquals(1500_00L, (1..3).sumOf { month(it).total })
        assertEquals(1500_00L + 9 * 800_00L, history.yearly(2026))
    }

    @Test
    fun `an explicit stop survives a year boundary and an inherited month has no row`() {
        val history = listOf(total("2025-11", 500_00), total("2025-12", 0), total("2026-03", 50_00)).toHistory()
        assertEquals(true, history.hasEntry(YearMonth.of(2025, 12)))
        assertEquals(false, history.hasEntry(YearMonth.of(2026, 1)))
        assertEquals(BudgetMode.NONE, history.at(YearMonth.of(2026, 2)).mode)
        assertEquals(10 * 50_00L, history.yearly(2026))
    }

    @Test
    fun `constant monthly budget equals monthly times 12`() {
        val rows = listOf(total("2026-01", 1000_00))
        assertEquals(12_000_00L, yearly(rows, 2026))
    }

    @Test
    fun `budget set in earlier year inherits into whole target year`() {
        val rows = listOf(total("2025-06", 1000_00))
        assertEquals(12_000_00L, yearly(rows, 2026))
    }

    @Test
    fun `mid-year change sums month by month`() {
        // 1-3 月生效 1000（继承自 2025-06），4-12 月生效 1500
        val rows = listOf(total("2025-06", 1000_00), total("2026-04", 1500_00))
        assertEquals(3 * 1000_00L + 9 * 1500_00L, yearly(rows, 2026))
    }

    @Test
    fun `per-category budgets sum categories when no total row`() {
        val rows = listOf(
            category("2026-01", 1, 200_00),
            category("2026-01", 2, 300_00)
        )
        assertEquals(12 * 500_00L, yearly(rows, 2026))
    }

    @Test
    fun `no budgets yields zero`() {
        assertEquals(0L, yearly(emptyList(), 2026))
    }

    @Test
    fun `budget set only in later year does not leak backwards`() {
        val rows = listOf(total("2027-01", 1000_00))
        assertEquals(0L, yearly(rows, 2026))
    }

    @Test
    fun `annual total overrides only that calendar year and never becomes a monthly entry`() {
        val history = listOf(total("2025-11", 100), total("2026", 5)).toHistory()
        assertEquals(5L, history.yearly(2026))
        assertEquals(100L, history.at(YearMonth.of(2026, 1)).total)
        assertEquals(1200L, history.yearly(2027))
        assertEquals(0L, listOf(total("2026", 5)).toHistory().at(YearMonth.of(2026, 12)).total)
    }

    @Test
    fun `annual category replaces its monthly sum and leaves other categories intact`() {
        val history = listOf(category("2026-01", 1, 100), category("2026-01", 2, 200),
            total("2026-04", 0), category("2026", 1, 501), category("2026", 3, 300)).toHistory()
        assertEquals(mapOf(1L to 501L, 2L to 600L, 3L to 300L), history.annual(2026).categories)
        assertEquals(1401L, history.yearly(2026))
        assertEquals(300L, history.at(YearMonth.of(2026, 1)).total)
        assertEquals(0L, history.yearly(2027))
    }

    @Test
    fun `annual fee adds once to unallocated monthly totals without entering any month`() {
        val history = listOf(total("2026-01", 100_00), category("2026", 7, 365_05)).toHistory()
        assertEquals(1565_05L, history.annual(2026).total)
        assertEquals(mapOf(7L to 365_05L), history.annual(2026).categories)
        assertEquals(100_00L, history.at(YearMonth.of(2026, 12)).total)
        assertEquals(1200_00L, history.yearly(2027))
    }
}
