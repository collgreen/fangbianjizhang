package com.example.fangbianjizhang.ui.forecast

import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.util.AmountFormatter
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.YearMonth

internal data class DebtPlan(
    val due: Long,
    val dueDate: LocalDate,
    val bill: LocalDate?,
    val principal: Long?,
    val interest: Long?,
    val installment: Long?,
    val laterTerms: Int,
    val laterAmount: Long,
    val end: LocalDate?,
    val nextInterest: Long?
)

private val moneyPattern = Regex("[0-9]{1,12}(\\.[0-9]{1,2})?")
internal fun String.money(): Long? = if (matches(moneyPattern)) AmountFormatter.parse(this) else null

/** 仅用于当次试算。账单总额含当期分期；贷款本金与利息分别按账单录入。 */
internal data class PlanInput(
    val repaymentDay: String,
    val billDay: String,
    val monthly: String,
    val amount: String = "",
    val part: String = "",
    val terms: String = "",
    val principalAfter: String = "",
    val rate: String = ""
) {
    constructor(a: Account) : this(
        a.repaymentDay?.toString().orEmpty(), a.billDay?.toString().orEmpty(),
        a.monthlyPayment?.takeIf { a.type == AccountType.LOAN }?.let(AmountFormatter::toDisplay).orEmpty()
    )

    fun plan(today: LocalDate, credit: Boolean, reserved: Long): DebtPlan {
        val month = YearMonth.from(today)
        val day = repaymentDay.day("还款日")
        val dueDate = month.onDay(day)
        // 只展示本月两个日历节点，账单归属及实欠以用户核对为准。
        val bill = if (credit) month.onDay(billDay.day("账单日")) else null
        val first = requireNotNull(amount.money()) { "请填写本月未记账的${if (credit) "账单总额" else "本金"}，没有填 0" }
        val second = requireNotNull(part.money()) { "请填写${if (credit) "其中分期" else "未记利息"}，没有填 0" }
        require(!credit || second <= first) { "当期分期不能超过账单总额" }
        val due = if (credit) first else Math.addExact(first, second)
        require(due >= reserved) { "本月待付低于定期预留，请核对定期计划" }
        val count = requireNotNull(terms.toIntOrNull()?.takeIf { it in 0..600 }) { "请填写下月起剩余期数（0–600）" }
        val payment = if (count == 0) 0L else requireNotNull(monthly.money()?.takeIf { it > 0 }) {
            "请填写下月起每期应还金额"
        }
        val nextInterest = if (!credit && count > 0 && (principalAfter.isNotBlank() || rate.isNotBlank())) {
            val base = requireNotNull(principalAfter.money()) { "请补充本月底剩余本金" }
            require(rate.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,6})?"))) { "请补充年利率（%，最多六位小数）" }
            val interest = BigDecimal.valueOf(base).multiply(rate.toBigDecimal())
                .divide(BigDecimal.valueOf(1200), 0, RoundingMode.HALF_UP).longValueExact()
            require(interest <= payment && payment - interest <= base) { "下月本息与月供不符，请核对本金、利率和月供" }
            interest
        } else null
        return DebtPlan(due, dueDate, bill, first.takeUnless { credit }, second.takeUnless { credit },
            second.takeIf { credit }, count, payment, if (count > 0) month.plusMonths(count.toLong()).onDay(day) else null, nextInterest)
    }

    private fun String.day(label: String) = requireNotNull(toIntOrNull()?.takeIf { it in 1..31 }) { "请填写$label（1–31）" }
}
