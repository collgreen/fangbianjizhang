package com.example.fangbianjizhang.domain.usecase.transaction

import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.repository.TransactionRepository
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import javax.inject.Inject

class UpdateTransactionUseCase @Inject constructor(
    private val transactionRepo: TransactionRepository,
    private val balanceAdjuster: BalanceAdjuster,
    private val runner: TransactionRunner
) {
    suspend operator fun invoke(newTransaction: Transaction) {
        runner {
            val old = transactionRepo.getByIdOnce(newTransaction.id) ?: return@runner
            balanceAdjuster.reverse(old)
            val split = balanceAdjuster.apply(newTransaction)
            transactionRepo.update(
                newTransaction.copy(
                    createdAt = old.createdAt,
                    usedPart = split?.usedPart,
                    installmentPart = split?.installmentPart
                )
            )
        }
    }
}
