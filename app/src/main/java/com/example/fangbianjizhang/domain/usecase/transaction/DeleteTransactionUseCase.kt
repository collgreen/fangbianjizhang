package com.example.fangbianjizhang.domain.usecase.transaction

import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.repository.TransactionRepository
import com.example.fangbianjizhang.domain.repository.SnapshotSource
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import javax.inject.Inject

class DeleteTransactionUseCase @Inject constructor(
    private val transactionRepo: TransactionRepository,
    private val balanceAdjuster: BalanceAdjuster,
    private val runner: TransactionRunner
) {
    suspend operator fun invoke(id: Long, expected: Transaction? = null) {
        runner {
            val t = transactionRepo.getByIdOnce(id) ?: return@runner
            check(expected == null || expected == t) { "流水已变更，请重新打开后删除" }
            transactionRepo.requireReversible(t)
            // 抢占有效行成功才冲销；冲销失败时由同一事务回滚软删除。
            if (transactionRepo.softDelete(id)) {
                balanceAdjuster.reverse(t)
                runner.requestSnapshot(SnapshotSource.UNDO)
            }
        }
    }
}
