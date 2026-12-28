package com.example.fangbianjizhang.domain.repository

import com.example.fangbianjizhang.domain.model.BudgetHistory
import com.example.fangbianjizhang.domain.model.EffectiveBudget
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.YearMonth

interface BudgetRepository {
    fun observeHistory(): Flow<BudgetHistory>

    /** null = 清除本月覆盖并承接上月；NONE = 显式停用。返回实际生效的预算。 */
    suspend fun save(month: YearMonth, budget: EffectiveBudget?): EffectiveBudget

    /** 同一事务保存两份草稿。月预算 null 表示承接；年预算 NONE 表示取消年度覆盖。 */
    suspend fun saveSettings(month: YearMonth, monthly: EffectiveBudget?, annual: EffectiveBudget): EffectiveBudget

    fun getEffectiveYearlyBudget(year: Int): Flow<Long> = observeHistory().map { it.yearly(year) }
}
