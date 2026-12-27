package com.example.fangbianjizhang.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.RoomTransactionRunner
import com.example.fangbianjizhang.data.repository.AccountRepositoryImpl
import com.example.fangbianjizhang.data.repository.TransactionRepositoryImpl
import com.example.fangbianjizhang.domain.model.*
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import com.example.fangbianjizhang.domain.usecase.transaction.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class LoanUndoRoomTest {
    private val db = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java
    ).build()
    private val accounts = AccountRepositoryImpl(db)
    private val transactions = TransactionRepositoryImpl(db.transactionDao())
    private val runner = RoomTransactionRunner(db)
    private val adjuster = BalanceAdjuster(accounts)
    private val insert = InsertTransactionUseCase(transactions, adjuster, runner)
    private val delete = DeleteTransactionUseCase(transactions, adjuster, runner)
    private val update = UpdateTransactionUseCase(transactions, adjuster, runner)
    private val cash = Account(1, "现金", AccountType.FUND, AccountSubType.BANK_CARD, balance = 1234_56, icon = "")

    @After fun close() = db.close()

    private suspend fun account(id: Long = 1) = checkNotNull(accounts.getByIdOnce(id))
    private suspend fun row(id: Long) = checkNotNull(transactions.getByIdOnce(id))
    private suspend fun openLoan(type: TransactionType): Transaction {
        accounts.insert(cash)
        return row(insert(Transaction(type = type, amount = 100_00, accountId = 1,
            transactionDate = 1, counterparty = "小张")))
    }

    @Test fun borrowingPartialRepaymentSettlementAndUndo() = runBlocking {
        val original = openLoan(TransactionType.LOAN_BORROW)
        accounts.insert(cash.copy(id = 2, name = "银行", balance = 0))
        assertEquals(1334_56L, account().balance)
        val partial = row(insert.repay(original, 100_00, 30_01))
        assertEquals(TransactionType.LOAN_LEND, partial.type)
        assertEquals(original.id, partial.loanParentId)
        assertEquals("小张", partial.counterparty)
        assertEquals(1304_55L, account().balance)
        assertEquals(30_01L, transactions.paid(original.id))
        assertEquals(1304_55L, db.backupDao().netAssetSnapshots().single().net)

        val before = db.backupDao().transactions()
        assertTrue(runCatching { insert.repay(original, 69_99, 70_00) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { update(original.copy(amount = 101_00), original) }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { delete(original.id, original) }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { update(partial.copy(note = "重写"), partial) }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { update(original.copy(accountId = 2), original) }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { update(original.copy(type = TransactionType.LOAN_LEND), original) }.exceptionOrNull() is IllegalStateException)
        assertEquals(before, db.backupDao().transactions())
        assertEquals(1304_55L, account().balance)

        val settlement = row(insert.repay(original, 69_99, 69_99))
        assertEquals(100_00L, transactions.paid(original.id))
        assertEquals(cash.balance, account().balance)
        assertTrue(runCatching { insert.repay(original, 0, 1) }.exceptionOrNull() is IllegalArgumentException)
        delete(settlement.id, settlement)
        delete(settlement.id, settlement)
        assertEquals(1304_55L, account().balance)
        assertEquals(30_01L, transactions.paid(original.id))
        delete(partial.id, partial)
        assertEquals(0L, transactions.paid(original.id))
        assertEquals(1334_56L, account().balance)
        delete(original.id, original)
        assertEquals(cash.balance, account().balance)
        assertTrue(db.backupDao().transactions().all { it.isDeleted })
    }

    @Test fun competingPartialCollectionsWithSameRemainingOnlyPostOnce() = runBlocking {
        val original = openLoan(TransactionType.LOAN_LEND)
        assertEquals(1134_56L, account().balance)
        // 两次合计也没有超额；靠事务内的剩余金额检查才能挡住第二次。
        val results = List(2) {
            async(Dispatchers.Default) { runCatching { insert.repay(original, 100_00, 25_00) } }
        }.awaitAll()
        val payment = row(results.single { it.isSuccess }.getOrThrow())
        assertTrue(results.single { it.isFailure }.exceptionOrNull() is IllegalStateException)
        assertEquals(TransactionType.LOAN_BORROW, payment.type)
        assertEquals(original.id, payment.loanParentId)
        assertEquals(25_00L, transactions.paid(original.id))
        assertEquals(1159_56L, account().balance)
        assertEquals(2, db.backupDao().transactions().size)
        val settled = insert.repay(original, 75_00, 75_00)
        assertEquals(cash.balance, account().balance)
        assertEquals(100_00L, transactions.paid(original.id))
        delete(settled)
        assertEquals(1159_56L, account().balance)
        assertEquals(25_00L, transactions.paid(original.id))
    }

    @Test fun undoUsesRecordedCalibrationEvenForBackdatedEntriesAndIgnoresOtherAccounts() = runBlocking {
        accounts.insert(cash)
        accounts.insert(cash.copy(id = 2, name = "另一户", balance = 0))
        accounts.update(account(), account().copy(balance = 900_00), "账单核对")
        val expense = Transaction(type = TransactionType.EXPENSE, accountId = 1, amount = 10_00, transactionDate = 1)
        val first = row(insert(expense))
        assertTrue(first.calibrationId > 0)
        assertEquals(890_00L, account().balance)
        assertEquals(890_00L, db.backupDao().netAssetSnapshots().single().net)
        accounts.update(account(2), account(2).copy(balance = -1_23), "另一户核对")
        delete(first.id, first)
        assertEquals(900_00L, account().balance)
        assertEquals(-1_23L, account(2).balance)

        val next = row(insert(expense))
        accounts.update(account(), account().copy(balance = 1234_56), "再次核对")
        val calibrated = db.backupDao().netAssetSnapshots().single()
        assertEquals("CALIBRATION", calibrated.source)
        assertEquals(1233_33L, calibrated.net)
        assertTrue(runCatching { delete(next.id, next) }.exceptionOrNull() is IllegalStateException)
        assertTrue(runCatching { update(next.copy(amount = 11_00), next) }.exceptionOrNull() is IllegalStateException)
        assertEquals(next, row(next.id))
        assertEquals(calibrated, db.backupDao().netAssetSnapshots().single())
        assertEquals(1234_56L, account().balance)
        assertEquals(-1_23L, account(2).balance)
    }

    @Test fun recalibratingTransferTargetAlsoProtectsBothLegsAndFee() = runBlocking {
        accounts.insert(cash)
        accounts.insert(cash.copy(id = 2, name = "转入户", balance = 0))
        val transfer = row(insert(Transaction(type = TransactionType.TRANSFER, accountId = 1,
            targetAccountId = 2, amount = 25_00, fee = 13, transactionDate = 1)))
        assertEquals(1209_43L, account().balance)
        assertEquals(1234_43L, db.backupDao().netAssetSnapshots().single().net)
        assertEquals(25_00L, account(2).balance)
        accounts.update(account(2), account(2).copy(balance = 0), "转入户已核对")
        assertTrue(runCatching { delete(transfer.id, transfer) }.exceptionOrNull() is IllegalStateException)
        assertEquals(transfer, row(transfer.id))
        assertEquals(1209_43L, account().balance)
        assertEquals(0L, account(2).balance)
    }
}
