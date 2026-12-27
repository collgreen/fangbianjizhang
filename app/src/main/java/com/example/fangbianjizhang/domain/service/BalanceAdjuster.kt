package com.example.fangbianjizhang.domain.service

import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.AccountRepository
import com.example.fangbianjizhang.util.AmountFormatter
import javax.inject.Inject

/**
 * 唯一的余额调整入口：所有会影响账户余额的路径（手动记账、编辑、删除、定期扣款）
 * 必须经由 apply / reverse，且调用方需包在 TransactionRunner 事务内。
 *
 * 账户类型语义：
 * - FUND / INVESTMENT：balance 直接增减
 * - CREDIT：负债记在 used_amount（次月账单）与 installment_amount（分期），balance 不用
 * - LOAN：负债 = total_loan - already_paid，收入/还款增加 already_paid
 */
class BalanceAdjuster @Inject constructor(
    private val accountRepo: AccountRepository
) {

    /** 信用卡还款拆分结果，需随交易持久化（used_part / installment_part）以便精确回退 */
    data class RepaymentSplit(val usedPart: Long, val installmentPart: Long)

    /** 应用一笔交易对账户的影响。仅 TRANSFER→信用账户 返回拆分结果，其余返回 null。 */
    suspend fun apply(t: Transaction): RepaymentSplit? {
        require(t.amount > 0 && t.fee >= 0) { "金额需大于 0，手续费不能为负数" }
        val account = requireNotNull(accountRepo.getActiveByIdOnce(t.accountId)) { "来源账户不存在或已删除" }
        require(TransactionRules.canUseSource(t.type, account.type)) { "该账户不支持${t.type.label}" }
        if (t.type != TransactionType.TRANSFER) {
            require(t.targetAccountId == null && t.fee == 0L) { "仅转账支持目标账户和手续费" }
        }
        when (t.type) {
            TransactionType.EXPENSE -> when (account.type) {
                AccountType.CREDIT -> accountRepo.updateUsedAmount(t.accountId, t.amount)
                else -> accountRepo.updateBalance(t.accountId, -t.amount)
            }
            TransactionType.INCOME -> when (account.type) {
                AccountType.CREDIT -> accountRepo.updateUsedAmount(t.accountId, -t.amount)
                AccountType.LOAN -> {
                    checkLoanPayment(account, t.amount)
                    accountRepo.updateAlreadyPaid(t.accountId, t.amount)
                }
                else -> accountRepo.updateBalance(t.accountId, t.amount)
            }
            TransactionType.TRANSFER -> {
                val targetId = requireNotNull(t.targetAccountId) { "请选择转入账户" }
                require(targetId != t.accountId) { "转出和转入账户不能相同" }
                val target = requireNotNull(accountRepo.getActiveByIdOnce(targetId)) { "转入账户不存在或已删除" }
                val debit = Math.addExact(t.amount, t.fee)
                // 同一事务中按最新欠款验证两端；超还时不触碰任何账户。
                val split = if (target.type == AccountType.CREDIT) creditSplit(target, t.amount) else null
                if (target.type == AccountType.LOAN) checkLoanPayment(target, t.amount)
                if (account.type == AccountType.CREDIT) accountRepo.updateUsedAmount(t.accountId, debit)
                else accountRepo.updateBalance(t.accountId, -debit)
                when {
                    split != null -> {
                        if (split.usedPart > 0) accountRepo.updateUsedAmount(targetId, -split.usedPart)
                        if (split.installmentPart > 0) accountRepo.updateInstallmentAmount(targetId, -split.installmentPart)
                    }
                    target.type == AccountType.LOAN -> accountRepo.updateAlreadyPaid(targetId, t.amount)
                    else -> accountRepo.updateBalance(targetId, t.amount)
                }
                return split
            }
            TransactionType.LOAN_BORROW -> accountRepo.updateBalance(t.accountId, t.amount)
            TransactionType.LOAN_LEND -> accountRepo.updateBalance(t.accountId, -t.amount)
        }
        return null
    }

    /** 冲销可访问已停用账户，但不能凭空补齐缺失的账户或还款拆分。 */
    suspend fun reverse(t: Transaction) {
        val account = checkNotNull(accountRepo.getByIdOnce(t.accountId)) { "原账户缺失，请先核对账本" }
        when (t.type) {
            TransactionType.EXPENSE -> when (account.type) {
                AccountType.CREDIT -> accountRepo.updateUsedAmount(t.accountId, -t.amount)
                else -> accountRepo.updateBalance(t.accountId, t.amount)
            }
            TransactionType.INCOME -> when (account.type) {
                AccountType.CREDIT -> accountRepo.updateUsedAmount(t.accountId, t.amount)
                AccountType.LOAN -> accountRepo.updateAlreadyPaid(t.accountId, -t.amount)
                else -> accountRepo.updateBalance(t.accountId, -t.amount)
            }
            TransactionType.TRANSFER -> {
                val targetId = checkNotNull(t.targetAccountId) { "原转入账户缺失，请先核对账本" }
                val target = checkNotNull(accountRepo.getByIdOnce(targetId)) { "原转入账户缺失，请先核对账本" }
                if (target.type == AccountType.CREDIT) {
                    check(TransactionRules.hasValidSplit(t)) { "原还款的账单与分期金额不明，请先人工核对" }
                }
                val debit = Math.addExact(t.amount, t.fee)
                if (account.type == AccountType.CREDIT) accountRepo.updateUsedAmount(t.accountId, -debit)
                else accountRepo.updateBalance(t.accountId, debit)
                when (target.type) {
                    AccountType.CREDIT -> {
                        if (t.usedPart!! > 0) accountRepo.updateUsedAmount(targetId, t.usedPart)
                        if (t.installmentPart!! > 0) accountRepo.updateInstallmentAmount(targetId, t.installmentPart)
                    }
                    AccountType.LOAN -> accountRepo.updateAlreadyPaid(targetId, -t.amount)
                    else -> accountRepo.updateBalance(targetId, -t.amount)
                }
            }
            TransactionType.LOAN_BORROW -> accountRepo.updateBalance(t.accountId, -t.amount)
            TransactionType.LOAN_LEND -> accountRepo.updateBalance(t.accountId, t.amount)
        }
    }

    /** 信用卡还款：优先冲次月账单(used_amount)，剩余冲分期(installment_amount)，超出总欠款时整笔拒绝 */
    private fun creditSplit(target: Account, amount: Long): RepaymentSplit {
        val used = target.usedAmount ?: 0L
        val installment = target.installmentAmount ?: 0L
        val remaining = Math.addExact(used, installment).coerceAtLeast(0L)
        checkPaymentLimit(amount, remaining)
        val usedPart = minOf(amount, used.coerceAtLeast(0L))
        return RepaymentSplit(usedPart, amount - usedPart)
    }

    private fun checkLoanPayment(target: Account, amount: Long) {
        val remaining = Math.subtractExact(target.totalLoan ?: 0L, target.alreadyPaid ?: 0L)
        checkPaymentLimit(amount, remaining.coerceAtLeast(0L))
    }

    private fun checkPaymentLimit(amount: Long, remaining: Long) {
        require(amount <= remaining) { "超出待还金额，当前最多可还 ${AmountFormatter.toDisplayWithSymbol(remaining)}" }
    }

    /** 用户核对后只补记历史拆分，不能借此重分已有记录。 */
    suspend fun confirmSplit(t: Transaction, split: RepaymentSplit): Transaction {
        val targetId = requireNotNull(t.targetAccountId) { "原转入账户缺失" }
        require(t.type == TransactionType.TRANSFER && accountRepo.getByIdOnce(targetId)?.type == AccountType.CREDIT &&
            !TransactionRules.hasValidSplit(t)) { "仅可核对拆分缺失或不一致的旧还款" }
        val confirmed = t.copy(usedPart = split.usedPart, installmentPart = split.installmentPart)
        require(TransactionRules.hasValidSplit(confirmed)) { "账单与分期合计必须等于原还款金额" }
        return confirmed
    }
}
