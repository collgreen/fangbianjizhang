package com.example.fangbianjizhang.ui.asset

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.ui.theme.ExpenseRed
import com.example.fangbianjizhang.ui.theme.IncomeGreen
import com.example.fangbianjizhang.util.AmountFormatter
import com.example.fangbianjizhang.util.DateUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountDetailScreen(
    onBack: () -> Unit,
    onEditTransaction: (Long) -> Unit,
    onRecordRepayment: (Long) -> Unit,
    viewModel: AccountDetailViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    var showEditDialog by remember { mutableStateOf(false) }
    val context = LocalContext.current

    LaunchedEffect(message) {
        message?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.clearMessage()
        }
    }

    val account = state.account

    if (showEditDialog && account != null) {
        AccountEditDialog(
            account = account,
            onDismiss = { showEditDialog = false },
            onSave = { newVal ->
                when (account.type) {
                    AccountType.CREDIT -> viewModel.setUsedAmount(newVal)
                    AccountType.LOAN -> viewModel.setLoanRemaining(account.totalLoan ?: 0, newVal)
                    else -> viewModel.setBalance(newVal)
                }
                showEditDialog = false
            }
        )
    }

    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(account?.let { "${it.icon} ${it.name}" } ?: "账户详情") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                }
            }
        )

        if (state.isLoading || account == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (state.isLoading) CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                else Text("账户不存在", style = MaterialTheme.typography.bodyLarge)
            }
            return
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                AccountHeaderCard(
                    account = account,
                    onEdit = { showEditDialog = true },
                    onRepay = { onRecordRepayment(account.id) }
                )
            }

            if (state.monthGroups.isEmpty()) {
                item {
                    Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                        Text(
                            "该账户暂无交易记录",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            state.monthGroups.forEach { group ->
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column {
                            MonthHeader(group)
                            group.transactions.forEach { tx ->
                                AccountTransactionItem(
                                    tx = tx,
                                    isOutflow = viewModel.isOutflow(tx),
                                    accountNames = state.accountNames,
                                    onClick = { onEditTransaction(tx.id) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountHeaderCard(account: Account, onEdit: () -> Unit, onRepay: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
    ) {
        Column(Modifier.padding(20.dp)) {
            when (account.type) {
                AccountType.CREDIT -> CreditHeader(account)
                AccountType.LOAN -> LoanHeader(account)
                else -> FundHeader(account)
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = onEdit) {
                    Text(
                        when (account.type) {
                            AccountType.CREDIT -> "修改已用额度"
                            AccountType.LOAN -> "修改剩余待还"
                            else -> "校准余额"
                        }
                    )
                }
                if (account.type == AccountType.CREDIT || account.type == AccountType.LOAN) {
                    Button(onClick = onRepay) { Text("记一笔还款") }
                }
            }
        }
    }
}

@Composable
private fun FundHeader(account: Account) {
    Text("余额", style = MaterialTheme.typography.labelMedium)
    Text(
        AmountFormatter.toDisplayWithSymbol(account.balance),
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Bold
    )
}

@Composable
private fun CreditHeader(account: Account) {
    val used = account.usedAmount ?: 0
    val installment = account.installmentAmount ?: 0
    val totalDebt = used + installment
    Text("待还", style = MaterialTheme.typography.labelMedium)
    Text(
        AmountFormatter.toDisplayWithSymbol(totalDebt),
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Bold,
        color = ExpenseRed
    )
    Spacer(Modifier.height(6.dp))
    Text(
        buildString {
            append("可用 ${AmountFormatter.toDisplayWithSymbol((account.totalLimit ?: 0) - totalDebt)}")
            if (installment > 0) append("  分期 ${AmountFormatter.toDisplayWithSymbol(installment)}")
        },
        style = MaterialTheme.typography.bodySmall
    )
    if (account.billDay != null && account.repaymentDay != null) {
        Text(
            "账单日${account.billDay}号  还款日${account.repaymentDay}号",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun LoanHeader(account: Account) {
    val totalLoan = account.totalLoan ?: 0
    val alreadyPaid = account.alreadyPaid ?: 0
    Text("剩余待还", style = MaterialTheme.typography.labelMedium)
    Text(
        AmountFormatter.toDisplayWithSymbol(totalLoan - alreadyPaid),
        style = MaterialTheme.typography.headlineLarge,
        fontWeight = FontWeight.Bold,
        color = ExpenseRed
    )
    Spacer(Modifier.height(6.dp))
    Text(
        "总贷款 ${AmountFormatter.toDisplayWithSymbol(totalLoan)}  已还 ${AmountFormatter.toDisplayWithSymbol(alreadyPaid)}",
        style = MaterialTheme.typography.bodySmall
    )
    if (account.monthlyPayment != null && account.repaymentDay != null) {
        Text(
            "月供 ${AmountFormatter.toDisplayWithSymbol(account.monthlyPayment)}  每月${account.repaymentDay}号",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
private fun MonthHeader(group: AccountMonthGroup) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("${group.year}年${group.month}月", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(
                "流出 ${AmountFormatter.toDisplayWithSymbol(group.outflow)}",
                color = ExpenseRed,
                style = MaterialTheme.typography.labelMedium
            )
            Text(
                "流入 ${AmountFormatter.toDisplayWithSymbol(group.inflow)}",
                color = IncomeGreen,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerLow)
}

@Composable
private fun AccountTransactionItem(
    tx: Transaction,
    isOutflow: Boolean,
    accountNames: Map<Long, String>,
    onClick: () -> Unit
) {
    val title = tx.categoryName ?: tx.type.label
    val date = DateUtils.formatDay(tx.transactionDate)
    val transferText = if (tx.type == TransactionType.TRANSFER) {
        val from = accountNames[tx.accountId] ?: "?"
        val to = tx.targetAccountId?.let { accountNames[it] } ?: "?"
        "$from → $to"
    } else null
    val subtitle = listOfNotNull(date, transferText, tx.note?.takeIf { it.isNotBlank() })
        .joinToString(" · ")

    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            "${if (isOutflow) "-" else "+"}${AmountFormatter.toDisplayWithSymbol(tx.amount)}",
            color = if (isOutflow) ExpenseRed else IncomeGreen,
            style = MaterialTheme.typography.titleSmall
        )
    }
}

@Composable
private fun AccountEditDialog(
    account: Account,
    onDismiss: () -> Unit,
    onSave: (Long) -> Unit
) {
    val label = when (account.type) {
        AccountType.CREDIT -> "已用额度"
        AccountType.LOAN -> "剩余待还"
        else -> "余额"
    }
    val initVal = when (account.type) {
        AccountType.CREDIT -> account.usedAmount ?: 0
        AccountType.LOAN -> (account.totalLoan ?: 0) - (account.alreadyPaid ?: 0)
        else -> account.balance
    }
    var text by remember { mutableStateOf(AmountFormatter.toDisplay(initVal)) }
    val parsed = AmountFormatter.parse(text)
    val loanTooLarge = account.type == AccountType.LOAN &&
        parsed != null && parsed > (account.totalLoan ?: 0)
    val error = when {
        text.isNotBlank() && parsed == null -> "金额无效"
        loanTooLarge -> "剩余待还不能超过总贷款"
        else -> null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改${account.name}的$label") },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(label) },
                isError = error != null,
                supportingText = { error?.let { Text(it) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { parsed?.let(onSave) },
                enabled = parsed != null && error == null
            ) { Text("保存") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}
