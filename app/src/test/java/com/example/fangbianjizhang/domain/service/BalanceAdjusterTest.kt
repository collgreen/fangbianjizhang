package com.example.fangbianjizhang.domain.service

import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountSubType
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.testsupport.FakeAccountRepository
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 余额调整核心逻辑的表驱动测试：
 * 覆盖 5 种交易类型 × 4 种账户类型的 apply / reverse 对称性。
 */
class BalanceAdjusterTest {

    private fun fund(id: Long, balance: Long = 100_00) = Account(
        id = id, name = "fund$id", type = AccountType.FUND,
        subType = AccountSubType.BANK_CARD, balance = balance, icon = "?"
    )

    private fun credit(id: Long, used: Long? = 0, installment: Long? = 0) = Account(
        id = id, name = "credit$id", type = AccountType.CREDIT,
        subType = AccountSubType.CREDIT_CARD, balance = 0,
        usedAmount = used, installmentAmount = installment, totalLimit = 1000_00, icon = "?"
    )

    private fun loan(id: Long, alreadyPaid: Long = 0) = Account(
        id = id, name = "loan$id", type = AccountType.LOAN,
        subType = AccountSubType.MORTGAGE, balance = 0,
        totalLoan = 10000_00, alreadyPaid = alreadyPaid, icon = "?"
    )

    private fun txn(
        type: TransactionType, amount: Long, accountId: Long,
        targetId: Long? = null, fee: Long = 0,
        usedPart: Long? = null, installmentPart: Long? = null
    ) = Transaction(
        id = 1, type = type, amount = amount, accountId = accountId,
        targetAccountId = targetId, fee = fee, transactionDate = 0,
        usedPart = usedPart, installmentPart = installmentPart
    )

    // ---------- apply ----------

    @Test
    fun `expense on fund decreases balance`() = runBlocking {
        val repo = FakeAccountRepository(fund(1, 100_00))
        BalanceAdjuster(repo).apply(txn(TransactionType.EXPENSE, 30_00, 1))
        assertEquals(70_00, repo.get(1).balance)
    }

    @Test
    fun `expense on credit increases used amount, balance untouched`() = runBlocking {
        val repo = FakeAccountRepository(credit(1, used = 10_00))
        BalanceAdjuster(repo).apply(txn(TransactionType.EXPENSE, 30_00, 1))
        assertEquals(40_00L, repo.get(1).usedAmount)
        assertEquals(0, repo.get(1).balance)
    }

    @Test
    fun `expense on credit with NULL used amount still records debt`() = runBlocking {
        // 模拟旧备份导入产生的 NULL used_amount（DAO 已用 COALESCE 兜底）
        val repo = FakeAccountRepository(credit(1, used = null))
        BalanceAdjuster(repo).apply(txn(TransactionType.EXPENSE, 30_00, 1))
        assertEquals(30_00L, repo.get(1).usedAmount)
    }

    @Test
    fun `income on loan increases already paid`() = runBlocking {
        val repo = FakeAccountRepository(loan(1, alreadyPaid = 100_00))
        BalanceAdjuster(repo).apply(txn(TransactionType.INCOME, 50_00, 1))
        assertEquals(150_00L, repo.get(1).alreadyPaid)
    }

    @Test
    fun `transfer fund to fund moves amount and charges fee to source`() = runBlocking {
        val repo = FakeAccountRepository(fund(1, 100_00), fund(2, 0))
        BalanceAdjuster(repo).apply(txn(TransactionType.TRANSFER, 40_00, 1, targetId = 2, fee = 1_00))
        assertEquals(59_00, repo.get(1).balance)
        assertEquals(40_00, repo.get(2).balance)
    }

    @Test
    fun `transfer out of credit account is cash advance, increases debt`() = runBlocking {
        // 修复前的 bug：信用卡转出改的是没人展示的 balance，资产凭空虚增
        val repo = FakeAccountRepository(credit(1, used = 0), fund(2, 0))
        BalanceAdjuster(repo).apply(txn(TransactionType.TRANSFER, 40_00, 1, targetId = 2, fee = 1_00))
        assertEquals(41_00L, repo.get(1).usedAmount)
        assertEquals(0, repo.get(1).balance)
        assertEquals(40_00, repo.get(2).balance)
    }

    @Test
    fun `credit repayment splits into used then installment and reports split`() = runBlocking {
        val repo = FakeAccountRepository(fund(1, 200_00), credit(2, used = 50_00, installment = 100_00))
        val split = BalanceAdjuster(repo).apply(txn(TransactionType.TRANSFER, 120_00, 1, targetId = 2))
        assertEquals(0L, repo.get(2).usedAmount)
        assertEquals(30_00L, repo.get(2).installmentAmount)
        assertEquals(50_00L, split!!.usedPart)
        assertEquals(70_00L, split.installmentPart)
    }

    @Test
    fun `transfer to loan increases already paid`() = runBlocking {
        val repo = FakeAccountRepository(fund(1, 200_00), loan(2, alreadyPaid = 0))
        BalanceAdjuster(repo).apply(txn(TransactionType.TRANSFER, 80_00, 1, targetId = 2))
        assertEquals(120_00, repo.get(1).balance)
        assertEquals(80_00L, repo.get(2).alreadyPaid)
    }

