package com.example.fangbianjizhang.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import androidx.room.Transaction
import com.example.fangbianjizhang.data.local.db.entity.AccountEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts WHERE is_deleted = 0 ORDER BY sort_order")
    fun getAllActive(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE type = :type AND is_deleted = 0 ORDER BY sort_order")
    fun getByType(type: String): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE id = :id")
    fun getById(id: Long): Flow<AccountEntity?>

    /** 一次性读取（可在事务内安全使用，Flow 查询在事务内可能读不到未提交数据） */
    @Query("SELECT * FROM accounts WHERE id = :id")
    suspend fun getByIdOnce(id: Long): AccountEntity?

    @Insert
    suspend fun insert(entity: AccountEntity): Long

    @Update
    suspend fun update(entity: AccountEntity)

    @Transaction
    suspend fun softDelete(id: Long, now: Long) {
        disableRelatedTemplates(id, now)
        markDeleted(id, now)
    }

    @Query("""UPDATE recurring_templates SET is_enabled = 0, updated_at = :now
        WHERE is_deleted = 0 AND (source_account_id = :id OR target_account_id = :id)""")
    suspend fun disableRelatedTemplates(id: Long, now: Long)

    @Query("UPDATE accounts SET is_deleted = 1, deleted_at = :now WHERE id = :id AND is_deleted = 0")
    suspend fun markDeleted(id: Long, now: Long)

    @Query("UPDATE accounts SET balance = balance + :delta, updated_at = :now WHERE id = :id")
    suspend fun updateBalance(id: Long, delta: Long, now: Long)

    @Query("UPDATE accounts SET used_amount = COALESCE(used_amount, 0) + :delta, updated_at = :now WHERE id = :id")
    suspend fun updateUsedAmount(id: Long, delta: Long, now: Long)

    @Query("UPDATE accounts SET already_paid = COALESCE(already_paid, 0) + :delta, updated_at = :now WHERE id = :id")
    suspend fun updateAlreadyPaid(id: Long, delta: Long, now: Long)

    /** 手动校准余额：单语句绝对值写入，避免整行覆盖造成的并发丢失更新 */
    @Query("UPDATE accounts SET balance = :value, updated_at = :now WHERE id = :id")
    suspend fun setBalance(id: Long, value: Long, now: Long)

    @Query("UPDATE accounts SET used_amount = :value, updated_at = :now WHERE id = :id")
    suspend fun setUsedAmount(id: Long, value: Long, now: Long)

    /** 手动校准贷款已还金额：绝对值写入，用于"修改剩余待还" */
    @Query("UPDATE accounts SET already_paid = :value, updated_at = :now WHERE id = :id")
    suspend fun setAlreadyPaid(id: Long, value: Long, now: Long)

    @Query("UPDATE accounts SET installment_amount = COALESCE(installment_amount, 0) + :delta, updated_at = :now WHERE id = :id")
    suspend fun updateInstallmentAmount(id: Long, delta: Long, now: Long)

    @Query("SELECT * FROM accounts WHERE is_deleted = 0")
    suspend fun getAllActiveList(): List<AccountEntity>

    @Query("SELECT COALESCE(SUM(balance), 0) FROM accounts WHERE type = 'FUND' AND is_deleted = 0 AND include_in_total = 1")
    fun getFundTotal(): Flow<Long>

    @Query("SELECT COALESCE(SUM(balance), 0) FROM accounts WHERE type = 'INVESTMENT' AND is_deleted = 0 AND include_in_total = 1")
    fun getInvestmentTotal(): Flow<Long>

    @Query("SELECT COALESCE(SUM(COALESCE(used_amount, 0) + COALESCE(installment_amount, 0)), 0) FROM accounts WHERE type = 'CREDIT' AND is_deleted = 0")
    fun getCreditUsedTotal(): Flow<Long>

    @Query("SELECT COALESCE(SUM(COALESCE(total_loan, 0) - COALESCE(already_paid, 0)), 0) FROM accounts WHERE type = 'LOAN' AND is_deleted = 0")
    fun getLoanRemainingTotal(): Flow<Long>
}
