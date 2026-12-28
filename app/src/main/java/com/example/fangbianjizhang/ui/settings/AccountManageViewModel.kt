package com.example.fangbianjizhang.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountSubType
import com.example.fangbianjizhang.domain.repository.AccountRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AccountManageUiState(
    val accounts: List<Account> = emptyList()
)

@HiltViewModel
class AccountManageViewModel @Inject constructor(
    private val accountRepo: AccountRepository
) : ViewModel() {

    val uiState: StateFlow<AccountManageUiState> = accountRepo.getAllActive()
        .map { AccountManageUiState(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AccountManageUiState())

    val message = MutableStateFlow<String?>(null)

    fun save(original: Account?, next: Account, reason: String) {
        viewModelScope.launch {
            runCatching {
                if (original == null) accountRepo.insert(next)
                else {
                    accountRepo.update(original, next, reason)
                    if (original.balance != next.balance || original.usedAmount != next.usedAmount ||
                        original.installmentAmount != next.installmentAmount || original.totalLoan != next.totalLoan ||
                        original.alreadyPaid != next.alreadyPaid) {
                        message.value = "校准已保存，可在资产页查看校准记录"
                    }
                }
            }.onFailure { message.value = it.message ?: "账户保存失败，请重试" }
        }
    }

    fun deleteAccount(id: Long) {
        viewModelScope.launch { accountRepo.softDelete(id) }
    }
}

fun AccountSubType.defaultIcon() = when (this) {
    AccountSubType.BANK_CARD -> "💳"
    AccountSubType.WECHAT -> "💬"
    AccountSubType.ALIPAY -> "💙"
    AccountSubType.CREDIT_CARD -> "💳"
    AccountSubType.HUABEI -> "🌸"
    AccountSubType.BAITIAO -> "🏷️"
    AccountSubType.PENSION -> "🏦"
    AccountSubType.FIXED_DEPOSIT -> "🔒"
    AccountSubType.STOCK -> "📈"
    AccountSubType.FUTURES -> "📊"
    AccountSubType.MORTGAGE -> "🏠"
    AccountSubType.CAR_LOAN -> "🚗"
    AccountSubType.CONSUMER_LOAN -> "💰"
}
