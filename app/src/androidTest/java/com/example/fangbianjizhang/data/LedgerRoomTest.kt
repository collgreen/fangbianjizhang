package com.example.fangbianjizhang.data

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.example.fangbianjizhang.data.repository.CategoryRepositoryImpl
import com.example.fangbianjizhang.ui.record.RecordViewModel
import kotlinx.coroutines.flow.first
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.RoomTransactionRunner
import com.example.fangbianjizhang.data.repository.AccountRepositoryImpl
import com.example.fangbianjizhang.data.repository.RecurringRepositoryImpl
import com.example.fangbianjizhang.data.repository.TransactionRepositoryImpl
import com.example.fangbianjizhang.domain.model.*
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import com.example.fangbianjizhang.domain.usecase.recurring.ExecuteRecurringUseCase
import com.example.fangbianjizhang.domain.usecase.transaction.*
import kotlinx.coroutines.*
import java.time.LocalDate
import java.time.ZoneId
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class LedgerRoomTest {
    private val db = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java
    ).build()
    private val accounts = AccountRepositoryImpl(db)
    private val recurring = RecurringRepositoryImpl(db.recurringDao())
    private val transactions = TransactionRepositoryImpl(db.transactionDao())
    private val runner = RoomTransactionRunner(db)
    private val adjuster = BalanceAdjuster(accounts)
    private val insert = InsertTransactionUseCase(transactions, adjuster, runner)
    private val delete = DeleteTransactionUseCase(transactions, adjuster, runner)
    private val update = UpdateTransactionUseCase(transactions, adjuster, runner)
    private val execute = ExecuteRecurringUseCase(recurring, accounts, insert, runner)
    private fun date(month: Int) = LocalDate.of(2026, month, 5).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val cash = Account(1, "现金", AccountType.FUND, AccountSubType.BANK_CARD, balance = 10000, icon = "")
    private val template = RecurringTemplate(name = "定期", amount = 1000, frequency = Frequency.MONTHLY,
        dayOfMonth = 5, sourceAccountId = 1, targetAccountId = 2, nextDueDate = date(1))

    @After fun close() = db.close()

    @Test fun calculatorOnDeviceSavesMultiplicationAndDivisionInCents() = runBlocking {
        accounts.insert(cash)
        for ((expression, cents) in listOf("12×3" to 3600L, "10÷2" to 500L)) {
            val vm = withContext(Dispatchers.Main) {
                RecordViewModel(insert, update, delete, CategoryRepositoryImpl(db.categoryDao()),
                    accounts, transactions, com.example.fangbianjizhang.data.local.datastore.RecordShortcuts(
                        InstrumentationRegistry.getInstrumentation().context), SavedStateHandle())
            }
            try {
                withTimeout(10000) { vm.uiState.first { it.accountId == 1L } }
                withContext(Dispatchers.Main) {
                    expression.forEach { vm.appendDigit(it.toString()) }
                    if (expression.contains('×')) vm.calculate()
                    vm.save()
                }
                val result = withTimeout(10000) { vm.uiState.first { it.saved || it.errorMessage != null } }
                assertTrue(result.errorMessage, result.saved)
                assertEquals(cents, db.backupDao().transactions().last().amount)
            } finally {
                vm.viewModelScope.cancel()
            }
        }
        assertEquals(5900L, accounts.getByIdOnce(1)!!.balance)
    }

    @Test fun deletionIsIdempotentAndStaleUpdatesFail() = runBlocking {
        accounts.insert(cash)
        insert(Transaction(type = TransactionType.EXPENSE, amount = 3000, accountId = 1, transactionDate = date(1)))
        val old = transactions.getByIdOnce(1)!!
        listOf(async { delete(old.id) }, async { delete(old.id) }).awaitAll()
        assertTrue(runCatching { update(old.copy(amount = 5000)) }.isFailure)
        assertNull(transactions.getByIdOnce(1))
        assertTrue(db.backupDao().transactions().single().isDeleted)
        assertEquals(10000L, accounts.getByIdOnce(1)!!.balance)
    }

    @Test fun concurrentCatchupAndRestartOnlyPostOncePerDate() = runBlocking {
        accounts.insert(cash)
        accounts.insert(cash.copy(id = 2, balance = 0))
        val id = recurring.insert(template)
        val results = listOf(async { execute(date(3)) }, async { execute(date(3)) }).awaitAll().flatten()
        assertEquals(3, results.sumOf { it.posted })
        val sample = db.backupDao().netAssetSnapshots().single()
        assertEquals("RECURRING", sample.source)
        assertEquals(10000L, sample.net)
        assertTrue(execute(date(3)).isEmpty())
        assertEquals((1..3).map(::date), db.backupDao().transactions().map { it.transactionDate })
        assertEquals(7000L, accounts.getByIdOnce(1)!!.balance)
        assertEquals(3000L, accounts.getByIdOnce(2)!!.balance)
        assertEquals(date(4), recurring.find(id)!!.nextDueDate)
    }

    @Test fun existingOccurrenceDoesNotPostTwiceWhenProgressIsBehind() = runBlocking {
        accounts.insert(cash)
        accounts.insert(cash.copy(id = 2, balance = 0))
        val id = recurring.insert(template)
        insert(Transaction(type = TransactionType.TRANSFER, amount = 1000, accountId = 1,
            targetAccountId = 2, recurringId = id, transactionDate = date(1)))
        assertEquals(0, execute(date(1)).single().posted)
        assertEquals(9000L, accounts.getByIdOnce(1)!!.balance)
        assertEquals(date(2), recurring.find(id)!!.nextDueDate)
    }

    @Test fun deletingAccountPausesTemplateAndInvalidTargetsNeverPost() = runBlocking {
        accounts.insert(cash)
        accounts.insert(cash.copy(id = 2, balance = 0))
        val id = recurring.insert(template)
        accounts.softDelete(2)
        assertFalse(recurring.find(id)!!.isEnabled)
        assertTrue(execute(date(1)).isEmpty())
        recurring.setEnabled(id, true) // 模拟旧版本遗留的异常模板
        assertNotNull(execute(date(1)).single().errorMessage)
        assertEquals(10000L, accounts.getByIdOnce(1)!!.balance)
        assertEquals(date(1), recurring.find(id)!!.nextDueDate)
        assertTrue(db.backupDao().transactions().isEmpty())
    }

    @Test fun failedSecondPaymentRollsBackOnlyThatPeriod() = runBlocking {
        accounts.insert(cash)
        accounts.insert(Account(2, "卡", AccountType.CREDIT, AccountSubType.CREDIT_CARD, balance = 0,
            usedAmount = 1500, installmentAmount = 0, icon = ""))
        val id = recurring.insert(template)
        val result = execute(date(2)).single()
        assertEquals(1, result.posted)
        assertNotNull(result.errorMessage)
        assertEquals(date(2), recurring.find(id)!!.nextDueDate)
        assertEquals(1, db.backupDao().transactions().size)
        assertEquals(9000L, accounts.getByIdOnce(1)!!.balance)
        assertEquals(500L, accounts.getByIdOnce(2)!!.usedAmount!!)
    }

    @Test fun calibrationOnTargetSkipsPastPeriodsWithoutClaimingExecutionThenPostsNextPeriod() = runBlocking {
        accounts.insert(cash)
        accounts.insert(cash.copy(id = 2, balance = 0))
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        fun day(offset: Long) = today.plusDays(offset).atStartOfDay(zone).toInstant().toEpochMilli()
        // 4 天一期，校准前的两期为 -7、-3，下一期为 +1；不按固定毫秒数跨夏令时。
        val id = recurring.insert(template.copy(frequency = Frequency.CUSTOM_DAYS, dayOfMonth = null,
            intervalDays = 4, nextDueDate = day(-7)))
        val target = checkNotNull(accounts.getByIdOnce(2))
        accounts.update(target, target.copy(balance = 1234_56), "转入户已核对")
        val now = System.currentTimeMillis()
        val calibrated = db.backupDao().netAssetSnapshots().single()
        assertEquals(0, execute(now).sumOf { it.posted })
        assertEquals(calibrated, db.backupDao().netAssetSnapshots().single())
        val skipped = checkNotNull(recurring.find(id))
        assertTrue(skipped.isEnabled)
        assertEquals(day(1), skipped.nextDueDate)
        assertNull(skipped.lastExecutedAt)
        assertTrue(db.backupDao().transactions().isEmpty())
        assertEquals(100_00L, accounts.getByIdOnce(1)!!.balance)
        assertEquals(1234_56L, accounts.getByIdOnce(2)!!.balance)

        assertEquals(1, execute(day(1)).single().posted)
        assertTrue(execute(day(1)).isEmpty())
        val posted = db.backupDao().transactions().single()
        assertEquals(id, posted.recurringId)
        assertEquals(day(1), posted.transactionDate)
        assertEquals(day(5), recurring.find(id)!!.nextDueDate)
        assertNotNull(recurring.find(id)!!.lastExecutedAt)
        assertEquals(90_00L, accounts.getByIdOnce(1)!!.balance)
        assertEquals(1244_56L, accounts.getByIdOnce(2)!!.balance)
    }

    @Test fun unrelatedCalibrationDoesNotSkipDueTransfer() = runBlocking {
        accounts.insert(cash)
        accounts.insert(cash.copy(id = 2, balance = 0))
        accounts.insert(cash.copy(id = 3, balance = 0))
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val due = today.minusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
        val next = today.plusDays(7).atStartOfDay(zone).toInstant().toEpochMilli()
        val id = recurring.insert(template.copy(frequency = Frequency.CUSTOM_DAYS, dayOfMonth = null,
            intervalDays = 14, nextDueDate = due))
        val other = checkNotNull(accounts.getByIdOnce(3))
        accounts.update(other, other.copy(balance = -1_23), "无关账户核对")
        assertEquals(1, execute().single().posted)
        val posted = db.backupDao().transactions().single()
        assertEquals(id, posted.recurringId)
        assertEquals(due, posted.transactionDate)
        assertEquals(next, recurring.find(id)!!.nextDueDate)
        assertNotNull(recurring.find(id)!!.lastExecutedAt)
        assertEquals(90_00L, accounts.getByIdOnce(1)!!.balance)
        assertEquals(10_00L, accounts.getByIdOnce(2)!!.balance)
        assertEquals(-1_23L, accounts.getByIdOnce(3)!!.balance)
    }
}
