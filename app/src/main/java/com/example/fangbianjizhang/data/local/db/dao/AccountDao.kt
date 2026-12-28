package com.example.fangbianjizhang.data.local.db.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import com.example.fangbianjizhang.data.local.db.entity.AccountEntity
import com.example.fangbianjizhang.data.local.db.entity.CalibrationEntity
import com.example.fangbianjizhang.data.mapper.toDomain
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.changesTo
import com.example.fangbianjizhang.domain.repository.NetAsset
import kotlinx.coroutines.flow.Flow

data class CalibrationWithAccount(
    val name: String,
    val deleted: Boolean,
    @Embedded val entry: CalibrationEntity
)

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

    @Query("SELECT * FROM calibrations WHERE account_id = :id ORDER BY id DESC")
    fun calibrations(id: Long): Flow<List<CalibrationEntity>>

    @Query("""SELECT a.name, a.is_deleted AS deleted, c.* FROM calibrations c
        JOIN accounts a ON a.id = c.account_id ORDER BY c.id DESC""")
    fun allCalibrations(): Flow<List<CalibrationWithAccount>>

    @Insert
    suspend fun insertCalibrations(entries: List<CalibrationEntity>)

    @Query("""UPDATE accounts SET name = :name, total_limit = :limitValue, monthly_payment = :monthly,
        bill_day = :billDay, repayment_day = :repaymentDay, updated_at = :now WHERE id = :id AND is_deleted = 0""")
    suspend fun editSettings(id: Long, name: String, limitValue: Long?, monthly: Long?, billDay: Int?, repaymentDay: Int?, now: Long)

    @Query("""UPDATE accounts SET balance = :balance, used_amount = :used, installment_amount = :installment,
        total_loan = :total, already_paid = :paid, updated_at = :now WHERE id = :id AND is_deleted = 0""")
    suspend fun editAmounts(id: Long, balance: Long, used: Long?, installment: Long?, total: Long?, paid: Long?, now: Long)

    // 只保护当时已存在的相关模板；其他账户与后来新建的模板不受影响。
    @Query("""INSERT OR REPLACE INTO schedule_cutoffs (template_id,protected_through)
        SELECT t.id, MAX(:now, COALESCE(c.protected_through, :now)) FROM recurring_templates t
        LEFT JOIN schedule_cutoffs c ON c.template_id = t.id
        WHERE t.is_deleted = 0 AND (t.source_account_id = :id OR t.target_account_id = :id)""")
    suspend fun protectSchedules(id: Long, now: Long)

    /** 在同一写事务中核对打开表单时的原值，拒绝陈旧输入、软删除和重复提交。 */
    @Transaction
    suspend fun edit(expected: Account, next: Account, reason: String?): Boolean {
        val current = getByIdOnce(expected.id)?.takeUnless { it.isDeleted }?.toDomain()
        check(current == expected) { "账户已变动，请重新打开后核对金额" }
        val now = System.currentTimeMillis()
        val changes = expected.changesTo(next, reason, now)
        if (changes.isNotEmpty()) {
            editAmounts(next.id, next.balance, next.usedAmount, next.installmentAmount, next.totalLoan, next.alreadyPaid, now)
            protectSchedules(next.id, now)
            insertCalibrations(changes.map {
                CalibrationEntity(accountId = next.id, field = it.field, before = it.before,
                    after = it.after, changedAt = it.changedAt, reason = it.reason)
            })
        }
        if (expected.name != next.name || expected.totalLimit != next.totalLimit || expected.monthlyPayment != next.monthlyPayment ||
            expected.billDay != next.billDay || expected.repaymentDay != next.repaymentDay) {
            editSettings(next.id, next.name, next.totalLimit, next.monthlyPayment, next.billDay, next.repaymentDay, now)
        }
        return changes.isNotEmpty()
    }

    @Transaction
    suspend fun softDelete(id: Long, now: Long): Boolean {
        disableRelatedTemplates(id, now)
        return markDeleted(id, now) == 1
    }

    @Query("""UPDATE recurring_templates SET is_enabled = 0, updated_at = :now
        WHERE is_deleted = 0 AND (source_account_id = :id OR target_account_id = :id)""")
    suspend fun disableRelatedTemplates(id: Long, now: Long)

    @Query("UPDATE accounts SET is_deleted = 1, deleted_at = :now WHERE id = :id AND is_deleted = 0")
    suspend fun markDeleted(id: Long, now: Long): Int

    @Query("UPDATE accounts SET balance = balance + :delta, updated_at = :now WHERE id = :id")
    suspend fun updateBalance(id: Long, delta: Long, now: Long)

    @Query("UPDATE accounts SET used_amount = COALESCE(used_amount, 0) + :delta, updated_at = :now WHERE id = :id")
    suspend fun updateUsedAmount(id: Long, delta: Long, now: Long)

    @Query("UPDATE accounts SET already_paid = COALESCE(already_paid, 0) + :delta, updated_at = :now WHERE id = :id")
    suspend fun updateAlreadyPaid(id: Long, delta: Long, now: Long)

    @Query("UPDATE accounts SET installment_amount = COALESCE(installment_amount, 0) + :delta, updated_at = :now WHERE id = :id")
    suspend fun updateInstallmentAmount(id: Long, delta: Long, now: Long)

    @Query("SELECT * FROM accounts WHERE is_deleted = 0")
    suspend fun getAllActiveList(): List<AccountEntity>

    @Query(NET_ASSET_SQL)
    fun getNetAsset(): Flow<NetAsset>

    companion object {
        // 展示与历史共用这一条查询。只有资金和投资受 include_in_total 控制。
        const val NET_ASSET_SQL = """SELECT
            COALESCE(SUM(CASE WHEN type='FUND' AND include_in_total=1 THEN balance END),0) AS fundTotal,
            COALESCE(SUM(CASE WHEN type='INVESTMENT' AND include_in_total=1 THEN balance END),0) AS investmentTotal,
            COALESCE(SUM(CASE WHEN type='CREDIT' THEN COALESCE(used_amount,0)+COALESCE(installment_amount,0) END),0) AS creditUsedTotal,
            COALESCE(SUM(CASE WHEN type='LOAN' THEN COALESCE(total_loan,0)-COALESCE(already_paid,0) END),0) AS loanRemainingTotal
            FROM accounts WHERE is_deleted=0"""
    }
}
