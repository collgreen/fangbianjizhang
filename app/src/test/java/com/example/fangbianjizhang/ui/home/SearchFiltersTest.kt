package com.example.fangbianjizhang.ui.home

import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SearchFiltersTest {
    @Test fun moneySearchDoesNotRoundOrMatchExponentNotation() {
        assertEquals(1200L, exactAmount(" 12 "))
        assertEquals(1210L, exactAmount("12.1"))
        assertEquals(1201L, exactAmount("12.01"))
        assertEquals(1L, exactAmount("0.01"))
        for (text in listOf("12.019", "1e3", "-1", "900000000000.01", "10%", "")) assertNull(exactAmount(text))
    }

    @Test fun inclusiveDatesUseLocalDayAcrossDst() {
        val zone = ZoneId.of("America/New_York")
        val date = LocalDate.of(2026, 3, 8)
        val (start, end) = SearchFilters(from = date, until = date).bounds(zone)
        assertEquals(23L * 3600000, end - start + 1)
        assertEquals(start to Long.MAX_VALUE, SearchFilters(from = date).bounds(zone))
        assertEquals(Long.MIN_VALUE to end, SearchFilters(until = date).bounds(zone))
        assertFalse(SearchFilters(from = date.plusDays(1), until = date).datesValid)
    }

    @Test fun hidingAmountsClearsSearchAndLeavesNonMonetaryFilters() {
        val shown = SearchRequest("123.45", SearchFilters(type = TransactionType.INCOME, amount = "123.45"), limit = 100)
        val hidden = shown.privacy(true)
        assertEquals("", hidden.input)
        assertEquals("", hidden.filters.amount)
        assertEquals(TransactionType.INCOME, hidden.filters.type)
        assertEquals(50, hidden.limit)
        assertEquals("", hidden.privacy(false).filters.amount)
        val display = HomeDisplay(hidden = true)
        assertEquals("••••", display.amount(12345, "-"))
        assertEquals(display.amount(0), display.amount(-12345))
    }

    @Test fun settlementLabelsDistinguishRepaymentFromNewLoans() {
        val tx = Transaction(id = 7, type = TransactionType.LOAN_BORROW, amount = 10, accountId = 1, transactionDate = 1)
        assertEquals("借入", transactionTitle(tx))
        assertEquals("收回", transactionTitle(tx.copy(loanParentId = 1)))
        assertEquals("归还", transactionTitle(tx.copy(loanParentId = 1, type = TransactionType.LOAN_LEND)))
    }
}
