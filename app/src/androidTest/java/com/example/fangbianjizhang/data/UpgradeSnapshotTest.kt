package com.example.fangbianjizhang.data

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import com.example.fangbianjizhang.data.local.db.UpgradeNotice
import org.json.JSONObject
import java.security.MessageDigest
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
    private val snapshot = File(work, "upgrade-v240/$name")
    private val guard = context.getSharedPreferences("schedule_baseline_v220", Context.MODE_PRIVATE)
    private val v230Guard = context.getSharedPreferences("schedule_baseline_v230", Context.MODE_PRIVATE)
    private val newGuard = context.getSharedPreferences("schedule_baseline_v240", Context.MODE_PRIVATE)
    @get:Rule val helper = MigrationTestHelper(instrumentation, AppDatabase::class.java)

    @After fun cleanup() {
        context.deleteDatabase(name)
        guard.edit().remove(name).commit()
        v230Guard.edit().remove(name).commit()
        newGuard.edit().remove(name).commit()
        work.deleteRecursively()
    }

    private inline fun withDatabase(block: (AppDatabase) -> Unit) {
        val db = DatabaseModule.buildDatabase(context, name)
        try { block(db) } finally { db.close() }
    }

    private fun seed(version: Int, boundaryCases: Boolean = false) {
        helper.createDatabase(name, version).use { db ->
            db.execSQL("""INSERT INTO accounts
                (id,name,type,sub_type,balance,icon,sort_order,include_in_total,is_deleted,created_at,updated_at)
                VALUES (1,'现金','FUND','BANK_CARD',123456,'',0,1,0,1,1)""")
            db.execSQL("""INSERT INTO recurring_templates
                (id,name,amount,frequency,interval_days,source_account_id,target_account_id,
                next_due_date,is_enabled,is_deleted,created_at,updated_at)
                VALUES (1,'历史排期',500,'CUSTOM_DAYS',7,1,1,1000,1,0,1,1)""")
            if (boundaryCases) {
                db.execSQL("""INSERT INTO accounts
                    (id,name,type,sub_type,balance,icon,sort_order,include_in_total,is_deleted,created_at,updated_at)
                    VALUES (2,'投资','INVESTMENT','STOCK',0,'',1,1,0,1,1)""")
                db.execSQL("UPDATE recurring_templates SET target_account_id=2")
                db.execSQL("""INSERT INTO recurring_templates
                    (id,name,amount,frequency,interval_days,source_account_id,target_account_id,
                    next_due_date,is_enabled,is_deleted,created_at,updated_at)
                    VALUES (2,'恰好到期',500,'CUSTOM_DAYS',7,1,2,$oldCutoff,1,0,1,1),
                           (3,'升级后漏记',500,'CUSTOM_DAYS',7,1,2,${oldCutoff + 1},1,0,1,1)""")
            }
        }
    }

    @Test fun v1ToV6() = verifyOriginal(1)
    @Test fun v2ToV6() = verifyOriginal(2)
    @Test fun v3ToV6() = verifyOriginal(3)
    @Test fun v4ToV6() = verifyOriginal(4)

    @Test fun v5ToV6() = verifyOriginal(5)

    private fun verifyOriginal(version: Int) = runBlocking {
        seed(version)
        val before = source.readBytes()
        withDatabase { db ->
            assertArrayEquals(before, source.readBytes())
            assertArrayEquals(before, File(snapshot, "ledger.db").readBytes())
            assertEquals(6, db.openHelper.writableDatabase.version)
            assertTrue(db.backupDao().calibrations().isEmpty())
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
        assertFalse(newGuard.contains(name))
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

    @Test fun alreadyGuardedDatabaseGetsItsOwnNewSnapshot() {
        seed(4)
        assertTrue(guard.edit().putLong(name, 12345L).commit())
        UpgradeSnapshot.ensure(context, name)
        assertEquals(12345L, UpgradeSnapshot.cutoff(context, name))
        assertTrue(UpgradeSnapshot.exists(context, name))
    }

    private val v220 = File(work, "upgrade-v220/$name")
    private val oldCutoff = 12345L

    private fun previousManifest(database: ByteArray? = null, directory: File = v220): File {
        assertTrue(directory.mkdirs())
        val files = JSONObject()
        val info = JSONObject().put("cutoff", oldCutoff).put("files", files)
        if (database != null) {
            File(directory, "ledger.db").writeBytes(database)
            val digest = MessageDigest.getInstance("SHA-256").digest(database)
            files.put("ledger.db", Base64.encodeToString(digest, Base64.NO_WRAP))
            info.put("capturedAt", oldCutoff + 1)
        }
        return File(directory, "manifest.json").apply { writeText(info.toString()) }
    }

    private suspend fun assertBoundary(db: AppDatabase, alreadyGuarded: Boolean = false) {
        val due = db.backupDao().templates().associate { it.id to it.nextDueDate }
        val notice = checkNotNull(UpgradeNotice(context, name).pending())
        assertEquals(listOf(1000L, oldCutoff), notice.map { it.due })
        assertEquals(listOf(due.getValue(1), due.getValue(2)), notice.map { it.next })
        // 第一个可补周期应在原始截止点后的一周内，不能推进到本次安装日。
        assertTrue(notice.all { it.next in (oldCutoff + 1)..(8L * 86400000) })
        assertEquals(oldCutoff + 1, due.getValue(3))
        assertEquals(oldCutoff, UpgradeSnapshot.cutoff(context, name))
        assertEquals(oldCutoff, newGuard.getLong(name, -1))
        if (alreadyGuarded) assertEquals(oldCutoff, guard.getLong(name, -1))
        else assertFalse(guard.contains(name))
        assertTrue(db.backupDao().transactions().isEmpty())
        assertTrue(db.backupDao().calibrations().isEmpty())
    }

    @Test fun freshV220InstallWithoutGuardKeepsNormalOverduePeriodsWhenUpgradingToV6() = runBlocking {
        seed(4, boundaryCases = true)
        val manifest = previousManifest()
        val previous = manifest.readBytes()
        val original = source.readBytes()
        assertFalse(guard.contains(name))
        repeat(2) {
            withDatabase { db ->
                assertEquals(6, db.openHelper.writableDatabase.version)
                assertBoundary(db)
                assertEquals(123456L, db.backupDao().accounts().first().balance)
            }
            assertArrayEquals(original, File(snapshot, "ledger.db").readBytes())
            assertArrayEquals(previous, manifest.readBytes())
            assertFalse(File(v220, "ledger.db").exists())
        }
    }

    @Test fun interruptedV220UpgradeUsesOriginalCutoffOnlyOnceAndPreservesBothSnapshots() = runBlocking {
        seed(4, boundaryCases = true)
        val original = source.readBytes()
        val manifest = previousManifest(original)
        val previous = manifest.readBytes()
        assertFalse(guard.contains(name))
        repeat(2) {
            withDatabase { db ->
                assertBoundary(db)
            }
            assertArrayEquals(original, File(snapshot, "ledger.db").readBytes())
            assertArrayEquals(original, File(v220, "ledger.db").readBytes())
            assertArrayEquals(previous, manifest.readBytes())
        }
    }

    @Test fun completedV220UpgradeRetainsDistinctSnapshotsOfBothLedgers() = runBlocking {
        seed(4, boundaryCases = true)
        val original = source.readBytes()
        val manifest = previousManifest(original)
        val previous = manifest.readBytes()
        assertTrue(guard.edit().putLong(name, oldCutoff).commit())
        SQLiteDatabase.openDatabase(source.path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("UPDATE accounts SET balance=-100 WHERE id=1")
        }
        val latest = source.readBytes()
        assertFalse(original.contentEquals(latest))
        withDatabase { db ->
            assertEquals(-100L, db.backupDao().accounts().first().balance)
            assertBoundary(db, alreadyGuarded = true)
            db.openHelper.writableDatabase.execSQL("UPDATE accounts SET balance=500 WHERE id=1")
        }
        withDatabase { db ->
            assertBoundary(db, alreadyGuarded = true)
            assertEquals(500L, db.backupDao().accounts().first().balance)
        }
        UpgradeSnapshot.read(context, name) { db ->
            assertEquals(listOf(1000L, oldCutoff, oldCutoff + 1), db.backupDao().templates().map { it.nextDueDate })
            assertEquals(-100L, db.backupDao().accounts().first().balance)
            assertTrue(db.backupDao().calibrations().isEmpty())
        }
        assertArrayEquals(original, File(v220, "ledger.db").readBytes())
        assertArrayEquals(previous, manifest.readBytes())
        assertArrayEquals(latest, File(snapshot, "ledger.db").readBytes())
    }

    @Test fun v230FreshInstallRetainsFirstCutoff() = verifyV230(fresh = true, completed = false)
    @Test fun v230InterruptedUpgradeRetainsFirstCutoff() = verifyV230(fresh = false, completed = false)
    @Test fun v230CompletedUpgradeRetainsFirstCutoff() = verifyV230(fresh = false, completed = true)

    private fun verifyV230(fresh: Boolean, completed: Boolean) = runBlocking {
        seed(5, boundaryCases = true)
        val v230 = File(work, "upgrade-v230/$name")
        val before = source.readBytes()
        val manifest = previousManifest(if (fresh) null else before, v230)
        val previous = manifest.readBytes()
        if (completed) assertTrue(v230Guard.edit().putLong(name, oldCutoff).commit())
        repeat(2) {
            withDatabase { db ->
                assertBoundary(db)
                assertEquals(123456L, db.backupDao().accounts().first().balance)
                assertEquals(completed, v230Guard.contains(name))
            }
            assertArrayEquals(previous, manifest.readBytes())
            assertArrayEquals(before, File(snapshot, "ledger.db").readBytes())
            if (!fresh) assertArrayEquals(before, File(v230, "ledger.db").readBytes())
        }
    }
}
