package com.example.fangbianjizhang.data.repository

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.util.Base64
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.RoomTransactionRunner
import com.example.fangbianjizhang.data.local.db.UpgradeSnapshot
import com.example.fangbianjizhang.data.local.db.entity.AccountEntity
import com.example.fangbianjizhang.data.local.db.entity.TransactionEntity
import com.example.fangbianjizhang.di.DatabaseModule
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.AutoBackupFrequency
import com.example.fangbianjizhang.domain.repository.BackupRepository
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import com.example.fangbianjizhang.domain.usecase.transaction.DeleteTransactionUseCase
import com.example.fangbianjizhang.domain.usecase.transaction.InsertTransactionUseCase
import com.example.fangbianjizhang.worker.AutoBackupSchedule
import com.example.fangbianjizhang.worker.AutoBackupWorker
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneOffset

@RunWith(AndroidJUnit4::class)
class AutoBackupTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val work = Files.createTempDirectory(base.cacheDir.toPath(), "auto-test").toFile()
    private val directory = File(work, "ledger-auto-backup")
    private val context = object : ContextWrapper(base) {
        override fun getNoBackupFilesDir() = work
        override fun getFilesDir() = work
        override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences(work.name, mode)
    }
    private val job = SupervisorJob()
    private val prefs = PreferencesManager(PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) {
        File(work, "settings.preferences_pb")
    })
    private val name = "${work.name}.db"
    private var db = Room.databaseBuilder(base, AppDatabase::class.java, name).build()
    private val dao get() = db.backupDao()
    private val runner get() = RoomTransactionRunner(db)
    private val accounts get() = AccountRepositoryImpl(db)
    private val transactions get() = TransactionRepositoryImpl(db.transactionDao())
    private fun repository() = BackupRepositoryImpl(context, dao, db.transactionDao(), prefs, runner)
    private val repo by lazy { repository() }

    @After fun close() {
        db.close()
        runBlocking { job.cancelAndJoin() }
        base.deleteDatabase(name)
        base.deleteSharedPreferences(work.name)
        work.deleteRecursively()
    }

    private suspend fun expense(amount: Long) = InsertTransactionUseCase(transactions, BalanceAdjuster(accounts), runner)(
        Transaction(type = TransactionType.EXPENSE, amount = amount, accountId = 1, transactionDate = 1_730_000_000_000L)
    )

    private suspend fun seed() {
        val fund = AccountEntity(1, "现金", "FUND", "BANK_CARD", icon = "", createdAt = 1, updatedAt = 1)
        dao.insertAccounts(listOf(fund, fund.copy(id = 2), fund.copy(id = 3), fund.copy(id = 4),
            fund.copy(id = 5, type = "INVESTMENT", subType = "STOCK", balance = -123),
            fund.copy(id = 6, type = "CREDIT", subType = "CREDIT_CARD", usedAmount = 2345, installmentAmount = 678),
            fund.copy(id = 7, type = "LOAN", subType = "MORTGAGE", totalLoan = 30000, alreadyPaid = 12345)))
        dao.insertTransactions(listOf(TransactionEntity(1, "TRANSFER", 100, accountId = 1, targetAccountId = 6,
            transactionDate = 1, createdAt = 1, updatedAt = 1)))
        expense(3000)
        val cash = checkNotNull(accounts.getActiveByIdOnce(1))
        accounts.update(cash, cash.copy(balance = 123456), "校准")
        amounts(123456, 102655)
    }

    private suspend fun amounts(cash: Long, net: Long) {
        assertEquals(cash, dao.accounts().first().balance)
        assertEquals(net, accounts.getNetAsset().first().net)
        assertEquals(net, dao.netAssetSnapshots().last().net)
    }

    private suspend fun rows() = LedgerSnapshot(dao.accounts(), dao.categories(), dao.transactions(), dao.budgets(),
        dao.templates(), prefs.snapshot(), 0L, dao.calibrations(), dao.netAssetSnapshots())

    @Test fun retainsSevenVerifiedCopiesRejectsChangedBytesAndLeavesOtherBackupsAlone() = runBlocking(Dispatchers.IO) {
        seed()
        val original = rows()
        assertEquals(AutoBackupFrequency.OFF, repo.autoBackupState().frequency)
        val manual = File(work, "manual.json")
        repo.exportJson(Uri.fromFile(manual), null).getOrThrow()
        val exported = manual.readBytes()
        repeat(7) { repo.createAutoBackup().getOrThrow() }
        val seven = repo.autoBackupState().copies
        assertEquals(7, seven.size)
        val old = seven.associate { it.id to File(directory, it.id).readBytes() }
        val damaged = File(directory, seven.first().id)
        // 文件仍是合法 JSON、行数和引用都有效，只有完整字节校验能识别此类损坏。
        damaged.writeText(damaged.readText().replace("现金", "改名"))
        assertEquals(6, repo.autoBackupState().copies.size)
        assertNotNull(repo.autoBackupState().lastError)
        assertTrue(repo.previewAutoBackup(damaged.name).isFailure)
        assertTrue(repo.previewAutoBackup("../manual.json").isFailure)
        repo.createAutoBackup().getOrThrow()
        assertEquals(seven.drop(1), repo.autoBackupState().copies.drop(1))
        repo.createAutoBackup().getOrThrow()
        val retained = repository().autoBackupState().copies
        assertEquals(7, retained.size)
        assertEquals(seven.drop(1).dropLast(1), retained.drop(2))
        assertFalse(File(directory, seven.last().id).exists())
        retained.forEach { copy ->
            val file = File(directory, copy.id)
            old[copy.id]?.let { assertArrayEquals(it, file.readBytes()) }
            assertEquals(original, BackupJson.decode(file.readText()).copy(exportedAt = 0L))
            assertEquals(original.counts, repo.previewAutoBackup(copy.id).getOrThrow().incoming)
        }
        assertArrayEquals(exported, manual.readBytes())
        assertFalse(repo.recoveryState().hasPrevious)
        assertEquals(original, rows())
    }

    @Test fun twelveBackupsRetainExactlyTheSevenHighestNumericGenerations() = runBlocking(Dispatchers.IO) {
        seed()
        val original = rows()
        repeat(12) { repo.createAutoBackup().getOrThrow() }
        val expected = (12 downTo 6).toList()
        val retained = repository().autoBackupState().copies
        assertEquals(expected, retained.map { it.id.substringBefore('-').toInt() })
        assertEquals(retained.map { it.id }.toSet(), directory.list().orEmpty().toSet())
        retained.forEach { assertEquals(original.counts, repo.previewAutoBackup(it.id).getOrThrow().incoming) }
        assertEquals(original, rows())
    }

    @Test fun clockRollbackProtectsFutureCopyWithoutDisplacingSevenValidCopies() = runBlocking(Dispatchers.IO) {
        seed()
        val original = rows()
        repeat(7) { repo.createAutoBackup().getOrThrow() }
        val seven = repo.autoBackupState().copies
        // 在测试目录投放一份时间超前的完整副本，等待系统时钟追上它；不改设备时钟，不替换验证器。
        val future = System.currentTimeMillis() + 5_000L
        val date = Instant.ofEpochMilli(future).atZone(ZoneOffset.UTC).toLocalDate().toString()
        val point = original.netAssetSnapshots.last().copy(capturedAt = future, localDate = date,
            zoneId = "UTC", offsetMinutes = 0)
        val snapshot = original.copy(exportedAt = future, netAssetSnapshots = listOf(point))
        val bytes = BackupJson.encode(snapshot).toByteArray()
        val hash = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes),
            Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
        val protectedFile = File(directory, "8-$hash.json").apply { writeBytes(bytes) }
        AutoBackupSchedule.record(context, "上次备份失败")
        val blocked = repo.autoBackupState()
        assertEquals(seven, blocked.copies)
        assertTrue(blocked.lastError.orEmpty().contains("上次备份失败"))
        assertTrue(blocked.lastError.orEmpty().contains("日期"))
        assertTrue(repo.previewAutoBackup(protectedFile.name).isFailure)
        assertFalse(repo.recoveryState().hasPrevious)
        repo.createAutoBackup().getOrThrow()
        val rotated = repo.autoBackupState()
        assertEquals(listOf(9, 7, 6, 5, 4, 3, 2), rotated.copies.map { it.id.substringBefore('-').toInt() })
        assertNotNull(rotated.lastError)
        assertArrayEquals(bytes, protectedFile.readBytes())
        assertEquals(8, directory.list().orEmpty().size)

        delay((future - System.currentTimeMillis()).coerceIn(0L, 5_000L) + 50L)
        val corrected = repo.autoBackupState()
        assertNull(corrected.lastError)
        assertEquals(listOf(9, 8, 7, 6, 5, 4, 3), corrected.copies.map { it.id.substringBefore('-').toInt() })
        assertEquals(future, repo.previewAutoBackup(protectedFile.name).getOrThrow().exportedAt)
        assertArrayEquals(bytes, protectedFile.readBytes())
        repo.createAutoBackup().getOrThrow()
        assertEquals((10 downTo 4).toList(), repo.autoBackupState().copies.map { it.id.substringBefore('-').toInt() })
        assertEquals(7, directory.list().orEmpty().size)
        assertArrayEquals(bytes, protectedFile.readBytes())
        assertEquals(original, rows())
    }

    @Test fun lowSpacePartialWriteReadbackFailureAndInterruptedProcessKeepPreviousGeneration() = runBlocking(Dispatchers.IO) {
        seed()
        val original = rows()
        repeat(7) { repo.createAutoBackup().getOrThrow() }
        val old = repo.autoBackupState().copies.associate { it.id to File(directory, it.id).readBytes() }
        val pending = File(directory, ".pending")
        val faults = listOf(
            AutoBackupFiles(directory, available = { 0L }),
            AutoBackupFiles(directory, write = { file, bytes ->
                file.writeBytes(bytes.copyOf(bytes.size / 2))
                throw IOException("ENOSPC")
            }),
            AutoBackupFiles(directory, write = { file, bytes -> file.writeBytes(bytes.copyOf(bytes.size - 1)) })
        )
        for (fault in faults) {
            assertTrue(runCatching { fault.publish(original.copy(exportedAt = System.currentTimeMillis())) }.isFailure)
            assertFalse(pending.exists())
            assertEquals(old.keys, directory.list().orEmpty().toSet())
            old.forEach { (id, bytes) -> assertArrayEquals(bytes, File(directory, id).readBytes()) }
        }
        // 暂存路径无法写入时报告失败，重启后仍然可见；残留的半份文件不参与历史。
        check(pending.mkdir())
        val blocker = File(pending, "busy").apply { createNewFile() }
        assertTrue(repo.createAutoBackup().isFailure)
        assertNotNull(repository().autoBackupState().lastError)
        check(blocker.delete() && pending.delete())
        pending.writeText("{\"schema_version\":5,")
        assertEquals(old.keys.toList(), repo.autoBackupState().copies.map { it.id })
        repo.createAutoBackup().getOrThrow()
        assertFalse(pending.exists())
        assertNull(repo.autoBackupState().lastError)
        assertEquals(original, rows())
    }

    @Test fun afterPublicationFaultsReportFailureButEndThisWorkerAttemptAndKeepOriginalFiles() = runBlocking(Dispatchers.IO) {
        seed()
        val original = rows()
        repeat(7) { repo.createAutoBackup().getOrThrow() }
        val old = repo.autoBackupState().copies.associate { it.id to File(directory, it.id).readBytes() }
        fun using(files: AutoBackupFiles) = BackupRepositoryImpl(context, dao, db.transactionDao(), prefs, runner,
            lazy { files })
        val failedSync = using(AutoBackupFiles(directory, syncDirectory = { throw IOException("fsync") }))
        val manual = failedSync.createAutoBackup()
        assertTrue(manual.isFailure)
        assertTrue(manual.exceptionOrNull()?.message.orEmpty().contains("无法确认"))
        assertTrue(repository().autoBackupState().lastError.orEmpty().contains("无法确认"))
        assertEquals(8, directory.list().orEmpty().size)
        old.forEach { (id, bytes) -> assertArrayEquals(bytes, File(directory, id).readBytes()) }

        val settings = context.getSharedPreferences(AutoBackupSchedule.WORK_NAME, Context.MODE_PRIVATE)
        check(settings.edit().putString(AutoBackupSchedule.FREQUENCY, "DAILY").commit())
        suspend fun finished(backup: BackupRepository) = AutoBackupWorker.runBackup(context, "DAILY", Lazy { backup })
        assertTrue(finished(failedSync))
        assertEquals(9, directory.list().orEmpty().size)
        val failedRemoval = using(AutoBackupFiles(directory, removeOld = { false }))
        assertTrue(finished(failedRemoval))
        assertEquals(10, directory.list().orEmpty().size)
        assertTrue(repository().autoBackupState().lastError.orEmpty().contains("未能移除"))
        old.forEach { (id, bytes) -> assertArrayEquals(bytes, File(directory, id).readBytes()) }
        // 未发布的新件仍可后台重试；下一次完整成功后才会轮换，清除错误状态。
        assertFalse(finished(using(AutoBackupFiles(directory, available = { 0L }))))
        assertEquals(10, directory.list().orEmpty().size)
        assertTrue(finished(repo))
        assertEquals(7, directory.list().orEmpty().size)
        assertNull(repo.autoBackupState().lastError)
        assertEquals(original, rows())
    }

    @Test fun concurrentRestoreAndBackupsNeverMixRowsAndStaleConfirmationPreservesNewExpense() = runBlocking(Dispatchers.IO) {
        seed()
        val original = rows()
        repo.createAutoBackup().getOrThrow()
        val id = repo.autoBackupState().copies.single().id
        val stale = repo.previewAutoBackup(id).getOrThrow()
        val posted = expense(1000)
        amounts(122456, 101655)
        val later = rows()
        assertTrue(repo.restore(stale).isFailure)
        assertEquals(later, rows())
        val confirmed = repo.previewAutoBackup(id).getOrThrow()
        val save = List(5) { async { repo.createAutoBackup().getOrThrow() } }
        val restore = async { repo.restore(confirmed).getOrThrow() }
        val readers = List(5) { async { repo.autoBackupState() } }
        save.awaitAll()
        readers.awaitAll().forEach { state ->
            assertNull(state.lastError)
            assertTrue(state.copies.size in 1..6)
            assertEquals(state.copies.size, state.copies.map { it.id }.distinct().size)
        }
        assertTrue(restore.await().hasPrevious)
        amounts(123456, 102655)
        val restored = rows()
        assertEquals(original.copy(netAssetSnapshots = restored.netAssetSnapshots), restored)
        val history = repo.autoBackupState().copies
        assertEquals(6, history.size)
        for (copy in history) {
            val snapshot = AutoBackupFiles(directory).read(copy.id).copy(exportedAt = 0L)
            assertTrue(snapshot == original || snapshot == later || snapshot == restored)
        }
        repo.restore(repo.previewPrevious().getOrThrow()).getOrThrow()
        amounts(122456, 101655)
        assertEquals(later.copy(netAssetSnapshots = dao.netAssetSnapshots()), rows())
        DeleteTransactionUseCase(transactions, BalanceAdjuster(accounts), runner)(posted)
        amounts(123456, 102655)
        assertEquals(1, dao.transactions().count { it.id == posted && it.isDeleted })
    }

    @Test fun duplicateStartupKeepsOneScheduleAndChangingFrequencyReplacesIt() = runBlocking(Dispatchers.IO) {
        val wm = WorkManager.getInstance(base)
        val unique = "${work.name}-periodic"
        fun active() = wm.getWorkInfosForUniqueWork(unique).get().filterNot { it.state.isFinished }
        try {
            AutoBackupSchedule.reconcile(context, name = unique)
            assertTrue(active().isEmpty())
            AutoBackupSchedule.reconcile(context, AutoBackupFrequency.DAILY, unique)
            val first = active().single()
            assertTrue("$unique:DAILY" in first.tags)
            List(3) { async { AutoBackupSchedule.reconcile(context, name = unique) } }.awaitAll()
            assertEquals(first.id, active().single().id)
            AutoBackupSchedule.reconcile(context, AutoBackupFrequency.WEEKLY, unique)
            val changed = active().single()
            assertNotEquals(first.id, changed.id)
            assertTrue("$unique:WEEKLY" in changed.tags)
            AutoBackupSchedule.reconcile(context, AutoBackupFrequency.OFF, unique)
            assertTrue(active().isEmpty())
        } finally {
            wm.cancelUniqueWork(unique).result.get()
        }
        Unit
    }

    @Test fun workerSkipsDisabledOrStaleRequestsAndFirstOpenProtectsTheOriginal() = runBlocking(Dispatchers.IO) {
        seed()
        val original = rows()
        db.close()
        val source = base.getDatabasePath(name).readBytes()
        var opens = 0
        val lazyRepository = Lazy<BackupRepository> {
            opens++
            db = DatabaseModule.buildDatabase(context, name)
            repository()
        }
        assertTrue(AutoBackupWorker.runBackup(context, "DAILY", lazyRepository))
        val settings = context.getSharedPreferences(AutoBackupSchedule.WORK_NAME, Context.MODE_PRIVATE)
        check(settings.edit().putString(AutoBackupSchedule.FREQUENCY, "WEEKLY").commit())
        assertTrue(AutoBackupWorker.runBackup(context, "DAILY", lazyRepository))
        assertEquals(0, opens)
        assertTrue(AutoBackupWorker.runBackup(context, "WEEKLY", lazyRepository))
        assertEquals(1, opens)
        assertTrue(UpgradeSnapshot.exists(context, name))
        assertArrayEquals(source, File(work, "upgrade-${UpgradeSnapshot.VERSION}/$name/ledger.db").readBytes())
        val saved = AutoBackupFiles(directory).read(repo.autoBackupState().copies.single().id)
        assertEquals(original.copy(netAssetSnapshots = saved.netAssetSnapshots, exportedAt = saved.exportedAt), saved)
        assertEquals(rows(), saved.copy(exportedAt = 0L))
        amounts(123456, 102655)
        check(settings.edit().putString(AutoBackupSchedule.FREQUENCY, "OFF").commit())
        repo.runScheduledBackup(AutoBackupFrequency.WEEKLY).getOrThrow()
        assertEquals(1, repo.autoBackupState().copies.size)
    }
}
