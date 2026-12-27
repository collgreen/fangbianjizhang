package com.example.fangbianjizhang.domain.repository

import com.example.fangbianjizhang.domain.model.Transaction
import kotlinx.coroutines.flow.Flow

data class DailySummary(
    val dayTimestamp: Long,
    val totalExpense: Long,
    val totalIncome: Long,
    val transactions: List<Transaction>
)

interface TransactionRepository {
    fun getByDateRange(start: Long, end: Long): Flow<List<Transaction>>
    /** 某账户的全部交易（含作为转账转入方的记录） */
    fun getByAccount(accountId: Long): Flow<List<Transaction>>
    fun getDailySummary(start: Long, end: Long): Flow<List<DailySummary>>
    fun getById(id: Long): Flow<Transaction?>
    /** 一次性读取（可在事务内安全使用） */
    suspend fun getByIdOnce(id: Long): Transaction?
    fun loans(): Flow<List<Transaction>>
    suspend fun paid(id: Long): Long
    suspend fun calibrationId(source: Long, target: Long?): Long
    suspend fun insert(transaction: Transaction): Long
    suspend fun update(transaction: Transaction)
    /** 仅首次删除有效流水返回 true；调用方据此在同一事务内冲销。 */
    suspend fun softDelete(id: Long): Boolean
}
