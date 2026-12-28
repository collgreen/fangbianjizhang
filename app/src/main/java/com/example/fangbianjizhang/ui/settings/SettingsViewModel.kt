package com.example.fangbianjizhang.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.model.ThemeMode
import com.example.fangbianjizhang.domain.repository.AutoBackupFrequency
import com.example.fangbianjizhang.domain.repository.AutoBackupState
import com.example.fangbianjizhang.domain.repository.BackupRepository
import com.example.fangbianjizhang.domain.repository.LedgerCheck
import com.example.fangbianjizhang.domain.repository.RecoveryState
import com.example.fangbianjizhang.domain.repository.RestorePlan
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val currencySymbol: String = "¥",
    val monthStartDay: Int = 1,
    val autoCheckUpdate: Boolean = true,
    val budgetMode: BudgetMode = BudgetMode.NONE
)

data class BackupFilePrompt(val uri: Uri, val creating: Boolean)

data class BackupUiState(
    val file: BackupFilePrompt? = null,
    val preview: RestorePlan? = null,
    val recovery: RecoveryState = RecoveryState(),
    val busy: String? = null,
    val message: String? = null
)

data class AutoBackupUiState(
    val status: AutoBackupState? = null,
    val readFailed: Boolean = false
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val prefs: PreferencesManager,
    private val backupRepo: BackupRepository
) : ViewModel() {

    val uiState: StateFlow<SettingsUiState> = combine(
        prefs.theme,
        prefs.currencySymbol,
        prefs.monthStartDay,
        prefs.autoCheckUpdate,
        prefs.budgetMode
    ) { theme, currency, startDay, autoUpdate, budgetMode ->
        SettingsUiState(theme, currency, startDay, autoUpdate, budgetMode)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SettingsUiState())

    fun setTheme(mode: ThemeMode) = viewModelScope.launch { prefs.setTheme(mode) }
    fun setCurrency(symbol: String) = viewModelScope.launch { prefs.setCurrency(symbol) }
    fun setMonthStartDay(day: Int) = viewModelScope.launch { prefs.setMonthStartDay(day) }
    fun setAutoCheckUpdate(enabled: Boolean) = viewModelScope.launch { prefs.setAutoCheckUpdate(enabled) }

    private val _backup = MutableStateFlow(BackupUiState())
    val backup = _backup.asStateFlow()

    // 回到设置页、后台任务完成或用户重试时重新核验，避免定时轮询全部副本。
    private val refreshCopies = MutableStateFlow(0L)
    val autoBackup = combine(backupRepo.autoBackupRevision, refreshCopies) { _, _ ->
        try {
            AutoBackupUiState(status = backupRepo.autoBackupState())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            AutoBackupUiState(readFailed = true)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), AutoBackupUiState())

    fun refreshAutoBackup() = refreshCopies.update { it + 1 }

    fun setAutoBackupFrequency(frequency: AutoBackupFrequency) = runBackup("正在设置备份周期…", "设置失败，请核对备份周期并重试。") {
        backupRepo.setAutoBackupFrequency(frequency).map { BackupUiState(recovery = backup.value.recovery) }
    }

    fun createAutoBackup() = runBackup("正在创建并校验本地副本…", "请查看定期本地备份中的提示，核对副本和可用空间。") {
        backupRepo.createAutoBackup().map {
            BackupUiState(recovery = backup.value.recovery, message = "本地副本已创建并通过校验。")
        }
    }

    fun checkLedger() = runBackup("正在只读检查账本…", "未能完成检查，请稍后重试。") {
        val result = when (backupRepo.checkLedger()) {
            LedgerCheck.OK -> "未发现异常。已检查账本存储、记录关联、还款拆分、定期保护点和净资产记录。"
            LedgerCheck.LEGACY_REPAYMENT -> "检查通过。部分旧还款未记录已用额度与分期的拆分，请按需核对原账单。"
            LedgerCheck.INVALID_CUTOFF -> "定期保护点缺少对应模板或时间无效。请先保留现账，核对定期扣款记录。"
            LedgerCheck.INVALID_RECORD -> "账本记录未通过校验。请保留现账，核对记录关联、还款拆分及净资产记录。"
            LedgerCheck.STORAGE_ERROR -> "账本存储未通过完整性检查。请保留当前数据和已有备份，暂停修改账本。"
            LedgerCheck.UNAVAILABLE -> "未能读取完整账本，请稍后重试。"
        }
        Result.success(BackupUiState(recovery = backup.value.recovery,
            message = result + "\n\n检查不会修改账本。手动校准后的余额可以与历史流水合计不同。"))
    }

    fun previewAutoBackup(id: String) = runBackup("正在核对本地副本…", "副本已不存在或无法通过校验，请重新选择。") {
        backupRepo.previewAutoBackup(id).onFailure { refreshAutoBackup() }.map {
            BackupUiState(preview = it, recovery = backup.value.recovery)
        }
    }

    init {
        viewModelScope.launch {
            val state = backupRepo.recoveryState()
            _backup.update { it.copy(recovery = state) }
        }
    }

    private fun runBackup(
        progress: String,
        failure: String,
        retryFile: BackupFilePrompt? = null,
        action: suspend () -> Result<BackupUiState>
    ) {
        if (_backup.value.busy != null) return
        _backup.update { BackupUiState(busy = progress, recovery = it.recovery) }
        viewModelScope.launch {
            _backup.value = try {
                action().getOrThrow()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 解析器和文档提供方的异常可能包含账本原文、文件路径等，只展示已知提示。
                val message = when (val reason = e.message) {
                    "预览后账本或设置已变化，请重新预览",
                    "预览后已有定期扣款到期，请重新预览升级前快照",
                    "恢复后又手动校准过账户，不能撤销恢复。请先导出当前账本并核对。",
                    "备份文件超过 50 MB" -> reason
                    else -> failure
                }
                BackupUiState(file = retryFile, recovery = backup.value.recovery, message = message)
            }
        }
    }

    fun requestPassword(uri: Uri, creating: Boolean) {
        if (backup.value.busy == null) {
            _backup.update { BackupUiState(file = BackupFilePrompt(uri, creating), recovery = it.recovery) }
        }
    }

    fun submitPassword(password: String) {
        val file = backup.value.file ?: return
        if (file.creating) {
            if (password.isNotBlank()) exportJson(file.uri, password)
            return
        }
        runBackup("正在核对备份…", "无法读取备份。请核对密码、文件和读取权限，未加密时请留空。", retryFile = file) {
            backupRepo.preview(file.uri, password.ifEmpty { null }).map {
                BackupUiState(preview = it, recovery = backup.value.recovery)
            }
        }
    }

    fun exportPlainJson(uri: Uri) = exportJson(uri, null)

    private fun exportJson(uri: Uri, password: String?) = runBackup("正在导出账本…", "导出失败，请检查可用空间和文件权限，重新导出。") {
        backupRepo.exportJson(uri, password).map {
            val message = if (password == null) "已导出未加密的账本备份。" else "已导出加密备份，请妥善保管密码。"
            BackupUiState(recovery = backup.value.recovery, message = message)
        }
    }

    fun exportCsv(uri: Uri) = runBackup("正在导出流水…", "导出失败，请检查可用空间和文件权限。") {
        backupRepo.exportCsv(uri, Long.MIN_VALUE, Long.MAX_VALUE).map {
            BackupUiState(recovery = backup.value.recovery, message = "流水已导出。换机或恢复账本请使用 JSON 备份。")
        }
    }

    fun previewPrevious() = runBackup("正在核对备份…", "无法核对恢复前副本，请先导出当前账本。") {
        backupRepo.previewPrevious().map { BackupUiState(preview = it, recovery = backup.value.recovery) }
    }

    fun previewUpgradeSnapshot() = runBackup("正在核对升级前快照…", "升级前快照无法读取或未通过校验。") {
        backupRepo.previewUpgradeSnapshot().map { BackupUiState(preview = it, recovery = backup.value.recovery) }
    }

    fun dismissBackup() {
        _backup.update { it.copy(file = null, preview = null, message = null) }
    }

    fun confirmRestore(plan: RestorePlan) {
        if (backup.value.preview !== plan) return
        runBackup("正在保留原账本并恢复…", "未能完成恢复，请核对当前账本和可用空间，重新预览。") {
            backupRepo.restore(plan).map { state ->
                val message = if (state.preferencesPending) {
                    "账本已恢复，但设置未能应用。请点“重试恢复设置”，无需重新恢复账本。"
                } else {
                    "账本已恢复。如需撤销，请点“恢复上一次的账本”。"
                }
                val warning = if (state.cleanupPending) "\n本机快捷设置或较早的副本未能完全清理，请核对默认账户和常用分类。" else ""
                BackupUiState(recovery = state, message = message + warning)
            }
        }
    }

    fun retryPreferences() = runBackup("正在恢复设置…", "未能恢复设置，请稍后重试。无需重新恢复账本。") {
        backupRepo.retryPreferences().map {
            BackupUiState(recovery = backupRepo.recoveryState(), message = "设置已恢复")
        }
    }
}
