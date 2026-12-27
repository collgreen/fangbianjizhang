package com.example.fangbianjizhang.data.repository

import com.example.fangbianjizhang.data.local.db.dao.TransactionDao
import com.example.fangbianjizhang.data.local.db.dao.TransactionWithCategory
import com.example.fangbianjizhang.data.mapper.toDomain
import com.example.fangbianjizhang.data.mapper.toEntity
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.DailySummary
import com.example.fangbianjizhang.domain.repository.TransactionRepository
import com.example.fangbianjizhang.util.DateUtils
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class TransactionRepositoryImpl @Inject constructor(
    private val dao: TransactionDao
) : TransactionRepository {

    override fun getByDateRange(start: Long, end: Long): Flow<List<Transaction>> =
        dao.getByDateRange(start, end).map { list -> list.map { it.toTransaction() } }

    override fun getByAccount(accountId: Long): Flow<List<Transaction>> =
        dao.getByAccount(accountId).map { list -> list.map { it.toTransaction() } }

    private fun TransactionWithCategory.toTransaction() = Transaction(
        id = id,
        type = TransactionType.valueOf(type),
        amount = amount,
        categoryId = category_id,
        categoryName = category_name,
        accountId = account_id,
        targetAccountId = target_account_id,
        fee = fee,
        counterparty = counterparty,
        dueDate = due_date,
        note = note,
        imageUri = image_uri,
        transactionDate = transaction_date,
        loanParentId = loan_parent_id,
        recurringId = recurring_id
    )

    override fun getDailySummary(start: Long, end: Long): Flow<List<DailySummary>> =
        getByDateRange(start, end).map { transactions ->
            transactions.groupBy { DateUtils.toLocalDate(it.transactionDate) }
                .map { (date, txns) ->
                    DailySummary(
                        dayTimestamp = txns.first().transactionDate,
                        totalExpense = txns.dailyExpense(),
                        totalIncome = txns.filter { it.type == TransactionType.INCOME }.sumOf { it.amount },
                        transactions = txns
                    )
                }
                .sortedByDescending { it.dayTimestamp }
        }

    override fun getById(id: Long): Flow<Transaction?> =
        dao.getById(id).map { it?.toDomain() }

    override suspend fun getByIdOnce(id: Long): Transaction? =
        dao.getByIdOnce(id)?.toDomain()

    override fun loans() = dao.loans().map { rows -> rows.map { it.toDomain() } }
    override suspend fun paid(id: Long) = dao.paid(id)
    override suspend fun calibrationId(source: Long, target: Long?) = dao.calibrationId(source, target)
    override suspend fun insert(transaction: Transaction) = dao.insert(transaction.toEntity())

    override suspend fun update(transaction: Transaction) {
        dao.update(transaction.toEntity())
    }

    override suspend fun softDelete(id: Long) =
        dao.softDelete(id, System.currentTimeMillis()) == 1
}

/** 与月支出一致：转账只计手续费。 */
internal fun List<Transaction>.dailyExpense(): Long = sumOf { tx ->
    when (tx.type) {
        TransactionType.EXPENSE -> tx.amount
        TransactionType.TRANSFER -> tx.fee
        else -> 0L
    }
}
