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
import com.example.fangbianjizhang.data.local.db.dao.TransactionDao
import com.example.fangbianjizhang.util.DateUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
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
    private val deleteTransactionUseCase: DeleteTransactionUseCase
) : ViewModel() {

    private val period = MutableStateFlow(HomePeriod())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    val uiState: StateFlow<HomeUiState> = period.flatMapLatest { (today, month, zone) ->
        val (start, end) = DateUtils.dateRange(month.atDay(1), month.atEndOfMonth(), zone)
        val (yearStart, yearEnd) = DateUtils.yearRange(month.year)
        combine(
            transactionRepo.getDailySummary(start, end),
            budgetRepo.observeHistory(),
            accountRepo.getAllActive(),
            transactionDao.getTotalByType(yearStart, yearEnd, "EXPENSE"),
            transactionDao.getTransferFeeTotal(yearStart, yearEnd)
        ) { summaries, history, accounts, expense, fees ->
            val current = history.at(month)
            val spent = summaries.sumOf { it.totalExpense }
            HomeUiState(
                year = month.year,
                month = month.monthValue,
                budgetStatus = BudgetStatus(
                    mode = current.mode,
                    budget = current.total,
                    spent = spent,
                    yearlyBudget = history.yearly(month.year),
                    yearlySpent = expense + fees
                ),
                dailySummaries = summaries,
                repaymentReminders = repaymentReminders(accounts, today),
                accounts = accounts,
                monthlyExpense = spent,
                monthlyIncome = summaries.sumOf { it.totalIncome },
                isLoading = false
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HomeUiState())

    fun refreshDate(today: LocalDate, zone: ZoneId) {
        period.update { it.refresh(today, zone) }
    }

    fun prevMonth() {
        period.update { it.copy(month = it.month.minusMonths(1)) }
    }

    fun nextMonth() {
        period.update { it.copy(month = minOf(it.month.plusMonths(1), YearMonth.from(it.today))) }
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
}

internal data class HomePeriod(
    val today: LocalDate = LocalDate.now(),
    val month: YearMonth = YearMonth.from(today),
    val zone: ZoneId = ZoneId.systemDefault()
) {
    fun refresh(date: LocalDate, newZone: ZoneId): HomePeriod {
        val current = YearMonth.from(date)
        val selected = if (month == YearMonth.from(today)) current else minOf(month, current)
        return HomePeriod(date, selected, newZone)
    }
}

internal fun repaymentReminders(accounts: List<Account>, today: LocalDate): List<RepaymentReminder> =
    accounts.mapNotNull { account ->
        val day = account.repaymentDay ?: return@mapNotNull null
        val credit = account.type == AccountType.CREDIT
        if (!credit && account.type != AccountType.LOAN) return@mapNotNull null
        fun dueIn(month: YearMonth) = month.atDay(day.coerceIn(1, month.lengthOfMonth()))
        val month = YearMonth.from(today)
        val thisDue = dueIn(month)
        val next = if (thisDue.isBefore(today)) dueIn(month.plusMonths(1)) else thisDue
        val amount = if (credit) (account.usedAmount ?: 0) + (account.installmentAmount ?: 0)
            else account.monthlyPayment ?: 0
        RepaymentReminder(account.name, day, ChronoUnit.DAYS.between(today, next).toInt(), credit, amount)
    }.sortedBy { it.daysLeft }
