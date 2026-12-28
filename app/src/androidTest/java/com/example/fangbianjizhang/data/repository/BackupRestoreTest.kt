package com.example.fangbianjizhang.data.repository

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteQuery
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.NetAssetRecorder
import com.example.fangbianjizhang.domain.repository.SnapshotSource
import com.example.fangbianjizhang.data.local.db.RoomTransactionRunner
import com.example.fangbianjizhang.data.local.db.UpgradeSnapshot
import com.example.fangbianjizhang.data.local.db.dao.BackupDao
import com.example.fangbianjizhang.domain.repository.LedgerCheck
import com.example.fangbianjizhang.data.local.db.entity.*
import com.example.fangbianjizhang.domain.model.ThemeMode
import com.example.fangbianjizhang.domain.service.BalanceAdjuster
import com.example.fangbianjizhang.domain.usecase.recurring.ExecuteRecurringUseCase
import com.example.fangbianjizhang.domain.usecase.transaction.InsertTransactionUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.SecureRandom
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

@RunWith(AndroidJUnit4::class)
class BackupRestoreTest {
    private class TestStore : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        var fail = false
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val updated = transform(data.value)
            if (fail) throw IOException("模拟设置存储失败")
            data.value = updated
            return updated
        }
    }

    private val store = TestStore()
    private val prefs = PreferencesManager(store)
    private lateinit var db: AppDatabase
    private lateinit var work: File
    private lateinit var context: Context
    private lateinit var repo: BackupRepositoryImpl
    private val dao get() = db.backupDao()
    private val backup get() = File(work, "ledger.json")
    private val uri get() = Uri.fromFile(backup)
    private val timestamp = 1_730_000_000_000L

    @Before fun setup() {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        work = Files.createTempDirectory(base.cacheDir.toPath(), "ledger-test").toFile()
        context = object : ContextWrapper(base) {
            override fun getNoBackupFilesDir(): File = work
            override fun getFilesDir(): File = work
            override fun getDatabasePath(name: String): File = if (File(name).isAbsolute) File(name) else File(work, name)
            override fun getSharedPreferences(name: String, mode: Int) =
                base.getSharedPreferences(work.name, mode)
        }
        db = Room.inMemoryDatabaseBuilder(base, AppDatabase::class.java).build()
        repo = repository()
    }

    private fun repository() = BackupRepositoryImpl(context, dao, db.transactionDao(), prefs, RoomTransactionRunner(db))

    @After fun teardown() {
        db.close()
        context.deleteSharedPreferences(work.name)
        work.deleteRecursively()
    }

    private fun fund(id: Long, amount: Long) = AccountEntity(
        id = id, name = "同名", type = "FUND", subType = "BANK_CARD", balance = amount,
        icon = "card", createdAt = timestamp, updatedAt = timestamp + 1
    )

    private suspend fun seed() {
        dao.insertAccounts(listOf(
            fund(7, 10_000), fund(8, 20_000), fund(9, 0).copy(isDeleted = true, deletedAt = timestamp),
            fund(10, 0).copy(type = "CREDIT", subType = "CREDIT_CARD", usedAmount = 3_000, installmentAmount = 4_000)
        ))
        dao.insertCategories(listOf(
            CategoryEntity(5, "出行", "EXPENSE", icon = "bus", createdAt = timestamp),
            CategoryEntity(6, "地铁", "EXPENSE", parentId = 5, icon = "rail", createdAt = timestamp,
                isDeleted = true, deletedAt = timestamp)
        ))
        val template = RecurringEntity(
            id = 3, name = "按月", amount = 6_000, frequency = "MONTHLY", dayOfMonth = 3,
            sourceAccountId = 7, targetAccountId = 10, nextDueDate = timestamp + 100_000,
            lastExecutedAt = timestamp, createdAt = timestamp, updatedAt = timestamp + 10
        )
        dao.insertTemplates(listOf(template, template.copy(id = 4, isDeleted = true)))
        val repayment = TransactionEntity(
            id = 21, type = "TRANSFER", amount = 6_000, accountId = 7, targetAccountId = 10,
            fee = 25, recurringId = 3, usedPart = 0, installmentPart = 6_000,
            transactionDate = timestamp, createdAt = timestamp, updatedAt = timestamp + 5
        )
        dao.insertTransactions(listOf(
            repayment, repayment.copy(id = 22, recurringId = 4),
            TransactionEntity(id = 23, type = "EXPENSE", amount = 100, accountId = 9, categoryId = 6,
                transactionDate = timestamp, createdAt = timestamp, updatedAt = timestamp),
            TransactionEntity(id = 24, type = "TRANSFER", amount = 200, accountId = 7, targetAccountId = 8,
                transactionDate = timestamp, createdAt = timestamp, updatedAt = timestamp)
        ))
        dao.insertBudgets(listOf(
            BudgetEntity(12, 5, 4_000, "2024-01", timestamp, timestamp),
            BudgetEntity(13, null, 0, "2024-02", timestamp, timestamp)
        ))
        prefs.setTheme(ThemeMode.DARK)
        repo.exportJson(uri, null).getOrThrow()
    }

    // 两次确认都会产生新的当天真实点；旧回归用此处独立逐行核对原有业务表。
    private suspend fun rows() = LedgerSnapshot(
        dao.accounts(), dao.categories(), dao.transactions(), dao.budgets(), dao.templates(),
        preferences = null, exportedAt = 0L, calibrations = dao.calibrations()
    )

    private suspend fun assertReadOnly(expected: LedgerCheck, repository: BackupRepositoryImpl = repo) {
        val sql = db.openHelper.writableDatabase
        val tables = listOf("accounts", "categories", "transactions", "budgets", "recurring_templates",
            "calibrations", "schedule_cutoffs", "net_asset_snapshots")
        // 不仅对比所有原始行，也阻止“写回相同值”和额外的净资产采样。
        for (table in tables) for (operation in listOf("INSERT", "UPDATE", "DELETE")) {
            sql.execSQL("""CREATE TRIGGER forbid_${operation}_$table BEFORE $operation ON $table
                BEGIN SELECT RAISE(ABORT, 'check must be read-only'); END""")
        }
        suspend fun ledger() = rows().copy(netAssetSnapshots = dao.netAssetSnapshots()) to dao.cutoffs()
        fun files() = work.walkTopDown().associate { file ->
            file.relativeTo(work).path to if (file.isFile) file.readBytes().toList() else null
        }
        val before = ledger()
        val settings = store.data.value
        val contents = files()
        assertEquals(expected, repository.checkLedger())
        assertEquals(before, ledger())
        assertEquals(settings, store.data.value)
        assertEquals(contents, files())
    }

    @Test fun consistencyCheckAcceptsCalibratedBalanceWithoutReplayingOrSampling() = runBlocking(Dispatchers.IO) {
        seedV4()
        assertEquals(-12345L, dao.accounts().first().balance)
        assertTrue(dao.calibrations().isNotEmpty() && dao.netAssetSnapshots().isNotEmpty())
        assertTrue(dao.cutoffs().single().protectedThrough > dao.templates().first().nextDueDate)
        db.openHelper.writableDatabase.execSQL("INSERT INTO schedule_cutoffs VALUES (4, $timestamp)")
        assertReadOnly(LedgerCheck.OK)
    }

    @Test fun consistencyCheckWarnsOnLegacySplitWithoutFillingIt() = runBlocking(Dispatchers.IO) {
        seedV4()
        db.openHelper.writableDatabase.execSQL("UPDATE transactions SET used_part=NULL,installment_part=NULL WHERE id=21")
        assertReadOnly(LedgerCheck.LEGACY_REPAYMENT)
    }

    @Test fun consistencyCheckRejectsPartialSplitWithoutChangingRows() = runBlocking(Dispatchers.IO) {
        seedV4()
        db.openHelper.writableDatabase.execSQL("UPDATE transactions SET used_part=NULL WHERE id=21")
        assertReadOnly(LedgerCheck.INVALID_RECORD)
    }

    @Test fun consistencyCheckReportsOrphanedCutoffWithoutDeletingIt() = runBlocking(Dispatchers.IO) {
        seedV4()
        db.openHelper.writableDatabase.execSQL("INSERT INTO schedule_cutoffs VALUES (999, $timestamp)")
        assertReadOnly(LedgerCheck.INVALID_CUTOFF)
    }

    @Test fun consistencyCheckHidesStorageErrorDetailsAndWritesNothing() = runBlocking(Dispatchers.IO) {
        seedV4()
        val damaged = object : BackupDao by dao {
            override suspend fun storageCheck(query: SupportSQLiteQuery) = listOf("模拟底层文件路径和私密信息")
        }
        assertReadOnly(LedgerCheck.STORAGE_ERROR,
            BackupRepositoryImpl(context, damaged, db.transactionDao(), prefs, RoomTransactionRunner(db)))
    }

    @Test fun consistencyCheckHandlesReadFailureWithoutReturningRawException() = runBlocking(Dispatchers.IO) {
        seedV4()
        val unreadable = object : BackupDao by dao {
            override suspend fun transactions(): List<TransactionEntity> = throw IOException("模拟底层异常和私密信息")
        }
        assertReadOnly(LedgerCheck.UNAVAILABLE,
            BackupRepositoryImpl(context, unreadable, db.transactionDao(), prefs, RoomTransactionRunner(db)))
    }

    private fun legacy(version: Int) = JSONObject(backup.readText()).apply {
        put("schema_version", version)
        remove("net_asset_snapshots")
        getJSONObject("counts").remove("net_asset_snapshots")
    }

    private fun legacyV1() = legacy(1).apply {
        remove("counts")
        remove("preferences")
        val rows = getJSONArray("transactions")
        for (i in 0 until rows.length()) {
            rows.getJSONObject(i).remove("used_part")
            rows.getJSONObject(i).remove("installment_part")
        }
    }

    @Test fun shortcutCleanupFailureAfterCommitDoesNotSkipPreferencesOrPreventUndo() = runBlocking {
        seed()
        val original = rows()
        newerLedger()
        val later = rows()
        val failedShortcuts = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): android.content.SharedPreferences {
                if (name == "record_shortcuts") throw IllegalStateException("模拟快捷设置不可用")
                return super.getSharedPreferences(name, mode)
            }
        }
        val failing = BackupRepositoryImpl(failedShortcuts, dao, db.transactionDao(), prefs, RoomTransactionRunner(db))
        val result = failing.restore(failing.preview(uri, null).getOrThrow()).getOrThrow()
        assertTrue(result.cleanupPending && result.hasPrevious)
        assertFalse(result.preferencesPending)
        assertEquals(ThemeMode.DARK, prefs.theme.first())
        assertEquals(original, rows())
        repo.restore(repo.previewPrevious().getOrThrow()).getOrThrow()
        assertEquals(later, rows())
        assertEquals(ThemeMode.LIGHT, prefs.theme.first())
    }

    private suspend fun newerLedger() {
        db.accountDao().updateBalance(7, -2_000, timestamp + 10)
        dao.insertTransactions(listOf(TransactionEntity(id = 25, type = "EXPENSE", amount = 2_000,
            accountId = 7, transactionDate = timestamp + 10, createdAt = timestamp, updatedAt = timestamp)))
        assertEquals(1, db.recurringDao().advance(3, timestamp + 100_000, timestamp + 500_000, timestamp + 10))
        prefs.setTheme(ThemeMode.LIGHT)
    }

    /** 快照来自隔离的落盘库和设置文件；被恢复的目标始终是内存库。 */
    private suspend fun captureUpgradeSnapshot() {
        val oldFile = context.getDatabasePath(AppDatabase.DB_NAME)
        check(oldFile.parentFile == work)
        val old = Room.databaseBuilder(context, AppDatabase::class.java, oldFile.absolutePath).build()
        try {
            val target = old.backupDao()
            target.insertAccounts(dao.accounts())
            target.insertCategories(dao.categories())
            target.insertTemplates(dao.templates())
            target.insertTransactions(dao.transactions())
            target.insertBudgets(dao.budgets())
            target.insertCalibrations(dao.calibrations())
            target.insertNetAssetSnapshots(dao.netAssetSnapshots())
        } finally {
            old.close()
        }
        val job = SupervisorJob()
        try {
            val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) {
                File(work, "datastore/settings.preferences_pb")
            }
            PreferencesManager(store).restore(prefs.snapshot())
        } finally {
            job.cancelAndJoin()
        }
        UpgradeSnapshot.ensure(context, AppDatabase.DB_NAME)
    }

    @Test fun upgradePreviewSkipsOnlyOverdueActiveSchedulesAndUndoRestoresAllRows() = runBlocking(Dispatchers.IO) {
        seed()
        val now = System.currentTimeMillis()
        val old = dao.templates().first()
        dao.insertTemplates(listOf(old.copy(id = 5, name = "暂停", isEnabled = false),
            old.copy(id = 6, name = "未来", nextDueDate = now + 90L * 86400000)))
        val original = rows()
        assertFalse(repo.recoveryState().hasUpgradeSnapshot)
        captureUpgradeSnapshot()
        assertTrue(repo.recoveryState().hasUpgradeSnapshot)
        val stale = repo.previewUpgradeSnapshot().getOrThrow()
        newerLedger()
        val later = rows()
        assertTrue(repo.restore(stale).isFailure)
        // 在旧账期预览，当时排到的下一期在确认时也已到期，必须重新预览。
        val expired = repo.previewUpgradeSnapshotAt(old.nextDueDate).getOrThrow()
        assertTrue(repo.restore(expired).exceptionOrNull()?.message.orEmpty().contains("到期"))
        val plan = repo.previewUpgradeSnapshot().getOrThrow()
        assertEquals(5, plan.current.transactions)
        assertEquals(4, plan.incoming.transactions)
        val change = checkNotNull(plan.upgradeSchedule).single()
        assertEquals(old.name, change.name)
        assertEquals(old.nextDueDate, change.due)
        assertTrue(change.next > now)
        assertEquals(later, rows())
        assertEquals(ThemeMode.LIGHT, prefs.snapshot().theme)
        assertFalse(repo.recoveryState().hasPrevious)

        val state = repo.restore(plan).getOrThrow()
        assertTrue(state.hasUpgradeSnapshot && state.hasPrevious)
        assertEquals(ThemeMode.DARK, prefs.snapshot().theme)
        val expected = original.templates.map { if (it.id == old.id) it.copy(nextDueDate = change.next) else it }
        assertEquals(original.copy(templates = expected), rows())
        assertTrue(db.recurringDao().getDueTemplates(System.currentTimeMillis()).first().isEmpty())
        val reopened = repository()
        val undo = reopened.previewPrevious().getOrThrow()
        assertNull(undo.upgradeSchedule)
        reopened.restore(undo).getOrThrow()
        assertEquals(later, rows())
        assertEquals(ThemeMode.LIGHT, prefs.snapshot().theme)
        assertEquals(original.templates, UpgradeSnapshot.read(context, AppDatabase.DB_NAME) { it.backupDao().templates() })
    }

    @Test fun previewIsImmutableAndUndoRestoresEveryTableAndSettings() = runBlocking(Dispatchers.IO) {
        seed()
        val original = rows()
        newerLedger()
        val later = rows()
        val plan = repo.preview(uri, null).getOrThrow()
        assertEquals(5, plan.current.transactions)
        assertEquals(4, plan.incoming.transactions)
        backup.writeText("{}") // 确认时不能重新打开已经变化的文件
        assertTrue(repo.restore(plan).getOrThrow().hasPrevious)
        assertEquals(original, rows())
        assertEquals(ThemeMode.DARK, prefs.snapshot().theme)
        assertTrue(repo.restore(plan).isFailure)
        val reopened = repository()
        reopened.restore(reopened.previewPrevious().getOrThrow()).getOrThrow()
        assertEquals(later, rows())
        assertEquals(ThemeMode.LIGHT, prefs.snapshot().theme)
    }

    @Test fun encryptedPreviewRejectsWrongPasswordAndDamageAndRoundTripsNewRows() = runBlocking(Dispatchers.IO) {
        seedV4()
        val original = rows()
        val password = " 合成账本 test 42 "
        val plain = backup.readBytes()
        assertTrue(repo.exportJson(uri, "   ").isFailure)
        assertArrayEquals(plain, backup.readBytes())
        repo.exportJson(uri, password).getOrThrow()
        val encrypted = backup.readBytes()
        assertArrayEquals("FBJZ2".toByteArray(), encrypted.copyOf(5))
        val stale = repo.preview(uri, password).getOrThrow()
        assertTrue(stale.differences.isEmpty())
        newerLedger()
        val later = rows()
        val points = dao.netAssetSnapshots()
        val cutoffs = dao.cutoffs()
        assertTrue(repo.restore(stale).isFailure)
        assertTrue(repo.preview(uri, null).isFailure)
        assertTrue(repo.preview(uri, password.trim()).isFailure)
        for (size in listOf(0, 4, 5, 31, 33, 48)) {
            backup.writeBytes(encrypted.copyOf(size))
            val failure = repo.preview(uri, password).exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertEquals(if (size >= 5) "加密备份不完整" else "旧版加密备份不完整", failure?.message)
        }
        backup.writeBytes(encrypted.copyOf(encrypted.size - 1))
        assertTrue(repo.preview(uri, password).isFailure)
        backup.writeBytes(encrypted.clone().apply { this[lastIndex] = (last().toInt() xor 1).toByte() })
        assertTrue(repo.preview(uri, password).isFailure)
        backup.writeBytes(plain.clone().apply { this[indexOfFirst { it < 0 }] = 0xff.toByte() })
        assertTrue(repo.preview(uri, null).isFailure)
        assertEquals(later, rows())
        assertEquals(points, dao.netAssetSnapshots())
        assertEquals(cutoffs, dao.cutoffs())
        assertEquals(ThemeMode.LIGHT, prefs.snapshot().theme)
        assertFalse(repo.recoveryState().hasPrevious)

        backup.writeBytes(encrypted)
        val plan = repo.preview(uri, password).getOrThrow()
        assertTrue(plan.differences.any { "移除流水 #25" in it && "20.00" in it })
        assertTrue(plan.differences.any { "账户 #7" in it && "-143.45 → -123.45" in it })
        assertTrue(plan.differences.any { "修改定期 #3" in it && "下次执行" in it })
        assertTrue(plan.differences.any { "主题 浅色 → 深色" in it })
        assertTrue(repo.restore(plan).getOrThrow().hasPrevious)
        assertEquals(original, rows())
        assertEquals(ThemeMode.DARK, prefs.snapshot().theme)
        val undo = repo.previewPrevious().getOrThrow()
        assertTrue(undo.differences.any { "新增流水 #25" in it })
        repo.restore(undo).getOrThrow()
        assertEquals(later, rows())
        assertEquals(ThemeMode.LIGHT, prefs.snapshot().theme)
    }

    @Test fun changedLocalCutoffAloneRequiresNewPreviewAndPreservesUndo() = runBlocking(Dispatchers.IO) {
        seed()
        newerLedger()
        val newer = rows()
        repo.restore(repo.preview(uri, null).getOrThrow()).getOrThrow()
        val plan = repo.previewPrevious().getOrThrow()
        val current = rows()
        val points = dao.netAssetSnapshots()
        val cutoff = dao.cutoffs().single()
        db.accountDao().protectSchedules(7, cutoff.protectedThrough + 1)
        assertTrue(repo.restore(plan).exceptionOrNull()?.message.orEmpty().contains("重新预览"))
        assertEquals(cutoff.protectedThrough + 1, dao.cutoffs().single().protectedThrough)
        assertEquals(current, rows())
        assertEquals(points, dao.netAssetSnapshots())
        repo.exportJson(uri, null).getOrThrow()
        assertFalse(JSONObject(backup.readText()).has("schedule_cutoffs"))
        repo.restore(repo.previewPrevious().getOrThrow()).getOrThrow()
        assertEquals(newer, rows())
    }

    @Test fun previewDistinguishesDuplicateNamesNullSplitsSoftDeletesAndChangedReferences() = runBlocking(Dispatchers.IO) {
        seedV4()
        dao.insertAccounts(listOf(fund(11, 0).copy(type = "LOAN", subType = "MORTGAGE",
            totalLoan = 30000, alreadyPaid = 12345, monthlyPayment = 678)))
        sample(21)
        repo.exportJson(uri, null).getOrThrow()
        val current = BackupJson.decode(backup.readText())
        val incoming = current.copy(
            accounts = current.accounts.reversed().map { row -> when (row.id) {
                7L -> row.copy(balance = 0)
                8L -> row.copy(balance = -1)
                10L -> row.copy(usedAmount = 3001, installmentAmount = 3999)
                11L -> row.copy(totalLoan = 30001, alreadyPaid = 12346, monthlyPayment = null)
                else -> row
            } },
            transactions = current.transactions.map { row -> when (row.id) {
                21L -> row.copy(usedPart = null, installmentPart = null)
                22L -> row.copy(usedPart = 1, installmentPart = 5999)
                23L -> row.copy(isDeleted = true, deletedAt = timestamp)
                24L -> row.copy(note = "补备注")
                33L -> row.copy(loanParentId = null, calibrationId = 0)
                else -> row
            } },
            categories = current.categories.map { if (it.id == 5L) it.copy(name = "交通") else it },
            budgets = current.budgets.map { if (it.id == 12L) it.copy(amount = 4001) else it },
            calibrations = current.calibrations.map { it.copy(reason = "补充说明") },
            netAssetSnapshots = current.netAssetSnapshots.map { if (it.localDate == "2024-02-21")
                it.copy(net = it.net + 1, fundTotal = it.fundTotal + 1) else it }
        )
        backup.writeText(BackupJson.encode(incoming))
        val changes = repo.preview(uri, null).getOrThrow().differences
        fun checkRow(key: String, vararg expected: String) {
            val row = changes.single { it.startsWith("修改$key") }
            expected.forEach { assertTrue("$row 缺少 $it", it in row) }
        }
        checkRow("账户 #7", "余额 -123.45 → 0.00")
        checkRow("账户 #8", "余额 200.00 → -0.01")
        checkRow("账户 #10", "非分期待还 30.00 → 30.01", "分期待还 40.00 → 39.99")
        checkRow("账户 #11", "贷款总额 300.00 → 300.01", "已还金额 123.45 → 123.46", "每月还款 6.78 → 未记录")
        checkRow("流水 #21", "已用 0.00 → 未记录", "分期 60.00 → 未记录")
        checkRow("流水 #22", "已用 0.00 → 0.01", "分期 60.00 → 59.99")
        checkRow("流水 #23", "正常 → 已删除")
        checkRow("流水 #24", "补备注")
        checkRow("流水 #33", "借贷原单 30 → 未记录", "校准序号")
        checkRow("分类 #5", "交通")
        checkRow("预算 #12", "40.00 → 40.01")
        checkRow("校准 #", "补充说明")
        checkRow("净资产记录 2024-02-21", "净资产 -170.00 → -169.99", "资金 76.55 → 76.56")
        assertEquals(13, changes.size)
        assertEquals(current.accounts, dao.accounts())
        assertEquals(current.transactions, dao.transactions())
        assertEquals(current.netAssetSnapshots, dao.netAssetSnapshots())
    }

    @Test fun legacyCbcFileKeepsUnknownRepaymentSplitAndLocalPreferences() = runBlocking(Dispatchers.IO) {
        seed()
        val legacy = legacyV1()
        // 旧版格式：16 字节盐、16 字节 IV、CBC 密文。只为合成夹具生成旧文件。
        val password = "synthetic-ledger-legacy"
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, 65_536, 256))
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key.encoded, "AES"))
        backup.writeBytes(salt + cipher.iv + cipher.doFinal(legacy.toString().toByteArray()))
        val before = rows()
        val plan = repo.preview(uri, password).getOrThrow()
        assertEquals(before, rows())
        assertTrue(plan.differences.none { "偏好设置" in it })
        assertTrue(plan.differences.any { "流水 #21" in it && "分期 60.00 → 未记录" in it })
        repo.restore(plan).getOrThrow()
        assertNull(dao.transactions().first().usedPart)
        assertNull(dao.transactions().first().installmentPart)
        assertEquals(ThemeMode.DARK, prefs.snapshot().theme)
        repo.restore(repo.previewPrevious().getOrThrow()).getOrThrow()
        assertEquals(before, rows())
    }

    @Test fun lateRoomFailureRollsBackAndKeepsThePriorUndoCopy() = runBlocking(Dispatchers.IO) {
        seed()
        val original = rows()
        newerLedger()
        val later = rows()
        repo.restore(repo.preview(uri, null).getOrThrow()).getOrThrow()
        val undo = repo.previewPrevious().getOrThrow()
        val sql = db.openHelper.writableDatabase
        sql.execSQL("CREATE TRIGGER fail_budget BEFORE INSERT ON budgets BEGIN SELECT RAISE(ABORT, 'stop'); END")
        assertTrue(repo.restore(undo).isFailure)
        assertEquals(original, rows())
        assertEquals(ThemeMode.DARK, prefs.snapshot().theme)
        sql.execSQL("DROP TRIGGER fail_budget")
        repo.restore(repo.previewPrevious().getOrThrow()).getOrThrow()
        assertEquals(later, rows())
    }

    @Test fun settingsFailureCanBeRetriedAfterReopeningWithoutReplayingLedger() = runBlocking(Dispatchers.IO) {
        seed()
        val original = rows()
        newerLedger()
        store.fail = true
        val result = repo.restore(repo.preview(uri, null).getOrThrow()).getOrThrow()
        assertTrue(result.preferencesPending)
        assertEquals(original, rows())
        assertEquals(ThemeMode.LIGHT, prefs.snapshot().theme)
        store.fail = false
        db.accountDao().updateBalance(7, 123, timestamp + 100)
        val reopened = repository()
        reopened.retryPreferences().getOrThrow()
        assertFalse(reopened.recoveryState().preferencesPending)
        assertEquals(ThemeMode.DARK, prefs.snapshot().theme)
        assertEquals(10_123L, dao.accounts().first().balance)
    }

    @Test fun incompleteAmbiguousOrStaleRestoreNeverWrites() = runBlocking(Dispatchers.IO) {
        seed()
        val source = backup.readText()
        val plan = repo.preview(uri, null).getOrThrow()
        newerLedger()
        val later = rows()
        assertTrue(repo.restore(plan).isFailure)
        suspend fun invalid(change: (JSONObject) -> Unit) {
            backup.writeText(JSONObject(source).apply(change).toString())
            assertTrue(repo.preview(uri, null).isFailure)
        }
        invalid { it.getJSONArray("transactions").getJSONObject(2).put("account_id", 1000) }
        invalid { it.getJSONArray("accounts").getJSONObject(1).put("id", 7) }
        invalid { it.getJSONArray("accounts").getJSONObject(3).remove("installment_amount") }
        invalid { it.getJSONObject("preferences").put("month_start_day", "oops") }
        invalid { it.getJSONObject("counts").put("transactions", 0) }
        invalid { it.put("schema_version", 999) }
        invalid { it.remove("budgets") }
        assertEquals(later, rows())
        assertEquals(ThemeMode.LIGHT, prefs.snapshot().theme)
        assertFalse(repo.recoveryState().hasPrevious)
    }

    @Test fun rejectsBrokenSplitsAndImpossibleTransactionFieldsBeforeRestore() = runBlocking(Dispatchers.IO) {
        seed()
        val original = rows()
        val json = backup.readText()
        suspend fun reject(table: String, index: Int, key: String, value: Any) {
            val root = JSONObject(json)
            root.getJSONArray(table).getJSONObject(index).put(key, value)
            backup.writeText(root.toString())
            assertTrue("必须拒绝 $table.$key=$value", repo.preview(uri, null).isFailure)
        }
        reject("accounts", 0, "type", "INVALID")
        reject("transactions", 0, "type", "INVALID")
        reject("transactions", 2, "fee", 1)
        reject("transactions", 2, "target_account_id", 7)
        reject("transactions", 0, "installment_part", JSONObject.NULL)
        reject("transactions", 0, "used_part", 100)
        reject("transactions", 3, "used_part", 0)
        assertEquals(original, rows())
        assertFalse(repo.recoveryState().hasPrevious)
    }

    @Test fun versionTwoPreservesRepaymentAndStopsBudgetInheritanceInExportMonth() = runBlocking(Dispatchers.IO) {
        seed()
        val old = legacy(2).apply {
            put("exported_at", LocalDate.of(2024, 3, 15).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
            remove("counts")
            getJSONArray("budgets").remove(1)
            getJSONObject("preferences").put("budget_mode", "NONE")
        }
        backup.writeText(old.toString())
        repo.restore(repo.preview(uri, null).getOrThrow()).getOrThrow()
        val marker = dao.budgets().single { it.yearMonth == "2024-03" }
        assertNull(marker.categoryId)
        assertEquals(0L, marker.amount)
        assertEquals(6_000L, dao.transactions().first().installmentPart)
    }

    @Test fun csvBeginsWithUtf8BomAndIncludesHistoricalNames() = runBlocking(Dispatchers.IO) {
        seed()
        val file = File(work, "report.csv")
        repo.exportCsv(Uri.fromFile(file), 0, timestamp + 1).getOrThrow()
        val bytes = file.readBytes()
        assertArrayEquals(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()), bytes.copyOf(3))
        assertTrue(String(bytes, Charsets.UTF_8).contains("地铁"))
    }

    @Test fun versionOneKeepsUnknownRepaymentSplitAndNeverGuessesMissingReferences() = runBlocking(Dispatchers.IO) {
        seed()
        val old = legacyV1()
        backup.writeText(old.toString())
        val plan = repo.preview(uri, null).getOrThrow()
        assertTrue(plan.warnings.any { "拆分" in it })
        repo.restore(plan).getOrThrow()
        assertNull(dao.transactions().first().usedPart)
        assertNull(dao.transactions().first().installmentPart)
        old.getJSONArray("accounts").remove(2)
        backup.writeText(old.toString())
        assertTrue(repo.preview(uri, null).isFailure)
    }

    private suspend fun sample(day: Int) {
        val time = Instant.parse("2024-02-${day}T03:04:05Z")
        NetAssetRecorder.capture(db, SnapshotSource.OPEN, Clock.fixed(time, ZoneId.of("Asia/Shanghai")))
    }

    @Test fun versionFiveReplacesTheWholeCurveAndUndoRecoversOnlyThePreviousLedger() = runBlocking(Dispatchers.IO) {
        seed()
        sample(21)
        val incoming = dao.netAssetSnapshots().single()
        repo.exportJson(uri, null).getOrThrow()
        val json = JSONObject(backup.readText())
        assertEquals(5, json.getInt("schema_version"))
        assertEquals(1, json.getJSONObject("counts").getInt("net_asset_snapshots"))
        assertEquals(listOf(incoming), BackupJson.decode(json.toString()).netAssetSnapshots)
        newerLedger()
        dao.clearNetAssetSnapshots()
        sample(23)
        val stale = repo.preview(uri, null).getOrThrow()
        sample(24) // 只有历史发生变化，确认也必须失败。
        val previous = dao.netAssetSnapshots()
        assertTrue(repo.restore(stale).isFailure)
        assertEquals(previous, dao.netAssetSnapshots())
        assertFalse(repo.recoveryState().hasPrevious)

        val plan = repo.preview(uri, null).getOrThrow()
        assertEquals(2, plan.current.netAssetSnapshots)
        assertEquals(1, plan.incoming.netAssetSnapshots)
        val before = System.currentTimeMillis()
        repo.restore(plan).getOrThrow()
        val restored = dao.netAssetSnapshots()
        assertEquals(listOf(incoming), restored.dropLast(1))
        assertEquals(23_000L, restored.last().net)
        assertEquals("RESTORE", restored.last().source)
        assertTrue(restored.last().capturedAt >= before)
        val reopened = repository()
        val undo = reopened.previewPrevious().getOrThrow()
        assertEquals(2, undo.incoming.netAssetSnapshots)
        reopened.restore(undo).getOrThrow()
        val undone = dao.netAssetSnapshots()
        assertEquals(previous, undone.dropLast(1))
        assertEquals(21_000L, undone.last().net)
        assertEquals("RESTORE", undone.last().source)
    }

    @Test fun upgradeCopyPreservesOriginalSamplesAndSnapshotInsertFailureRollsBackReplacement() = runBlocking(Dispatchers.IO) {
        seed()
        sample(21)
        val initial = dao.netAssetSnapshots().single()
        captureUpgradeSnapshot()
        newerLedger()
        dao.clearNetAssetSnapshots()
        sample(25)
        val originalRows = rows()
        val originalCurve = dao.netAssetSnapshots()
        val plan = repo.previewUpgradeSnapshot().getOrThrow()
        assertEquals(1, plan.incoming.netAssetSnapshots)
        val sql = db.openHelper.writableDatabase
        sql.execSQL("""CREATE TRIGGER fail_import BEFORE INSERT ON net_asset_snapshots
            BEGIN SELECT RAISE(ABORT, 'stop'); END""")
        assertTrue(repo.restore(plan).isFailure)
        assertEquals(originalRows, rows())
        assertEquals(originalCurve, dao.netAssetSnapshots())
        assertFalse(repo.recoveryState().hasPrevious)
        sql.execSQL("DROP TRIGGER fail_import")
        repo.restore(repo.previewUpgradeSnapshot().getOrThrow()).getOrThrow()
        assertEquals(listOf(initial), dao.netAssetSnapshots().dropLast(1))
        assertEquals(listOf(initial), UpgradeSnapshot.read(context, AppDatabase.DB_NAME) { it.backupDao().netAssetSnapshots() })
        repo.restore(repo.previewPrevious().getOrThrow()).getOrThrow()
        assertEquals(originalRows, rows())
        assertEquals(originalCurve, dao.netAssetSnapshots().dropLast(1))
    }

    @Test fun invalidSnapshotsNeverReachTheReplacementTransaction() = runBlocking(Dispatchers.IO) {
        seed()
        sample(21)
        repo.exportJson(uri, null).getOrThrow()
        val original = backup.readText()
        val before = rows()
        val history = dao.netAssetSnapshots()
        suspend fun reject(change: (JSONObject, JSONObject) -> Unit) {
            val root = JSONObject(original)
            change(root, root.getJSONArray("net_asset_snapshots").getJSONObject(0))
            backup.writeText(root.toString())
            assertTrue(repo.preview(uri, null).isFailure)
        }
        reject { root, _ -> root.put("schema_version", 4) }
        reject { root, _ -> root.getJSONObject("counts").put("net_asset_snapshots", 0) }
        reject { root, _ -> root.remove("net_asset_snapshots") }
        reject { root, row ->
            root.getJSONArray("net_asset_snapshots").put(row)
            root.getJSONObject("counts").put("net_asset_snapshots", 2)
        }
        reject { _, row -> row.put("net", 23_001) }
        reject { _, row -> row.put("net", 23_000.1) }
        reject { _, row -> row.put("fund_total", Long.MAX_VALUE).put("investment_total", 1) }
        reject { _, row -> row.put("source", "UNKNOWN") }
        reject { _, row -> row.put("local_date", "2024-02-20") }
        reject { _, row -> row.put("zone_id", "invalid") }
        reject { _, row -> row.put("offset_minutes", 0) }
        reject { root, row -> root.put("exported_at", row.getLong("captured_at") - 1) }
        reject { root, row ->
            val future = Instant.parse("2088-08-08T01:02:03Z").toEpochMilli()
            root.put("exported_at", future)
            row.put("captured_at", future).put("local_date", "2088-08-08")
        }
        assertEquals(before, rows())
        assertEquals(history, dao.netAssetSnapshots())
        assertFalse(repo.recoveryState().hasPrevious)
    }

    @Test fun oldBackupDiscardsOtherLedgerHistoryEvenIfRecordingRestorePointFails() = runBlocking(Dispatchers.IO) {
        seed()
        backup.writeText(legacy(4).toString())
        val incoming = rows()
        newerLedger()
        sample(21)
        val outgoing = rows()
        val oldPoint = dao.netAssetSnapshots().single()
        val sql = db.openHelper.writableDatabase
        sql.execSQL("""CREATE TRIGGER fail_record BEFORE INSERT ON net_asset_snapshots
            WHEN NEW.source = 'RESTORE' BEGIN SELECT RAISE(ABORT, 'stop'); END""")
        val plan = repo.preview(uri, null).getOrThrow()
        assertEquals(0, plan.incoming.netAssetSnapshots)
        assertTrue(repo.restore(plan).getOrThrow().hasPrevious)
        assertEquals(incoming, rows())
        assertTrue(dao.netAssetSnapshots().isEmpty())
        sql.execSQL("DROP TRIGGER fail_record")
        repo.restore(repo.previewPrevious().getOrThrow()).getOrThrow()
        assertEquals(outgoing, rows())
        assertEquals(oldPoint, dao.netAssetSnapshots().first())
    }

    private suspend fun calibrateCash(amount: Long) {
        val accounts = AccountRepositoryImpl(db)
        val cash = checkNotNull(accounts.getActiveByIdOnce(7))
        accounts.update(cash, cash.copy(balance = amount), "手动对账")
    }

    private suspend fun seedV4() {
        seed()
        calibrateCash(-12345)
        val calibration = dao.calibrations().single().id
        val principal = TransactionEntity(id = 30, type = "LOAN_LEND", amount = 5000, accountId = 7,
            transactionDate = timestamp, createdAt = timestamp, updatedAt = timestamp,
            counterparty = "甲", calibrationId = calibration)
        val payment = principal.copy(id = 31, type = "LOAN_BORROW", amount = 3000, loanParentId = 30)
        dao.insertTransactions(listOf(principal, payment, payment.copy(id = 32, amount = 2000),
            payment.copy(id = 33, isDeleted = true, deletedAt = timestamp)))
        repo.exportJson(uri, null).getOrThrow()
    }

    @Test fun versionFourPreservesAuditAndPartialPaymentsThroughRestoreAndUndo() = runBlocking(Dispatchers.IO) {
        seedV4()
        val expected = rows()
        val root = legacy(4)
        backup.writeText(root.toString())
        assertEquals(4, root.getInt("schema_version"))
        assertEquals(1, root.getJSONObject("counts").getInt("calibrations"))
        val log = root.getJSONArray("calibrations").getJSONObject(0)
        assertEquals("手动对账", log.getString("reason"))
        assertEquals(10000L, log.getLong("before_value"))
        assertEquals(-12345L, log.getLong("after_value"))
        val partial = root.getJSONArray("transactions").getJSONObject(5)
        assertEquals(30L, partial.getLong("loan_parent_id"))
        assertEquals(log.getLong("id"), partial.getLong("calibration_id"))
        calibrateCash(0)
        val later = rows()
        val plan = repo.preview(uri, null).getOrThrow()
        assertEquals(1, plan.incoming.calibrations)
        assertEquals(2, plan.current.calibrations)
        assertEquals(0, plan.incoming.netAssetSnapshots)
        repo.restore(plan).getOrThrow()
        val firstPoint = dao.netAssetSnapshots().single()
        assertEquals("RESTORE", firstPoint.source)
        assertEquals(655L, firstPoint.net)
        assertEquals(expected, rows())
        val reopened = repository()
        reopened.restore(reopened.previewPrevious().getOrThrow()).getOrThrow()
        assertEquals(later, rows())
    }

    @Test fun restoredOldDuesNeverDebitTheRestoredBalanceButNextDueStillPosts() = runBlocking(Dispatchers.IO) {
        seed()
        val plan = repo.preview(uri, null).getOrThrow()
        assertTrue(plan.warnings.any { "不会自动补扣" in it })
        repo.restore(plan).getOrThrow()
        val before = rows()
        val accounts = AccountRepositoryImpl(db)
        val runner = RoomTransactionRunner(db)
        val recurring = RecurringRepositoryImpl(db.recurringDao())
        val insert = InsertTransactionUseCase(TransactionRepositoryImpl(db.transactionDao()), BalanceAdjuster(accounts), runner)
        val execute = ExecuteRecurringUseCase(recurring, accounts, insert, runner)
        val cutoff = checkNotNull(recurring.protectedThrough(3))
        assertEquals(0, execute(cutoff).single().posted)
        val next = checkNotNull(recurring.find(3)).nextDueDate
        assertTrue(next > cutoff)
        assertEquals(before.accounts, dao.accounts())
        assertEquals(before.transactions, dao.transactions())
        assertEquals(1, execute(next).single().posted)
        assertEquals(4_000L, accounts.getByIdOnce(7)!!.balance)
        assertTrue(execute(next).isEmpty())
    }

    @Test fun versionThreeKeepsNullDebtAndDeletedRowsWithoutFabricatingHistory() = runBlocking(Dispatchers.IO) {
        seed()
        dao.insertAccounts(listOf(fund(11, 0).copy(type = "CREDIT", subType = "CREDIT_CARD"),
            fund(12, 0).copy(type = "LOAN", subType = "MORTGAGE", totalLoan = 15000)))
        dao.insertTransactions(listOf(dao.transactions().first().copy(id = 27, isDeleted = true, deletedAt = timestamp)))
        val original = rows()
        repo.exportJson(uri, null).getOrThrow()
        val old = legacy(3).apply {
            remove("calibrations")
            getJSONObject("counts").remove("calibrations")
            val transactions = getJSONArray("transactions")
            for (index in 0 until transactions.length()) {
                transactions.getJSONObject(index).remove("loan_parent_id")
                transactions.getJSONObject(index).remove("calibration_id")
            }
        }
        backup.writeText(old.toString())
        newerLedger()
        val plan = repo.preview(uri, null).getOrThrow()
        assertEquals(0, plan.incoming.calibrations)
        repo.restore(plan).getOrThrow()
        assertEquals(original, rows())
        assertTrue(db.transactionDao().getAllActiveList().none { it.id == 27L })
        assertTrue(db.accountDao().getAllActiveList().none { it.id == 9L })
        assertNull(dao.accounts().single { it.id == 11L }.usedAmount)
        assertNull(dao.accounts().single { it.id == 11L }.installmentAmount)
        assertNull(dao.accounts().single { it.id == 12L }.alreadyPaid)
    }

    @Test fun calibrationAfterPreviewOrRestorePreventsStaleReplacementEvenWhenBalanceReturns() = runBlocking(Dispatchers.IO) {
        seed()
        val stale = repo.preview(uri, null).getOrThrow()
        calibrateCash(0)
        calibrateCash(10000)
        val later = rows()
        assertTrue(repo.restore(stale).isFailure)
        assertEquals(later, rows())
        assertFalse(repo.recoveryState().hasPrevious)
        repo.restore(repo.preview(uri, null).getOrThrow()).getOrThrow()
        val undo = repo.previewPrevious().getOrThrow()
        calibrateCash(123456)
        val calibrated = rows()
        assertTrue(repo.restore(undo).isFailure)
        assertTrue(repository().previewPrevious().exceptionOrNull()?.message.orEmpty().contains("校准"))
        assertEquals(calibrated, rows())
    }

    @Test fun invalidCalibrationAndOverpaymentAreRejectedBeforeAnyWrite() = runBlocking(Dispatchers.IO) {
        seedV4()
        val source = backup.readText()
        val before = rows()
        suspend fun reject(change: (JSONObject) -> Unit) {
            backup.writeText(JSONObject(source).apply(change).toString())
            assertTrue(repo.preview(uri, null).isFailure)
        }
        reject { it.getJSONArray("calibrations").getJSONObject(0).put("account_id", 999) }
        reject { it.getJSONArray("calibrations").getJSONObject(0).put("field", "used_amount") }
        reject { it.getJSONArray("calibrations").getJSONObject(0).put("account_id", 8) }
        reject { it.getJSONArray("transactions").getJSONObject(5).put("calibration_id", 999) }
        reject { it.getJSONArray("transactions").getJSONObject(5).put("loan_parent_id", 999) }
        reject { it.getJSONArray("transactions").getJSONObject(6).put("amount", 2001) }
        reject { it.getJSONArray("transactions").getJSONObject(4).put("is_deleted", true) }
        reject { it.getJSONArray("transactions").getJSONObject(5).remove("loan_parent_id") }
        reject { it.getJSONObject("counts").put("calibrations", 0) }
        assertEquals(before, rows())
        assertFalse(repo.recoveryState().hasPrevious)
    }

    @Test fun versionThreeCannotSilentlyDiscardNewerCalibrationOrPaymentFields() = runBlocking(Dispatchers.IO) {
        seedV4()
        val original = rows()
        val root = legacy(3)
        val payments = root.getJSONArray("transactions")
        for (i in 0 until payments.length()) {
            payments.getJSONObject(i).remove("loan_parent_id")
            payments.getJSONObject(i).remove("calibration_id")
        }
        suspend fun reject() {
            backup.writeText(root.toString())
            assertTrue(repo.preview(uri, null).isFailure)
        }
        reject()
        root.remove("calibrations")
        root.getJSONObject("counts").remove("calibrations")
        val payment = payments.getJSONObject(5)
        payment.put("loan_parent_id", 30)
        reject()
        payment.remove("loan_parent_id")
        payment.put("calibration_id", 1)
        reject()
        assertEquals(original, rows())
    }
}
