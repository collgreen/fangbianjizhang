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
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import com.example.fangbianjizhang.domain.service.TransactionRules
import com.example.fangbianjizhang.domain.usecase.transaction.DeleteTransactionUseCase
import com.example.fangbianjizhang.domain.usecase.transaction.InsertTransactionUseCase
import com.example.fangbianjizhang.domain.usecase.transaction.UpdateTransactionUseCase
import com.example.fangbianjizhang.util.AmountFormatter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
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
    val fee: String = "",
    val dueDate: Long? = null,
    val note: String = "",
    val date: Long = System.currentTimeMillis(),
    val counterparty: String = "",
    val categories: List<Category> = emptyList(),
    val subCategories: List<Category> = emptyList(),
    val accounts: List<Account> = emptyList(),
    val isSaving: Boolean = false,
    val saved: Boolean = false,
    val original: Transaction? = null,
    val isLoading: Boolean = false,
    val loadFailed: Boolean = false,
    val needsSplitReview: Boolean = false,
    val isDeleting: Boolean = false,
    val deleted: Boolean = false,
    val errorMessage: String? = null
) {
    val isEditMode get() = original != null
    val isLoan get() = type == TransactionType.LOAN_BORROW || type == TransactionType.LOAN_LEND
    val isBusy get() = isLoading || loadFailed || isSaving || isDeleting || saved || deleted
    val sources get() = accounts.filter { TransactionRules.canUseSource(type, it.type) }
}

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
        _state.value = _state.value.copy(isLoading = true)
        viewModelScope.launch {
            try {
                val tx = checkNotNull(transactionRepo.getByIdOnce(id)) { "这笔流水已删除或不存在" }
                val categoryType = tx.type.categoryType()
                val parent = if (tx.categoryId != null && categoryType != null) {
                    categoryRepo.getByType(categoryType).first().find { it.id == tx.categoryId }?.parentId
                } else null
                val categoryId = parent ?: tx.categoryId
                val children = if (categoryType != null && categoryId != null) {
                    categoryRepo.getChildren(categoryId).first()
                } else emptyList()
                val needsReview = tx.type == TransactionType.TRANSFER && tx.targetAccountId != null &&
                    !TransactionRules.hasValidSplit(tx) &&
                    accountRepo.getByIdOnce(tx.targetAccountId)?.type == AccountType.CREDIT
                _state.value = _state.value.copy(
                    original = tx, isLoading = false, needsSplitReview = needsReview,
                    type = tx.type, amount = AmountFormatter.toDisplay(tx.amount),
                    fee = if (tx.fee == 0L) "" else AmountFormatter.toDisplay(tx.fee),
                    categoryId = categoryId, subCategoryId = tx.categoryId?.takeIf { parent != null },
                    subCategories = children, accountId = tx.accountId, targetAccountId = tx.targetAccountId,
                    note = tx.note.orEmpty(), date = tx.transactionDate,
                    counterparty = tx.counterparty.orEmpty(), dueDate = tx.dueDate
                )
                loadCategories()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(isLoading = false, loadFailed = true,
                    errorMessage = e.message ?: "读取流水失败")
            }
        }
    }

    private fun loadAccounts() {
        viewModelScope.launch {
            accountRepo.getAllActive().collect { accounts ->
                val state = _state.value.copy(accounts = accounts)
                _state.value = state.copy(accountId = state.accountId ?: state.defaultSource())
            }
        }
    }

    private fun RecordUiState.defaultSource(): Long? =
        if (type == TransactionType.TRANSFER && targetAccountId != null) {
            sources.firstOrNull { it.id != targetAccountId && it.type == AccountType.FUND }?.id
        } else sources.firstOrNull()?.id

    private fun TransactionType.categoryType() = when (this) {
        TransactionType.EXPENSE -> CategoryType.EXPENSE
        TransactionType.INCOME -> CategoryType.INCOME
        else -> null
    }

    private fun loadCategories() {
        categoriesJob?.cancel()
        categoriesJob = viewModelScope.launch {
            val catType = _state.value.type.categoryType() ?: return@launch
            categoryRepo.getTopLevelByType(catType).collect { cats ->
                _state.value = _state.value.copy(categories = cats)
            }
        }
    }

    fun setType(type: TransactionType) {
        val current = _state.value
        if (type == current.type) return
        childrenJob?.cancel()
        val next = current.copy(
            type = type, categoryId = null, categories = emptyList(),
            subCategoryId = null, subCategories = emptyList()
        )
        val selected = next.sources.firstOrNull { it.id == next.accountId }?.id ?: next.defaultSource()
        _state.value = next.copy(accountId = selected, targetAccountId = next.targetAccountId?.takeUnless { it == selected })
        loadCategories()
    }

    fun appendDigit(digit: String) {
        val current = _state.value.amount
        if (current.length >= MAX_EXPRESSION_LENGTH) return
        val isOperator = digit.length == 1 && digit[0] in OPERATORS

        if (isOperator) {
            // 空状态不允许输入运算符
            if (current.isEmpty()) return
            // 不允许连续运算符，替换最后一个
            if (current.last() in OPERATORS) {
                _state.value = _state.value.copy(amount = current.dropLast(1) + digit)
                return
            }
            // 不允许小数点后直接跟运算符（如 "12."）
            if (current.last() == '.') return
            _state.value = _state.value.copy(amount = current + digit)
            return
        }

        // 获取当前正在编辑的数字段（最后一个运算符之后的部分）
        val lastSegment = current.substring(current.indexOfLast { it in OPERATORS } + 1)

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
        val current = _state.value
        if (current.amount.none { it in OPERATORS }) return
        val result = evaluateAmount(current.amount)
        _state.value = if (result != null && AmountFormatter.parse(result) != null) {
            current.copy(amount = result)
        } else current.copy(errorMessage = "计算无效，请检查金额、除数或运算结果")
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
        val s = _state.value
        _state.value = s.copy(accountId = id, targetAccountId = s.targetAccountId?.takeUnless { it == id })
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

    fun setDate(date: Long) {
        _state.value = _state.value.copy(date = date)
    }

    fun setDueDate(date: Long?) {
        _state.value = _state.value.copy(dueDate = date)
    }

    fun setFee(fee: String) {
        _state.value = _state.value.copy(fee = fee)
    }

    fun save() {
        if (_state.value.isBusy) return
        calculate()
        val s = _state.value
        val amount = AmountFormatter.parse(s.amount)
        val transfer = s.type == TransactionType.TRANSFER
        val fee = if (transfer && s.fee.isNotBlank()) parseMoneyField(s.fee) else 0L
        val error = when {
            s.accountId == null -> "请选择账户"
            s.amount.isBlank() -> "请输入金额"
            amount == null -> "金额无效，请检查输入"
            amount <= 0L -> "金额需大于 0"
            fee == null -> "请输入有效的转账手续费，最多两位小数"
            transfer && s.targetAccountId == null -> "请选择转入账户"
            transfer && s.targetAccountId == s.accountId -> "转出和转入账户不能相同"
            else -> null
        }
        if (error != null) {
            _state.value = s.copy(errorMessage = error)
            return
        }
        val old = s.original
        val sameType = old?.type == s.type
        val transaction = Transaction(
            id = old?.id ?: 0, type = s.type, amount = checkNotNull(amount), fee = checkNotNull(fee),
            categoryId = s.subCategoryId ?: s.categoryId,
            accountId = checkNotNull(s.accountId), targetAccountId = s.targetAccountId.takeIf { transfer },
            note = s.note.ifBlank { null }, transactionDate = s.date,
            counterparty = if (s.isLoan) s.counterparty.ifBlank { null } else old?.counterparty.takeIf { sameType },
            dueDate = if (s.isLoan) s.dueDate else old?.dueDate.takeIf { sameType }
        )
        write("保存") {
            if (old != null) updateTransaction(transaction, old) else insertTransaction(transaction)
            _state.value = _state.value.copy(saved = true)
        }
    }

    fun delete() {
        val old = _state.value.original ?: return
        write("删除", deleting = true) {
            deleteTransaction(old.id, old)
            _state.value = _state.value.copy(deleted = true)
        }
    }

    fun confirmRepaymentSplit(used: Long, installment: Long) {
        val old = _state.value.original ?: return
        write("核对") {
            val confirmed = updateTransaction.confirmRepaymentSplit(old, BalanceAdjuster.RepaymentSplit(used, installment))
            _state.value = _state.value.copy(original = confirmed, needsSplitReview = false)
        }
    }

    private fun write(action: String, deleting: Boolean = false, block: suspend () -> Unit) {
        val state = _state.value
        if (state.isBusy) return
        _state.value = state.copy(isSaving = !deleting, isDeleting = deleting)
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.value = _state.value.copy(errorMessage = "${action}失败：${e.message ?: "未知错误"}")
            } finally {
                _state.value = _state.value.copy(isSaving = false, isDeleting = false)
            }
        }
    }
}

/** 文本框接受系统数字键盘的逗号或点，保存时统一为点。 */
internal fun parseMoneyField(input: String): Long? {
    val text = input.trim().replace(',', '.')
    if (text.length > 20 || text.any { it !in '0'..'9' && it != '.' } ||
        text.substringAfter('.', "").length > 2) return null
    return AmountFormatter.parse(text)
}
