package com.example.fangbianjizhang.ui.loans

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.AccountRepository
import com.example.fangbianjizhang.domain.repository.TransactionRepository
import com.example.fangbianjizhang.domain.usecase.transaction.InsertTransactionUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

internal data class Loan(val original: Transaction, val payments: List<Transaction>, val account: String?) {
    val remaining = original.amount - payments.sumOf { it.amount }
    val outgoing = original.type == TransactionType.LOAN_BORROW
    val action get() = if (outgoing) "归还" else "收回"
}

@HiltViewModel
internal class LoansViewModel @Inject constructor(
    transactions: TransactionRepository,
    accounts: AccountRepository,
    private val insert: InsertTransactionUseCase
) : ViewModel() {
    val loans = combine(transactions.loans(), accounts.getAllActive()) { rows, active ->
        val names = active.associate { it.id to it.name }
        val payments = rows.filter { it.loanParentId != null }.groupBy { it.loanParentId }
        rows.filter { it.loanParentId == null }.map { Loan(it, payments[it.id].orEmpty(), names[it.accountId]) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()
    fun dismiss() { _message.value = null }

    fun pay(loan: Loan, amount: Long) {
        if (!_busy.compareAndSet(false, true)) return
        viewModelScope.launch {
            try {
                insert.repay(loan.original, loan.remaining, amount)
                _message.value = if (amount == loan.remaining) "已结清" else "已登记${loan.action}"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _message.value = e.message ?: "登记失败，请核对账本"
            } finally { _busy.value = false }
        }
    }
}
