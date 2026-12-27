package com.example.fangbianjizhang.data.repository

import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.data.local.db.dao.BudgetDao
import com.example.fangbianjizhang.data.local.db.entity.BudgetEntity
import com.example.fangbianjizhang.domain.model.Budget
import com.example.fangbianjizhang.domain.model.BudgetHistory
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.YearMonth
import javax.inject.Inject
import javax.inject.Singleton

/** 旧版停用只清当月并设置全局 NONE，无法推断具体停用日期，故只从升级月阻断继承。 */
@Singleton
class BudgetHistoryMigration @Inject constructor(
    private val prefs: PreferencesManager,
    private val dao: BudgetDao,
    private val runner: TransactionRunner
) {
    private val mutex = Mutex()
    private var initialized = false

    suspend fun initialize() = mutex.withLock {
        if (initialized) return@withLock
        if (!prefs.budgetHistoryInitialized.first()) {
            if (prefs.budgetMode.first() == BudgetMode.NONE) {
                runner {
                    val current = YearMonth.now()
                    val history = dao.getAllList().toHistory()
                    if (!history.hasEntry(current) && history.at(current).mode != BudgetMode.NONE) {
                        val now = System.currentTimeMillis()
                        dao.insert(BudgetEntity(amount = 0, yearMonth = current.toString(), createdAt = now, updatedAt = now))
                    }
                }
            }
            // 提交后才标记；中途退出时，下次仍会检查已有月份，不会重复插入。
            prefs.markBudgetHistoryInitialized()
        }
        initialized = true
    }
}

internal fun List<BudgetEntity>.toHistory() = BudgetHistory(map { Budget(it.id, it.categoryId, it.amount, it.yearMonth) })
