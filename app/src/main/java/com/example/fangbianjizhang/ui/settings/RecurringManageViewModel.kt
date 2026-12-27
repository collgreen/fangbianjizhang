package com.example.fangbianjizhang.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Frequency
import com.example.fangbianjizhang.domain.model.RecurringTemplate
import com.example.fangbianjizhang.domain.repository.AccountRepository
import com.example.fangbianjizhang.domain.repository.RecurringRepository
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import com.example.fangbianjizhang.domain.usecase.recurring.RecurringSchedule
import com.example.fangbianjizhang.util.AmountFormatter
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

data class RecurringManageUiState(
    val templates: List<RecurringTemplate> = emptyList(),
    val accounts: List<Account> = emptyList()
)

@HiltViewModel
class RecurringManageViewModel @Inject constructor(
    private val recurringRepo: RecurringRepository,
    private val runner: TransactionRunner,
    private val accountRepo: AccountRepository
) : ViewModel() {

    val uiState: StateFlow<RecurringManageUiState> = combine(
        recurringRepo.getAll(),
        accountRepo.getAllActive()
    ) { templates, accounts ->
        RecurringManageUiState(templates, accounts)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), RecurringManageUiState())

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    fun clearMessage() {
        _message.value = null
    }

    fun toggleEnabled(template: RecurringTemplate, enabled: Boolean, plan: RecurringSchedule.ResumePlan? = null,
                      backfill: Boolean = false) {
        viewModelScope.launch {
            runCatching {
                runner {
                    val current = recurringRepo.find(template.id)
                    require(current == template) { "模板已变更，请重新操作" }
                    val date = if (enabled) {
                        checkAccounts(current.sourceAccountId, current.targetAccountId)
                        val latest = RecurringSchedule.resume(current, System.currentTimeMillis())
                        require(plan == latest) { "到期日期已变化，请重新确认" }
                        if (backfill) {
                            require(!latest.tooMany) { "暂停超过 36 期，请手动补记" }
                            val cutoff = recurringRepo.protectedThrough(current.id)
                            require(cutoff == null || current.nextDueDate > cutoff) {
                                "部分周期早于校准或恢复时间，请跳过旧期并在核对后手动补记"
                            }
                            current.nextDueDate
                        } else latest.next
                    } else null
                    recurringRepo.setEnabled(current.id, enabled, date)
                }
            }.onFailure { _message.value = "操作失败: ${it.message}" }
        }
    }

    private suspend fun checkAccounts(source: Long, target: Long) {
        val sourceAccount = requireNotNull(accountRepo.getActiveByIdOnce(source)) { "来源账户已失效" }
        require(sourceAccount.type != AccountType.LOAN) { "贷款账户不能作为来源账户" }
        requireNotNull(accountRepo.getActiveByIdOnce(target)) { "目标账户已失效" }
    }

    fun delete(id: Long) {
        viewModelScope.launch {
            runCatching { recurringRepo.softDelete(id) }
                .onFailure { _message.value = "删除失败: ${it.message ?: "未知错误"}" }
        }
    }

    fun add(
        name: String,
        amountYuan: String,
        frequency: Frequency,
        sourceAccountId: Long,
        targetAccountId: Long,
        dayOfMonth: Int?
    ) {
        val amount = AmountFormatter.parse(amountYuan)
        val sourceType = uiState.value.accounts.firstOrNull { it.id == sourceAccountId }?.type
        val error = when {
            name.isBlank() -> "请输入名称"
            amount == null || amount <= 0 -> "金额无效"
            sourceAccountId == targetAccountId -> "来源与目标账户不能相同"
            sourceType == AccountType.LOAN -> "贷款账户不能作为来源账户"
            frequency == Frequency.MONTHLY && (dayOfMonth == null || dayOfMonth !in 1..31) ->
                "每月执行日需为 1-31"
            frequency == Frequency.WEEKLY && (dayOfMonth == null || dayOfMonth !in 1..7) ->
                "周几需为 1-7"
            frequency == Frequency.CUSTOM_DAYS && (dayOfMonth == null || dayOfMonth < 1) ->
                "间隔天数需不小于 1"
            else -> null
        }
        if (error != null) {
            _message.value = error
            return
        }

        viewModelScope.launch {
            runCatching {
                runner {
                    checkAccounts(sourceAccountId, targetAccountId)
                    recurringRepo.insert(
                        RecurringTemplate(
                            name = name,
                            amount = amount!!,
                            frequency = frequency,
                            dayOfMonth = if (frequency == Frequency.MONTHLY) dayOfMonth else null,
                            dayOfWeek = if (frequency == Frequency.WEEKLY) dayOfMonth else null,
                            intervalDays = if (frequency == Frequency.CUSTOM_DAYS) dayOfMonth else null,
                            sourceAccountId = sourceAccountId,
                            targetAccountId = targetAccountId,
                            // 首次执行日按配置计算，而不是"添加当天立即扣一笔"
                            nextDueDate = firstDueDate(frequency, dayOfMonth!!)
                        )
                    )
                }
            }.onFailure { _message.value = "添加失败: ${it.message ?: "未知错误"}" }
        }
    }

    /** 计算首次执行日：每月 X 号（本月未过则本月，否则下月）；周 X（今天符合则今天）；间隔 N 天（今天+N） */
    private fun firstDueDate(frequency: Frequency, day: Int): Long {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now()
        val first = when (frequency) {
            Frequency.MONTHLY -> {
                val thisMonth = today.withDayOfMonth(day.coerceIn(1, today.lengthOfMonth()))
                if (thisMonth.isBefore(today)) {
                    val next = today.plusMonths(1)
                    next.withDayOfMonth(day.coerceIn(1, next.lengthOfMonth()))
                } else thisMonth
            }
            Frequency.WEEKLY -> {
                var d = today
                while (d.dayOfWeek.value != day.coerceIn(1, 7)) d = d.plusDays(1)
                d
            }
            Frequency.CUSTOM_DAYS -> today.plusDays(day.toLong())
        }
        return first.atStartOfDay(zone).toInstant().toEpochMilli()
    }
}
