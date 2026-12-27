package com.example.fangbianjizhang.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.model.Category
import com.example.fangbianjizhang.domain.model.CategoryType
import com.example.fangbianjizhang.domain.repository.BudgetRepository
import com.example.fangbianjizhang.domain.repository.CategoryRepository
import com.example.fangbianjizhang.domain.model.EffectiveBudget
import com.example.fangbianjizhang.util.AmountFormatter
import java.time.YearMonth
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BudgetSettingUiState(
    val month: YearMonth = YearMonth.now(),
    val mode: BudgetMode = BudgetMode.NONE,
    val initialMode: BudgetMode = BudgetMode.NONE,
    val inherit: Boolean = false,
    val previousBudget: EffectiveBudget = EffectiveBudget(),
    val loading: Boolean = true,
    val saving: Boolean = false,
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
    private val prefs: PreferencesManager
) : ViewModel() {

    private val _state = MutableStateFlow(BudgetSettingUiState())
    val uiState: StateFlow<BudgetSettingUiState> = _state.asStateFlow()

    init { load() }

    private fun load() {
        viewModelScope.launch {
            val month = YearMonth.now()
            val history = budgetRepo.observeHistory().first()
            val budget = history.at(month)
            val previous = history.at(month.minusMonths(1))
            val cats = categoryRepo.getTopLevelByType(CategoryType.EXPENSE).first()
            _state.value = BudgetSettingUiState(
                month = month,
                mode = budget.mode,
                initialMode = budget.mode,
                inherit = !history.hasEntry(month),
                previousBudget = previous,
                totalBudget = if (budget.mode == BudgetMode.TOTAL) AmountFormatter.toDisplay(budget.total) else "",
                categories = cats,
                categoryBudgets = budget.categories.mapValues { AmountFormatter.toDisplay(it.value) },
                loading = false
            )
        }
    }

    fun setInherit() {
        _state.value = _state.value.copy(inherit = true)
    }

    fun setMode(mode: BudgetMode) {
        _state.value = _state.value.copy(mode = mode, inherit = false)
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
        val converted = if (toYearly) fen * 12 else (fen + 6) / 12
        return AmountFormatter.toDisplay(converted)
    }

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

        if (s.loading || s.saving) return
        if (s.month != YearMonth.now()) {
            _state.value = s.copy(errorMessage = "月份已切换，请重新打开预算设置")
            return
        }
        val budget = try {
            s.toBudget()
        } catch (e: IllegalArgumentException) {
            _state.value = s.copy(errorMessage = e.message)
            return
        }
        _state.value = s.copy(saving = true)
        viewModelScope.launch {
            try {
                val effective = budgetRepo.save(s.month, budget)
                // 数据库是唯一依据。保留旧偏好供备份兼容，绝不让偏好先于预算提交。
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

internal fun BudgetSettingUiState.toBudget(): EffectiveBudget? {
    if (inherit) return null
    fun parseMonthly(text: String, name: String): Long {
        val fen = requireNotNull(AmountFormatter.parse(text)) { "${name}金额无效" }
        val monthly = if (inputYearly) (fen + 6) / 12 else fen
        require(monthly > 0) { "${name}换算后每月需至少 0.01 元" }
        return monthly
    }
    return when (mode) {
        BudgetMode.NONE -> EffectiveBudget()
        BudgetMode.TOTAL -> EffectiveBudget(BudgetMode.TOTAL, parseMonthly(totalBudget, "总预算"))
        BudgetMode.PER_CATEGORY -> {
            val values = categories.mapNotNull { category ->
                val amount = categoryBudgets[category.id]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                category.id to parseMonthly(amount, "「${category.name}」预算")
            }.toMap()
            require(values.isNotEmpty()) { "请填写分类预算，或选择从本月停用" }
            EffectiveBudget(BudgetMode.PER_CATEGORY, values.values.sum(), values)
        }
    }
}
