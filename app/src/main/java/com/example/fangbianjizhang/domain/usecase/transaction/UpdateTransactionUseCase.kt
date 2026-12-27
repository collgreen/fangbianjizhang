package com.example.fangbianjizhang.domain.usecase.transaction

import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.repository.TransactionRepository
import com.example.fangbianjizhang.domain.repository.SnapshotSource
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import javax.inject.Inject

class UpdateTransactionUseCase @Inject constructor(
    private val transactionRepo: TransactionRepository,
    private val balanceAdjuster: BalanceAdjuster,
    private val runner: TransactionRunner
) {
    suspend operator fun invoke(newTransaction: Transaction, expected: Transaction? = null) {
        runner {
            val old = current(newTransaction.id, expected)
            require(old.recurringId == null || newTransaction.transactionDate == old.transactionDate) {
                "定期流水按扣款日防重，不能修改日期"
            }
            check(old.loanParentId == null) { "归还明细不能直接修改，请在借贷页核对" }
            val edited = newTransaction.copy(
                loanParentId = old.loanParentId, calibrationId = old.calibrationId,
                createdAt = old.createdAt,
                imageUri = old.imageUri,
                recurringId = old.recurringId,
                usedPart = old.usedPart,
                installmentPart = old.installmentPart
            )
            // 备注、日期、分类及借贷信息不改变账务，不能用今日欠款重新分配历史还款。
            if (old.type == edited.type && old.amount == edited.amount && old.accountId == edited.accountId &&
                old.targetAccountId == edited.targetAccountId && old.fee == edited.fee) {
                transactionRepo.update(edited)
            } else {
                transactionRepo.requireReversible(old)
                balanceAdjuster.reverse(old)
                val split = balanceAdjuster.apply(edited)
                transactionRepo.update(edited.copy(usedPart = split?.usedPart, installmentPart = split?.installmentPart,
                    calibrationId = transactionRepo.calibrationId(edited.accountId, edited.targetAccountId)))
                runner.requestSnapshot(SnapshotSource.EDIT)
            }
        }
    }

    suspend fun confirmRepaymentSplit(expected: Transaction, split: BalanceAdjuster.RepaymentSplit): Transaction =
        runner {
            val confirmed = balanceAdjuster.confirmSplit(current(expected.id, expected), split)
            transactionRepo.update(confirmed)
            confirmed
        }

    private suspend fun current(id: Long, expected: Transaction?): Transaction {
        val old = checkNotNull(transactionRepo.getByIdOnce(id)) { "这笔流水已删除或不存在" }
        check(expected == null || expected == old) { "流水已变更，请重新打开后编辑" }
        return old
    }
}
