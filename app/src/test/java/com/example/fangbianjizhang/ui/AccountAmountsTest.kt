package com.example.fangbianjizhang.ui

import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountSubType
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.changesTo
import com.example.fangbianjizhang.ui.asset.parseAccountAmount
import com.example.fangbianjizhang.ui.asset.AccountAmounts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountAmountsTest {
    @Test fun signedMoneyIsExactAndOnlyPermittedForBalances() {
        assertEquals(-1L, parseAccountAmount("-0.01", signed = true))
        assertEquals(0L, parseAccountAmount("0"))
        assertEquals(123456L, parseAccountAmount("1234.56"))
        assertNull(parseAccountAmount("-0.01"))
        for (text in listOf("", "0.005", "1e3", "--1", "-+1", "900000000000.01")) {
            assertNull(text, parseAccountAmount(text, signed = true))
        }
    }

    @Test fun investmentCanBeZeroOrNegativeButCannotChangeDebt() {
        val stock = Account(name = "投资", type = AccountType.INVESTMENT, subType = AccountSubType.STOCK,
            icon = "", balance = -800)
        val zero = stock.copy(balance = 0)
        assertEquals(0L, stock.changesTo(zero, "  ", 1).single().after)
        assertNull(stock.changesTo(zero, "  ", 1).single().reason)
        assertEquals(-800L, zero.changesTo(stock, null, 2).single().after)
        assertTrue(runCatching { stock.changesTo(stock.copy(usedAmount = 1), null, 2) }.isFailure)
    }

    @Test fun loanDoesNotResetMissingAmountsOrAcceptInvalidDebt() {
        val loan = Account(name = "房贷", type = AccountType.LOAN, subType = AccountSubType.MORTGAGE,
            icon = "", totalLoan = 10000, alreadyPaid = null)
        assertTrue(loan.changesTo(loan.copy(monthlyPayment = 100), null, 1).isEmpty())
        for (invalid in listOf(loan.copy(alreadyPaid = 10001), loan.copy(alreadyPaid = -1), loan.copy(totalLoan = null))) {
            assertTrue(runCatching { loan.changesTo(invalid, null, 1) }.isFailure)
        }
    }

    @Test fun creditStatementIncludesInstallmentsExactlyOnce() {
        val card = Account(id = 5, name = "主卡", type = AccountType.CREDIT,
            subType = AccountSubType.CREDIT_CARD, icon = "", usedAmount = 70000, installmentAmount = 30000)
        val draft = AccountAmounts(card)
        assertEquals(card, draft.result())
        draft.credit.text = "1100.01"
        val edited = draft.result()
        assertEquals(80001L, edited.usedAmount)
        assertEquals(30000L, edited.installmentAmount)
        assertEquals(80001L, card.changesTo(edited, null, 1).single().after)
        draft.credit.text = "299.99"
        assertTrue(!draft.valid)
        draft.credit.text = "300"
        assertEquals(0L, draft.result().usedAmount)
        val overpaid = card.copy(usedAmount = -100L)
        val correction = AccountAmounts(overpaid).apply { credit.text = "-2.50" }.result()
        assertEquals(-250L, overpaid.changesTo(correction, null, 2).single().after)
        assertEquals(30000L, correction.installmentAmount)
        assertTrue(runCatching { card.changesTo(correction, null, 3) }.isFailure)
        for (amount in listOf(null, 0L, -100L)) {
            val old = card.copy(usedAmount = amount)
            assertEquals(old, AccountAmounts(old).result())
        }
    }
}
