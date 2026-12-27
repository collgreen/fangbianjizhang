package com.example.fangbianjizhang.data.local.db.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import com.example.fangbianjizhang.data.local.db.entity.TransactionEntity
import kotlinx.coroutines.flow.Flow

data class SearchRow(
    @Embedded val entry: TransactionEntity,
    val categoryName: String?,
    val parentName: String?,
    val fromName: String?,
    val toName: String?
)

data class SearchOption(val id: Long, val name: String)

@Dao
interface SearchDao {
    @Query("""SELECT id, name FROM accounts WHERE is_deleted = 0 OR id IN
        (SELECT account_id FROM transactions WHERE is_deleted = 0 UNION
         SELECT target_account_id FROM transactions WHERE is_deleted = 0)
        ORDER BY is_deleted, sort_order, id""")
    fun accounts(): Flow<List<SearchOption>>

    @Query("""SELECT c.id, CASE WHEN p.name IS NULL THEN c.name ELSE p.name || ' / ' || c.name END AS name
        FROM categories c LEFT JOIN categories p ON p.id = c.parent_id
        WHERE c.is_deleted = 0 OR c.id IN (SELECT category_id FROM transactions WHERE is_deleted = 0)
        ORDER BY c.is_deleted, c.type, COALESCE(c.parent_id, c.id), c.parent_id, c.sort_order, c.id""")
    fun categories(): Flow<List<SearchOption>>

    // instr 按字面量查找，% 和 _ 不是通配符。历史记录保留已停用账户和分类的名称。
    @Query("""
        SELECT t.*, c.name AS categoryName, p.name AS parentName,
               a.name AS fromName, b.name AS toName
        FROM transactions t
        LEFT JOIN categories c ON c.id = t.category_id
        LEFT JOIN categories p ON p.id = c.parent_id
        LEFT JOIN accounts a ON a.id = t.account_id
        LEFT JOIN accounts b ON b.id = t.target_account_id
        WHERE t.is_deleted = 0 AND t.transaction_date BETWEEN :start AND :end
          AND (:type IS NULL OR t.type = :type)
          AND (:account IS NULL OR t.account_id = :account OR t.target_account_id = :account)
          AND (:category IS NULL OR c.id = :category OR c.parent_id = :category)
          AND (:amount IS NULL OR t.amount = :amount)
          AND (:keyword = '' OR t.amount = :keywordAmount
            OR instr(lower(t.note), lower(:keyword)) > 0
            OR instr(lower(t.counterparty), lower(:keyword)) > 0
            OR instr(lower(c.name), lower(:keyword)) > 0
            OR instr(lower(p.name), lower(:keyword)) > 0
            OR instr(lower(a.name), lower(:keyword)) > 0
            OR instr(lower(b.name), lower(:keyword)) > 0)
        ORDER BY t.transaction_date DESC, t.id DESC LIMIT :limit
    """)
    fun search(
        keyword: String, keywordAmount: Long?, amount: Long?, type: String?, account: Long?,
        category: Long?, start: Long, end: Long, limit: Int
    ): Flow<List<SearchRow>>
}
