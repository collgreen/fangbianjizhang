package com.example.fangbianjizhang.domain.usecase

import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountSubType
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import com.example.fangbianjizhang.domain.usecase.transaction.DeleteTransactionUseCase
import com.example.fangbianjizhang.domain.usecase.transaction.InsertTransactionUseCase
import com.example.fangbianjizhang.domain.usecase.transaction.UpdateTransactionUseCase
import com.example.fangbianjizhang.testsupport.FakeAccountRepository
import com.example.fangbianjizhang.testsupport.FakeTransactionRepository
import com.example.fangbianjizhang.testsupport.FakeTransactionRunner
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import com.example.fangbianjizhang.data.repository.dailyExpense
import com.example.fangbianjizhang.ui.record.evaluateAmount

/** 插入/编辑/删除 use case 的端到端一致性测试（流水与余额成对变化） */
class TransactionUseCaseTest {

    private val accountRepo = FakeAccountRepository(
        Account(1, "现金", AccountType.FUND, AccountSubType.BANK_CARD, balance = 500_00, icon = "?"),
        Account(
            2, "信用卡", AccountType.CREDIT, AccountSubType.CREDIT_CARD, balance = 0,
            usedAmount = 80_00, installmentAmount = 60_00, totalLimit = 1000_00, icon = "?"
        )
    )
    private val txnRepo = FakeTransactionRepository()
    private val runner = FakeTransactionRunner(accountRepo, txnRepo)
    private val adjuster = BalanceAdjuster(accountRepo)
    private val insert = InsertTransactionUseCase(txnRepo, adjuster, runner)
    private val update = UpdateTransactionUseCase(txnRepo, adjuster, runner)
    private val delete = DeleteTransactionUseCase(txnRepo, adjuster, runner)

    private fun expense(amount: Long, id: Long = 0) = Transaction(
        id = id, type = TransactionType.EXPENSE, amount = amount,
        accountId = 1, transactionDate = 0
    )

    @Test
    fun `insert then delete restores balance exactly`() = runBlocking {
        insert(expense(30_00))
        assertEquals(470_00, accountRepo.get(1).balance)
        val saved = txnRepo.all().single()
        delete(saved.id)
        assertEquals(500_00, accountRepo.get(1).balance)
    }

    @Test
    fun `update adjusts balance by the difference`() = runBlocking {
        insert(expense(30_00))
        val saved = txnRepo.all().single()
        update(saved.copy(amount = 50_00))
        assertEquals(450_00, accountRepo.get(1).balance)
    }

    @Test
    fun `credit repayment persists split so delete restores sub-accounts`() = runBlocking {
        insert(
            Transaction(
                type = TransactionType.TRANSFER, amount = 120_00,
                accountId = 1, targetAccountId = 2, transactionDate = 0
            )
        )
        val saved = txnRepo.all().single()
        // 拆分应随流水持久化：80 冲账单，40 冲分期
        assertEquals(80_00L, saved.usedPart)
        assertEquals(40_00L, saved.installmentPart)
        assertEquals(0L, accountRepo.get(2).usedAmount)
        assertEquals(20_00L, accountRepo.get(2).installmentAmount)

        delete(saved.id)
        assertEquals(80_00L, accountRepo.get(2).usedAmount)
        assertEquals(60_00L, accountRepo.get(2).installmentAmount)
        assertEquals(500_00, accountRepo.get(1).balance)
    }

    @Test
    fun `update keeps original createdAt`() = runBlocking {
        insert(expense(30_00))
        val saved = txnRepo.all().single()
        update(saved.copy(amount = 40_00, createdAt = 0))
        assertEquals(saved.createdAt, txnRepo.get(saved.id)!!.createdAt)
    }

    @Test
    fun `delete of missing transaction is a no-op`() = runBlocking {
        delete(999)
        assertEquals(500_00, accountRepo.get(1).balance)
        assertNull(txnRepo.get(999))
    }

    @Test
    fun `daily expense counts fees but not transfer principal or borrowing`() {
        val items = listOf(expense(10_00), repayment(30_00).copy(fee = 2_00),
            expense(50_00).copy(type = TransactionType.LOAN_BORROW))
        assertEquals(12_00, items.dailyExpense())
    }

    @Test
    fun `calculator respects precedence and rounds to cents only once`() {
        assertEquals("12.50", evaluateAmount("10+5÷2"))
        assertEquals("36.00", evaluateAmount("12×3"))
        assertEquals("1.01", evaluateAmount("1.00+0.01÷2"))
        assertEquals("0.01", evaluateAmount("1÷3×0.03"))
        assertEquals("0.30", evaluateAmount("0.1+0.2"))
        assertNull(evaluateAmount("12÷0"))
        assertNull(evaluateAmount("1-2"))
    }

    private fun repayment(amount: Long) = Transaction(
        type = TransactionType.TRANSFER, amount = amount, accountId = 1,
        targetAccountId = 2, transactionDate = 0
    )

