package com.example.fangbianjizhang.ui.record

import com.example.fangbianjizhang.domain.model.*
import org.junit.Assert.*
import org.junit.Test

class RecordDraftTest {
    private val cash = Account(1, "现金", AccountType.FUND, AccountSubType.BANK_CARD, icon = "")
    private val bank = cash.copy(id = 2, name = "银行")
    private val credit = cash.copy(id = 3, type = AccountType.CREDIT, subType = AccountSubType.CREDIT_CARD)
    private val loan = cash.copy(id = 4, type = AccountType.LOAN, subType = AccountSubType.MORTGAGE)
    private val state = RecordUiState(accounts = listOf(cash, bank, credit, loan), defaultAccountId = 3, recentAccountId = 2)
    private val original = Transaction(id = 42, type = TransactionType.TRANSFER, amount = 60_00,
        accountId = 1, targetAccountId = 3, fee = 25, transactionDate = 100, createdAt = 101,
        note = "上月还款", recurringId = 17, imageUri = "old", usedPart = 0, installmentPart = 60_00,
        calibrationId = 88)

    @Test fun repeatOpensBlankTodayAndOnlyCreatesAnIndependentTransfer() {
        val draft = state.openRecord(original, emptyList(), repeat = true, now = 200)
        assertNull(draft.original)
        assertTrue(draft.amount.isEmpty())
        assertFalse(draft.saved)
        assertEquals(60_00L, draft.repeatAmount)
        assertEquals("0.25", draft.fee)
        assertNull(draft.selectionError())
        assertEquals(Transaction(type = TransactionType.TRANSFER, amount = 30_00,
            accountId = 1, targetAccountId = 3, transactionDate = 200, fee = 25, note = "上月还款"),
            draft.toTransaction(30_00, 25))
    }

    @Test fun loanKeepsCounterpartyButNotDueDateAndLinkedPaymentCannotBeRepeated() {
        val borrow = Transaction(id = 10, type = TransactionType.LOAN_BORROW, accountId = 1,
            amount = 100, transactionDate = 1, dueDate = 2, counterparty = "小张")
        val draft = state.openRecord(borrow, emptyList(), true, now = 3)
        assertEquals("小张", draft.counterparty)
        assertNull(draft.dueDate)
        assertNull(draft.toTransaction(100, 0).loanParentId)
        val linked = borrow.copy(id = 11, type = TransactionType.LOAN_LEND, loanParentId = 10)
        assertThrows(IllegalArgumentException::class.java) { state.openRecord(linked, emptyList(), true, 3) }
        assertTrue(state.openRecord(linked, emptyList(), false, 3).isLinkedRepayment)
    }

    @Test fun missingTransferEndpointsRequireExplicitSelectionDespiteDefaults() {
        val invalid = state.copy(accounts = listOf(bank)).openRecord(original, emptyList(), true, 200)
        assertEquals(1L, invalid.accountId)
        assertNotNull(invalid.selectionError())
        val correctedSource = invalid.copy(accountId = 2)
        assertEquals(3L, correctedSource.targetAccountId)
        assertNotNull(correctedSource.selectionError())
        assertNull(correctedSource.copy(accounts = state.accounts, targetAccountId = 1).selectionError())
    }

    @Test fun repeatPreservesChildAndRejectsDeletedParentOrChildInsteadOfReclassifying() {
        val parent = Category(1, "餐饮", CategoryType.EXPENSE, icon = "")
        val child = parent.copy(id = 2, name = "午餐", parentId = 1)
        val expense = Transaction(type = TransactionType.EXPENSE, amount = 30_00, accountId = 1,
            transactionDate = 10, categoryId = 2)
        val draft = state.copy(categories = listOf(parent), subCategories = listOf(child))
            .openRecord(expense, listOf(parent, child), true, 200)
        assertNull(draft.selectionError())
        assertEquals(2L, draft.toTransaction(30_00, 0).categoryId)
        assertNotNull(draft.copy(categories = emptyList()).selectionError())
        assertNotNull(draft.copy(subCategories = emptyList()).selectionError())
    }

    @Test fun shortcutsIgnoreInvalidAccountsAndNeverUsePresetTargetAsSource() {
        assertEquals(3L, state.defaultSource())
        assertEquals(2L, state.copy(type = TransactionType.LOAN_LEND).defaultSource())
        assertEquals(2L, state.copy(type = TransactionType.TRANSFER, targetAccountId = 3).defaultSource())
        assertEquals(1L, state.copy(accounts = listOf(cash, loan)).defaultSource())
        assertNull(state.copy(accounts = listOf(loan)).defaultSource())
        assertEquals(listOf(3L, 2L, 1L), state.sources.map { it.id })
    }

    @Test fun pinningPreservesCategoryIdentityAndOrderWithinEachGroup() {
        val top = (1L..5L).map { Category(it, "分类$it", CategoryType.EXPENSE, icon = "") }
        val pinned = state.copy(categories = top, pinned = setOf(4L, 2L, 99L))
        assertEquals(listOf(2L, 4L, 1L, 3L, 5L), pinned.orderedCategories.map { it.id })
        assertEquals(top, pinned.copy(pinned = emptySet()).orderedCategories)
    }
}
