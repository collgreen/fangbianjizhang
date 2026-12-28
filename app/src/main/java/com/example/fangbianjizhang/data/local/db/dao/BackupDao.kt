package com.example.fangbianjizhang.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RawQuery
import androidx.sqlite.db.SupportSQLiteQuery
import com.example.fangbianjizhang.data.local.db.entity.*

/** 仅供整本快照使用。调用方在同一个 Room 事务内读取或替换所有关联表。 */
@Dao
interface BackupDao {
    @RawQuery
    suspend fun storageCheck(query: SupportSQLiteQuery): List<String>

    @Query("SELECT * FROM accounts ORDER BY id")
    suspend fun accounts(): List<AccountEntity>

    @Query("SELECT * FROM categories ORDER BY id")
    suspend fun categories(): List<CategoryEntity>

    @Query("SELECT * FROM transactions ORDER BY id")
    suspend fun transactions(): List<TransactionEntity>

    @Query("SELECT * FROM budgets ORDER BY id")
    suspend fun budgets(): List<BudgetEntity>

    @Query("SELECT * FROM recurring_templates ORDER BY id")
    suspend fun templates(): List<RecurringEntity>

    @Query("SELECT * FROM calibrations ORDER BY id")
    suspend fun calibrations(): List<CalibrationEntity>

    @Query("SELECT * FROM net_asset_snapshots ORDER BY local_date")
    suspend fun netAssetSnapshots(): List<NetAssetSnapshotEntity>

    @Query("DELETE FROM net_asset_snapshots") suspend fun clearNetAssetSnapshots()
    @Insert suspend fun insertNetAssetSnapshots(rows: List<NetAssetSnapshotEntity>)

    @Query("SELECT * FROM schedule_cutoffs ORDER BY template_id")
    suspend fun cutoffs(): List<ScheduleCutoff>

    @Query("DELETE FROM schedule_cutoffs") suspend fun clearCutoffs()
    @Query("""INSERT INTO schedule_cutoffs (template_id,protected_through)
        SELECT id,:now FROM recurring_templates WHERE is_deleted=0""")
    suspend fun protectRestoredSchedules(now: Long)

    @Query("DELETE FROM calibrations") suspend fun clearCalibrations()
    @Insert suspend fun insertCalibrations(rows: List<CalibrationEntity>)
    @Query("DELETE FROM transactions") suspend fun clearTransactions()
    @Query("DELETE FROM recurring_templates") suspend fun clearTemplates()
    @Query("DELETE FROM budgets") suspend fun clearBudgets()
    @Query("DELETE FROM categories") suspend fun clearCategories()
    @Query("DELETE FROM accounts") suspend fun clearAccounts()

    @Insert suspend fun insertAccounts(rows: List<AccountEntity>)
    @Insert suspend fun insertCategories(rows: List<CategoryEntity>)
    @Insert suspend fun insertTemplates(rows: List<RecurringEntity>)
    @Insert suspend fun insertTransactions(rows: List<TransactionEntity>)
    @Insert suspend fun insertBudgets(rows: List<BudgetEntity>)
}
