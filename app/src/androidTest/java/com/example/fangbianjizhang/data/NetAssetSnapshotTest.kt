package com.example.fangbianjizhang.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.NetAssetRecorder
import com.example.fangbianjizhang.data.local.db.RoomTransactionRunner
import com.example.fangbianjizhang.data.local.db.entity.AccountEntity
import com.example.fangbianjizhang.data.repository.AccountRepositoryImpl
import com.example.fangbianjizhang.data.repository.TransactionRepositoryImpl
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountSubType
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.NetAsset
import com.example.fangbianjizhang.domain.repository.SnapshotSource
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import com.example.fangbianjizhang.domain.usecase.transaction.DeleteTransactionUseCase
import com.example.fangbianjizhang.domain.usecase.transaction.InsertTransactionUseCase
import com.example.fangbianjizhang.domain.usecase.transaction.UpdateTransactionUseCase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class NetAssetSnapshotTest {
    private val db = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java
    ).build()
    private val accounts = AccountRepositoryImpl(db)
    private val transactions = TransactionRepositoryImpl(db.transactionDao())
    private val adjuster = BalanceAdjuster(accounts)
    private val runner = RoomTransactionRunner(db)
    private val insert = InsertTransactionUseCase(transactions, adjuster, runner)
    private val update = UpdateTransactionUseCase(transactions, adjuster, runner)
    private val delete = DeleteTransactionUseCase(transactions, adjuster, runner)
    private val cash = Account(1, "现金", AccountType.FUND, AccountSubType.BANK_CARD, balance = 1234_56, icon = "")
    private val expense = Transaction(type = TransactionType.EXPENSE, accountId = 1, amount = 10_00, transactionDate = 1)
    private suspend fun history() = db.netAssetSnapshotDao().observeAll().first()

    @After fun close() = db.close()

    @Test fun localDaysAndGapsFollowTheActualSamplesEvenAcrossZonesAndClockRollback() = runBlocking {
        val fund = AccountEntity(id = 1, name = "现金", type = "FUND", subType = "BANK_CARD", balance = 1234_56,
            icon = "", createdAt = 1, updatedAt = 1)
        db.backupDao().insertAccounts(listOf(fund, fund.copy(id = 2, balance = 0), fund.copy(id = 3, balance = 0),
            fund.copy(id = 4, balance = 0), fund.copy(id = 5, type = "INVESTMENT", balance = -1_23),
            fund.copy(id = 6, type = "CREDIT", usedAmount = 23_45, installmentAmount = 6_78, includeInTotal = false),
            fund.copy(id = 7, type = "LOAN", totalLoan = 300_00, alreadyPaid = 123_45, includeInTotal = false),
            fund.copy(id = 8, includeInTotal = false), fund.copy(id = 9, type = "INVESTMENT", includeInTotal = false),
            fund.copy(id = 10, type = "CREDIT", usedAmount = 90_00, isDeleted = true),
            fund.copy(id = 11, type = "LOAN"), fund.copy(id = 12, type = "CREDIT")))
        val original = db.backupDao().accounts()
        assertTrue(history().isEmpty())
        suspend fun sample(at: String, zone: String) = NetAssetRecorder.capture(db, SnapshotSource.OPEN,
            Clock.fixed(Instant.parse(at), ZoneId.of(zone)))
        sample("2024-02-29T23:00:00Z", "UTC")
        assertEquals(NetAsset(1234_56, -1_23, 30_23, 176_55), accounts.getNetAsset().first())
        val leap = history().single()
        assertEquals(1026_55L, leap.net)
        assertEquals(original, db.backupDao().accounts())
        assertTrue(db.backupDao().transactions().isEmpty())
        sample("2024-02-29T23:30:00Z", "Asia/Shanghai")
        db.accountDao().updateBalance(1, -10_00, 2)
        sample("2024-03-01T00:10:00Z", "Asia/Shanghai")
        val march = history().last()
        assertEquals(1016_55L, march.net)
        assertEquals(480, march.offsetMinutes)
        db.accountDao().updateBalance(1, 10_00, 3)
        sample("2024-03-01T00:05:00Z", "UTC")
        assertEquals(listOf(leap, march), history())
        sample("2024-03-10T10:30:00Z", "America/Los_Angeles")
        val rows = history()
        assertEquals(listOf("2024-02-29", "2024-03-01", "2024-03-10"), rows.map { it.localDate })
        assertEquals(listOf(leap, march), rows.take(2))
        assertEquals(-420, rows.last().offsetMinutes)
        assertEquals(1026_55L, rows.last().net)
    }

    @Test fun samplesOnlyCommittedBalanceChangesAndIgnoresBackdatedNotesAndRollbacks() = runBlocking {
        accounts.insert(cash)
        val initial = history().single()
        assertEquals("ACCOUNT_CREATED", initial.source)
        val rejected = runCatching {
            runner {
                insert(expense)
                assertEquals(initial, db.backupDao().netAssetSnapshots().single())
                error("模拟最外层提交失败")
            }
        }.exceptionOrNull()
        assertEquals("模拟最外层提交失败", rejected?.message)
        assertEquals(initial, history().single())
        assertTrue(db.backupDao().transactions().isEmpty())
        assertEquals(1234_56L, accounts.getByIdOnce(1)!!.balance)
        val start = System.currentTimeMillis()
        val posted = checkNotNull(transactions.getByIdOnce(insert(expense)))
        val point = history().single()
        assertTrue(point.capturedAt >= start)
        assertEquals(1224_56L, point.net)
        assertEquals("POST", point.source)
        update(posted.copy(note = "只改备注"), posted)
        assertEquals(point, history().single())
        update(posted.copy(amount = 11_01))
        assertEquals("EDIT", history().single().source)
        assertEquals(1223_55L, history().single().net)
        delete(posted.id)
        val undone = history().single()
        assertEquals("UNDO", undone.source)
        assertEquals(1234_56L, undone.net)
        delete(posted.id)
        assertEquals(undone, history().single())
        accounts.softDelete(1)
        assertEquals(0L, history().single().net)
        assertEquals("ACCOUNT_DELETED", history().single().source)
    }

    @Test fun snapshotFailureCannotTurnACommittedPostIntoAnErrorOrRepeatIt() = runBlocking {
        val sql = db.openHelper.writableDatabase
        sql.execSQL("""CREATE TRIGGER fail_sample BEFORE INSERT ON net_asset_snapshots
            BEGIN SELECT RAISE(ABORT,'record failure'); END""")
        NetAssetRecorder.onOpen(sql)
        accounts.insert(cash)
        val id = insert(expense)
        assertTrue(history().isEmpty())
        assertEquals(id, db.backupDao().transactions().single().id)
        assertEquals(1224_56L, accounts.getByIdOnce(1)!!.balance)
        sql.execSQL("DROP TRIGGER fail_sample")
        delete(id)
        assertTrue(db.backupDao().transactions().single().isDeleted)
        assertEquals(1234_56L, accounts.getByIdOnce(1)!!.balance)
        assertEquals(1234_56L, history().single().net)
    }

    @Test fun overflowCannotPersistRoundedOrWrappedCents() = runBlocking {
        accounts.insert(cash.copy(balance = Long.MAX_VALUE))
        val first = history().single()
        accounts.insert(cash.copy(id = 2, type = AccountType.INVESTMENT, subType = AccountSubType.STOCK, balance = 1))
        assertEquals(first, history().single())
        assertEquals(1L, accounts.getByIdOnce(2)!!.balance)
        accounts.softDelete(2)
        val whole = history().single()
        accounts.insert(cash.copy(id = 3, type = AccountType.CREDIT, subType = AccountSubType.CREDIT_CARD,
            balance = 0, usedAmount = Long.MAX_VALUE, installmentAmount = 1))
        assertEquals(whole, history().single())
        assertEquals(1L, accounts.getByIdOnce(3)!!.installmentAmount)
    }
}
