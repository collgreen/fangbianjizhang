package com.example.fangbianjizhang.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.model.Category
import com.example.fangbianjizhang.domain.model.CategoryType
import com.example.fangbianjizhang.domain.repository.BudgetRepository
import com.example.fangbianjizhang.domain.repository.CategoryRepository
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import com.example.fangbianjizhang.util.AmountFormatter
import com.example.fangbianjizhang.util.DateUtils
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BudgetSettingUiState(
    val mode: BudgetMode = BudgetMode.NONE,
    /** 输入口径：false = 按月输入，true = 按年输入（月年联动：年 = 月 × 12） */
    val inputYearly: Boolean = false,
    val totalBudget: String = "",
    val categories: List<Category> = emptyList(),
    val categoryBudgets: Map<Long, String> = emptyMap(),
    val saved: Boolean = false,
    val errorMessage: String? = null
)

@HiltViewModel
class BudgetSettingViewModel @Inject constructor(
    private val budgetRepo: BudgetRepository,
    private val categoryRepo: CategoryRepository,
    private val prefs: PreferencesManager,
    private val runner: TransactionRunner
) : ViewModel() {

    private val _state = MutableStateFlow(BudgetSettingUiState())
    val uiState: StateFlow<BudgetSettingUiState> = _state.asStateFlow()

    init { load() }

    private fun load() {
        viewModelScope.launch {
            val mode = prefs.budgetMode.first()
            _state.value = _state.value.copy(mode = mode)

            val ym = DateUtils.currentYearMonth()
            val budgets = budgetRepo.getEffectiveByYearMonth(ym).first()

            if (mode == BudgetMode.TOTAL) {
                val total = budgets.firstOrNull { it.categoryId == null }
                _state.value = _state.value.copy(
                    totalBudget = total?.let { AmountFormatter.toDisplay(it.amount) } ?: ""
                )
            }

            val cats = categoryRepo.getTopLevelByType(CategoryType.EXPENSE).first()
            val catMap = budgets.filter { it.categoryId != null }
                .associate { it.categoryId!! to AmountFormatter.toDisplay(it.amount) }
            _state.value = _state.value.copy(categories = cats, categoryBudgets = catMap)
        }
    }

    fun setMode(mode: BudgetMode) {
        _state.value = _state.value.copy(mode = mode)
    }

    /** 切换月/年输入口径：已填金额自动换算（月 ×12 = 年，年 ÷12 = 月） */
    fun setInputYearly(yearly: Boolean) {
        val s = _state.value
        if (s.inputYearly == yearly) return
        _state.value = s.copy(
            inputYearly = yearly,
            totalBudget = convertAmount(s.totalBudget, yearly),
            categoryBudgets = s.categoryBudgets.mapValues { (_, v) -> convertAmount(v, yearly) }
        )
    }

    private fun convertAmount(text: String, toYearly: Boolean): String {
        val fen = AmountFormatter.parse(text) ?: return text
        val converted = if (toYearly) fen * 12 else Math.round(fen / 12.0)
        return AmountFormatter.toDisplay(converted)
    }

    /** 输入金额换算为存储用的月度金额（存储单一口径：月度） */
    private fun toMonthlyFen(fen: Long): Long =
        if (_state.value.inputYearly) Math.round(fen / 12.0) else fen

    fun setTotalAmount(amount: String) {
        _state.value = _state.value.copy(totalBudget = amount)
    }

    fun setCategoryAmount(categoryId: Long, amount: String) {
        _state.value = _state.value.copy(
            categoryBudgets = _state.value.categoryBudgets + (categoryId to amount)
        )
    }

    fun clearError() {
        _state.value = _state.value.copy(errorMessage = null)
    }

    fun save() {
        val s = _state.value

        // 先把全部输入解析完，有任何非法值就整体不动，避免"清空旧预算后中途崩溃"丢数据
        val totalFen: Long? = if (s.mode == BudgetMode.TOTAL && s.totalBudget.isNotBlank()) {
            val v = AmountFormatter.parse(s.totalBudget)
            if (v == null) {
                _state.value = s.copy(errorMessage = "总预算金额无效")
                return
            }
            v
        } else null

        val categoryFens = mutableMapOf<Long, Long>()
        if (s.mode == BudgetMode.PER_CATEGORY) {
            for ((catId, amt) in s.categoryBudgets) {
                if (amt.isBlank()) continue
                val v = AmountFormatter.parse(amt)
                if (v == null) {
                    val name = s.categories.firstOrNull { it.id == catId }?.name ?: catId.toString()
                    _state.value = s.copy(errorMessage = "「$name」的预算金额无效")
                    return
                }
                categoryFens[catId] = v
            }
        }

        viewModelScope.launch {
            try {
                val ym = DateUtils.currentYearMonth()
                prefs.setBudgetMode(s.mode)
                // 清空 + 重写包在同一事务：中途失败自动回滚，旧预算不丢
                runner {
                    budgetRepo.clearByYearMonth(ym)
                    when (s.mode) {
                        BudgetMode.TOTAL -> totalFen?.let {
                            budgetRepo.setTotalBudget(ym, toMonthlyFen(it))
                        }
                        BudgetMode.PER_CATEGORY -> categoryFens.forEach { (catId, fen) ->
                            budgetRepo.setCategoryBudget(ym, catId, toMonthlyFen(fen))
                        }
                        BudgetMode.NONE -> {}
                    }
                }
                _state.value = _state.value.copy(saved = true)
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    errorMessage = "保存失败: ${e.message ?: "未知错误"}"
                )
            }
        }
    }
}
