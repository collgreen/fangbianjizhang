package com.example.fangbianjizhang.data.repository

import com.example.fangbianjizhang.data.local.db.dao.BudgetDao
import com.example.fangbianjizhang.data.local.db.entity.BudgetEntity
import com.example.fangbianjizhang.domain.model.Budget
import com.example.fangbianjizhang.domain.repository.BudgetRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class BudgetRepositoryImpl @Inject constructor(
    private val dao: BudgetDao
) : BudgetRepository {

    override fun getByYearMonth(yearMonth: String): Flow<List<Budget>> =
        dao.getByYearMonth(yearMonth).map { list ->
            list.map { Budget(it.id, it.categoryId, it.amount, it.yearMonth) }
        }

    override fun getTotalBudget(yearMonth: String): Flow<Budget?> =
        dao.getTotalBudget(yearMonth).map { it?.let { e -> Budget(e.id, e.categoryId, e.amount, e.yearMonth) } }

    override fun getCategoryBudgetSum(yearMonth: String): Flow<Long> =
        dao.getCategoryBudgetSum(yearMonth)

    override suspend fun setTotalBudget(yearMonth: String, amount: Long) {
        val now = System.currentTimeMillis()
        val existing = dao.getTotalBudget(yearMonth).first()
        if (existing == null) {
            dao.insert(BudgetEntity(categoryId = null, amount = amount, yearMonth = yearMonth, createdAt = now, updatedAt = now))
        } else {
            dao.updateTotalBudget(yearMonth, amount, now)
        }
    }

    override suspend fun setCategoryBudget(yearMonth: String, categoryId: Long, amount: Long) {
        val now = System.currentTimeMillis()
        val updated = dao.updateCategoryBudget(yearMonth, categoryId, amount, now)
        if (updated == 0) {
            dao.insert(BudgetEntity(categoryId = categoryId, amount = amount, yearMonth = yearMonth, createdAt = now, updatedAt = now))
        }
    }

    override suspend fun clearByYearMonth(yearMonth: String) =
        dao.clearByYearMonth(yearMonth)

    override fun getEffectiveTotalBudget(yearMonth: String): Flow<Budget?> =
        dao.getEffectiveTotalBudget(yearMonth).map { it?.let { e -> Budget(e.id, e.categoryId, e.amount, e.yearMonth) } }

    override fun getEffectiveCategoryBudgetSum(yearMonth: String): Flow<Long> =
        dao.getEffectiveCategoryBudgetSum(yearMonth)

    override fun getEffectiveByYearMonth(yearMonth: String): Flow<List<Budget>> =
        dao.getEffectiveByYearMonth(yearMonth).map { list ->
            list.map { Budget(it.id, it.categoryId, it.amount, it.yearMonth) }
        }

    override fun getEffectiveYearlyBudget(year: Int): Flow<Long> =
        dao.observeAll().map { all ->
            (1..12).sumOf { month ->
                effectiveMonthAmount(all, String.format(java.util.Locale.ROOT, "%d-%02d", year, month))
            }
        }

    /**
     * 与 DAO 中 effective 查询同口径：锚定到 ≤ 目标月且存在预算记录的最近月份；
     * 锚点月有总预算行则取总额，否则取分类预算之和（对应 TOTAL / PER_CATEGORY 两种模式）。
     */
    private fun effectiveMonthAmount(all: List<BudgetEntity>, yearMonth: String): Long {
        val anchor = all.map { it.yearMonth }
            .filter { it <= yearMonth }
            .maxOrNull() ?: return 0
        val rows = all.filter { it.yearMonth == anchor }
        return rows.firstOrNull { it.categoryId == null }?.amount
            ?: rows.sumOf { it.amount }
    }
}
