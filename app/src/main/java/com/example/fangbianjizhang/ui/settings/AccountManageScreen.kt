package com.example.fangbianjizhang.ui.settings

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalContext
import com.example.fangbianjizhang.ui.asset.AccountAmounts
import com.example.fangbianjizhang.ui.asset.parseAccountAmount
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountSubType
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.util.AmountFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountManageScreen(
    onBack: () -> Unit,
    viewModel: AccountManageViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val message by viewModel.message.collectAsStateWithLifecycle()
    LaunchedEffect(message) {
        message?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show()
            viewModel.message.value = null
        }
    }
    var showAddDialog by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<Account?>(null) }
    var deletingId by remember { mutableStateOf<Long?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("账户管理") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { showAddDialog = true }) {
                        Icon(Icons.Default.Add, "添加")
                    }
                }
            )
        }
    ) { padding ->
        val grouped = state.accounts.groupBy { it.type }
        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AccountType.entries.forEach { type ->
                val list = grouped[type] ?: emptyList()
                if (list.isNotEmpty()) {
                    item { Text(type.displayName(), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp)) }
                    items(list, key = { it.id }) { account ->
                        AccountItem(
                            account = account,
                            onEdit = { editingAccount = account },
                            onDelete = { deletingId = account.id }
                        )
                    }
                }
            }
        }
    }

    if (showAddDialog || editingAccount != null) {
        val original = editingAccount
        val dismiss = { showAddDialog = false; editingAccount = null }
        AccountEditDialog(
            account = original,
            onConfirm = { next, reason ->
                viewModel.save(original, next, reason)
                dismiss()
            },
            onDismiss = dismiss
        )
    }

    deletingId?.let { id ->
        AlertDialog(
            onDismissRequest = { deletingId = null },
            title = { Text("确认删除") },
            text = { Text("删除后将保留历史流水，并停用与此账户关联的定期扣款。确定删除吗？") },
            confirmButton = {
                TextButton(onClick = { viewModel.deleteAccount(id); deletingId = null }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { deletingId = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun AccountItem(account: Account, onEdit: () -> Unit, onDelete: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(account.icon, modifier = Modifier.padding(end = 8.dp))
            Column(Modifier.weight(1f)) {
                Text(account.name, style = MaterialTheme.typography.titleSmall)
                Text(account.subType.displayName(), style = MaterialTheme.typography.bodySmall)
            }
            val amount = when (account.type) {
                AccountType.CREDIT -> (account.usedAmount ?: 0) + (account.installmentAmount ?: 0)
                AccountType.LOAN -> (account.totalLoan ?: 0) - (account.alreadyPaid ?: 0)
                else -> account.balance
            }
            Text(AmountFormatter.toDisplayWithSymbol(amount))
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, "编辑") }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, "删除") }
        }
    }
}

