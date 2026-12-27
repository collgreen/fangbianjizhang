package com.example.fangbianjizhang.ui.forecast

import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountSubType
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Frequency
import com.example.fangbianjizhang.domain.model.RecurringTemplate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ForecastTest {
    private val today = LocalDate.parse("2024-02-20")
    private fun time(day: String) = LocalDate.parse(day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val cash = Account(1, "现金", AccountType.FUND, AccountSubType.WECHAT, balance = 123456, icon = "")
    private val card = Account(2, "信用卡", AccountType.CREDIT, AccountSubType.CREDIT_CARD,
        usedAmount = 2345, installmentAmount = 678, repaymentDay = 31, billDay = 30, icon = "")
    private val loan = Account(3, "贷款", AccountType.LOAN, AccountSubType.MORTGAGE,
        totalLoan = 30000, alreadyPaid = 12345, repaymentDay = 5, monthlyPayment = 1100, icon = "")
    private val investment = Account(4, "定投", AccountType.INVESTMENT, AccountSubType.STOCK, balance = -123, icon = "")
    private val accounts = listOf(cash, card, loan, investment, cash.copy(id = 5, includeInTotal = false), cash.copy(id = 6, balance = 0))
    private val payment = RecurringTemplate(1, "还款", 500, Frequency.MONTHLY, dayOfMonth = 31,
        sourceAccountId = cash.id, targetAccountId = card.id, nextDueDate = time("2024-02-29"))

    @Test fun `never guesses bills from balances or a monthly payment`() = runBlocking {
        val data = Forecast.read(today, accounts, emptyList(), { null }, { _, _ -> false })
        assertEquals(Forecast.Result(0, 123456, 2), data.calc(emptyMap(), 0))
        assertThrows(IllegalArgumentException::class.java) { PlanInput(loan).plan(today, false, 0) }
        assertThrows(IllegalArgumentException::class.java) {
            PlanInput(card).copy(billDay = "", amount = "3", part = "0", terms = "0").plan(today, true, 0)
        }
        Unit
    }

    @Test fun `cash outflows exclude internal transfers paused and future templates`() = runBlocking {
        val schedules = listOf(payment, payment.copy(id = 2, targetAccountId = 6),
            payment.copy(id = 3, sourceAccountId = 5), payment.copy(id = 4, sourceAccountId = 4),
            payment.copy(id = 5, isEnabled = false), payment.copy(id = 6, nextDueDate = time("2024-03-01")),
            payment.copy(id = 7, targetAccountId = 5, amount = 98), payment.copy(id = 8, targetAccountId = 4, amount = 100))
        val data = Forecast.read(today, accounts, schedules, { null }, { _, _ -> false })
        assertEquals(698L, data.fixed)
        val bill = PlanInput(card).copy(amount = "10.01", part = "2.50", terms = "1", monthly = "2.50").plan(today, true, 500)
        assertEquals(LocalDate.parse("2024-02-29"), bill.dueDate)
        assertEquals(LocalDate.parse("2024-02-29"), bill.bill)
        assertEquals(LocalDate.parse("2024-03-31"), bill.end)
        assertEquals(250L, bill.installment)
        // 账单已含分期 250 和定期 500，另有固定转出 198 和手填费用 101。
        assertEquals(Forecast.Result(1300, 122156, 1), data.calc(mapOf(card.id to bill), 101))
    }

    @Test fun `protected old dates and already posted periods are excluded without shifting cadence`() = runBlocking {
        val schedule = payment.copy(nextDueDate = time("2024-01-01"), frequency = Frequency.CUSTOM_DAYS, intervalDays = 7)
        val data = Forecast.read(today, accounts, listOf(schedule), { time("2024-02-05") },
            { id, date -> id == schedule.id && date == time("2024-02-19") })
        assertEquals(listOf("2024-02-12", "2024-02-26").map(LocalDate::parse), data.payments.single().dates)
        assertEquals(1000L, data.fixed)
    }

    @Test fun `large backlog and combined overpayment are flagged instead of counted`() = runBlocking {
        val schedules = listOf(payment.copy(amount = 2000), payment.copy(id = 2, amount = 1024),
            payment.copy(id = 3, frequency = Frequency.CUSTOM_DAYS, intervalDays = 1, nextDueDate = time("2023-02-01")))
        val data = Forecast.read(today, accounts, schedules, { null }, { _, _ -> false })
        assertEquals(2, data.pending.size)
        assertEquals(0L, data.fixed)
    }

    @Test fun `partial loan payment uses only unposted principal and interest and optional rate is separate`() = runBlocking {
        val input = PlanInput(loan).copy(amount = "7.01", part = "1.02", terms = "10")
        assertNull(input.plan(today, false, 0).nextInterest)
        val plan = input.copy(principalAfter = "100.50", rate = "12").plan(today, false, 500)
        assertEquals(101L, plan.nextInterest)
        assertEquals(803L, plan.due)
        assertEquals(LocalDate.parse("2024-02-05"), plan.dueDate)
        val data = Forecast.read(today, accounts, listOf(payment.copy(targetAccountId = loan.id)), { null }, { _, _ -> false })
        assertEquals(Forecast.Result(803, 122653, 1), data.calc(mapOf(loan.id to plan), 0))
    }

    @Test fun `invalid amounts or inconsistent plans cannot enter confirmed totals`() {
        val valid = PlanInput(card).copy(amount = "10", part = "0", terms = "0")
        for (input in listOf(valid.copy(amount = "1.001"), valid.copy(amount = "-1"), valid.copy(part = "10.01"),
            valid.copy(terms = "2"), valid.copy(repaymentDay = "32"), valid.copy(amount = "4.99"))) {
            assertThrows(IllegalArgumentException::class.java) { input.plan(today, true, 500) }
        }
        val data = Forecast(today, Long.MIN_VALUE + 1, emptyList(), emptyList(), emptyList())
        assertThrows(ArithmeticException::class.java) { data.calc(emptyMap(), 2) }
    }
}
