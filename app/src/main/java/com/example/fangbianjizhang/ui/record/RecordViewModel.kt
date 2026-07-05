package com.example.fangbianjizhang.ui.record

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Category
import com.example.fangbianjizhang.domain.model.CategoryType
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.AccountRepository
import com.example.fangbianjizhang.domain.repository.CategoryRepository
import com.example.fangbianjizhang.domain.repository.TransactionRepository
import com.example.fangbianjizhang.domain.usecase.transaction.DeleteTransactionUseCase
import com.example.fangbianjizhang.domain.usecase.transaction.InsertTransactionUseCase
import com.example.fangbianjizhang.domain.usecase.transaction.UpdateTransactionUseCase
import com.example.fangbianjizhang.util.AmountFormatter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class RecordUiState(
    val type: TransactionType = TransactionType.EXPENSE,
    val amount: String = "",
    val categoryId: Long? = null,
    val subCategoryId: Long? = null,
    val accountId: Long? = null,
    val targetAccountId: Long? = null,
    val note: String = "",
    val date: Long = System.currentTimeMillis(),
    val counterparty: String = "",
    val categories: List<Category> = emptyList(),
    val subCategories: List<Category> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val isSaving: Boolean = false,
    val saved: Boolean = false,
    val isEditMode: Boolean = false,
    val isDeleting: Boolean = false,
    val deleted: Boolean = false,
    val errorMessage: String? = null
)

