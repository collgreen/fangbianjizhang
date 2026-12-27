package com.example.fangbianjizhang.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.example.fangbianjizhang.data.local.db.entity.BudgetEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets ORDER BY id DESC")
    suspend fun getAllList(): List<BudgetEntity>

    /** 月份、年度和设置共用同一快照；由 BudgetHistory 统一解释继承与停用。 */
    @Query("SELECT * FROM budgets ORDER BY id DESC")
    fun observeAll(): Flow<List<BudgetEntity>>

    @Insert
    suspend fun insert(entity: BudgetEntity): Long

    @Query("DELETE FROM budgets WHERE year_month = :yearMonth")
    suspend fun clearByYearMonth(yearMonth: String)
}
