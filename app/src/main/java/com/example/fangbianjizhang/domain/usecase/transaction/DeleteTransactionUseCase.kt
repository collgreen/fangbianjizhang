package com.example.fangbianjizhang.domain.usecase.transaction

import com.example.fangbianjizhang.domain.repository.TransactionRepository
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import javax.inject.Inject

class DeleteTransactionUseCase @Inject constructor(
    private val transactionRepo: TransactionRepository,
    private val balanceAdjuster: BalanceAdjuster,
    private val runner: TransactionRunner
) {
    suspend operator fun invoke(id: Long) {
        runner {
            val t = transactionRepo.getByIdOnce(id) ?: return@runner
            balanceAdjuster.reverse(t)
            transactionRepo.softDelete(id)
        }
    }
}