@HiltViewModel
class RecordViewModel @Inject constructor(
    private val insertTransaction: InsertTransactionUseCase,
    private val updateTransaction: UpdateTransactionUseCase,
    private val deleteTransaction: DeleteTransactionUseCase,
    private val categoryRepo: CategoryRepository,
    private val accountRepo: AccountRepository,
    private val transactionRepo: TransactionRepository,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val _state = MutableStateFlow(RecordUiState())
    val uiState: StateFlow<RecordUiState> = _state.asStateFlow()
    private var childrenJob: Job? = null
    private var categoriesJob: Job? = null

    private val editTransactionId: Long? = savedStateHandle.get<Long>("transactionId")

    // 从资产页“记一笔还款”进入时的预填参数
    private val presetType: String? = savedStateHandle.get<String>("presetType")
    private val presetTargetId: Long = savedStateHandle.get<Long>("presetTargetId") ?: -1L

    init {
        loadAccounts()
        if (editTransactionId != null && editTransactionId > 0) {
            loadTransaction(editTransactionId)
        } else {
            applyPreset()
            loadCategories()
        }
    }

    private fun applyPreset() {
        if (presetType == TransactionType.TRANSFER.name && presetTargetId > 0) {
            _state.value = _state.value.copy(
                type = TransactionType.TRANSFER,
                targetAccountId = presetTargetId
            )
        }
    }

    private fun loadTransaction(id: Long) {
        viewModelScope.launch {
            transactionRepo.getById(id).first()?.let { tx ->
                _state.value = _state.value.copy(
                    isEditMode = true,
                    type = tx.type,
                    amount = AmountFormatter.toDisplay(tx.amount),
                    categoryId = tx.categoryId,
                    accountId = tx.accountId,
                    targetAccountId = tx.targetAccountId,
                    note = tx.note ?: "",
                    date = tx.transactionDate,
                    counterparty = tx.counterparty ?: ""
                )
                loadCategories()
                // 子分类回显：直接查库判断父子关系，不依赖异步收集中的 categories 状态
                tx.categoryId?.let { catId ->
                    val catType = when (tx.type) {
                        TransactionType.EXPENSE -> CategoryType.EXPENSE
                        TransactionType.INCOME -> CategoryType.INCOME
                        else -> null
                    } ?: return@let
                    val cat = categoryRepo.getByType(catType).first().find { it.id == catId }
                    if (cat?.parentId != null) {
                        // catId 是子分类：选中其父分类并加载兄弟子分类
                        _state.value = _state.value.copy(
                            categoryId = cat.parentId,
                            subCategoryId = catId,
                            subCategories = categoryRepo.getChildren(cat.parentId).first()
                        )
                    } else {
                        // catId 是一级分类：加载其子分类
                        _state.value = _state.value.copy(
                            subCategories = categoryRepo.getChildren(catId).first()
                        )
                    }
                }
            }
        }
    }

    private fun loadAccounts() {
        viewModelScope.launch {
            accountRepo.getAllActive().collect { accounts ->
                _state.value = _state.value.copy(
                    accounts = accounts,
                    accountId = _state.value.accountId ?: defaultAccountId(accounts)
                )
            }
        }
    }

    private fun defaultAccountId(accounts: List<Account>): Long? {
        val target = _state.value.targetAccountId
        if (_state.value.type == TransactionType.TRANSFER && target != null) {
            // 还款预填：转出账户默认选资金账户，且不能与转入账户相同；
            // 没有可用资金账户时不默认（信用/贷款账户不适合作还款来源），由用户显式选择
            return accounts.firstOrNull { it.id != target && it.type == AccountType.FUND }?.id
        }
        return accounts.firstOrNull()?.id
    }

    private fun loadCategories() {
        categoriesJob?.cancel()
        categoriesJob = viewModelScope.launch {
            val catType = when (_state.value.type) {
                TransactionType.EXPENSE -> CategoryType.EXPENSE
                TransactionType.INCOME -> CategoryType.INCOME
                else -> return@launch
            }
            categoryRepo.getTopLevelByType(catType).collect { cats ->
                _state.value = _state.value.copy(categories = cats)
            }
        }
    }

    fun setType(type: TransactionType) {
        _state.value = _state.value.copy(
            type = type, categoryId = null,
            subCategoryId = null, subCategories = emptyList()
        )
        loadCategories()
    }

    private val operators = setOf('+', '-', '×', '÷')

    fun appendDigit(digit: String) {
        val current = _state.value.amount
        val isOperator = digit.length == 1 && digit[0] in operators

        if (isOperator) {
            // 空状态不允许输入运算符
            if (current.isEmpty()) return
            // 不允许连续运算符，替换最后一个
            if (current.last() in operators) {
                _state.value = _state.value.copy(amount = current.dropLast(1) + digit)
                return
            }
            // 不允许小数点后直接跟运算符（如 "12."）
            if (current.last() == '.') return
            _state.value = _state.value.copy(amount = current + digit)
            return
        }

        // 获取当前正在编辑的数字段（最后一个运算符之后的部分）
        val lastSegment = current.split(*operators.toCharArray()).lastOrNull() ?: ""

        if (digit == ".") {
            // 当前段已有小数点则忽略
            if (lastSegment.contains(".")) return
        } else {
            // 小数点后最多2位
            if (lastSegment.contains(".") && lastSegment.substringAfter(".").length >= 2) return
        }

        _state.value = _state.value.copy(amount = current + digit)
    }

    fun deleteDigit() {
        val current = _state.value.amount
        if (current.isNotEmpty()) {
            _state.value = _state.value.copy(amount = current.dropLast(1))
        }
    }

    fun calculate() {
        val expr = _state.value.amount
        if (expr.isBlank()) return
        // 只有纯数字（无运算符）则不需要计算
        if (expr.none { it in operators }) return
        val result = evaluateExpression(expr) ?: return
        val formatted = if (result % 1.0 == 0.0 && result >= 0 && result <= Long.MAX_VALUE) {
            result.toLong().toString()
        } else {
            String.format("%.2f", result)
        }
        _state.value = _state.value.copy(amount = formatted)
    }

    /**
     * 解析四则运算表达式，支持 + - × ÷，乘除优先于加减
     * 例如 "100+50×2" -> 200, "300÷3-20" -> 80
     */
    private fun evaluateExpression(expr: String): Double? {
        // 移除末尾的运算符（用户可能输入 "100+" 就按了 =）
        val cleaned = expr.trimEnd { it in operators }
        if (cleaned.isEmpty()) return null

        // 将表达式拆分为 token：数字和运算符
        val tokens = mutableListOf<String>()
        val numBuffer = StringBuilder()
        for (ch in cleaned) {
            if (ch in operators && numBuffer.isNotEmpty()) {
                tokens.add(numBuffer.toString())
                tokens.add(ch.toString())
                numBuffer.clear()
            } else {
                numBuffer.append(ch)
            }
        }
        if (numBuffer.isNotEmpty()) tokens.add(numBuffer.toString())

        if (tokens.isEmpty()) return null

        // 第一遍：先算乘除，合并结果
        val reduced = mutableListOf<String>()
        reduced.add(tokens[0])
        var i = 1
        while (i < tokens.size - 1) {
            val op = tokens[i]
            val next = tokens[i + 1]
            if (op == "×" || op == "÷") {
                val left = reduced.removeLast().toDoubleOrNull() ?: return null
                val right = next.toDoubleOrNull() ?: return null
                val res = if (op == "×") left * right else {
                    if (right == 0.0) return null // 除零保护
                    left / right
                }
                reduced.add(res.toString())
            } else {
                reduced.add(op)
                reduced.add(next)
            }
            i += 2
        }

        // 第二遍：算加减
        var result = reduced[0].toDoubleOrNull() ?: return null
        i = 1
        while (i < reduced.size - 1) {
            val op = reduced[i]
            val num = reduced[i + 1].toDoubleOrNull() ?: return null
            result = when (op) {
                "+" -> result + num
                "-" -> result - num
                else -> return null
            }
            i += 2
        }
        return if (result < 0) 0.0 else result
    }

    fun selectCategory(id: Long) {
        _state.value = _state.value.copy(categoryId = id, subCategoryId = null)
        childrenJob?.cancel()
        childrenJob = viewModelScope.launch {
            categoryRepo.getChildren(id).collect { children ->
                _state.value = _state.value.copy(subCategories = children)
            }
        }
    }

    fun selectSubCategory(id: Long) {
        _state.value = _state.value.copy(subCategoryId = id)
    }

    fun selectAccount(id: Long) {
        _state.value = _state.value.copy(accountId = id)
    }

    fun selectTargetAccount(id: Long) {
        _state.value = _state.value.copy(targetAccountId = id)
    }

    fun setNote(note: String) {
        _state.value = _state.value.copy(note = note)
    }

    fun setCounterparty(name: String) {
        _state.value = _state.value.copy(counterparty = name)
    }

    fun clearError() {
        _state.value = _state.value.copy(errorMessage = null)
    }

    fun save() {
        // 防重入：双击"完"键不会记两笔
        if (_state.value.isSaving || _state.value.saved) return

        // 保存前先计算表达式
        calculate()
        val s = _state.value

        val amountFen = AmountFormatter.parse(s.amount)
        val error = validate(s, amountFen)
        if (error != null) {
            _state.value = s.copy(errorMessage = error)
            return
        }

        _state.value = s.copy(isSaving = true)
        viewModelScope.launch {
            try {
                val catId = s.subCategoryId ?: s.categoryId
                val transaction = Transaction(
                    id = if (s.isEditMode && editTransactionId != null) editTransactionId else 0,
                    type = s.type,
                    amount = amountFen!!,
                    categoryId = catId,
                    accountId = s.accountId!!,
                    targetAccountId = if (s.type == TransactionType.TRANSFER) s.targetAccountId else null,
                    note = s.note.ifBlank { null },
                    counterparty = s.counterparty.ifBlank { null },
                    transactionDate = s.date
                )
                if (s.isEditMode && editTransactionId != null) {
                    updateTransaction(transaction)
                } else {
                    insertTransaction(transaction)
                }
                _state.value = _state.value.copy(isSaving = false, saved = true)
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isSaving = false,
                    errorMessage = "保存失败: ${e.message ?: "未知错误"}"
                )
            }
        }
    }

    fun delete() {
        val id = editTransactionId ?: return
        val s = _state.value
        if (s.isDeleting || s.deleted) return
        _state.value = s.copy(isDeleting = true)
        viewModelScope.launch {
            try {
                deleteTransaction(id)
                _state.value = _state.value.copy(isDeleting = false, deleted = true)
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    isDeleting = false,
                    errorMessage = "删除失败: ${e.message ?: "未知错误"}"
                )
            }
        }
    }

    private fun validate(s: RecordUiState, amountFen: Long?): String? {
        val sourceAccount = s.accounts.firstOrNull { it.id == s.accountId }
        return when {
            s.accountId == null -> "请选择账户"
            s.amount.isBlank() -> "请输入金额"
            amountFen == null -> "金额无效，请检查输入"
            amountFen <= 0L -> "金额需大于 0"
            s.type == TransactionType.TRANSFER && s.targetAccountId == null -> "请选择转入账户"
            s.type == TransactionType.TRANSFER && s.targetAccountId == s.accountId ->
                "转出和转入账户不能相同"
            s.type == TransactionType.TRANSFER && sourceAccount?.type == AccountType.LOAN ->
                "贷款账户不能作为转出账户"
            else -> null
        }
    }
}
