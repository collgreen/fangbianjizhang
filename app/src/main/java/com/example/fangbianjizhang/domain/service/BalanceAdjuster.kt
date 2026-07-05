package com.example.fangbianjizhang.domain.service

import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.AccountRepository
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
        val account = accountRepo.getByIdOnce(t.accountId)
        var split: RepaymentSplit? = null
        when (t.type) {
            TransactionType.EXPENSE -> when (account?.type) {
                AccountType.CREDIT -> accountRepo.updateUsedAmount(t.accountId, t.amount)
                else -> accountRepo.updateBalance(t.accountId, -t.amount)
            }
            TransactionType.INCOME -> when (account?.type) {
                AccountType.CREDIT -> accountRepo.updateUsedAmount(t.accountId, -t.amount)
                AccountType.LOAN -> accountRepo.updateAlreadyPaid(t.accountId, t.amount)
                else -> accountRepo.updateBalance(t.accountId, t.amount)
            }
            TransactionType.TRANSFER -> {
                // 转出方：信用账户转出（取现）计入欠款，其余账户扣余额
                when (account?.type) {
                    AccountType.CREDIT -> accountRepo.updateUsedAmount(t.accountId, t.amount + t.fee)
                    else -> accountRepo.updateBalance(t.accountId, -t.amount - t.fee)
                }
                t.targetAccountId?.let { targetId ->
                    val target = accountRepo.getByIdOnce(targetId)
                    when (target?.type) {
                        AccountType.CREDIT -> split = applyCreditRepayment(target, t.amount)
                        AccountType.LOAN -> accountRepo.updateAlreadyPaid(targetId, t.amount)
                        else -> accountRepo.updateBalance(targetId, t.amount)
                    }
                }
            }
            TransactionType.LOAN_BORROW -> accountRepo.updateBalance(t.accountId, t.amount)
            TransactionType.LOAN_LEND -> accountRepo.updateBalance(t.accountId, -t.amount)
        }
        return split
    }

    /** 精确回退一笔交易的影响；信用还款按持久化的拆分记录还原。 */
    suspend fun reverse(t: Transaction) {
        val account = accountRepo.getByIdOnce(t.accountId)
        when (t.type) {
            TransactionType.EXPENSE -> when (account?.type) {
                AccountType.CREDIT -> accountRepo.updateUsedAmount(t.accountId, -t.amount)
                else -> accountRepo.updateBalance(t.accountId, t.amount)
            }
            TransactionType.INCOME -> when (account?.type) {
                AccountType.CREDIT -> accountRepo.updateUsedAmount(t.accountId, t.amount)
                AccountType.LOAN -> accountRepo.updateAlreadyPaid(t.accountId, -t.amount)
                else -> accountRepo.updateBalance(t.accountId, -t.amount)
            }
            TransactionType.TRANSFER -> {
                when (account?.type) {
                    AccountType.CREDIT -> accountRepo.updateUsedAmount(t.accountId, -(t.amount + t.fee))
                    else -> accountRepo.updateBalance(t.accountId, t.amount + t.fee)
                }
                t.targetAccountId?.let { targetId ->
                    val target = accountRepo.getByIdOnce(targetId)
                    when (target?.type) {
                        AccountType.CREDIT -> {
                            // v4 之前的旧流水没有拆分记录，退化为全额回退到 used_amount
                            val usedPart = t.usedPart ?: t.amount
                            val installmentPart = t.installmentPart ?: 0
                            if (usedPart != 0L) accountRepo.updateUsedAmount(targetId, usedPart)
                            if (installmentPart != 0L) accountRepo.updateInstallmentAmount(targetId, installmentPart)
                        }
                        AccountType.LOAN -> accountRepo.updateAlreadyPaid(targetId, -t.amount)
                        else -> accountRepo.updateBalance(targetId, -t.amount)
                    }
                }
            }
            TransactionType.LOAN_BORROW -> accountRepo.updateBalance(t.accountId, -t.amount)
            TransactionType.LOAN_LEND -> accountRepo.updateBalance(t.accountId, t.amount)
        }
    }

    /** 信用卡还款：优先冲次月账单(used_amount)，剩余冲分期(installment_amount)，超出两者的部分忽略 */
    private suspend fun applyCreditRepayment(target: Account, amount: Long): RepaymentSplit {
        val used = (target.usedAmount ?: 0).coerceAtLeast(0)
        val installment = (target.installmentAmount ?: 0).coerceAtLeast(0)
        val usedPart = minOf(amount, used)
        val installmentPart = minOf(amount - usedPart, installment)
        if (usedPart > 0) accountRepo.updateUsedAmount(target.id, -usedPart)
        if (installmentPart > 0) accountRepo.updateInstallmentAmount(target.id, -installmentPart)
        return RepaymentSplit(usedPart, installmentPart)
    }
}