@Composable
private fun AccountEditDialog(
    account: Account?,
    onConfirm: (Account, String) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf(account?.name ?: "") }
    var selectedType by remember { mutableStateOf(account?.type ?: AccountType.FUND) }
    var selectedSubType by remember { mutableStateOf(account?.subType ?: AccountSubType.BANK_CARD) }
    val original = remember(account, selectedType, selectedSubType) {
        account ?: Account(name = "", type = selectedType, subType = selectedSubType, icon = selectedSubType.defaultIcon())
    }
    val amounts = remember(original) { AccountAmounts(original) }
    var limitStr by remember { mutableStateOf(account?.totalLimit?.let(AmountFormatter::toDisplay).orEmpty()) }
    var monthlyStr by remember { mutableStateOf(account?.monthlyPayment?.let(AmountFormatter::toDisplay).orEmpty()) }
    var billDayStr by remember { mutableStateOf(account?.billDay?.toString().orEmpty()) }
    var repayDayStr by remember { mutableStateOf(account?.repaymentDay?.toString().orEmpty()) }
    val limitParsed = parseAccountAmount(limitStr)
    val monthlyParsed = parseAccountAmount(monthlyStr)
    val limitOk = limitStr.isBlank() || limitParsed != null
    val monthlyOk = monthlyStr.isBlank() || monthlyParsed != null
    val billDayParsed = billDayStr.toIntOrNull()?.takeIf { it in 1..31 }
    val repayDayParsed = repayDayStr.toIntOrNull()?.takeIf { it in 1..31 }
    val billDayOk = billDayStr.isBlank() || billDayParsed != null
    val repayDayOk = repayDayStr.isBlank() || repayDayParsed != null
    val inputValid = name.isNotBlank() && amounts.valid && when (selectedType) {
        AccountType.FUND, AccountType.INVESTMENT -> true
        AccountType.CREDIT -> limitOk && billDayOk && repayDayOk
        AccountType.LOAN -> monthlyOk && repayDayOk
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (account == null) "添加账户" else "编辑账户") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("名称") }, singleLine = true, modifier = Modifier.fillMaxWidth())

                if (account == null) {
                    Text("账户类型", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        AccountType.entries.forEach { t ->
                            FilterChip(selected = selectedType == t, onClick = {
                                selectedType = t
                                selectedSubType = t.defaultSubTypes().first()
                            }, label = { Text(t.displayName()) })
                        }
                    }
                    Text("子类型", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        selectedType.defaultSubTypes().forEach { st ->
                            FilterChip(selected = selectedSubType == st, onClick = { selectedSubType = st }, label = { Text(st.displayName()) })
                        }
                    }
                }

                amounts.Inputs()

                if (selectedType == AccountType.CREDIT) {
                    OutlinedTextField(value = limitStr, onValueChange = { limitStr = it }, label = { Text("额度 (元)") }, isError = !limitOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = billDayStr, onValueChange = { billDayStr = it }, label = { Text("账单日 (1-31)") }, isError = !billDayOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = repayDayStr, onValueChange = { repayDayStr = it }, label = { Text("还款日 (1-31)") }, isError = !repayDayOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
                }

                if (selectedType == AccountType.LOAN) {
                    OutlinedTextField(value = monthlyStr, onValueChange = { monthlyStr = it }, label = { Text("月供 (元)") }, isError = !monthlyOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = repayDayStr, onValueChange = { repayDayStr = it }, label = { Text("还款日 (1-31)") }, isError = !repayDayOk, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = inputValid,
                onClick = {
                    val next = amounts.result().copy(name = name.trim())
                    val edited = when (selectedType) {
                        AccountType.CREDIT -> next.copy(totalLimit = limitParsed, billDay = billDayParsed, repaymentDay = repayDayParsed)
                        AccountType.LOAN -> next.copy(monthlyPayment = monthlyParsed, repaymentDay = repayDayParsed)
                        else -> next
                    }
                    onConfirm(edited, amounts.reason)
                }
            ) { Text("确定") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

private fun AccountType.displayName() = when (this) {
    AccountType.FUND -> "资金"
    AccountType.CREDIT -> "信用"
    AccountType.INVESTMENT -> "投资"
    AccountType.LOAN -> "贷款"
}

private fun AccountType.defaultSubTypes() = when (this) {
    AccountType.FUND -> listOf(AccountSubType.BANK_CARD, AccountSubType.WECHAT, AccountSubType.ALIPAY)
    AccountType.CREDIT -> listOf(AccountSubType.CREDIT_CARD, AccountSubType.HUABEI, AccountSubType.BAITIAO)
    AccountType.INVESTMENT -> listOf(AccountSubType.PENSION, AccountSubType.FIXED_DEPOSIT, AccountSubType.STOCK, AccountSubType.FUTURES)
    AccountType.LOAN -> listOf(AccountSubType.MORTGAGE, AccountSubType.CAR_LOAN, AccountSubType.CONSUMER_LOAN)
}

private fun AccountSubType.displayName() = when (this) {
    AccountSubType.BANK_CARD -> "银行卡"
    AccountSubType.WECHAT -> "微信"
    AccountSubType.ALIPAY -> "支付宝"
    AccountSubType.CREDIT_CARD -> "信用卡"
    AccountSubType.HUABEI -> "花呗"
    AccountSubType.BAITIAO -> "白条"
    AccountSubType.PENSION -> "养老金"
    AccountSubType.FIXED_DEPOSIT -> "定期存款"
    AccountSubType.STOCK -> "股票"
    AccountSubType.FUTURES -> "期货"
    AccountSubType.MORTGAGE -> "房贷"
    AccountSubType.CAR_LOAN -> "车贷"
    AccountSubType.CONSUMER_LOAN -> "消费贷"
}
