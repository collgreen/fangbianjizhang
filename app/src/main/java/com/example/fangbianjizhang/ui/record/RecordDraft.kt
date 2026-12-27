package com.example.fangbianjizhang.ui.record

import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Category
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.util.AmountFormatter

/** 复制只取允许预填的字段，不保留原流水对象，也不把旧金额当成已确认金额。 */
internal fun RecordUiState.openRecord(
    tx: Transaction, categories: List<Category>, repeat: Boolean, now: Long
): RecordUiState {
    require(!repeat || tx.loanParentId == null) { "关联还款不能再记一笔，请从原借贷记录办理还款" }
    val parent = categories.firstOrNull { it.id == tx.categoryId }?.parentId
    return copy(
        original = if (repeat) null else tx,
        repeatAmount = if (repeat) tx.amount else null,
        amount = if (repeat) "" else AmountFormatter.toDisplay(tx.amount),
        type = tx.type, fee = if (tx.fee == 0L) "" else AmountFormatter.toDisplay(tx.fee),
        categoryId = parent ?: tx.categoryId, subCategoryId = tx.categoryId?.takeIf { parent != null },
        accountId = tx.accountId, targetAccountId = tx.targetAccountId,
        note = tx.note.orEmpty(), counterparty = tx.counterparty.orEmpty(),
        date = if (repeat) now else tx.transactionDate, dueDate = tx.dueDate.takeUnless { repeat },
        isLoading = false
    )
}

internal fun RecordUiState.toTransaction(amount: Long, fee: Long): Transaction {
    val prior = original?.takeIf { it.type == type }
    return Transaction(
        id = original?.id ?: 0, type = type, amount = amount, fee = fee,
        categoryId = subCategoryId ?: categoryId,
        accountId = checkNotNull(accountId), targetAccountId = targetAccountId.takeIf { type == TransactionType.TRANSFER },
        note = note.ifBlank { null }, transactionDate = date,
        counterparty = if (isLoan || isRepeat) counterparty.ifBlank { null } else prior?.counterparty,
        dueDate = if (isLoan) dueDate else prior?.dueDate,
        calibrationId = original?.calibrationId ?: 0L
    )
}

internal fun RecordUiState.defaultSource(): Long? {
    val transferTarget = targetAccountId.takeIf { type == TransactionType.TRANSFER }
    val eligible = sources.filterNot { it.id == transferTarget }
    return defaultAccountId?.takeIf { id -> eligible.any { it.id == id } }
        ?: recentAccountId?.takeIf { id -> eligible.any { it.id == id } }
        ?: if (transferTarget != null) eligible.firstOrNull { it.type == AccountType.FUND }?.id
        else eligible.firstOrNull()?.id
}

internal fun RecordUiState.selectionError(): String? = when {
    !isEditMode && accountId != null && sources.none { it.id == accountId } -> "原账户已停用或不适用，请重新选择账户"
    !isEditMode && type == TransactionType.TRANSFER && targetAccountId != null &&
        accounts.none { it.id == targetAccountId } -> "原转入账户已停用，请重新选择转入账户"
    !isEditMode && (type == TransactionType.EXPENSE || type == TransactionType.INCOME) &&
        categoryId != null && (categories.none { it.id == categoryId } ||
        (subCategoryId != null && subCategories.none { it.id == subCategoryId })) -> "原分类已停用，请重新选择分类"
    else -> null
}