    // ---------- reverse：apply 后 reverse 必须精确还原 ----------

    @Test
    fun `reverse credit repayment restores split exactly`() = runBlocking {
        // 修复前的 bug：删除还款把全额加回 used_amount，分期拆分被破坏
        val repo = FakeAccountRepository(fund(1, 200_00), credit(2, used = 50_00, installment = 100_00))
        val adjuster = BalanceAdjuster(repo)
        val t = txn(TransactionType.TRANSFER, 120_00, 1, targetId = 2)
        val split = adjuster.apply(t)
        adjuster.reverse(t.copy(usedPart = split!!.usedPart, installmentPart = split.installmentPart))
        assertEquals(200_00, repo.get(1).balance)
        assertEquals(50_00L, repo.get(2).usedAmount)
        assertEquals(100_00L, repo.get(2).installmentAmount)
    }

    @Test
    fun `apply then reverse is identity for all simple type combinations`() = runBlocking {
        data class Case(val name: String, val t: Transaction)
        val cases = listOf(
            Case("expense-fund", txn(TransactionType.EXPENSE, 30_00, 1)),
            Case("income-fund", txn(TransactionType.INCOME, 30_00, 1)),
            Case("expense-credit", txn(TransactionType.EXPENSE, 30_00, 2)),
            Case("income-credit", txn(TransactionType.INCOME, 30_00, 2)),
            Case("income-loan", txn(TransactionType.INCOME, 30_00, 3)),
            Case("borrow-fund", txn(TransactionType.LOAN_BORROW, 30_00, 1)),
            Case("lend-fund", txn(TransactionType.LOAN_LEND, 30_00, 1)),
            Case("transfer-fund-fund", txn(TransactionType.TRANSFER, 30_00, 1, targetId = 4, fee = 2_00)),
            Case("transfer-credit-out", txn(TransactionType.TRANSFER, 30_00, 2, targetId = 4, fee = 2_00)),
            Case("transfer-to-loan", txn(TransactionType.TRANSFER, 30_00, 1, targetId = 3))
        )
        for (case in cases) {
            val repo = FakeAccountRepository(
                fund(1, 500_00), credit(2, used = 80_00, installment = 60_00),
                loan(3, alreadyPaid = 40_00), fund(4, 100_00)
            )
            val before = repo.snapshot()
            val adjuster = BalanceAdjuster(repo)
            val split = adjuster.apply(case.t)
            adjuster.reverse(
                case.t.copy(usedPart = split?.usedPart, installmentPart = split?.installmentPart)
            )
            assertEquals("case ${case.name} should round-trip", before, repo.snapshot())
        }
    }

    @Test
    fun `invalid source combinations and invalid transfers make no changes`() = runBlocking {
        val repo = FakeAccountRepository(fund(1), credit(2), loan(3, 9990_00))
        val adjuster = BalanceAdjuster(repo)
        val before = repo.snapshot()
        for (entry in listOf(
            txn(TransactionType.EXPENSE, 100, 3),
            txn(TransactionType.TRANSFER, 100, 3, 1),
            txn(TransactionType.LOAN_BORROW, 100, 2), txn(TransactionType.LOAN_BORROW, 100, 3),
            txn(TransactionType.LOAN_LEND, 100, 2), txn(TransactionType.LOAN_LEND, 100, 3),
            txn(TransactionType.TRANSFER, 100, 1), txn(TransactionType.TRANSFER, 100, 1, 1),
            txn(TransactionType.TRANSFER, 100, 1, 77), txn(TransactionType.TRANSFER, 100, 1, 2, -1),
            txn(TransactionType.TRANSFER, 10_01, 1, 3), txn(TransactionType.INCOME, 10_01, 3)
        )) {
            assertTrue("Should reject $entry", runCatching { adjuster.apply(entry) }.isFailure)
            assertEquals(before, repo.snapshot())
        }
    }

    @Test
    fun `repaying exact credit balance only costs the fee in net assets`() = runBlocking {
        val repo = FakeAccountRepository(fund(1, 500_00), credit(2, 20_00, 10_00))
        val split = BalanceAdjuster(repo).apply(txn(TransactionType.TRANSFER, 30_00, 1, 2, 2_00))
        assertEquals(BalanceAdjuster.RepaymentSplit(20_00, 10_00), split)
        assertEquals(468_00, repo.get(1).balance)
        assertEquals(0L, repo.get(2).usedAmount)
        assertEquals(0L, repo.get(2).installmentAmount)
    }

    @Test
    fun `investment borrowing and lending change the displayed balance`() = runBlocking {
        val repo = FakeAccountRepository(fund(1).copy(type = AccountType.INVESTMENT, subType = AccountSubType.STOCK))
        val adjuster = BalanceAdjuster(repo)
        adjuster.apply(txn(TransactionType.LOAN_BORROW, 20_00, 1))
        assertEquals(120_00, repo.get(1).balance)
        adjuster.apply(txn(TransactionType.LOAN_LEND, 30_00, 1))
        assertEquals(90_00, repo.get(1).balance)
    }
}
