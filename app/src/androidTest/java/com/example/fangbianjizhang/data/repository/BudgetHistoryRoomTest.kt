package com.example.fangbianjizhang.data.repository

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.RoomTransactionRunner
import com.example.fangbianjizhang.data.local.db.entity.BudgetEntity
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.model.EffectiveBudget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.YearMonth

@RunWith(AndroidJUnit4::class)
class BudgetHistoryRoomTest {
    private val store = object : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    }
    private val prefs = PreferencesManager(store)
    private lateinit var db: AppDatabase
    private val dao get() = db.budgetDao()

    @Before fun setup() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    }

    @After fun close() = db.close()

    private fun repository(): BudgetRepositoryImpl {
        val runner = RoomTransactionRunner(db)
        return BudgetRepositoryImpl(dao, BudgetHistoryMigration(prefs, dao, runner), runner)
    }

    @Test fun legacyDisabledIsMigratedOnceAndNeverReappliedAfterChoosingInherit() = runBlocking {
        val current = YearMonth.now()
        val previous = current.minusMonths(1)
        dao.insert(BudgetEntity(amount = 500_00, yearMonth = previous.toString(), createdAt = 1, updatedAt = 1))
        prefs.setBudgetMode(BudgetMode.NONE)
        val repo = repository()
        val readers = List(3) { async(Dispatchers.IO) { repo.observeHistory().first() } }.awaitAll()
        assertTrue(readers.all { it.at(previous).total == 500_00L && it.at(current).mode == BudgetMode.NONE })
        val stop = dao.getAllList().single { it.yearMonth == current.toString() }
        assertNull(stop.categoryId)
        assertEquals(0L, stop.amount)
        assertTrue(prefs.budgetHistoryInitialized.first())

        // 模拟在数据库提交后、兼容偏好同步前重启：旧 NONE 不得再次覆盖用户的选择。
        repo.save(current, null)
        assertEquals(500_00L, repository().observeHistory().first().at(current).total)
        assertEquals(1, dao.getAllList().size)
    }

    @Test fun replacingModeAndFailingPartWayKeepsTheOldBudget() = runBlocking {
        val month = YearMonth.of(2026, 1)
        val repo = repository()
        val original = EffectiveBudget(BudgetMode.TOTAL, 1000_00)
        repo.save(month, original)
        val bad = EffectiveBudget(BudgetMode.PER_CATEGORY, 500_00, linkedMapOf(1L to 500_00L, 2L to 0L))
        val failure = runCatching { repo.save(month, bad) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
        assertEquals(original, repo.observeHistory().first().at(month))
        assertEquals(1, dao.getAllList().size)

        repo.save(month.plusMonths(1), EffectiveBudget(BudgetMode.PER_CATEGORY, 500_00, mapOf(1L to 500_00L)))
        repo.save(month.plusMonths(2), EffectiveBudget())
        repo.save(month.plusMonths(3), EffectiveBudget(BudgetMode.TOTAL, 800_00))
        assertEquals(1500_00L + 9 * 800_00L, repo.getEffectiveYearlyBudget(2026).first())
    }

    @Test fun annualOverrideRoundTripsAndCanBeClearedWithoutChangingTheMonth() = runBlocking {
        val repo = repository()
        val month = YearMonth.of(2026, 2)
        val monthly = EffectiveBudget(BudgetMode.TOTAL, 300_00)
        val annual = EffectiveBudget(BudgetMode.TOTAL, 2500_01)
        repo.saveSettings(month, monthly, annual)
        val snapshot = LedgerSnapshot(emptyList(), emptyList(), emptyList(), dao.getAllList(), emptyList(), prefs.snapshot())
        val restored = BackupJson.decode(BackupJson.encode(snapshot))
        restored.validate()
        val history = restored.budgets.toHistory()
        assertEquals(annual, history.annual(2026))
        assertEquals(monthly, history.at(month))
        assertEquals(EffectiveBudget(), history.at(month.minusMonths(1)))
        repo.saveSettings(month, monthly, EffectiveBudget())
        assertEquals(11 * monthly.total, repo.observeHistory().first().yearly(2026))
        assertEquals(month.toString(), dao.getAllList().single().yearMonth)
    }
}
