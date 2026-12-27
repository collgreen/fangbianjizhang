package com.example.fangbianjizhang.domain.service

import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType

/** 记账表单与写入校验共用；历史流水冲销仍须按原有记账方向处理。 */
object TransactionRules {
    fun canUseSource(type: TransactionType, accountType: AccountType): Boolean = when (type) {
        TransactionType.EXPENSE, TransactionType.TRANSFER -> accountType != AccountType.LOAN
        TransactionType.INCOME -> true
        TransactionType.LOAN_BORROW, TransactionType.LOAN_LEND ->
            accountType == AccountType.FUND || accountType == AccountType.INVESTMENT
    }

    fun hasValidSplit(t: Transaction): Boolean {
        val used = t.usedPart ?: return false
        val installment = t.installmentPart ?: return false
        return used in 0..t.amount && installment == t.amount - used
    }
}
