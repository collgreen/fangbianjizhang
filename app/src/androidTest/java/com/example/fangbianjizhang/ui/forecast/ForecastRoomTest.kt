package com.example.fangbianjizhang.ui.forecast

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.mapper.toEntity
import com.example.fangbianjizhang.data.repository.RecurringRepositoryImpl
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountSubType
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Frequency
import com.example.fangbianjizhang.domain.model.RecurringTemplate
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ForecastRoomTest {
    @Test fun readOnlyForecastRekeysAfterReplacementEvenWithIdenticalAccounts() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java
        ).build()
        try {
            val dao = db.backupDao()
            val recurring = RecurringRepositoryImpl(db.recurringDao())
            val accounts = listOf(
                Account(1, "现金", AccountType.FUND, AccountSubType.BANK_CARD, balance = 123456, icon = ""),
                Account(2, "贷款", AccountType.LOAN, AccountSubType.MORTGAGE, totalLoan = 30000, alreadyPaid = 12345, icon = "")
            ).map { it.toEntity(1L) }
            dao.insertAccounts(accounts)
            val today = LocalDate.now()
            recurring.insert(RecurringTemplate(1, "月供", 1001, Frequency.MONTHLY, dayOfMonth = today.dayOfMonth,
                sourceAccountId = 1, targetAccountId = 2, nextDueDate = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()))
            val templates = dao.templates()
            val vm = ForecastViewModel(db, recurring)
            var first: ForecastSession? = null
            withTimeout(15000) {
                vm.sessions.take(2).collect { session ->
                    val forecast = requireNotNull(session.data)
                    assertEquals(Forecast.Result(1001, 122455, 1), forecast.calc(emptyMap(), 0))
                    assertEquals(accounts, dao.accounts())
                    assertEquals(templates, dao.templates())
                    assertTrue(dao.transactions().isEmpty())
                    assertTrue(dao.netAssetSnapshots().isEmpty())
                    if (first == null) {
                        first = session
                        db.withTransaction {
                            dao.clearAccounts()
                            dao.insertAccounts(accounts)
                        }
                    } else {
                        assertEquals(first?.data, forecast)
                        assertNotSame(first, session)
                    }
                }
            }
        } finally {
            db.close()
        }
    }
}
