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
import org.junit.Test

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
    private val runner = FakeTransactionRunner()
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
}
