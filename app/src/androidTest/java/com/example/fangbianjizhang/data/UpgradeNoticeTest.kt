package com.example.fangbianjizhang.data

import android.content.Context
import android.content.ContextWrapper
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.SkippedSchedule
import com.example.fangbianjizhang.data.local.db.UpgradeNotice
import com.example.fangbianjizhang.data.local.db.UpgradeScheduleGuard
import com.example.fangbianjizhang.data.local.db.UpgradeSnapshot
import com.example.fangbianjizhang.di.DatabaseModule
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.UUID

class UpgradeNoticeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val base = instrumentation.targetContext
    private val work = Files.createTempDirectory(base.cacheDir.toPath(), "notice-test").toFile()
    private val context = object : ContextWrapper(base) {
        override fun getNoBackupFilesDir() = work
        override fun getFilesDir() = work
    }
    private val name = "notice-${UUID.randomUUID()}.db"
    private val notice = UpgradeNotice(context, name)
    private val prefs = context.getSharedPreferences("schedule_baseline_v240", Context.MODE_PRIVATE)
    private val previous = context.getSharedPreferences("schedule_baseline_v220", Context.MODE_PRIVATE)

    @get:Rule val helper = MigrationTestHelper(instrumentation, AppDatabase::class.java)

    @After fun cleanup() {
        context.deleteDatabase(name)
        check(previous.edit().remove(name).commit())
        check(prefs.edit().remove(name).commit())
        work.deleteRecursively()
    }

    @Test fun backgroundOpenPreservesDetailsThroughCommitInterruptionAndAcknowledgement() {
        seed()
        val next = open()
        val expected = listOf(SkippedSchedule("月供", 1L, next))
        val installed = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        assertEquals(installed, UpgradeSnapshot.cutoff(context, name))
        assertTrue(next > installed)
        assertEquals(installed, prefs.getLong(name, -1))
        assertFalse(previous.contains(name))
        // 模拟事务提交后、写入完成标记前退出进程；第二次开库时已没有旧期可查。
        check(prefs.edit().remove(name).commit())
        assertEquals(next, open())
        assertEquals(expected, UpgradeNotice(context, name).pending())
        notice.dismiss()
        assertEquals(next, open())
        assertNull(notice.pending())
    }

    @Test fun noticeWriteFailureRollsBackScheduleAndAllowsRetry() {
        seed()
        UpgradeSnapshot.ensure(context, name)
        notice.save(emptyList())
        val noticeFile = checkNotNull(work.listFiles()).single { it.isFile && it.name.startsWith(name) }
        notice.dismiss()
        val temp = File(noticeFile.path + ".tmp")
        check(temp.mkdir()) // 让文件写入失败，不依赖模拟器剩余空间。
        val room = Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(AppDatabase.MIGRATION_4_5, AppDatabase.MIGRATION_5_6).build()
        try {
            val sql = room.openHelper.writableDatabase
            assertTrue(runCatching { UpgradeScheduleGuard(context, name).onOpen(sql) }.isFailure)
            assertEquals(1L, due(sql))
            assertFalse(prefs.contains(name))
            assertNull(notice.pending())
        } finally {
            room.close()
        }
        check(temp.delete())
        val next = open()
        assertEquals(listOf(SkippedSchedule("月供", 1L, next)), notice.pending())
    }

    @Test fun newInstallationDoesNotShowNoticeEvenAfterReopen() {
        repeat(2) { open() }
        assertNull(notice.pending())
    }

    @Test fun v220GuardDoesNotSuppressNewNoticeOrSkipAnOfflinePeriod() {
        seed()
        assertTrue(previous.edit().putLong(name, 12345L).commit())
        SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null, SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("UPDATE recurring_templates SET next_due_date=12346 WHERE id=1")
        }
        assertEquals(12346L, open())
        assertEquals(emptyList<SkippedSchedule>(), notice.pending())
        assertEquals(12345L, prefs.getLong(name, -1))
        assertEquals(12345L, previous.getLong(name, -1))
        notice.dismiss()
        assertEquals(12346L, open())
        assertNull(notice.pending())
    }

    @Test fun existingLedgerWithoutOldDuesShowsBalanceNoticeOnce() {
        helper.createDatabase(name, 4).close()
        open()
        assertEquals(emptyList<SkippedSchedule>(), notice.pending())
        notice.dismiss()
        open()
        assertNull(notice.pending())
    }

    private fun seed() {
        helper.createDatabase(name, 4).use { db ->
            db.execSQL("""INSERT INTO accounts
                (id,name,type,sub_type,balance,icon,sort_order,include_in_total,is_deleted,created_at,updated_at)
                VALUES (1,'现金','FUND','BANK_CARD',123456,'',1,1,0,1,1),
                       (2,'投资','INVESTMENT','STOCK',0,'',2,1,0,1,1)""")
            db.execSQL("""INSERT INTO recurring_templates
                (id,name,amount,frequency,interval_days,source_account_id,target_account_id,
                 next_due_date,is_enabled,is_deleted,created_at,updated_at)
                VALUES (1,'月供',500,'CUSTOM_DAYS',7,1,2,1,1,0,1,1),
                       (2,'已删除',500,'CUSTOM_DAYS',7,1,2,1,1,1,1,1),
                       (3,'已暂停',500,'CUSTOM_DAYS',7,1,2,1,0,0,1,1),
                       (4,'下一期',500,'CUSTOM_DAYS',7,1,2,4102444800000,1,0,1,1)""")
        }
    }

    private fun open(): Long {
        val room = DatabaseModule.buildDatabase(context, name)
        return try { due(room.openHelper.writableDatabase) } finally { room.close() }
    }

    private fun due(sql: SupportSQLiteDatabase) = sql.query(
        "SELECT next_due_date FROM recurring_templates WHERE id=1"
    ).use { if (it.moveToFirst()) it.getLong(0) else 0L }
}
