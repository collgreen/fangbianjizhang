package com.example.fangbianjizhang.ui.statistics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.data.local.db.dao.CategoryTotal
import com.example.fangbianjizhang.data.local.db.dao.TransactionDao
import com.example.fangbianjizhang.data.local.db.dao.TransferFlowStat
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.repository.BudgetRepository
import com.example.fangbianjizhang.domain.repository.TransactionRepository
import kotlinx.coroutines.Dispatchers
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/** 统计维度：支出 / 收入 / 转账 */
enum class StatType(val label: String) {
    EXPENSE("支出"), INCOME("收入"), TRANSFER("转账")
}

data class StatisticsUiState(
    val period: StatisticsPeriod = StatisticsPeriod(),
    val trend: List<MonthTotals> = emptyList(),
    val totalIncome: Long = 0,
    val totalExpense: Long = 0,
    val categoryStats: List<CategoryTotal> = emptyList(),
    val transferStats: List<TransferFlowStat> = emptyList(),
    val statType: StatType = StatType.EXPENSE,
    val budgetMode: BudgetMode = BudgetMode.NONE,
    val totalBudget: Long = 0,
    val categoryBudgets: Map<Long, Long> = emptyMap(),
    val isLoading: Boolean = true
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class StatisticsViewModel @Inject constructor(
    private val transactionDao: TransactionDao,
    private val budgetRepo: BudgetRepository,
    private val transactionRepo: TransactionRepository
) : ViewModel() {
    private val period = MutableStateFlow(StatisticsPeriod())
    private val statType = MutableStateFlow(StatType.EXPENSE)
    private val _expandedCategories = MutableStateFlow<Set<Long>>(emptySet())
    val expandedCategories: StateFlow<Set<Long>> = _expandedCategories.asStateFlow()

    val uiState: StateFlow<StatisticsUiState> = period.flatMapLatest { selected ->
        val (start, end) = selected.bounds
        val rankings = statType.flatMapLatest { type ->
            if (type == StatType.TRANSFER) {
                transactionDao.getTransferFlowStats(start, end).map { Rankings(type, transfers = it) }
            } else {
                transactionDao.getCategoryStats(start, end, type.name).map { Rankings(type, categories = it) }
            }
        }
        val trend = if (selected.type == PeriodType.YEAR) {
            transactionRepo.getDailySummary(start, end)
                .map { annualTrend(it, selected.zone) }
                .flowOn(Dispatchers.Default)
        } else flowOf(emptyList())
        val totals = combine(
            transactionDao.getTotalByType(start, end, "INCOME"),
            transactionDao.getTotalByType(start, end, "EXPENSE"),
            transactionDao.getTransferFeeTotal(start, end)
        ) { income, expense, fee -> Totals(income, expense + fee, fee) }
        combine(totals, rankings, trend, budgetRepo.observeHistory()) { sum, rows, months, history ->
            val budget = selected.budget(history)
            StatisticsUiState(
                period = selected,
                trend = months,
                totalIncome = sum.income,
                totalExpense = sum.expense,
                categoryStats = if (rows.type == StatType.EXPENSE) expenseCategories(rows.categories, sum.fee)
                    else rows.categories,
                transferStats = rows.transfers,
                statType = rows.type,
                budgetMode = budget.mode,
                totalBudget = budget.total,
                categoryBudgets = budget.categories,
                isLoading = false
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StatisticsUiState())

    private data class Totals(val income: Long, val expense: Long, val fee: Long)
    private data class Rankings(
        val type: StatType,
        val categories: List<CategoryTotal> = emptyList(),
        val transfers: List<TransferFlowStat> = emptyList()
    )

    fun refreshDate(today: LocalDate, zone: ZoneId) {
        period.update { it.refresh(today, zone) }
    }

    fun changePeriod(type: PeriodType) {
        require(type != PeriodType.CUSTOM)
        period.update { it.copy(type = type) }
        _expandedCategories.value = emptySet()
    }

    fun selectDates(first: LocalDate, last: LocalDate) {
        period.update { it.copy(type = PeriodType.CUSTOM, custom = first..last) }
        _expandedCategories.value = emptySet()
    }

    fun shiftPeriod(step: Long) {
        period.update { it.shift(step) }
        _expandedCategories.value = emptySet()
    }

    fun setStatType(type: StatType) {
        if (statType.value == type) return
        statType.value = type
        _expandedCategories.value = emptySet()
    }

    fun toggleCategoryExpand(categoryId: Long) {
        _expandedCategories.update { current ->
            if (current.contains(categoryId)) current - categoryId else current + categoryId
        }
    }

    fun getSubCategoryStats(parentId: Long, selected: StatisticsPeriod, type: StatType): Flow<List<CategoryTotal>> {
        val (start, end) = selected.bounds
        return transactionDao.getSubCategoryStats(start, end, type.name, parentId)
    }
}
