package com.example.fangbianjizhang.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.fangbianjizhang.data.local.db.entity.TransactionEntity
import kotlinx.coroutines.flow.Flow

data class TransactionWithCategory(
    val id: Long,
    val type: String,
    val amount: Long,
    val category_id: Long?,
    val account_id: Long,
    val target_account_id: Long?,
    val fee: Long,
    val counterparty: String?,
    val due_date: Long?,
    val note: String?,
    val image_uri: String?,
    val transaction_date: Long,
    val recurring_id: Long?,
    val category_name: String?,
    val category_icon: String?,
    val loan_parent_id: Long?,
    val parent_category_name: String?
)

data class CategoryTotal(
    val category_id: Long,
    val category_name: String,
    val category_icon: String,
    val total: Long
)

/** 报表只读取计入收支的金额和一级分类。TRANSFER 的 amount 在查询中已替换为手续费。 */
data class ReportEntry(
    val timestamp: Long,
    val type: String,
    val amount: Long,
    val categoryId: Long,
    val categoryName: String,
    val categoryIcon: String
)

/** 转账按流向（转出账户 → 转入账户）聚合 */
data class TransferFlowStat(
    val from_account_id: Long,
    val from_account_name: String,
    val to_account_id: Long?,
    val to_account_name: String?,
    val total: Long,
    val fee_total: Long,
    val count: Int
)

@Dao
interface TransactionDao {
    @Query("""
        SELECT t.id, t.type, t.amount, t.category_id, t.account_id,
               t.target_account_id, t.fee, t.counterparty, t.due_date,
               t.note, t.image_uri, t.transaction_date, t.recurring_id, t.loan_parent_id,
               c.name AS category_name, c.icon AS category_icon,
               pc.name AS parent_category_name
        FROM transactions t
        LEFT JOIN categories c ON t.category_id = c.id
        LEFT JOIN categories pc ON c.parent_id = pc.id
        WHERE t.is_deleted = 0
          AND t.transaction_date BETWEEN :start AND :end
        ORDER BY t.transaction_date DESC
    """)
    fun getByDateRange(start: Long, end: Long): Flow<List<TransactionWithCategory>>

    /** 某账户的全部交易（含作为转账转入方的记录），按时间倒序 */
    @Query("""
        SELECT t.id, t.type, t.amount, t.category_id, t.account_id,
               t.target_account_id, t.fee, t.counterparty, t.due_date,
               t.note, t.image_uri, t.transaction_date, t.recurring_id, t.loan_parent_id,
               c.name AS category_name, c.icon AS category_icon,
               pc.name AS parent_category_name
        FROM transactions t
        LEFT JOIN categories c ON t.category_id = c.id
        LEFT JOIN categories pc ON c.parent_id = pc.id
        WHERE t.is_deleted = 0
          AND (t.account_id = :accountId OR t.target_account_id = :accountId)
        ORDER BY t.transaction_date DESC
    """)
    fun getByAccount(accountId: Long): Flow<List<TransactionWithCategory>>

    @Query("SELECT * FROM transactions WHERE id = :id AND is_deleted = 0")
    fun getById(id: Long): Flow<TransactionEntity?>

    /** 一次性读取（可在事务内安全使用） */
    @Query("SELECT * FROM transactions WHERE id = :id AND is_deleted = 0")
    suspend fun getByIdOnce(id: Long): TransactionEntity?

    @Query("""SELECT COALESCE(MAX(id),0) FROM calibrations
        WHERE account_id = :source OR account_id = :target""")
    suspend fun calibrationId(source: Long, target: Long?): Long

    @Query("SELECT COALESCE(SUM(amount),0) FROM transactions WHERE is_deleted=0 AND loan_parent_id=:id")
    suspend fun paid(id: Long): Long

    @Query("""SELECT * FROM transactions WHERE is_deleted=0 AND type IN ('LOAN_BORROW','LOAN_LEND')
        ORDER BY transaction_date DESC, id DESC""")
    fun loans(): Flow<List<TransactionEntity>>

    @Insert
    suspend fun insert(entity: TransactionEntity): Long

    @Update
    suspend fun update(entity: TransactionEntity)

    @Query("UPDATE transactions SET is_deleted = 1, deleted_at = :now WHERE id = :id AND is_deleted = 0")
    suspend fun softDelete(id: Long, now: Long): Int

    /** 按一级分类统计；未选分类的交易归入"未分类"（id = -1），保证分项之和 = 总额 */
    @Query("""
        SELECT COALESCE(pc.id, -1) AS category_id,
               COALESCE(pc.name, '未分类') AS category_name,
               COALESCE(pc.icon, '❓') AS category_icon,
               SUM(t.amount) AS total
        FROM transactions t
        LEFT JOIN categories c ON t.category_id = c.id
        LEFT JOIN categories pc ON COALESCE(c.parent_id, c.id) = pc.id
        WHERE t.is_deleted = 0
          AND t.type = :type
          AND t.transaction_date BETWEEN :start AND :end
        GROUP BY COALESCE(pc.id, -1)
        ORDER BY total DESC
    """)
    fun getCategoryStats(start: Long, end: Long, type: String): Flow<List<CategoryTotal>>

