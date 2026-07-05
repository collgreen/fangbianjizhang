package com.example.fangbianjizhang.domain.usecase.transaction

import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.repository.TransactionRepository
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import javax.inject.Inject

class InsertTransactionUseCase @Inject constructor(
    private val transactionRepo: TransactionRepository,
    private val balanceAdjuster: BalanceAdjuster,
    private val runner: TransactionRunner
) {
    suspend operator fun invoke(transaction: Transaction) {
        runner {
            val split = balanceAdjuster.apply(transaction)
            transactionRepo.insert(
                transaction.copy(
                    usedPart = split?.usedPart,
                    installmentPart = split?.installmentPart
                )
            )
        }
    }
}
