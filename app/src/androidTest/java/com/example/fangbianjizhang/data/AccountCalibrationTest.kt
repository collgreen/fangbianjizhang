package com.example.fangbianjizhang.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.repository.AccountRepositoryImpl
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountSubType
import com.example.fangbianjizhang.domain.model.AccountType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountCalibrationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val repo = AccountRepositoryImpl(db)
    private val cash = Account(name = "现金", type = AccountType.FUND, subType = AccountSubType.BANK_CARD,
        balance = 123456, icon = "", createdAt = 1)

    @After fun close() = db.close()

    private suspend fun insert(account: Account) = checkNotNull(repo.getByIdOnce(repo.insert(account)))

    @Test fun recordsOnlyManualChangesAndRejectsStaleAndDeletedAccounts() = runBlocking {
        val original = insert(cash)
        val edited = original.copy(name = "钱包", balance = -101)
        repo.update(original, edited, "  核对现金  ")
        assertEquals(edited, repo.getByIdOnce(original.id))
        val log = repo.calibrations(original.id).first().single()
        assertEquals("balance", log.field)
        assertEquals(123456L, log.before)
        assertEquals(-101L, log.after)
        assertEquals("核对现金", log.reason)
        assertTrue(log.changedAt > 0)
        repo.updateBalance(original.id, -1000)
        assertTrue(runCatching { repo.update(edited, edited.copy(name = "旧页面")) }.isFailure)
        assertTrue(runCatching { repo.update(edited, edited.copy(balance = 0)) }.isFailure)
        val latest = edited.copy(balance = -1101)
        assertEquals(latest, repo.getByIdOnce(original.id))
        repo.softDelete(original.id)
        assertTrue(runCatching { repo.update(latest, latest.copy(balance = 0)) }.isFailure)
        assertEquals(listOf(log), repo.calibrations(original.id).first())
        val archived = repo.allCalibrations().first().single()
        assertTrue(archived.deleted)
        assertEquals("钱包", archived.name)
        assertEquals(log, archived.entry)
        assertTrue(db.backupDao().transactions().isEmpty())
    }

    @Test fun nullIsNotZeroAndCreditSplitSurvivesEqualDebt() = runBlocking {
        val original = insert(cash.copy(type = AccountType.CREDIT, subType = AccountSubType.CREDIT_CARD,
            balance = 0, usedAmount = null, installmentAmount = 1234))
        val named = original.copy(name = "主卡")
        repo.update(original, named)
        repo.update(named, named, "无金额变化")
        assertEquals(named, repo.getByIdOnce(original.id))
        assertTrue(repo.calibrations(original.id).first().isEmpty())
        val explicit = named.copy(usedAmount = 0)
        repo.update(named, explicit)
        val split = explicit.copy(usedAmount = 1234, installmentAmount = 0)
        repo.update(explicit, split, "转入已用")
        val rows = db.backupDao().calibrations()
        assertEquals(listOf("used_amount", "used_amount", "installment_amount"), rows.map { it.field })
        assertEquals(listOf(null, 0L, 1234L), rows.map { it.before })
        assertEquals(listOf(0L, 1234L, 0L), rows.map { it.after })
        assertEquals(rows[1].changedAt, rows[2].changedAt)
        assertEquals(rows.last().id, db.transactionDao().calibrationId(1000, original.id))
        assertEquals(split, repo.getByIdOnce(original.id))
    }

    @Test fun auditFailureRollsBackEveryFieldAndEarlierLogRows() = runBlocking {
        val original = insert(cash.copy(type = AccountType.LOAN, subType = AccountSubType.MORTGAGE,
            balance = 0, totalLoan = 30000, alreadyPaid = 5000))
        val edited = original.copy(totalLoan = 25000, alreadyPaid = 7000, name = "房贷")
        db.openHelper.writableDatabase.execSQL("""CREATE TRIGGER reject_second_change BEFORE INSERT ON calibrations
            WHEN NEW.field = 'already_paid' BEGIN SELECT RAISE(ABORT, 'fail second row'); END""")
        assertTrue(runCatching { repo.update(original, edited) }.isFailure)
        assertEquals(original, repo.getByIdOnce(original.id))
        assertTrue(db.backupDao().calibrations().isEmpty())
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER reject_second_change")
        repo.update(original, edited)
        assertEquals(18000L, repo.getNetAsset().first().loanRemainingTotal)
        assertEquals(listOf("total_loan", "already_paid"), db.backupDao().calibrations().map { it.field })
        assertTrue(db.backupDao().transactions().isEmpty())
    }
}
