package com.example.fangbianjizhang.domain.usecase.transaction

import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.TransactionRepository
import com.example.fangbianjizhang.domain.repository.SnapshotSource
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import javax.inject.Inject

class InsertTransactionUseCase @Inject constructor(
    private val transactionRepo: TransactionRepository,
    private val balanceAdjuster: BalanceAdjuster,
    private val runner: TransactionRunner
) {
    suspend operator fun invoke(transaction: Transaction): Long = runner {
        require(transaction.loanParentId == null) { "请从借贷明细登记归还" }
        post(transaction)
    }

    /** 只允许从原单进入；事务内核对剩余金额，拒绝重复点击和过期的结清请求。 */
    suspend fun repay(expected: Transaction, expectedRemaining: Long, amount: Long): Long = runner {
        val original = checkNotNull(transactionRepo.getByIdOnce(expected.id)) { "借贷原单已删除" }
        check(original == expected && original.loanParentId == null) { "原单已变化，请重新核对" }
        val remaining = Math.subtractExact(original.amount, transactionRepo.paid(original.id))
        check(remaining == expectedRemaining) { "待还金额已变化，请重新核对" }
        require(amount > 0 && amount <= remaining) { "归还金额必须大于零且不能超过未结金额" }
        val outgoing = when (original.type) {
            TransactionType.LOAN_BORROW -> true
            TransactionType.LOAN_LEND -> false
            else -> error("请选择借入或借出记录")
        }
        post(Transaction(
            type = if (outgoing) TransactionType.LOAN_LEND else TransactionType.LOAN_BORROW,
            accountId = original.accountId, amount = amount, loanParentId = original.id,
            transactionDate = System.currentTimeMillis(), counterparty = original.counterparty,
            note = if (outgoing) "归还借款" else "收回借款"
        ))
    }

    private suspend fun post(transaction: Transaction): Long {
        val split = balanceAdjuster.apply(transaction)
        val id = transactionRepo.insert(transaction.copy(
            usedPart = split?.usedPart, installmentPart = split?.installmentPart,
            calibrationId = transactionRepo.calibrationId(transaction.accountId, transaction.targetAccountId)
        ))
        runner.requestSnapshot(if (transaction.recurringId != null) SnapshotSource.RECURRING else SnapshotSource.POST)
        return id
    }
}

/** 只以校准序号判定，不比较可能回拨的系统时间或补录日期。 */
internal suspend fun TransactionRepository.requireReversible(t: Transaction) {
    check(calibrationId(t.accountId, t.targetAccountId) == t.calibrationId) {
        "记账后账户已手动校准，不能直接冲销，请核对当前余额"
    }
    check(paid(t.id) == 0L) { "请先核对并撤销关联的归还记录" }
}
