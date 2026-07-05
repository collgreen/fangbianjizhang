package com.example.fangbianjizhang.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import com.example.fangbianjizhang.data.local.db.entity.BudgetEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface BudgetDao {
    @Query("SELECT * FROM budgets WHERE year_month = :yearMonth")
    fun getByYearMonth(yearMonth: String): Flow<List<BudgetEntity>>

    @Query("SELECT * FROM budgets WHERE year_month = :yearMonth AND category_id IS NULL LIMIT 1")
    fun getTotalBudget(yearMonth: String): Flow<BudgetEntity?>

    @Query("SELECT COALESCE(SUM(amount), 0) FROM budgets WHERE year_month = :yearMonth AND category_id IS NOT NULL")
    fun getCategoryBudgetSum(yearMonth: String): Flow<Long>

    @Query("SELECT * FROM budgets")
    suspend fun getAllList(): List<BudgetEntity>

    /** 观察全部预算记录：年度预算（12 个月生效预算之和）需要跨月计算 */
    @Query("SELECT * FROM budgets")
    fun observeAll(): Flow<List<BudgetEntity>>

    @Insert
    suspend fun insert(entity: BudgetEntity): Long

    @Query("UPDATE budgets SET amount = :amount, updated_at = :now WHERE year_month = :yearMonth AND category_id IS NULL")
    suspend fun updateTotalBudget(yearMonth: String, amount: Long, now: Long)

    @Query("UPDATE budgets SET amount = :amount, updated_at = :now WHERE year_month = :yearMonth AND category_id = :categoryId")
    suspend fun updateCategoryBudget(yearMonth: String, categoryId: Long, amount: Long, now: Long): Int

    @Query("DELETE FROM budgets WHERE year_month = :yearMonth")
    suspend fun clearByYearMonth(yearMonth: String)

    // 跨月继承的三个查询统一锚定到同一个月份（≤ 目标月且存在任意预算记录的最近月份），
    // 避免首页 / 统计页 / 设置页各自继承到不同月份导致展示互相矛盾

    /** 生效总预算（跨月继承，与其余 effective 查询同锚点） */
    @Query("""
        SELECT * FROM budgets
        WHERE category_id IS NULL AND year_month = (
            SELECT year_month FROM budgets
            WHERE year_month <= :yearMonth
            ORDER BY year_month DESC LIMIT 1
        ) LIMIT 1
    """)
    fun getEffectiveTotalBudget(yearMonth: String): Flow<BudgetEntity?>

    /** 生效分类预算总和（跨月继承，与其余 effective 查询同锚点） */
    @Query("""
        SELECT COALESCE(SUM(amount), 0) FROM budgets
        WHERE category_id IS NOT NULL
        AND year_month = (
            SELECT year_month FROM budgets
            WHERE year_month <= :yearMonth
            ORDER BY year_month DESC LIMIT 1
        )
    """)
    fun getEffectiveCategoryBudgetSum(yearMonth: String): Flow<Long>

    /** 生效的全部预算记录（跨月继承，与其余 effective 查询同锚点） */
    @Query("""
        SELECT * FROM budgets
        WHERE year_month = (
            SELECT year_month FROM budgets
            WHERE year_month <= :yearMonth
            ORDER BY year_month DESC LIMIT 1
        )
    """)
    fun getEffectiveByYearMonth(yearMonth: String): Flow<List<BudgetEntity>>
}
