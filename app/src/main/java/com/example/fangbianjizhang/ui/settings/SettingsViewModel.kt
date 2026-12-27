package com.example.fangbianjizhang.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.model.ThemeMode
import com.example.fangbianjizhang.domain.repository.BackupRepository
import com.example.fangbianjizhang.domain.repository.RecoveryState
import com.example.fangbianjizhang.domain.repository.RestorePlan
import dagger.hilt.android.lifecycle.HiltViewModel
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

data class BackupUiState(
    val preview: RestorePlan? = null,
    val recovery: RecoveryState = RecoveryState(),
    val busy: String? = null,
    val message: String? = null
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

    init {
        viewModelScope.launch {
            val state = backupRepo.recoveryState()
            _backup.update { it.copy(recovery = state) }
        }
    }

    private fun runBackup(progress: String, action: suspend () -> Result<BackupUiState>) {
        if (_backup.value.busy != null) return
        _backup.update { it.copy(busy = progress, preview = null, message = null) }
        viewModelScope.launch {
            _backup.value = action().getOrElse { error ->
                BackupUiState(recovery = backupRepo.recoveryState(), message = error.message ?: "操作失败，请重试")
            }
        }
    }

    fun exportJson(uri: Uri) = runBackup("正在导出账本…") {
        backupRepo.exportJson(uri, null).map { BackupUiState(recovery = backup.value.recovery, message = "账本已导出") }
    }

    fun exportCsv(uri: Uri) = runBackup("正在导出流水…") {
        backupRepo.exportCsv(uri, Long.MIN_VALUE, Long.MAX_VALUE).map {
            BackupUiState(recovery = backup.value.recovery, message = "流水已导出。换机或恢复账本请使用 JSON 备份。")
        }
    }

    fun preview(uri: Uri? = null) = runBackup("正在核对备份…") {
        val result = if (uri == null) backupRepo.previewPrevious() else backupRepo.preview(uri, null)
        result.map { BackupUiState(preview = it, recovery = backup.value.recovery) }
    }

    fun previewUpgradeSnapshot() = runBackup("正在核对升级前快照…") {
        backupRepo.previewUpgradeSnapshot().map { BackupUiState(preview = it, recovery = backup.value.recovery) }
    }

    fun dismissBackup() {
        _backup.update { it.copy(preview = null, message = null) }
    }

    fun confirmRestore() {
        val plan = backup.value.preview ?: return
        runBackup("正在保留原账本并恢复…") {
            backupRepo.restore(plan).map { state ->
                val message = if (state.preferencesPending) {
                    "账本已恢复，但设置未能应用。请点“重试恢复设置”，无需重新恢复账本。"
                } else {
                    "账本已恢复。如需撤销，请点“恢复上一次的账本”。"
                }
                BackupUiState(recovery = state, message = message)
            }
        }
    }

    fun retryPreferences() = runBackup("正在恢复设置…") {
        backupRepo.retryPreferences().map {
            BackupUiState(recovery = backupRepo.recoveryState(), message = "设置已恢复")
        }
    }
}
