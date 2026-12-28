package com.example.fangbianjizhang.domain.repository

import android.net.Uri
import kotlinx.coroutines.flow.StateFlow

enum class AutoBackupFrequency { OFF, DAILY, WEEKLY }

data class AutoBackupCopy(val id: String, val exportedAt: Long, val sizeBytes: Long)

data class AutoBackupState(
    val frequency: AutoBackupFrequency = AutoBackupFrequency.OFF,
    val copies: List<AutoBackupCopy> = emptyList(),
    val lastError: String? = null
)

data class LedgerCounts(
    val accounts: Int,
    val categories: Int,
    val transactions: Int,
    val budgets: Int,
    val templates: Int,
    val calibrations: Int = 0,
    val netAssetSnapshots: Int = 0
)

data class RestoreScheduleChange(val name: String, val due: Long, val next: Long)

/** 预览与确认共用一次解析结果；UI 不重新打开原文件。 */
interface RestorePlan {
    val current: LedgerCounts
    val incoming: LedgerCounts
    val exportedAt: Long
    val warnings: List<String>
    /** 按记录逐项列出当前账本 → 待恢复备份的变化。 */
    val differences: List<String>
    /** 仅升级快照有此预览；空列表表示无需跳期。 */
    val upgradeSchedule: List<RestoreScheduleChange>?
}

data class RecoveryState(
    val hasPrevious: Boolean = false,
    val preferencesPending: Boolean = false,
    val hasUpgradeSnapshot: Boolean = false,
    val cleanupPending: Boolean = false
)

/** 检查结果不携带账户、金额、文件路径或数据库错误原文。 */
enum class LedgerCheck { OK, LEGACY_REPAYMENT, INVALID_RECORD, INVALID_CUTOFF, STORAGE_ERROR, UNAVAILABLE }

interface BackupRepository {
    suspend fun checkLedger(): LedgerCheck
    val autoBackupRevision: StateFlow<Long>
    suspend fun autoBackupState(): AutoBackupState
    suspend fun setAutoBackupFrequency(frequency: AutoBackupFrequency): Result<Unit>
    suspend fun createAutoBackup(): Result<Unit>
    suspend fun runScheduledBackup(frequency: AutoBackupFrequency): Result<Unit>
    suspend fun previewAutoBackup(id: String): Result<RestorePlan>
    suspend fun exportJson(outputUri: Uri, password: String?): Result<Unit>
    suspend fun preview(inputUri: Uri, password: String?): Result<RestorePlan>
    suspend fun previewUpgradeSnapshot(): Result<RestorePlan>
    suspend fun previewPrevious(): Result<RestorePlan>
    suspend fun restore(plan: RestorePlan): Result<RecoveryState>
    suspend fun recoveryState(): RecoveryState
    suspend fun retryPreferences(): Result<Unit>
    suspend fun exportCsv(outputUri: Uri, start: Long, end: Long): Result<Unit>
}
