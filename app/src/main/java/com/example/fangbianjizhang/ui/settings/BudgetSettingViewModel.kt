package com.example.fangbianjizhang.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.data.local.db.dao.CategoryTotal
import com.example.fangbianjizhang.domain.model.*
import com.example.fangbianjizhang.domain.repository.BudgetRepository
import com.example.fangbianjizhang.domain.repository.CategoryRepository
import com.example.fangbianjizhang.domain.usecase.statistics.GetCategoryStatsUseCase
import com.example.fangbianjizhang.util.AmountFormatter
import com.example.fangbianjizhang.util.DateUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.YearMonth
import javax.inject.Inject

enum class BudgetPage(val label: String) { MONTH("月预算"), YEAR("年预算"), BALANCE("年度余额") }

data class BudgetDraft(
    val original: EffectiveBudget = EffectiveBudget(),
    val mode: BudgetMode = original.mode,
    val inherit: Boolean = false,
    val totalBudget: String = if (original.mode == BudgetMode.TOTAL) AmountFormatter.toDisplay(original.total) else "",
    val categoryBudgets: Map<Long, String> = original.categories.mapValues { AmountFormatter.toDisplay(it.value) }
) {
    fun toBudget(categories: List<Category>, period: String): EffectiveBudget? {
        if (inherit) return null
        // 未编辑的历史配置可能包含已停用的分类，保存另一周期时须原样保留。
        if (this == BudgetDraft(original)) return original
        fun amount(text: String, name: String): Long = requireNotNull(AmountFormatter.parse(text)?.takeIf { it > 0 }) {
            "$period · $name 请输入大于零的金额"
        }
        return when (mode) {
            BudgetMode.NONE -> EffectiveBudget()
            BudgetMode.TOTAL -> EffectiveBudget(BudgetMode.TOTAL, amount(totalBudget, "总预算"))
            BudgetMode.PER_CATEGORY -> {
                val values = categories.mapNotNull { category ->
                    val text = categoryBudgets[category.id]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                    category.id to amount(text, category.name)
                }.toMap()
                require(values.isNotEmpty()) { "$period · 请至少填写一个分类预算" }
                EffectiveBudget(BudgetMode.PER_CATEGORY, values.values.sum(), values)
            }
        }
    }
}

data class BudgetSettingUiState(
    val month: YearMonth = YearMonth.now(),
    val page: BudgetPage = BudgetPage.MONTH,
    val monthly: BudgetDraft = BudgetDraft(),
    val annual: BudgetDraft = BudgetDraft(),
    val previousBudget: EffectiveBudget = EffectiveBudget(),
    val loading: Boolean = true,
    val saving: Boolean = false,
    val categories: List<Category> = emptyList(),
    val saved: Boolean = false,
    val errorMessage: String? = null
) {
    val draft get() = if (page == BudgetPage.YEAR) annual else monthly
    val changesMode get() = listOf(monthly, annual).any {
        it.original.mode != BudgetMode.NONE && it.original.mode != if (it.inherit) previousBudget.mode else it.mode
    }
}

internal data class CategoryBalance(val id: Long, val label: String, val budget: Long?, val spent: Long) {
    val remaining get() = budget?.minus(spent)
}

internal data class AnnualOverview(
    val total: Long, val spent: Long, val hasAnnualLimit: Boolean, val monthlyLumpSum: Long, val categories: List<CategoryBalance>
)

internal fun categoryBalances(
    categories: List<Category>, budgets: Map<Long, Long>, expenses: List<CategoryTotal>
): List<CategoryBalance> {
    val labels = categories.associateTo(linkedMapOf()) { it.id to it.name }
    val spent = expenses.associateBy { it.category_id }
    // 历史年份还要显示后来被删除的一级分类，即使当年没有支出。
    expenses.filter { it.category_id > 0 }.forEach { labels.putIfAbsent(it.category_id, it.category_name) }
    budgets.keys.forEach { id ->
        labels.putIfAbsent(id, spent[id]?.category_name ?: "已删除分类 #$id")
    }
    return labels.map { (id, label) -> CategoryBalance(id, label, budgets[id], spent[id]?.total ?: 0L) }
        .sortedByDescending { it.budget != null }
}

@HiltViewModel
class BudgetSettingViewModel @Inject constructor(
    private val budgetRepo: BudgetRepository,
    private val categoryRepo: CategoryRepository,
    private val prefs: PreferencesManager,
    private val stats: GetCategoryStatsUseCase
) : ViewModel() {
    private val _state = MutableStateFlow(BudgetSettingUiState())
    val uiState = _state.asStateFlow()

    init {
        viewModelScope.launch {
            val month = YearMonth.now()
            val history = budgetRepo.observeHistory().first()
            _state.value = BudgetSettingUiState(
                month = month,
                monthly = BudgetDraft(history.at(month), inherit = !history.hasEntry(month)),
                annual = BudgetDraft(history.explicitAnnual(month.year)),
                previousBudget = history.at(month.minusMonths(1)),
                categories = categoryRepo.getTopLevelByType(CategoryType.EXPENSE).first(),
                loading = false
            )
        }
    }

    internal fun balances(year: Int): Flow<AnnualOverview> {
        val (start, end) = DateUtils.yearRange(year)
        return combine(
            budgetRepo.observeHistory(),
            stats(start, end, TransactionType.EXPENSE.name),
            categoryRepo.getTopLevelByType(CategoryType.EXPENSE),
            stats.transferFees(start, end)
        ) { history, expenses, categories, fees ->
            val budget = history.annual(year)
            val hasAnnualLimit = history.explicitAnnual(year).mode == BudgetMode.TOTAL
            AnnualOverview(
                budget.total, expenses.sumOf { it.total } + fees, hasAnnualLimit,
                if (hasAnnualLimit) 0L else budget.total - budget.categories.values.sum(),
                categoryBalances(categories, budget.categories, expenses)
            )
        }
    }

    fun selectPage(page: BudgetPage) = _state.update { it.copy(page = page) }

    fun edit(draft: BudgetDraft) = _state.update {
        if (it.page == BudgetPage.YEAR) it.copy(annual = draft) else it.copy(monthly = draft)
    }

    fun clearError() = _state.update { it.copy(errorMessage = null) }

    fun save() {
        val s = _state.value
        if (s.loading || s.saving) return
        if (s.month != YearMonth.now()) {
            _state.value = s.copy(errorMessage = "月份已切换，请重新打开预算设置")
            return
        }
        val monthly: EffectiveBudget?
        val annual: EffectiveBudget
        try {
            monthly = s.monthly.toBudget(s.categories, "月预算")
            annual = requireNotNull(s.annual.toBudget(s.categories, "年预算"))
        } catch (e: IllegalArgumentException) {
            _state.value = s.copy(errorMessage = e.message)
            return
        }
        _state.value = s.copy(saving = true)
        viewModelScope.launch {
            try {
                val effective = budgetRepo.saveSettings(s.month, monthly, annual)
                try {
                    prefs.setBudgetMode(effective.mode)
                } catch (_: java.io.IOException) {
                    _state.value = s.copy(errorMessage = "预算已保存，兼容设置写入失败，请重试")
                    return@launch
                }
                _state.value = s.copy(saved = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = s.copy(errorMessage = "保存失败: ${e.message ?: "未知错误"}")
            }
        }
    }
}
