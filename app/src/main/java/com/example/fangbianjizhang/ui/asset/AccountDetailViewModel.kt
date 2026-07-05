package com.example.fangbianjizhang.ui.asset

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.AccountRepository
import com.example.fangbianjizhang.domain.repository.TransactionRepository
import com.example.fangbianjizhang.util.DateUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/** 账户视角的月度分组：流出/流入均相对本账户而言 */
data class AccountMonthGroup(
    val year: Int,
    val month: Int,
    val outflow: Long,
    val inflow: Long,
    val transactions: List<Transaction>
)

data class AccountDetailUiState(
    val account: Account? = null,
    val accountNames: Map<Long, String> = emptyMap(),
    val monthGroups: List<AccountMonthGroup> = emptyList(),
    val isLoading: Boolean = true
)

@HiltViewModel
class AccountDetailViewModel @Inject constructor(
    private val accountRepo: AccountRepository,
    transactionRepo: TransactionRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val accountId: Long = savedStateHandle.get<Long>("accountId") ?: -1L

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val uiState: StateFlow<AccountDetailUiState> = combine(
        accountRepo.getById(accountId),
        accountRepo.getAllActive(),
        transactionRepo.getByAccount(accountId)
    ) { account, accounts, transactions ->
        AccountDetailUiState(
            account = account,
            accountNames = accounts.associate { it.id to it.name },
            monthGroups = groupByMonth(transactions),
            isLoading = false
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AccountDetailUiState())

    private fun groupByMonth(transactions: List<Transaction>): List<AccountMonthGroup> =
        transactions
            .groupBy { DateUtils.toLocalDate(it.transactionDate).let { d -> d.year to d.monthValue } }
            .map { (ym, txs) ->
                AccountMonthGroup(
                    year = ym.first,
                    month = ym.second,
                    outflow = txs.filter { isOutflow(it) }.sumOf { it.amount + feeIfSource(it) },
                    inflow = txs.filter { !isOutflow(it) }.sumOf { it.amount },
                    transactions = txs
                )
            }
            .sortedWith(compareByDescending<AccountMonthGroup> { it.year }.thenByDescending { it.month })

    /** 相对本账户是否为资金流出 */
    fun isOutflow(tx: Transaction): Boolean = when (tx.type) {
        TransactionType.EXPENSE, TransactionType.LOAN_LEND -> true
        TransactionType.INCOME, TransactionType.LOAN_BORROW -> false
        TransactionType.TRANSFER -> tx.accountId == accountId
    }

    private fun feeIfSource(tx: Transaction): Long =
        if (tx.type == TransactionType.TRANSFER && tx.accountId == accountId) tx.fee else 0

    // 校准均为单字段绝对值写入，避免整行覆盖丢失并发变更
    fun setBalance(newBalance: Long) {
        viewModelScope.launch {
            runCatching { accountRepo.setBalanceValue(accountId, newBalance) }
                .onFailure { _message.value = "修改失败: ${it.message ?: "未知错误"}" }
        }
    }

    fun setUsedAmount(newUsed: Long) {
        viewModelScope.launch {
            runCatching { accountRepo.setUsedAmountValue(accountId, newUsed) }
                .onFailure { _message.value = "修改失败: ${it.message ?: "未知错误"}" }
        }
    }

    /** 修改贷款“剩余待还”：换算为已还金额写入（剩余 = 总贷款 - 已还） */
    fun setLoanRemaining(totalLoan: Long, remaining: Long) {
        viewModelScope.launch {
            runCatching { accountRepo.setAlreadyPaidValue(accountId, totalLoan - remaining) }
                .onFailure { _message.value = "修改失败: ${it.message ?: "未知错误"}" }
        }
    }

    fun clearMessage() {
        _message.value = null
    }
}
