package com.example.fangbianjizhang.data.repository

import com.example.fangbianjizhang.data.local.datastore.RecordShortcuts
import java.security.MessageDigest
import android.content.Context
import android.net.Uri
import androidx.sqlite.db.SimpleSQLiteQuery
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.UpgradeSnapshot
import com.example.fangbianjizhang.data.local.db.dao.BackupDao
import com.example.fangbianjizhang.data.local.db.dao.TransactionDao
import com.example.fangbianjizhang.data.local.db.entity.ScheduleCutoff
import com.example.fangbianjizhang.domain.model.Frequency
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.AutoBackupFrequency
import com.example.fangbianjizhang.domain.repository.AutoBackupState
import com.example.fangbianjizhang.domain.repository.BackupRepository
import com.example.fangbianjizhang.domain.repository.LedgerCheck
import com.example.fangbianjizhang.domain.repository.RecoveryState
import com.example.fangbianjizhang.domain.repository.RestorePlan
import com.example.fangbianjizhang.domain.repository.RestoreScheduleChange
import com.example.fangbianjizhang.domain.repository.SnapshotSource
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import com.example.fangbianjizhang.domain.usecase.recurring.RecurringSchedule
import com.example.fangbianjizhang.util.AmountFormatter
import com.example.fangbianjizhang.worker.AutoBackupSchedule
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject

