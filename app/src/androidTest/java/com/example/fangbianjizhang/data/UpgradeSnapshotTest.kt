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
    private val snapshot = File(work, "upgrade-v250/$name")
    private val guard = context.getSharedPreferences("schedule_baseline_v220", Context.MODE_PRIVATE)
    private val v230Guard = context.getSharedPreferences("schedule_baseline_v230", Context.MODE_PRIVATE)
    private val v240Guard = context.getSharedPreferences("schedule_baseline_v240", Context.MODE_PRIVATE)
    private val newGuard = context.getSharedPreferences("schedule_baseline_v250", Context.MODE_PRIVATE)
    @get:Rule val helper = MigrationTestHelper(instrumentation, AppDatabase::class.java)

    @After fun cleanup() {
        context.deleteDatabase(name)
        guard.edit().remove(name).commit()
        v230Guard.edit().remove(name).commit()
        v240Guard.edit().remove(name).commit()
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
    @Test fun v6ToV6() = verifyOriginal(6)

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

    @Test fun v240BackgroundOpenKeepsCalibratedLedgerAndHistoricalPointAcrossReopens() = runBlocking {
        seed(6, boundaryCases = true)
        val v240 = File(work, "upgrade-v240/$name")
        val oldLedger = source.readBytes()
        val manifest = previousManifest(oldLedger, v240)
        val oldManifest = manifest.readBytes()
        assertTrue(v240Guard.edit().putLong(name, oldCutoff).commit())
        // 在上次升级后新增流水和校准；不得用旧快照替代当前账本。
        SQLiteDatabase.openDatabase(source.path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("UPDATE accounts SET balance=-123 WHERE id=2")
            db.execSQL("""INSERT INTO accounts
                (id,name,type,sub_type,balance,icon,sort_order,include_in_total,is_deleted,created_at,updated_at)
                VALUES (3,'备用一','FUND','BANK_CARD',0,'',2,1,0,1,1),
                       (4,'备用二','FUND','BANK_CARD',0,'',3,1,0,1,1),
                       (5,'备用三','FUND','BANK_CARD',0,'',4,1,0,1,1),
                       (6,'信用','CREDIT','CREDIT_CARD',0,'',5,1,0,1,1),
                       (7,'房贷','LOAN','MORTGAGE',0,'',6,1,0,1,1)""")
            db.execSQL("UPDATE accounts SET used_amount=2345,installment_amount=678 WHERE id=6")
            db.execSQL("UPDATE accounts SET total_loan=30000,already_paid=12345 WHERE id=7")
            db.execSQL("""INSERT INTO transactions
                (id,type,amount,account_id,target_account_id,fee,transaction_date,is_deleted,created_at,updated_at)
                VALUES (1,'TRANSFER',500,1,6,0,1,0,1,1), (2,'EXPENSE',3000,1,NULL,0,2,0,2,2),
                       (3,'EXPENSE',100,1,NULL,0,3,1,3,3)""")
            db.execSQL("INSERT INTO calibrations VALUES (8,1,'balance',119956,123456,4,'核对')")
            db.execSQL("INSERT INTO schedule_cutoffs VALUES (1,12345)")
            db.execSQL("""INSERT INTO net_asset_snapshots VALUES
                ('2000-01-01',946684800000,'UTC',0,'OPEN',8800,0,0,0,8800)""")
            db.execSQL("""CREATE TRIGGER forbid_account_rewrite BEFORE UPDATE ON accounts
                BEGIN SELECT RAISE(ABORT, 'upgrade must not rewrite accounts'); END""")
        }
        val latest = source.readBytes()
        repeat(2) {
            withDatabase { db ->
                val live = db.backupDao()
                val accounts = live.accounts()
                assertEquals(listOf(123456L, -123L, 0L, 0L, 0L, 0L, 0L), accounts.map { it.balance })
                assertEquals(2345L to 678L, accounts[5].usedAmount to accounts[5].installmentAmount)
                assertEquals(30000L to 12345L, accounts[6].totalLoan to accounts[6].alreadyPaid)
                assertEquals(102655L, live.netAssetSnapshots().last().net)
                db.openHelper.writableDatabase.query("SELECT protected_through FROM schedule_cutoffs WHERE template_id=1").use {
                    assertTrue(it.moveToFirst())
                    assertEquals(oldCutoff, it.getLong(0))
                }
                UpgradeSnapshot.read(context, name) { copy ->
                    val original = copy.backupDao()
                    assertEquals(original.accounts(), accounts)
                    assertEquals(original.transactions(), live.transactions())
                    assertEquals(original.calibrations(), live.calibrations())
                    assertEquals(8800L, original.netAssetSnapshots().single().net)
                    assertEquals(original.netAssetSnapshots().single(), live.netAssetSnapshots().first())
                }
            }
            assertArrayEquals(latest, File(snapshot, "ledger.db").readBytes())
            assertArrayEquals(oldLedger, File(v240, "ledger.db").readBytes())
            assertArrayEquals(oldManifest, manifest.readBytes())
        }
    }

    @Test fun v230FreshInstallRetainsFirstCutoff() = verifyPrior(5, "v230", fresh = true)
    @Test fun v230InterruptedUpgradeRetainsFirstCutoff() = verifyPrior(5, "v230")
    @Test fun v230CompletedUpgradeRetainsFirstCutoff() = verifyPrior(5, "v230", completed = true)
    @Test fun v240FreshInstallRetainsFirstCutoff() = verifyPrior(6, "v240", fresh = true)
    @Test fun v240InterruptedUpgradeRetainsFirstCutoff() = verifyPrior(6, "v240")
    @Test fun v240CompletedUpgradeRetainsFirstCutoff() = verifyPrior(6, "v240", completed = true)

    private fun verifyPrior(schema: Int, version: String, fresh: Boolean = false, completed: Boolean = false) = runBlocking {
        seed(schema, boundaryCases = true)
        val prior = File(work, "upgrade-$version/$name")
        val oldGuard = context.getSharedPreferences("schedule_baseline_$version", Context.MODE_PRIVATE)
        val before = source.readBytes()
        val manifest = previousManifest(if (fresh) null else before, prior)
        val previous = manifest.readBytes()
        if (completed) assertTrue(oldGuard.edit().putLong(name, oldCutoff).commit())
        repeat(2) {
            withDatabase { db ->
                assertBoundary(db)
                assertEquals(123456L, db.backupDao().accounts().first().balance)
                assertEquals(if (completed) oldCutoff else -1L, oldGuard.getLong(name, -1))
            }
            assertArrayEquals(previous, manifest.readBytes())
            assertArrayEquals(before, File(snapshot, "ledger.db").readBytes())
            if (!fresh) assertArrayEquals(before, File(prior, "ledger.db").readBytes())
        }
    }
}
