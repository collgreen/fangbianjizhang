package com.example.fangbianjizhang.domain.model

data class Transaction(
    val id: Long = 0,
    val type: TransactionType,
    val amount: Long,
    val categoryId: Long? = null,
    val categoryName: String? = null,
    val accountId: Long,
    val targetAccountId: Long? = null,
    val fee: Long = 0,
    val counterparty: String? = null,
    val dueDate: Long? = null,
    val note: String? = null,
    val imageUri: String? = null,
    val transactionDate: Long,
    val recurringId: Long? = null,
    /** 信用卡还款拆分记录（仅 TRANSFER→CREDIT），用于精确回退 */
    val usedPart: Long? = null,
    val installmentPart: Long? = null,
    /** 0 表示尚未持久化；映射层负责保留原值 */
    val createdAt: Long = 0,
    /** 仅归还/收回流水指向借款原单；不能根据对方或金额猜测历史归属。 */
    val loanParentId: Long? = null,
    /** 记账时涉及账户最近的校准序号，独立于用户选择的记账日期。 */
    val calibrationId: Long = 0
)
