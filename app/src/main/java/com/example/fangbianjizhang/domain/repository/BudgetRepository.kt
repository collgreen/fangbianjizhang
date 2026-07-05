package com.example.fangbianjizhang.domain.repository

import com.example.fangbianjizhang.domain.model.Budget
import kotlinx.coroutines.flow.Flow

interface BudgetRepository {
    fun getByYearMonth(yearMonth: String): Flow<List<Budget>>
    fun getTotalBudget(yearMonth: String): Flow<Budget?>
    fun getCategoryBudgetSum(yearMonth: String): Flow<Long>
    suspend fun setTotalBudget(yearMonth: String, amount: Long)
    suspend fun setCategoryBudget(yearMonth: String, categoryId: Long, amount: Long)
    suspend fun clearByYearMonth(yearMonth: String)
    fun getEffectiveTotalBudget(yearMonth: String): Flow<Budget?>
    fun getEffectiveCategoryBudgetSum(yearMonth: String): Flow<Long>
    fun getEffectiveByYearMonth(yearMonth: String): Flow<List<Budget>>

    /**
     * 年度预算（与月度联动）：该年 12 个月生效月预算之和。
     * 月预算全年未变时等于 月预算 × 12；年中调整过则逐月累加，保持口径准确。
     */
    fun getEffectiveYearlyBudget(year: Int): Flow<Long>
}
