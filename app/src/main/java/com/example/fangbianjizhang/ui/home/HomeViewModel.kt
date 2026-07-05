package com.example.fangbianjizhang.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.usecase.transaction.DeleteTransactionUseCase
import com.example.fangbianjizhang.domain.repository.AccountRepository
import com.example.fangbianjizhang.domain.repository.BudgetRepository
import com.example.fangbianjizhang.domain.repository.DailySummary
import com.example.fangbianjizhang.domain.repository.TransactionRepository
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.data.local.db.dao.TransactionDao
import com.example.fangbianjizhang.util.DateUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.Locale
import javax.inject.Inject

data class BudgetStatus(
    val mode: BudgetMode = BudgetMode.NONE,
    val budget: Long = 0,
    val spent: Long = 0,
    /** 年度预算：当年 12 个月生效月预算之和（与月度联动） */
    val yearlyBudget: Long = 0,
    val yearlySpent: Long = 0
)

data class RepaymentReminder(
    val accountName: String,
    val repaymentDay: Int,
    val daysLeft: Int,
    val isCredit: Boolean,
    val amount: Long = 0
)

data class HomeUiState(
    val year: Int = LocalDate.now().year,
    val month: Int = LocalDate.now().monthValue,
    val budgetStatus: BudgetStatus = BudgetStatus(),
    val dailySummaries: List<DailySummary> = emptyList(),
    val repaymentReminders: List<RepaymentReminder> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val monthlyExpense: Long = 0,
    val monthlyIncome: Long = 0,
    val isLoading: Boolean = true
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val transactionRepo: TransactionRepository,
    private val budgetRepo: BudgetRepository,
    private val accountRepo: AccountRepository,
    private val transactionDao: TransactionDao,
    private val deleteTransactionUseCase: DeleteTransactionUseCase,
    private val prefs: PreferencesManager
) : ViewModel() {

    // 年+月单一状态原子更新，避免跨年切换时发射 (旧年, 新月) 的瞬时错误组合
    private val _yearMonth = MutableStateFlow(LocalDate.now().let { it.year to it.monthValue })

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val uiState: StateFlow<HomeUiState> = _yearMonth
        .flatMapLatest { (y, m) ->
            val (start, end) = DateUtils.monthRange(y, m)
            val ym = String.format(Locale.ROOT, "%d-%02d", y, m)
            combine(
                transactionRepo.getDailySummary(start, end),
                budgetFlow(y, ym, start, end),
                repaymentFlow(),
                accountRepo.getAllActive(),
                combine(
                    transactionDao.getTotalByType(start, end, "EXPENSE"),
                    transactionDao.getTotalByType(start, end, "INCOME"),
                    transactionDao.getTransferFeeTotal(start, end)
                ) { exp, inc, fee -> Triple(exp, inc, fee) }
            ) { summaries, budget, reminders, accounts, totals ->
                HomeUiState(
                    year = y,
                    month = m,
                    budgetStatus = budget,
                    dailySummaries = summaries,
                    repaymentReminders = reminders,
                    accounts = accounts,
                    // 转账手续费是真实支出，计入月支出
                    monthlyExpense = totals.first + totals.third,
                    monthlyIncome = totals.second,
                    isLoading = false
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUiState())

    fun prevMonth() {
        _yearMonth.value = _yearMonth.value.let { (y, m) ->
            if (m == 1) y - 1 to 12 else y to m - 1
        }
    }

    fun nextMonth() {
        val now = LocalDate.now()
        _yearMonth.value = _yearMonth.value.let { (y, m) ->
            when {
                y > now.year || (y == now.year && m >= now.monthValue) -> y to m
                m == 12 -> y + 1 to 1
                else -> y to m + 1
            }
        }
    }

    fun deleteTransaction(id: Long) {
        viewModelScope.launch {
            runCatching { deleteTransactionUseCase(id) }
                .onFailure { _message.value = "删除失败: ${it.message ?: "未知错误"}" }
        }
    }

    fun clearMessage() {
        _message.value = null
    }

    private fun repaymentFlow(): Flow<List<RepaymentReminder>> {
        return accountRepo.getAllActive().map { accounts ->
            val today = LocalDate.now()
            accounts.filter {
                (it.type == AccountType.CREDIT || it.type == AccountType.LOAN) && it.repaymentDay != null
            }.map { acc ->
                val repayDay = acc.repaymentDay!!
                // 还款日可能超过当月天数（如 31 号遇 2 月），钳制到月末，避免 DateTimeException
                val thisMonth = today.withDayOfMonth(repayDay.coerceIn(1, today.lengthOfMonth()))
                val nextRepay = if (!thisMonth.isAfter(today)) {
                    val nextMonth = today.plusMonths(1)
                    nextMonth.withDayOfMonth(repayDay.coerceIn(1, nextMonth.lengthOfMonth()))
                } else {
                    thisMonth
                }
                val daysLeft = java.time.temporal.ChronoUnit.DAYS.between(today, nextRepay).toInt()
                val amount = if (acc.type == AccountType.CREDIT)
                    (acc.usedAmount ?: 0) + (acc.installmentAmount ?: 0)
                    else acc.monthlyPayment ?: 0
                RepaymentReminder(acc.name, repayDay, daysLeft, acc.type == AccountType.CREDIT, amount)
            }.sortedBy { it.daysLeft }
        }
    }

    private fun budgetFlow(year: Int, ym: String, start: Long, end: Long): Flow<BudgetStatus> {
        val monthlyFlow = combine(
            prefs.budgetMode,
            budgetRepo.getEffectiveTotalBudget(ym),
            budgetRepo.getEffectiveCategoryBudgetSum(ym),
            transactionDao.getTotalByType(start, end, "EXPENSE"),
            transactionDao.getTransferFeeTotal(start, end)
        ) { mode, totalBudget, categorySum, spent, fee ->
            when (mode) {
                BudgetMode.NONE -> BudgetStatus()
                BudgetMode.TOTAL -> BudgetStatus(mode, totalBudget?.amount ?: 0, spent + fee)
                BudgetMode.PER_CATEGORY -> BudgetStatus(mode, categorySum, spent + fee)
            }
        }
        // 年度进度与月度联动：年预算 = 12 个月生效月预算之和；年支出同口径含转账手续费
        val (yearStart, yearEnd) = DateUtils.yearRange(year)
        val yearlyFlow = combine(
            budgetRepo.getEffectiveYearlyBudget(year),
            transactionDao.getTotalByType(yearStart, yearEnd, "EXPENSE"),
            transactionDao.getTransferFeeTotal(yearStart, yearEnd)
        ) { budget, spent, fee -> budget to (spent + fee) }
        return combine(monthlyFlow, yearlyFlow) { monthly, (yearlyBudget, yearlySpent) ->
            if (monthly.mode == BudgetMode.NONE) monthly
            else monthly.copy(yearlyBudget = yearlyBudget, yearlySpent = yearlySpent)
        }
    }
}