class BackupRepositoryImpl internal constructor(
    private val context: Context,
    private val dao: BackupDao,
    private val transactionDao: TransactionDao,
    private val prefs: PreferencesManager,
    private val runner: TransactionRunner,
    automaticFiles: Lazy<AutoBackupFiles>
) : BackupRepository {
    @Inject constructor(@ApplicationContext context: Context, dao: BackupDao, transactionDao: TransactionDao,
        prefs: PreferencesManager, runner: TransactionRunner) : this(context, dao, transactionDao, prefs, runner,
        lazy { AutoBackupFiles(File(context.noBackupFilesDir, "ledger-auto-backup")) })

    private val mutex = Mutex()
    private val automatic by automaticFiles
    private val revision = MutableStateFlow(0L)
    override val autoBackupRevision = revision.asStateFlow()
    private val copies by lazy { RecoveryFiles(File(context.noBackupFilesDir, "ledger-recovery")) }

    private suspend fun <T> onIo(block: suspend () -> T): Result<T> = withContext(Dispatchers.IO) {
        try {
            Result.success(mutex.withLock { block() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun snapshot() = LedgerSnapshot(
        dao.accounts(), dao.categories(), dao.transactions(), dao.budgets(), dao.templates(), prefs.snapshot(),
        calibrations = dao.calibrations(), netAssetSnapshots = dao.netAssetSnapshots()
    )

    override suspend fun checkLedger(): LedgerCheck = onIo {
        // 和恢复共用互斥及事务队列。只读同一时点的各表，不请求采样、不导出副本。
        val (data, cutoffs) = runner {
            if (dao.storageCheck(SimpleSQLiteQuery("PRAGMA quick_check(1)")).singleOrNull() != "ok") {
                return@runner null
            }
            snapshot() to dao.cutoffs()
        } ?: return@onIo LedgerCheck.STORAGE_ERROR

        // 软删除的模板仍可有保护点。校准或恢复后，下期早于保护点也是正常状态。
        val templates = data.templates.mapTo(hashSetOf()) { it.id }
        if (cutoffs.any { it.templateId !in templates || it.protectedThrough <= 0 }) {
            return@onIo LedgerCheck.INVALID_CUTOFF
        }
        val warnings = try {
            data.validate()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return@onIo LedgerCheck.INVALID_RECORD
        }
        // 本机快照总有偏好，唯一兼容提示为旧还款已用和分期均未记录。
        if (warnings.isEmpty()) LedgerCheck.OK else LedgerCheck.LEGACY_REPAYMENT
    }.getOrDefault(LedgerCheck.UNAVAILABLE)

    override suspend fun autoBackupState(): AutoBackupState = withContext(Dispatchers.IO) {
        mutex.withLock {
            automatic.state(AutoBackupSchedule.frequency(context), AutoBackupSchedule.lastError(context))
        }
    }

    override suspend fun setAutoBackupFrequency(frequency: AutoBackupFrequency): Result<Unit> = onIo {
        try {
            AutoBackupSchedule.reconcile(context, frequency)
        } finally {
            revision.value++
        }
    }

    override suspend fun createAutoBackup(): Result<Unit> = saveAutomatic(null)

    override suspend fun runScheduledBackup(frequency: AutoBackupFrequency): Result<Unit> = saveAutomatic(frequency)

    private suspend fun saveAutomatic(expected: AutoBackupFrequency?): Result<Unit> = onIo {
        if (expected != null && (expected == AutoBackupFrequency.OFF ||
                AutoBackupSchedule.frequency(context) != expected)) return@onIo
        try {
            // 与记账共用 Room 的事务队列。耗时的写文件和回读不占用数据库事务。
            val data = runner { snapshot() }
            automatic.publish(data)
            AutoBackupSchedule.record(context, null)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val message = (e as? AutoBackupProblem)?.message ?: "本机备份失败，请检查存储空间及账本状态"
            AutoBackupSchedule.record(context, message)
            if (e is AutoBackupProblem) throw e
            throw AutoBackupProblem(message, cause = e)
        } finally {
            revision.value++
        }
    }

    override suspend fun previewAutoBackup(id: String): Result<RestorePlan> = onIo {
        planFor(automatic.read(id))
    }

    override suspend fun exportJson(outputUri: Uri, password: String?): Result<Unit> = onIo {
        require(password == null || password.isNotBlank()) { "备份密码不能为空" }
        val snapshot = runner { snapshot() }
        snapshot.validate()
        val json = BackupJson.encode(snapshot)
        val bytes = if (password == null) json.toByteArray() else encrypt(json, password)
        checkSize(bytes.size.toLong())
        context.contentResolver.openOutputStream(outputUri, "wt")?.use { it.write(bytes) }
            ?: error("无法打开输出文件")
    }

    private class Plan(
        val before: LedgerSnapshot,
        val data: LedgerSnapshot,
        val cutoffs: List<ScheduleCutoff>,
        override val upgradeSchedule: List<RestoreScheduleChange>? = null
    ) : RestorePlan {
        override val current = before.counts
        override val incoming = data.counts
        override val exportedAt = data.exportedAt
        override val warnings = data.validate() + if (upgradeSchedule == null && data.templates.any {
            it.isEnabled && !it.isDeleted && it.nextDueDate <= System.currentTimeMillis()
        }) listOf("恢复前已到期的定期扣款不会自动补扣，请核对后按需手动补记。") else emptyList()
        override val differences = restoreDifferences(before, data)
        var confirmed = false
    }

    override suspend fun preview(inputUri: Uri, password: String?): Result<RestorePlan> = onIo {
        val bytes = context.contentResolver.openInputStream(inputUri)?.use { readBytesLimited(it) }
            ?: error("无法打开备份文件")
        val json = if (password == null) bytes.decodeToString(throwOnInvalidSequence = true) else decrypt(bytes, password)
        prepare(json)
    }

    override suspend fun previewPrevious(): Result<RestorePlan> = onIo {
        val file = copies.latest() ?: error("没有可恢复的本机副本")
        val plan = prepare(file.inputStream().use { readBytesLimited(it).decodeToString(throwOnInvalidSequence = true) })
        val expected = copies.expectedBaseline(file)
        check(if (expected == null) plan.before.calibrations.isEmpty() else expected == baseline(plan.before)) {
            "恢复后又手动校准过账户，不能撤销恢复。请先导出当前账本并核对。"
        }
        plan
    }

    override suspend fun previewUpgradeSnapshot(): Result<RestorePlan> =
        previewUpgradeSnapshotAt(System.currentTimeMillis())

    internal suspend fun previewUpgradeSnapshotAt(cutoff: Long): Result<RestorePlan> = onIo {
        val name = AppDatabase.DB_NAME
        check(UpgradeSnapshot.exists(context, name)) { "没有升级前快照" }
        val preferences = UpgradeSnapshot.preferences(context, name)
        val capturedAt = UpgradeSnapshot.capturedAt(context, name)
        val changes = mutableListOf<RestoreScheduleChange>()
        val incoming = UpgradeSnapshot.read(context, name) { db ->
            val source = db.backupDao()
            // 只改待确认的内存副本；自动保留的升级原件和当前账本都不动。
            val templates = source.templates().map { row ->
                if (!row.isEnabled || row.isDeleted || row.nextDueDate > cutoff) return@map row
                val next = RecurringSchedule.firstAfter(Frequency.valueOf(row.frequency), row.dayOfMonth,
                    row.dayOfWeek, row.intervalDays, row.nextDueDate, cutoff)
                changes += RestoreScheduleChange(row.name, row.nextDueDate, next)
                row.copy(nextDueDate = next)
            }
            LedgerSnapshot(source.accounts(), source.categories(), source.transactions(), source.budgets(),
                templates, preferences, capturedAt, source.calibrations(), source.netAssetSnapshots())
        }
        planFor(incoming, changes)
    }

    private fun baseline(data: LedgerSnapshot): String {
        val rows = BackupJson.calibrationRows(data.calibrations.sortedBy { it.id })
        val hash = MessageDigest.getInstance("SHA-256").digest(rows.toString().toByteArray())
        return android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP)
    }

    private suspend fun prepare(json: String): Plan = planFor(BackupJson.decode(json))

    private suspend fun planFor(data: LedgerSnapshot, changes: List<RestoreScheduleChange>? = null): Plan {
        // 截止点只参与本机确认前重验，不写入备份，也不采用外部文件提供的截止点。
        val (before, cutoffs) = runner { snapshot() to dao.cutoffs() }
        return Plan(before, data, cutoffs, changes)
    }

    private fun localState() = copies.state().copy(
        hasUpgradeSnapshot = UpgradeSnapshot.exists(context, AppDatabase.DB_NAME)
    )

    override suspend fun recoveryState(): RecoveryState = withContext(Dispatchers.IO) {
        mutex.withLock { localState() }
    }

    override suspend fun restore(plan: RestorePlan): Result<RecoveryState> = onIo {
        require(plan is Plan && !plan.confirmed) { "请重新预览备份" }
        plan.confirmed = true
        plan.before.validate()
        val original = BackupJson.encode(plan.before).toByteArray()
        checkSize(original.size.toLong())
        // 用户已经确认；完成提交和偏好交接，避免退出设置页时只做一半。
        withContext(NonCancellable) {
            val hasUpgrade = UpgradeSnapshot.exists(context, AppDatabase.DB_NAME)
            val copy = copies.stage(original, plan.data.preferences, baseline(plan.data))
            try {
                runner {
                    val before = plan.before
                    check(dao.accounts() == before.accounts && dao.categories() == before.categories &&
                        dao.transactions() == before.transactions && dao.templates() == before.templates &&
                        dao.budgets() == before.budgets && dao.calibrations() == before.calibrations &&
                        dao.netAssetSnapshots() == before.netAssetSnapshots && dao.cutoffs() == plan.cutoffs &&
                        prefs.snapshot() == before.preferences) {
                        "预览后账本或设置已变化，请重新预览"
                    }
                    if (plan.upgradeSchedule != null) {
                        val now = System.currentTimeMillis()
                        check(plan.data.templates.none { it.isEnabled && !it.isDeleted && it.nextDueDate <= now }) {
                            "预览后已有定期扣款到期，请重新预览升级前快照"
                        }
                    }
                    plan.data.checkSnapshotTimes(System.currentTimeMillis())
                    replace(plan.data)
                    runner.requestSnapshot(SnapshotSource.RESTORE)
                }
            } catch (e: Throwable) {
                copies.discard(copy)
                throw e
            }
            // 事务已提交。任一收尾步骤失败都不能跳过其他步骤，或让用户误以为需要再次替换。
            val cleared = try { RecordShortcuts.clear(context); true } catch (_: Exception) { false }
            val pruned = try { copies.prune(copy) } catch (_: Exception) { false }
            val applied = try {
                prefs.restore(plan.data.preferences)
                copies.clearPending(copy)
                true
            } catch (_: Exception) { false }
            RecoveryState(hasPrevious = true, preferencesPending = !applied, hasUpgradeSnapshot = hasUpgrade,
                cleanupPending = !cleared || !pruned)
        }
    }

    private suspend fun replace(data: LedgerSnapshot) {
        dao.clearNetAssetSnapshots()
        dao.clearCutoffs()
        dao.clearCalibrations()
        dao.clearTransactions()
        dao.clearTemplates()
        dao.clearBudgets()
        dao.clearCategories()
        dao.clearAccounts()
        dao.insertAccounts(data.accounts)
        dao.insertCategories(data.categories)
        dao.insertTemplates(data.templates)
        dao.insertTransactions(data.transactions)
        dao.insertCalibrations(data.calibrations)
        dao.protectRestoredSchedules(System.currentTimeMillis())
        dao.insertBudgets(data.budgets)
        dao.insertNetAssetSnapshots(data.netAssetSnapshots)
    }

    override suspend fun retryPreferences(): Result<Unit> = onIo {
        val file = copies.latest() ?: error("未找到待恢复的设置")
        prefs.restore(copies.readPending(file))
        copies.clearPending(file)
    }

    private fun checkSize(size: Long) {
        require(size <= MAX_IMPORT_BYTES) { "备份文件超过 50 MB" }
    }

    private fun readBytesLimited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) {
            val n = input.read(buf)
            if (n == -1) break
            checkSize(out.size().toLong() + n)
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    override suspend fun exportCsv(outputUri: Uri, start: Long, end: Long): Result<Unit> =
        onIo {
            val (transactions, categories, accounts) = runner {
                Triple(transactionDao.getByDateRangeList(start, end),
                    dao.categories().associateBy { it.id }, dao.accounts().associateBy { it.id })
            }
            context.contentResolver.openOutputStream(outputUri, "wt")?.use { os ->
                BufferedWriter(OutputStreamWriter(os, Charsets.UTF_8)).use { w ->
                    w.write("\uFEFF") // BOM for Excel
                    w.write("日期,类型,金额,分类,账户,备注,对方,转入账户,手续费\n")
                    for (t in transactions) {
                        val cat = t.categoryId?.let { categories[it]?.name } ?: ""
                        val acc = accounts[t.accountId]?.name ?: ""
                        val amt = AmountFormatter.toDisplay(t.amount)
                        val typeLabel = runCatching { TransactionType.valueOf(t.type).displayLabel(t.loanParentId) }
                            .getOrDefault(t.type)
                        val date = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA)
                            .format(java.util.Date(t.transactionDate))
                        w.write(
                            listOf(
                                date, typeLabel, amt,
                                csvField(cat), csvField(acc),
                                csvField(t.note), csvField(t.counterparty),
                                csvField(t.targetAccountId?.let { accounts[it]?.name }),
                                AmountFormatter.toDisplay(t.fee)
                            ).joinToString(",") + "\n"
                        )
                    }
                }
            } ?: error("无法打开输出文件")
        }

    /**
     * CSV 字段转义：双引号包裹 + 引号翻倍，含逗号/换行不再错列；
     * = + - @ 开头的内容前置单引号，防止 Excel 公式注入
     */
    private fun csvField(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val guarded = if (raw.first() in "=+-@") "'$raw" else raw
        return "\"${guarded.replace("\"", "\"\"")}\""
    }

    // ---------- 加密 ----------
    // 新格式：AES-GCM（带认证标签，篡改密文会解密失败而不是解出乱码数据）
    // 旧格式（无魔数前缀）：AES-CBC，仅保留解密兼容

    private fun encrypt(data: String, password: String): ByteArray {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt, GCM_ITERATIONS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(data.toByteArray())
        return GCM_MAGIC + salt + iv + encrypted
    }

    private fun decrypt(data: ByteArray, password: String): String {
        val isGcm = data.size >= GCM_MAGIC.size &&
            data.copyOfRange(0, GCM_MAGIC.size).contentEquals(GCM_MAGIC)
        return if (isGcm) {
            val base = GCM_MAGIC.size
            require(data.size >= base + 16 + 12 + 16) { "加密备份不完整" }
            val salt = data.copyOfRange(base, base + 16)
            val iv = data.copyOfRange(base + 16, base + 28)
            val encrypted = data.copyOfRange(base + 28, data.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                deriveKey(password, salt, GCM_ITERATIONS),
                GCMParameterSpec(128, iv)
            )
            cipher.doFinal(encrypted).decodeToString(throwOnInvalidSequence = true)
        } else {
            // 旧版 CBC 备份兼容：盐、IV 和至少一个完整数据块。
            require(data.size >= 48 && (data.size - 32) % 16 == 0) { "旧版加密备份不完整" }
            val salt = data.copyOfRange(0, 16)
            val iv = data.copyOfRange(16, 32)
            val encrypted = data.copyOfRange(32, data.size)
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                deriveKey(password, salt, LEGACY_ITERATIONS),
                IvParameterSpec(iv)
            )
            cipher.doFinal(encrypted).decodeToString(throwOnInvalidSequence = true)
        }
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    companion object {
        private val GCM_MAGIC = "FBJZ2".toByteArray(Charsets.US_ASCII)
        /** OWASP 2023 建议 PBKDF2-HmacSHA256 迭代 ≥ 210000 */
        private const val GCM_ITERATIONS = 210_000
        private const val LEGACY_ITERATIONS = 65_536
    }
}
