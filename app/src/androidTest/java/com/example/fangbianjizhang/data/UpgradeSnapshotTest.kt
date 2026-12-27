package com.example.fangbianjizhang.data

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.UpgradeSnapshot
import com.example.fangbianjizhang.di.DatabaseModule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class UpgradeSnapshotTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val base = instrumentation.targetContext
    private val work = Files.createTempDirectory(base.cacheDir.toPath(), "upgrade-test").toFile()
    private val context = object : ContextWrapper(base) {
        override fun getNoBackupFilesDir() = work
        override fun getFilesDir() = work
    }
    private val name = "upgrade-${UUID.randomUUID()}.db"
    private val source = context.getDatabasePath(name)
    private val snapshot = File(work, "upgrade-v220/$name")
    private val guard = context.getSharedPreferences("schedule_baseline_v220", Context.MODE_PRIVATE)
    @get:Rule val helper = MigrationTestHelper(instrumentation, AppDatabase::class.java)

    @After fun cleanup() {
        context.deleteDatabase(name)
        guard.edit().remove(name).commit()
        work.deleteRecursively()
    }

    private inline fun withDatabase(block: (AppDatabase) -> Unit) {
        val db = DatabaseModule.buildDatabase(context, name)
        try { block(db) } finally { db.close() }
    }

    private fun seed(version: Int) {
        helper.createDatabase(name, version).use { db ->
            db.execSQL("""INSERT INTO accounts
                (id,name,type,sub_type,balance,icon,sort_order,include_in_total,is_deleted,created_at,updated_at)
                VALUES (1,'现金','FUND','BANK_CARD',123456,'',0,1,0,1,1)""")
            db.execSQL("""INSERT INTO recurring_templates
                (id,name,amount,frequency,interval_days,source_account_id,target_account_id,
                next_due_date,is_enabled,is_deleted,created_at,updated_at)
                VALUES (1,'历史排期',500,'CUSTOM_DAYS',7,1,1,1000,1,0,1,1)""")
        }
    }

    @Test fun v1ToV4() = verifyOriginal(1)
    @Test fun v2ToV4() = verifyOriginal(2)
    @Test fun v3ToV4() = verifyOriginal(3)
    @Test fun v4ToV4() = verifyOriginal(4)

    private fun verifyOriginal(version: Int) = runBlocking {
        seed(version)
        val before = source.readBytes()
        withDatabase { db ->
            assertArrayEquals(before, source.readBytes())
            assertArrayEquals(before, File(snapshot, "ledger.db").readBytes())
            assertTrue(db.backupDao().templates().single().nextDueDate > 1000L)
            db.openHelper.writableDatabase.execSQL("UPDATE accounts SET balance=122456")
        }
        val captured = UpgradeSnapshot.capturedAt(context, name)
        repeat(2) {
            UpgradeSnapshot.ensure(context, name)
            UpgradeSnapshot.read(context, name) { db ->
                assertEquals(123456L, db.backupDao().accounts().single().balance)
                assertEquals(1000L, db.backupDao().templates().single().nextDueDate)
                assertTrue(db.backupDao().categories().isEmpty())
                db.openHelper.writableDatabase.execSQL("UPDATE accounts SET balance=0")
            }
            assertEquals(captured, UpgradeSnapshot.capturedAt(context, name))
            assertArrayEquals(before, File(snapshot, "ledger.db").readBytes())
        }
        withDatabase { db ->
            assertEquals(122456L, db.backupDao().accounts().single().balance)
        }
    }

    @Test fun committedWalAndPreferencesArePartOfTheSnapshot() = runBlocking {
        seed(4)
        val job = SupervisorJob()
        val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
            File(work, "datastore/settings.preferences_pb")
        }
        try {
            val prefs = PreferencesManager(store)
            prefs.setCurrency("USD")
            SQLiteDatabase.openDatabase(source.path, null, SQLiteDatabase.OPEN_READWRITE or
                SQLiteDatabase.ENABLE_WRITE_AHEAD_LOGGING).use { db ->
                db.execSQL("UPDATE accounts SET balance=77777")
                val wal = File(source.path + "-wal")
                assertTrue(wal.length() > 32)
                UpgradeSnapshot.ensure(context, name)
                assertArrayEquals(wal.readBytes(), File(snapshot, "ledger.db-wal").readBytes())
                db.execSQL("UPDATE accounts SET balance=88888")
            }
            prefs.setCurrency("CNY")
            assertEquals("USD", UpgradeSnapshot.preferences(context, name)?.currencySymbol)
            UpgradeSnapshot.read(context, name) { db ->
                assertEquals(77777L, db.backupDao().accounts().single().balance)
            }
            File(snapshot, "ledger.db-wal").delete()
            assertTrue(runCatching { UpgradeSnapshot.read(context, name) { } }.isFailure)
        } finally { job.cancelAndJoin() }
    }

    @Test fun corruptSourceDoesNotGetRecreatedAndRetryWorks() {
        source.parentFile!!.mkdirs()
        val bytes = ByteArray(4096) { 42 }
        source.writeBytes(bytes)
        assertTrue(runCatching { DatabaseModule.buildDatabase(context, name).close() }.isFailure)
        assertArrayEquals(bytes, source.readBytes())
        assertFalse(snapshot.exists())
        assertFalse(guard.contains(name))
        context.deleteDatabase(name)
        seed(4)
        UpgradeSnapshot.ensure(context, name)
        assertTrue(UpgradeSnapshot.exists(context, name))
    }

    @Test fun lostCurrentDatabaseCannotSilentlyBecomeAnEmptyLedger() {
        seed(4)
        UpgradeSnapshot.ensure(context, name)
        val original = File(snapshot, "ledger.db").readBytes()
        assertTrue(context.deleteDatabase(name))
        assertTrue(runCatching { withDatabase { it.openHelper.writableDatabase } }.isFailure)
        assertFalse(source.exists())
        assertArrayEquals(original, File(snapshot, "ledger.db").readBytes())
    }

    @Test fun newInstallIsNotCapturedOnReopen() {
        repeat(2) {
            withDatabase { it.openHelper.writableDatabase }
            assertFalse(UpgradeSnapshot.exists(context, name))
        }
    }

    @Test fun alreadyGuardedDatabaseIsNotPresentedAsOriginal() {
        seed(4)
        assertTrue(guard.edit().putLong(name, 12345L).commit())
        UpgradeSnapshot.ensure(context, name)
        assertEquals(12345L, UpgradeSnapshot.cutoff(context, name))
        assertFalse(UpgradeSnapshot.exists(context, name))
    }
}
