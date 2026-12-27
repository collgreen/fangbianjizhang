package com.example.fangbianjizhang.domain.model

/** 只用于展示，不参与收支、还款拆分或余额计算。 */
data class Calibration(
    val field: String,
    val before: Long?,
    val after: Long?,
    val changedAt: Long,
    val reason: String?
) {
    companion object {
        const val MAX_REASON_LENGTH = 200
        const val MAX_FEN = 90_000_000_000_000L
    }
}

/** 仅接受账户表单可编辑的字段。NULL 和明确填入的 0 是两个不同的状态。 */
fun Account.changesTo(next: Account, reason: String?, now: Long): List<Calibration> {
    val note = reason?.trim()?.takeIf { it.isNotEmpty() }
    require((note?.length ?: 0) <= Calibration.MAX_REASON_LENGTH) { "校准原因过长" }
    require(next.name.isNotBlank()) { "请填写账户名称" }
    val renamed = copy(name = next.name)
    val allowed = when (type) {
        AccountType.FUND, AccountType.INVESTMENT -> renamed.copy(balance = next.balance)
        AccountType.CREDIT -> renamed.copy(usedAmount = next.usedAmount, installmentAmount = next.installmentAmount,
            totalLimit = next.totalLimit, billDay = next.billDay, repaymentDay = next.repaymentDay)
        AccountType.LOAN -> renamed.copy(totalLoan = next.totalLoan, alreadyPaid = next.alreadyPaid,
            monthlyPayment = next.monthlyPayment, repaymentDay = next.repaymentDay)
    }
    require(next == allowed) { "请重新打开账户后再编辑" }
    val result = mutableListOf<Calibration>()
    fun record(field: String, from: Long?, to: Long?, min: Long = 0) {
        if (from == to) return
        require(to != null && to in min..Calibration.MAX_FEN) { "请填写有效金额" }
        result += Calibration(field, from, to, now, note)
    }
    when (type) {
        AccountType.FUND, AccountType.INVESTMENT -> record("balance", balance, next.balance, -Calibration.MAX_FEN)
        AccountType.CREDIT -> {
            record("used_amount", usedAmount, next.usedAmount)
            record("installment_amount", installmentAmount, next.installmentAmount)
        }
        AccountType.LOAN -> {
            record("total_loan", totalLoan, next.totalLoan)
            record("already_paid", alreadyPaid, next.alreadyPaid)
            if (result.isNotEmpty()) require((next.alreadyPaid ?: 0) <= (next.totalLoan ?: 0)) { "已还金额不能超过贷款总额" }
        }
    }
    return result
}
