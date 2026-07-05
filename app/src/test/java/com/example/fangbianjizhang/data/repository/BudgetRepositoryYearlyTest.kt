package com.example.fangbianjizhang.data.repository

import com.example.fangbianjizhang.data.local.db.dao.BudgetDao
import com.example.fangbianjizhang.data.local.db.entity.BudgetEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 年度预算 = 当年 12 个月生效月预算之和（跨月继承口径与 DAO effective 查询一致）。
 * 月预算全年未变时应等于 月预算 × 12；年中调整则逐月累加。
 */
class BudgetRepositoryYearlyTest {

    private class FakeBudgetDao(private val rows: List<BudgetEntity>) : BudgetDao {
        override fun observeAll(): Flow<List<BudgetEntity>> = flowOf(rows)

        override fun getByYearMonth(yearMonth: String) = unsupported()
        override fun getTotalBudget(yearMonth: String) = unsupported()
        override fun getCategoryBudgetSum(yearMonth: String) = unsupported()
        override suspend fun getAllList() = unsupported()
        override suspend fun insert(entity: BudgetEntity) = unsupported()
        override suspend fun updateTotalBudget(yearMonth: String, amount: Long, now: Long) = unsupported()
        override suspend fun updateCategoryBudget(yearMonth: String, categoryId: Long, amount: Long, now: Long) = unsupported()
        override suspend fun clearByYearMonth(yearMonth: String) = unsupported()
        override fun getEffectiveTotalBudget(yearMonth: String) = unsupported()
        override fun getEffectiveCategoryBudgetSum(yearMonth: String) = unsupported()
        override fun getEffectiveByYearMonth(yearMonth: String) = unsupported()

        private fun unsupported(): Nothing =
            throw UnsupportedOperationException("not used in this test")
    }

    private fun total(yearMonth: String, amount: Long) = BudgetEntity(
        categoryId = null, amount = amount, yearMonth = yearMonth, createdAt = 1, updatedAt = 1
    )

    private fun category(yearMonth: String, categoryId: Long, amount: Long) = BudgetEntity(
        categoryId = categoryId, amount = amount, yearMonth = yearMonth, createdAt = 1, updatedAt = 1
    )

    private fun yearly(rows: List<BudgetEntity>, year: Int): Long = runBlocking {
        BudgetRepositoryImpl(FakeBudgetDao(rows)).getEffectiveYearlyBudget(year).first()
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
}
