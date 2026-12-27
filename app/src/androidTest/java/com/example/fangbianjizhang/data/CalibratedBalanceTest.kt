package com.example.fangbianjizhang.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.RoomTransactionRunner
import com.example.fangbianjizhang.data.repository.AccountRepositoryImpl
import com.example.fangbianjizhang.data.repository.TransactionRepositoryImpl
import com.example.fangbianjizhang.di.DatabaseModule
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.NetAsset
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import com.example.fangbianjizhang.domain.usecase.transaction.DeleteTransactionUseCase
import com.example.fangbianjizhang.domain.usecase.transaction.InsertTransactionUseCase
import com.example.fangbianjizhang.domain.usecase.transaction.UpdateTransactionUseCase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import com.example.fangbianjizhang.data.repository.RecurringRepositoryImpl
import com.example.fangbianjizhang.domain.usecase.recurring.ExecuteRecurringUseCase
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class CalibratedBalanceTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    // 首次开库标记按库名保存在数据库之外；每个测试实例必须独立。
    private val name = "calibrated-v4-${UUID.randomUUID()}.db"

    @get:Rule val helper = MigrationTestHelper(instrumentation, AppDatabase::class.java)

    @Test fun reopeningKeepsManualBalancesAndOnlyNewEntriesMoveThem() = runBlocking {
        try {
            seedCalibratedV4()
            repeat(2) { opening ->
                withLedger { db ->
                    assertCalibrated(db)
                    val rows = db.backupDao().transactions()
                    assertEquals(listOf(1L, 2L, 3L, 4L), rows.map { it.id })
                    assertEquals(4, db.transactionDao().getAllActiveList().size)
                    assertEquals(0L, rows.first().usedPart)
                    assertEquals(46_00L, rows.first().installmentPart)
                    assertEquals(if (opening == 0) null else "已核对", rows.first().note)
                    if (opening == 0) editOriginalNote(db) else postAndReverse(db)
                }
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private suspend fun <T> withLedger(block: suspend (AppDatabase) -> T): T {
        val db = DatabaseModule.buildDatabase(context, name)
        return try { block(db) } finally { db.close() }
    }

    /** 模拟旧版 v4 落盘、首次开库、关闭重开和撤销后再次开库。 */
    @Test fun calibratedCashSurvivesReopenNotesAndUndo() = runBlocking {
        try {
            helper.createDatabase(name, 4).use { db ->
                db.execSQL("""INSERT INTO accounts
                    (id,name,type,sub_type,balance,used_amount,installment_amount,total_loan,already_paid,
                     icon,sort_order,include_in_total,is_deleted,created_at,updated_at)
                    VALUES (1,'现金','FUND','BANK_CARD',10000,NULL,NULL,NULL,NULL,'',1,1,0,1,1),
                           (2,'零余额','FUND','BANK_CARD',0,NULL,NULL,NULL,NULL,'',2,1,0,1,1),
                           (3,'投资','INVESTMENT','STOCK',-123,NULL,NULL,NULL,NULL,'',3,1,0,1,1),
                           (4,'信用卡','CREDIT','CREDIT_CARD',0,2345,678,NULL,NULL,'',4,1,0,1,1),
                           (5,'房贷','LOAN','MORTGAGE',0,NULL,NULL,30000,12345,'',5,1,0,1,1)""")
                db.execSQL("""INSERT INTO transactions
                    (id,type,amount,account_id,target_account_id,fee,transaction_date,is_deleted,deleted_at,created_at,updated_at)
                    VALUES (1,'EXPENSE',3000,1,NULL,0,30,0,NULL,30,30),
                           (2,'TRANSFER',500,1,4,0,20,0,NULL,20,20),
                           (3,'EXPENSE',899,1,NULL,0,10,1,15,10,15)""")
                db.execSQL("UPDATE accounts SET balance=balance-3000, updated_at=30 WHERE id=1")
                db.execSQL("UPDATE accounts SET balance=123456, updated_at=40 WHERE id=1")
            }
            withLedger { assertCashLedger(it) }
            withLedger { db ->
                assertCashLedger(db)
                val transactions = TransactionRepositoryImpl(db.transactionDao())
                val adjuster = BalanceAdjuster(AccountRepositoryImpl(db))
                val runner = RoomTransactionRunner(db)
                val update = UpdateTransactionUseCase(transactions, adjuster, runner)
                val delete = DeleteTransactionUseCase(transactions, adjuster, runner)
                val insert = InsertTransactionUseCase(transactions, adjuster, runner)
                val expense = checkNotNull(transactions.getByIdOnce(1))
                update(expense.copy(note = "已核对"), expense)
                assertCashLedger(db, expenseNote = "已核对")
                val repayment = checkNotNull(transactions.getByIdOnce(2))
                update(repayment.copy(note = "待核对"), repayment)
                val failure = runCatching { delete(2) }.exceptionOrNull()
                assertTrue(failure is IllegalStateException && failure.message.orEmpty().contains("人工核对"))
                delete(3) // 已软删的旧支出不能再次冲销。
                assertCashLedger(db, "已核对", "待核对")
                insert(Transaction(type = TransactionType.EXPENSE, accountId = 1, amount = 10_00, transactionDate = 50))
                assertCashLedger(db, "已核对", "待核对", posted = true)
                delete(4)
                assertCashLedger(db, "已核对", "待核对", undone = true)
            }
            withLedger { assertCashLedger(it, "已核对", "待核对", undone = true) }
        } finally {
            context.deleteDatabase(name)
        }
    }

    private suspend fun assertCashLedger(
        db: AppDatabase, expenseNote: String? = null, repaymentNote: String? = null,
        posted: Boolean = false, undone: Boolean = false
    ) {
        val accounts = db.backupDao().accounts()
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), accounts.map { it.id })
        val cash = if (posted) 1224_56L else 1234_56L
        assertEquals(cash, accounts[0].balance)
        assertEquals(0L, accounts[1].balance)
        assertEquals(-1_23L, accounts[2].balance)
        assertEquals(23_45L, accounts[3].usedAmount)
        assertEquals(6_78L, accounts[3].installmentAmount)
        assertEquals(300_00L, accounts[4].totalLoan)
        assertEquals(123_45L, accounts[4].alreadyPaid)
        val assets = AccountRepositoryImpl(db).getNetAsset().first()
        assertEquals(NetAsset(cash, -1_23, 30_23, 176_55), assets)
        assertEquals(if (posted) 1016_55L else 1026_55L, assets.net)
        val snapshot = db.netAssetSnapshotDao().observeAll().first().single()
        assertEquals(assets.net, snapshot.net)
        assertEquals(cash, snapshot.fundTotal)
        assertEquals(-1_23L, snapshot.investmentTotal)
        assertEquals(30_23L, snapshot.creditUsedTotal)
        assertEquals(176_55L, snapshot.loanRemainingTotal)
        if (posted) assertEquals("POST", snapshot.source)

        val rows = db.backupDao().transactions()
        assertEquals(if (posted || undone) listOf(1L, 2L, 3L, 4L) else listOf(1L, 2L, 3L), rows.map { it.id })
        assertEquals("EXPENSE", rows[0].type)
        assertEquals(30_00L, rows[0].amount)
        assertEquals(1L, rows[0].accountId)
        assertEquals(expenseNote, rows[0].note)
        assertEquals("TRANSFER", rows[1].type)
        assertEquals(5_00L, rows[1].amount)
        assertEquals(1L, rows[1].accountId)
        assertEquals(4L, rows[1].targetAccountId)
        assertEquals(null, rows[1].usedPart)
        assertEquals(null, rows[1].installmentPart)
        assertEquals(repaymentNote, rows[1].note)
        assertTrue(rows[2].isDeleted)
        assertEquals(15L, rows[2].deletedAt)
        assertEquals(8_99L, rows[2].amount)
        if (posted || undone) {
            assertEquals(10_00L, rows[3].amount)
            assertEquals(undone, rows[3].isDeleted)
        }
        val active = db.transactionDao().getAllActiveList()
        assertEquals(if (posted) listOf(1L, 2L, 4L) else listOf(1L, 2L), active.map { it.id }.sorted())
        assertEquals(if (posted) 40_00L else 30_00L, active.filter { it.type == "EXPENSE" }.sumOf { it.amount })
    }

    @Test fun preUpgradeDebitsAreNotReplayedButFuturePaymentsStillRun() = runBlocking {
        val now = System.currentTimeMillis()
        val old = now - 180L * 86400000
        val future = now + 90L * 86400000
        try {
            helper.createDatabase(name, 4).use { db ->
                db.execSQL("""INSERT INTO accounts
                    (id,name,type,sub_type,balance,icon,sort_order,include_in_total,is_deleted,created_at,updated_at)
                    VALUES (1,'现金','FUND','BANK_CARD',12345,'',1,1,0,1,1),
                           (2,'投资','INVESTMENT','STOCK',8000,'',2,1,0,1,1)""")
                db.execSQL("""INSERT INTO recurring_templates
                    (id,name,amount,frequency,interval_days,source_account_id,target_account_id,
                    next_due_date,is_enabled,is_deleted,created_at,updated_at)
                    VALUES (1,'历史已校准',500,'CUSTOM_DAYS',7,1,2,$old,1,0,1,1),
                           (2,'主动暂停',500,'CUSTOM_DAYS',7,1,2,$old,0,0,1,1),
                           (3,'未来排期',500,'CUSTOM_DAYS',7,1,2,$future,1,0,1,1)""")
            }
            val next = withLedger { db ->
                val repo = RecurringRepositoryImpl(db.recurringDao())
                val accounts = AccountRepositoryImpl(db)
                val runner = RoomTransactionRunner(db)
                val insert = InsertTransactionUseCase(TransactionRepositoryImpl(db.transactionDao()), BalanceAdjuster(accounts), runner)
                val execute = ExecuteRecurringUseCase(repo, accounts, insert, runner)
                assertTrue(execute(now).isEmpty())
                assertEquals(12345L, accounts.getByIdOnce(1)!!.balance)
                assertEquals(8000L, accounts.getByIdOnce(2)!!.balance)
                assertTrue(db.backupDao().transactions().isEmpty())
                assertEquals(old, repo.find(2)!!.nextDueDate)
                assertEquals(future, repo.find(3)!!.nextDueDate)
                repo.find(1)!!.nextDueDate.also { assertTrue(it > now) }
            }
            withLedger { db ->
                val repo = RecurringRepositoryImpl(db.recurringDao())
                val accounts = AccountRepositoryImpl(db)
                val runner = RoomTransactionRunner(db)
                val insert = InsertTransactionUseCase(TransactionRepositoryImpl(db.transactionDao()), BalanceAdjuster(accounts), runner)
                val execute = ExecuteRecurringUseCase(repo, accounts, insert, runner)
                assertEquals(next, repo.find(1)!!.nextDueDate)
                assertEquals(1, execute(next).single().posted)
                assertEquals(11845L, accounts.getByIdOnce(1)!!.balance)
                assertEquals(8500L, accounts.getByIdOnce(2)!!.balance)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    /** 用 v4 的落盘结构先写历史流水，再模拟用户按实际账单校准各项金额。单位均为分。 */
    private fun seedCalibratedV4() {
        helper.createDatabase(name, 4).use { db ->
            db.execSQL("""INSERT INTO accounts
                (id,name,type,sub_type,balance,total_loan,icon,sort_order,include_in_total,is_deleted,created_at,updated_at)
                VALUES (1,'现金','FUND','BANK_CARD',0,NULL,'',1,1,0,1,1),
                       (2,'投资','INVESTMENT','STOCK',0,NULL,'',2,1,0,1,1),
                       (3,'信用卡','CREDIT','CREDIT_CARD',0,NULL,'',3,1,0,1,1),
                       (4,'房贷','LOAN','MORTGAGE',0,30000,'',4,1,0,1,1)""")
            db.execSQL("""INSERT INTO transactions
                (id,type,amount,account_id,target_account_id,fee,used_part,installment_part,
                 transaction_date,is_deleted,created_at,updated_at)
                VALUES (1,'TRANSFER',4600,1,3,2,0,4600,10,0,10,10),
                       (2,'EXPENSE',9900,3,NULL,0,NULL,NULL,20,0,20,20),
                       (3,'INCOME',7200,2,NULL,0,NULL,NULL,30,0,30,30),
                       (4,'TRANSFER',5500,1,4,0,NULL,NULL,40,0,40,40)""")
            db.execSQL("UPDATE accounts SET balance=12345, updated_at=50 WHERE id=1")
            db.execSQL("UPDATE accounts SET balance=23456, updated_at=50 WHERE id=2")
            db.execSQL("UPDATE accounts SET used_amount=2345, installment_amount=678, updated_at=50 WHERE id=3")
            db.execSQL("UPDATE accounts SET already_paid=12345, updated_at=50 WHERE id=4")
        }
    }

    private suspend fun assertCalibrated(db: AppDatabase) {
        val rows = db.backupDao().accounts()
        assertEquals(listOf(1L, 2L, 3L, 4L), rows.map { it.id })
        assertEquals(123_45L, rows[0].balance)
        assertEquals(234_56L, rows[1].balance)
        assertEquals(23_45L, rows[2].usedAmount)
        assertEquals(6_78L, rows[2].installmentAmount)
        assertEquals(300_00L, rows[3].totalLoan)
        assertEquals(123_45L, rows[3].alreadyPaid)
        val assets = AccountRepositoryImpl(db).getNetAsset().first()
        assertEquals(NetAsset(123_45, 234_56, 30_23, 176_55), assets)
        assertEquals(151_23L, assets.net)
    }

    private suspend fun editOriginalNote(db: AppDatabase) {
        val transactions = TransactionRepositoryImpl(db.transactionDao())
        val adjuster = BalanceAdjuster(AccountRepositoryImpl(db))
        val update = UpdateTransactionUseCase(transactions, adjuster, RoomTransactionRunner(db))
        val original = checkNotNull(transactions.getByIdOnce(1))
        val edited = original.copy(note = "已核对")
        update(edited, original)
        assertEquals(edited, transactions.getByIdOnce(1))
        assertEquals(4, db.backupDao().transactions().size)
        assertCalibrated(db)
    }

    private suspend fun postAndReverse(db: AppDatabase) {
        val transactions = TransactionRepositoryImpl(db.transactionDao())
        val accounts = AccountRepositoryImpl(db)
        val adjuster = BalanceAdjuster(accounts)
        val runner = RoomTransactionRunner(db)
        val insert = InsertTransactionUseCase(transactions, adjuster, runner)
        val delete = DeleteTransactionUseCase(transactions, adjuster, runner)
        val history = db.backupDao().transactions()
        insert(Transaction(type = TransactionType.EXPENSE, accountId = 1, amount = 10_01, transactionDate = 60))
        insert(Transaction(type = TransactionType.INCOME, accountId = 2, amount = 2_02, transactionDate = 70))
        assertEquals(113_44L, accounts.getByIdOnce(1)!!.balance)
        assertEquals(236_58L, accounts.getByIdOnce(2)!!.balance)
        assertEquals(143_24L, accounts.getNetAsset().first().net)

        // 还款必须先用本次校准的账单，余下 55 分才冲抵分期。
        insert(Transaction(type = TransactionType.TRANSFER, accountId = 1, targetAccountId = 3,
            amount = 24_00, transactionDate = 80))
        insert(Transaction(type = TransactionType.TRANSFER, accountId = 1, targetAccountId = 4,
            amount = 3_05, transactionDate = 90))
        assertEquals(86_39L, accounts.getByIdOnce(1)!!.balance)
        assertEquals(0L, accounts.getByIdOnce(3)!!.usedAmount)
        assertEquals(6_23L, accounts.getByIdOnce(3)!!.installmentAmount)
        assertEquals(126_50L, accounts.getByIdOnce(4)!!.alreadyPaid)
        assertEquals(143_24L, accounts.getNetAsset().first().net)

        val added = db.backupDao().transactions().drop(history.size)
        assertEquals(4, added.size)
        added.asReversed().forEach { delete(it.id) }
        assertEquals(history, db.backupDao().transactions().filterNot { it.isDeleted })
        assertCalibrated(db)
    }
}
