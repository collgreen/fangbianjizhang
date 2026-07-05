package com.example.fangbianjizhang.ui.statistics

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.data.local.db.dao.CategoryTotal
import com.example.fangbianjizhang.data.local.db.dao.TransactionDao
import com.example.fangbianjizhang.data.local.db.dao.TransferFlowStat
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.repository.BudgetRepository
import com.example.fangbianjizhang.util.DateUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import java.time.LocalDate
import javax.inject.Inject

/** 统计维度：支出 / 收入 / 转账 */
enum class StatType(val label: String) {
    EXPENSE("支出"), INCOME("收入"), TRANSFER("转账")
}

data class StatisticsUiState(
    val year: Int = LocalDate.now().year,
    val month: Int = LocalDate.now().monthValue,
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
    private val prefs: PreferencesManager
) : ViewModel() {

    // 年+月单一状态原子更新，避免跨年切换发射瞬时错误组合
    private val _yearMonth = MutableStateFlow(LocalDate.now().let { it.year to it.monthValue })
    private val _statType = MutableStateFlow(StatType.EXPENSE)
    private val _expandedCategories = MutableStateFlow<Set<Long>>(emptySet())

    val expandedCategories: StateFlow<Set<Long>> = _expandedCategories.asStateFlow()

    val uiState: StateFlow<StatisticsUiState> = combine(
        _yearMonth, _statType
    ) { (y, m), t -> Triple(y, m, t) }
        .flatMapLatest { (y, m, statType) ->
            val (start, end) = DateUtils.monthRange(y, m)
            val ym = String.format(java.util.Locale.ROOT, "%d-%02d", y, m)
            val dataFlow = combine(
                transactionDao.getTotalByType(start, end, "INCOME"),
                transactionDao.getTotalByType(start, end, "EXPENSE"),
                transactionDao.getTransferFeeTotal(start, end),
                // 转账无分类：转账维度下不查分类统计，避免全部聚成“未分类”
                if (statType == StatType.TRANSFER) flowOf(emptyList())
                else transactionDao.getCategoryStats(start, end, statType.name),
                transactionDao.getTransferFlowStats(start, end)
            ) { income, expense, fee, stats, transfers ->
                // 转账手续费是真实支出，计入总支出
                StatData(income, expense + fee, stats, transfers)
            }
            val budgetFlow = combine(
                prefs.budgetMode,
                budgetRepo.getEffectiveTotalBudget(ym),
                budgetRepo.getEffectiveByYearMonth(ym)
            ) { mode, totalBudget, allBudgets -> Triple(mode, totalBudget, allBudgets) }
            combine(dataFlow, budgetFlow) { data, (mode, totalBudget, allBudgets) ->
                val catBudgets = allBudgets
                    .filter { it.categoryId != null }
                    .associate { it.categoryId!! to it.amount }
                StatisticsUiState(
                    year = y,
                    month = m,
                    totalIncome = data.income,
                    totalExpense = data.expense,
                    categoryStats = data.categoryStats,
                    transferStats = data.transferStats,
                    statType = statType,
                    budgetMode = mode,
                    totalBudget = totalBudget?.amount ?: 0,
                    categoryBudgets = catBudgets,
                    isLoading = false
                )
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), StatisticsUiState())

    private data class StatData(
        val income: Long,
        val expense: Long,
        val categoryStats: List<CategoryTotal>,
        val transferStats: List<TransferFlowStat>
    )

    fun prevMonth() {
        _yearMonth.value = _yearMonth.value.let { (y, m) ->
            if (m == 1) y - 1 to 12 else y to m - 1
        }
    }

    fun nextMonth() {
        // 与首页一致：不允许翻到未来月份
        val now = LocalDate.now()
        _yearMonth.value = _yearMonth.value.let { (y, m) ->
            when {
                y > now.year || (y == now.year && m >= now.monthValue) -> y to m
                m == 12 -> y + 1 to 1
                else -> y to m + 1
            }
        }
    }

    fun setStatType(type: StatType) {
        if (_statType.value == type) return
        _statType.value = type
        _expandedCategories.value = emptySet()
    }

    fun toggleCategoryExpand(categoryId: Long) {
        _expandedCategories.value = _expandedCategories.value.let { current ->
            if (current.contains(categoryId)) current - categoryId else current + categoryId
        }
    }

    fun getSubCategoryStats(parentId: Long): Flow<List<CategoryTotal>> {
        val (y, m) = _yearMonth.value
        val (start, end) = DateUtils.monthRange(y, m)
        return transactionDao.getSubCategoryStats(start, end, _statType.value.name, parentId)
    }
}