    @Test
    fun `overpayment reports limit without a debit or a transaction`() = runBlocking {
        val before = accountRepo.snapshot()
        val error = runCatching { insert(repayment(140_01)) }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("140.00"))
        assertEquals(before, accountRepo.snapshot())
        assertTrue(txnRepo.all().isEmpty())
    }

    @Test
    fun `note edit after new spending keeps original split and metadata until deletion`() = runBlocking {
        accountRepo.update(accountRepo.get(2).copy(usedAmount = 0, installmentAmount = 100_00))
        insert(repayment(60_00).copy(fee = 2_00, recurringId = 7, imageUri = "img"))
        val saved = txnRepo.all().single()
        insert(expense(30_00).copy(accountId = 2))
        val before = accountRepo.snapshot()
        update(repayment(60_00).copy(id = saved.id, fee = 2_00, note = "补充"))
        assertEquals(before, accountRepo.snapshot())
        assertEquals(saved.copy(note = "补充"), txnRepo.get(saved.id))
        delete(saved.id)
        assertEquals(500_00, accountRepo.get(1).balance)
        assertEquals(30_00L, accountRepo.get(2).usedAmount)
        assertEquals(100_00L, accountRepo.get(2).installmentAmount)
    }

    @Test
    fun `deleted rows cannot be reversed twice or revived by a stale edit`() = runBlocking {
        insert(expense(30_00))
        val saved = txnRepo.all().single()
        delete(saved.id)
        delete(saved.id)
        assertTrue(runCatching { update(saved.copy(amount = 10_00)) }.isFailure)
        assertNull(txnRepo.getByIdOnce(saved.id))
        assertEquals(500_00, accountRepo.get(1).balance)
    }

    @Test
    fun `archived account blocks new entries but historical reversal still works`() = runBlocking {
        insert(repayment(30_00))
        val saved = txnRepo.all().single()
        accountRepo.softDelete(2)
        assertTrue(runCatching { insert(repayment(10_00)) }.isFailure)
        assertTrue(runCatching { insert(expense(5_00).copy(accountId = 2)) }.isFailure)
        assertEquals(listOf(saved), txnRepo.all())
        delete(saved.id)
        assertEquals(500_00, accountRepo.get(1).balance)
        assertEquals(80_00L, accountRepo.get(2).usedAmount)
    }

    @Test
    fun `legacy repayment permits notes but never guesses the split`() = runBlocking {
        txnRepo.insert(repayment(40_00))
        val old = txnRepo.all().single()
        val before = accountRepo.snapshot()
        update(old.copy(note = "待核对"))
        assertTrue(runCatching { update(old.copy(amount = 30_00)) }.isFailure)
        assertTrue(runCatching { delete(old.id) }.isFailure)
        assertEquals(before, accountRepo.snapshot())
        assertEquals(old.copy(note = "待核对"), txnRepo.getByIdOnce(old.id))
    }

    @Test
    fun `manual split requires a verified total and does not post a second payment`() = runBlocking {
        txnRepo.insert(repayment(40_00))
        val old = txnRepo.all().single()
        val before = accountRepo.snapshot()
        assertTrue(runCatching {
            update.confirmRepaymentSplit(old, BalanceAdjuster.RepaymentSplit(10_00, 15_00))
        }.isFailure)
        val confirmed = update.confirmRepaymentSplit(old, BalanceAdjuster.RepaymentSplit(10_00, 30_00))
        assertEquals(before, accountRepo.snapshot())
        assertTrue(runCatching { delete(old.id, old) }.isFailure)
        delete(confirmed.id, confirmed)
        assertEquals(90_00L, accountRepo.get(2).usedAmount)
        assertEquals(90_00L, accountRepo.get(2).installmentAmount)
    }

    @Test
    fun `inconsistent legacy split can be corrected once after manual verification`() = runBlocking {
        txnRepo.insert(repayment(40_00).copy(usedPart = 10_00, installmentPart = null))
        val old = txnRepo.all().single()
        val before = accountRepo.snapshot()
        val split = BalanceAdjuster.RepaymentSplit(10_00, 30_00)
        val confirmed = update.confirmRepaymentSplit(old, split)
        assertEquals(30_00L, confirmed.installmentPart)
        assertTrue(runCatching { update.confirmRepaymentSplit(confirmed, split) }.isFailure)
        assertEquals(before, accountRepo.snapshot())
    }

    @Test
    fun `manual repayment can change date without recalculating its split`() = runBlocking {
        insert(repayment(95_00))
        val original = txnRepo.all().single()
        insert(expense(15_00).copy(accountId = 2))
        val before = accountRepo.snapshot()
        val moved = original.copy(transactionDate = 86400000L)
        update(moved, original)
        assertEquals(moved, txnRepo.get(original.id))
        assertEquals(before, accountRepo.snapshot())
    }

    @Test
    fun `recurring payment cannot occupy the next period by editing its date`() = runBlocking {
        insert(repayment(20_00).copy(recurringId = 7))
        val old = txnRepo.all().single()
        assertTrue(runCatching { update(old.copy(transactionDate = old.transactionDate + 86400000L)) }.isFailure)
        assertEquals(old, txnRepo.get(old.id))
    }

    @Test
    fun `failed overpayment edit rolls back its reversal`() = runBlocking {
        insert(repayment(50_00))
        val saved = txnRepo.all().single()
        val before = accountRepo.snapshot()
        assertTrue(runCatching { update(saved.copy(amount = 141_00)) }.isFailure)
        assertEquals(before, accountRepo.snapshot())
        assertEquals(saved, txnRepo.get(saved.id))
    }
}
