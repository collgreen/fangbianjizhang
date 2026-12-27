package com.example.fangbianjizhang.domain.repository

import android.net.Uri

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
    /** 仅升级快照有此预览；空列表表示无需跳期。 */
    val upgradeSchedule: List<RestoreScheduleChange>?
}

data class RecoveryState(
    val hasPrevious: Boolean = false,
    val preferencesPending: Boolean = false,
    val hasUpgradeSnapshot: Boolean = false
)

interface BackupRepository {
    suspend fun exportJson(outputUri: Uri, password: String?): Result<Unit>
    suspend fun preview(inputUri: Uri, password: String?): Result<RestorePlan>
    suspend fun previewUpgradeSnapshot(): Result<RestorePlan>
    suspend fun previewPrevious(): Result<RestorePlan>
    suspend fun restore(plan: RestorePlan): Result<RecoveryState>
    suspend fun recoveryState(): RecoveryState
    suspend fun retryPreferences(): Result<Unit>
    suspend fun exportCsv(outputUri: Uri, start: Long, end: Long): Result<Unit>
}
