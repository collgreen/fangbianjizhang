package com.example.fangbianjizhang.data.repository

import com.example.fangbianjizhang.data.local.db.dao.BudgetDao
import com.example.fangbianjizhang.data.local.db.entity.BudgetEntity
import com.example.fangbianjizhang.domain.model.BudgetHistory
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.model.EffectiveBudget
import com.example.fangbianjizhang.domain.repository.BudgetRepository
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import java.time.YearMonth
import javax.inject.Inject

class BudgetRepositoryImpl @Inject constructor(
    private val dao: BudgetDao,
    private val migration: BudgetHistoryMigration,
    private val runner: TransactionRunner
) : BudgetRepository {
    override fun observeHistory(): Flow<BudgetHistory> = flow {
        migration.initialize()
        emitAll(dao.observeAll().map { it.toHistory() })
    }

    override suspend fun save(month: YearMonth, budget: EffectiveBudget?): EffectiveBudget {
        migration.initialize()
        return runner { saveMonth(month, budget) }
    }

    override suspend fun saveSettings(
        month: YearMonth, monthly: EffectiveBudget?, annual: EffectiveBudget
    ): EffectiveBudget {
        migration.initialize()
        return runner {
            val history = dao.getAllList().toHistory()
            if (annual != history.explicitAnnual(month.year)) {
                replace(month.year.toString(), annual.takeUnless { it.mode == BudgetMode.NONE })
            }
            val current = history.at(month)
            if (monthly == current.takeIf { history.hasEntry(month) }) current else saveMonth(month, monthly)
        }
    }

    private suspend fun saveMonth(month: YearMonth, budget: EffectiveBudget?): EffectiveBudget {
        replace(month.toString(), budget)
        return budget ?: dao.getAllList().toHistory().at(month)
    }

    private suspend fun replace(ym: String, budget: EffectiveBudget?) {
        val now = System.currentTimeMillis()
        dao.clearByYearMonth(ym)
        suspend fun write(categoryId: Long?, amount: Long) {
            dao.insert(BudgetEntity(categoryId = categoryId, amount = amount, yearMonth = ym, createdAt = now, updatedAt = now))
        }
        if (budget == null) return
        when (budget.mode) {
            BudgetMode.NONE -> write(null, 0)
            BudgetMode.TOTAL -> {
                require(budget.total > 0) { "总预算需大于零" }
                write(null, budget.total)
            }
            BudgetMode.PER_CATEGORY -> {
                require(budget.categories.isNotEmpty()) { "请至少填写一个分类预算" }
                budget.categories.forEach { (id, amount) ->
                    require(amount > 0) { "分类预算需大于零" }
                    write(id, amount)
                }
            }
        }
    }
}