    /** 同一查询覆盖本期和两个对比期，重叠的区间只读取一次。日历日由报表按所选时区划分。 */
    @Query("""
        SELECT t.transaction_date AS timestamp, t.type,
               CASE WHEN t.type = 'TRANSFER' THEN t.fee ELSE t.amount END AS amount,
               COALESCE(pc.id, -1) AS categoryId, COALESCE(pc.name, '未分类') AS categoryName,
               COALESCE(pc.icon, '❓') AS categoryIcon
        FROM transactions t
        LEFT JOIN categories c ON t.category_id = c.id
        LEFT JOIN categories pc ON COALESCE(c.parent_id, c.id) = pc.id
        WHERE t.is_deleted = 0
          AND (t.type IN ('INCOME','EXPENSE') OR (t.type = 'TRANSFER' AND t.fee > 0))
          AND (t.transaction_date BETWEEN :start AND :end
            OR t.transaction_date BETWEEN :previousStart AND :previousEnd
            OR t.transaction_date BETWEEN :yearStart AND :yearEnd)
    """)
    fun getReportEntries(
        start: Long, end: Long, previousStart: Long, previousEnd: Long, yearStart: Long, yearEnd: Long
    ): Flow<List<ReportEntry>>

    /** 子分类统计；直接记在父分类上的交易以"直接记录"行展示，保证子项合计 = 父项合计 */
    @Query("""
        SELECT c.id AS category_id, c.name AS category_name,
               c.icon AS category_icon, SUM(t.amount) AS total
        FROM transactions t
        JOIN categories c ON t.category_id = c.id
        WHERE t.is_deleted = 0
          AND t.type = :type
          AND t.transaction_date BETWEEN :start AND :end
          AND c.parent_id = :parentId
        GROUP BY c.id
        UNION ALL
        SELECT c.id AS category_id, '直接记录' AS category_name,
               c.icon AS category_icon, SUM(t.amount) AS total
        FROM transactions t
        JOIN categories c ON t.category_id = c.id
        WHERE t.is_deleted = 0
          AND t.type = :type
          AND t.transaction_date BETWEEN :start AND :end
          AND c.id = :parentId
        GROUP BY c.id
        ORDER BY total DESC
    """)
    fun getSubCategoryStats(start: Long, end: Long, type: String, parentId: Long): Flow<List<CategoryTotal>>

    @Query("SELECT * FROM transactions WHERE is_deleted = 0 ORDER BY transaction_date DESC")
    suspend fun getAllActiveList(): List<TransactionEntity>

    @Query("""
        SELECT * FROM transactions WHERE is_deleted = 0
          AND transaction_date BETWEEN :start AND :end
        ORDER BY transaction_date DESC
    """)
    suspend fun getByDateRangeList(start: Long, end: Long): List<TransactionEntity>

    @Query("""
        SELECT COALESCE(SUM(amount), 0) FROM transactions
        WHERE is_deleted = 0 AND type = :type
          AND transaction_date BETWEEN :start AND :end
    """)
    fun getTotalByType(start: Long, end: Long, type: String): Flow<Long>

    /** 转账按流向聚合统计（账户名从 accounts 表取，已删除账户名仍可显示） */
    @Query("""
        SELECT t.account_id AS from_account_id,
               COALESCE(a.name, '未知账户') AS from_account_name,
               t.target_account_id AS to_account_id,
               b.name AS to_account_name,
               SUM(t.amount) AS total,
               SUM(t.fee) AS fee_total,
               COUNT(*) AS count
        FROM transactions t
        LEFT JOIN accounts a ON t.account_id = a.id
        LEFT JOIN accounts b ON t.target_account_id = b.id
        WHERE t.is_deleted = 0 AND t.type = 'TRANSFER'
          AND t.transaction_date BETWEEN :start AND :end
        GROUP BY t.account_id, t.target_account_id
        ORDER BY total DESC
    """)
    fun getTransferFlowStats(start: Long, end: Long): Flow<List<TransferFlowStat>>

    /** 转账手续费合计：手续费是真实支出，需计入月支出统计 */
    @Query("""
        SELECT COALESCE(SUM(fee), 0) FROM transactions
        WHERE is_deleted = 0 AND type = 'TRANSFER'
          AND transaction_date BETWEEN :start AND :end
    """)
    fun getTransferFeeTotal(start: Long, end: Long): Flow<Long>
}
