package com.example.fangbianjizhang.ui.home

import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountSubType
import com.example.fangbianjizhang.domain.model.AccountType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

class RepaymentReminderTest {
    private val card = Account(
        name = "信用卡", icon = "", type = AccountType.CREDIT, subType = AccountSubType.CREDIT_CARD,
        usedAmount = 20_00L, installmentAmount = 10_00L, repaymentDay = 31
    )

    @Test
    fun `a payment due today stays due through the entire last day of February`() {
        val today = repaymentReminders(listOf(card), LocalDate.of(2026, 2, 28)).single()
        assertEquals(0, today.daysLeft)
        assertEquals(30_00L, today.amount)
        assertEquals(1, repaymentReminders(listOf(card), LocalDate.of(2024, 2, 28)).single().daysLeft)
        assertEquals(0, repaymentReminders(listOf(card), LocalDate.of(2024, 2, 29)).single().daysLeft)
        assertEquals(30, repaymentReminders(listOf(card), LocalDate.of(2026, 3, 1)).single().daysLeft)
    }

    @Test
    fun `returning after midnight advances the current month but keeps historical selection`() {
        val dec = HomePeriod(today = LocalDate.of(2026, 12, 31))
        val next = LocalDate.of(2027, 1, 1)
        val zone = ZoneId.of("Asia/Shanghai")
        assertEquals(YearMonth.of(2027, 1), dec.refresh(next, zone).month)
        val older = dec.copy(month = YearMonth.of(2026, 11)).refresh(next, zone)
        assertEquals(YearMonth.of(2026, 11), older.month)
        assertEquals(next, older.today)
        assertEquals(zone, older.zone)
    }
}
