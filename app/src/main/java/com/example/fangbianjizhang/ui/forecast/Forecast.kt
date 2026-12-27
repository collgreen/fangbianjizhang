package com.example.fangbianjizhang.ui.forecast

import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.RecurringTemplate
import com.example.fangbianjizhang.domain.usecase.recurring.RecurringSchedule
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

internal data class ScheduledPayment(
    val name: String,
    val target: Account,
    val amount: Long,
    val dates: List<LocalDate>
) {
    val total get() = Math.multiplyExact(amount, dates.size.toLong())
}

internal data class Forecast(
    val today: LocalDate,
    val funds: Long,
    val debts: List<Account>,
    val payments: List<ScheduledPayment>,
    val pending: List<String>
) {
    val fixed = payments.fold(0L) { sum, item -> Math.addExact(sum, item.total) }
    val scheduled = payments.groupBy { it.target.id }.mapValues { (_, items) ->
        items.fold(0L) { sum, item -> Math.addExact(sum, item.total) }
    }

    data class Result(val payable: Long, val disposable: Long, val missing: Int)

    // 本月实欠由用户逐户确认，已含该户定期还款，只有差额需要另行预留。
    fun calc(confirmed: Map<Long, DebtPlan>, other: Long): Result {
        require(other >= 0)
        var total = Math.addExact(fixed, other)
        var missing = pending.size
        for (account in debts) {
            val plan = confirmed[account.id]
            if (plan == null) {
                missing++
            } else {
                val reserved = scheduled[account.id] ?: 0L
                require(plan.due >= reserved)
                total = Math.addExact(total, plan.due - reserved)
            }
        }
        return Result(total, Math.subtractExact(funds, total), missing)
    }

    companion object {
        suspend fun read(
            today: LocalDate,
            accounts: List<Account>,
            templates: List<RecurringTemplate>,
            protectedThrough: suspend (Long) -> Long?,
            hasOccurrence: suspend (Long, Long) -> Boolean
        ): Forecast {
            val zone = ZoneId.systemDefault()
            val until = today.withDayOfMonth(1).plusMonths(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val byId = accounts.associateBy { it.id }
            val funds = accounts.filter { it.isCash }.fold(0L) { sum, a -> Math.addExact(sum, a.balance) }
            val debts = accounts.filter { it.type == AccountType.CREDIT || it.type == AccountType.LOAN }
            val payments = mutableListOf<ScheduledPayment>()
            val pending = mutableListOf<String>()
            for (t in templates) {
                if (!t.isEnabled || t.nextDueDate >= until) continue
                val source = byId[t.sourceAccountId]
                val target = byId[t.targetAccountId]
                if (source == null || target == null || source == target || t.amount <= 0) {
                    pending += "${t.name}：请核对定期账户和金额"
                    continue
                }
                if (!source.isCash || target.isCash) continue
                val cutoff = protectedThrough(t.id)
                var due = t.nextDueDate
                if (cutoff != null && due <= cutoff) {
                    if (cutoff >= until) continue
                    due = RecurringSchedule.firstAfter(t.frequency, t.dayOfMonth, t.dayOfWeek, t.intervalDays, due, cutoff)
                }
                val dates = mutableListOf<LocalDate>()
                var overdue = 0
                while (due < until) {
                    val date = Instant.ofEpochMilli(due).atZone(zone).toLocalDate()
                    if (date < today && ++overdue > RecurringSchedule.MAX_CATCH_UP) {
                        pending += "${t.name}：过期超过 ${RecurringSchedule.MAX_CATCH_UP} 期，整项待核对"
                        dates.clear()
                        break
                    }
                    // 与 Worker 使用相同的模板 ID + 原到期时间，包括已撤销的周期。
                    if (!hasOccurrence(t.id, due)) dates += date
                    due = RecurringSchedule.next(t, due)
                }
                if (dates.isNotEmpty()) payments += ScheduledPayment(t.name, target, t.amount, dates)
            }
            // 实际记账拒绝超还。多份模板合计超过账面待还时，无法确认哪笔会执行。
            for (debt in debts) {
                val scheduled = payments.filter { it.target.id == debt.id }.fold(0L) { sum, p -> Math.addExact(sum, p.total) }
                if (scheduled > 0 && scheduled > debt.outstanding) {
                    payments.removeAll { it.target.id == debt.id }
                    pending += "${debt.name}：定期合计超过待还，定期未计，请按账单核对"
                }
            }
            return Forecast(today, funds, debts, payments, pending)
        }
    }
}

private val Account.isCash get() = type == AccountType.FUND && includeInTotal

internal val Account.outstanding: Long get() = when (type) {
    AccountType.CREDIT -> Math.addExact(usedAmount ?: 0L, installmentAmount ?: 0L)
    AccountType.LOAN -> Math.subtractExact(totalLoan ?: 0L, alreadyPaid ?: 0L)
    else -> error("非信贷账户")
}

internal fun YearMonth.onDay(day: Int) = atDay(minOf(day, lengthOfMonth()))
