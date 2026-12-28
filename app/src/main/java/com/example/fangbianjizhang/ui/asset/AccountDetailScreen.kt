package com.example.fangbianjizhang.ui.asset

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Calibration
import com.example.fangbianjizhang.domain.model.Transaction
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
    var editing by remember { mutableStateOf<Account?>(null) }
    var showHistory by remember { mutableStateOf(false) }
    val context = LocalContext.current

    LaunchedEffect(message) {
        message?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.clearMessage()
        }
    }

    val account = state.account

    editing?.let { original ->
        val draft = remember(original) { AccountAmounts(original) }
        AlertDialog(
            onDismissRequest = { editing = null }, title = { Text("校准${original.name}") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    draft.Inputs()
                    Text("仅调整账户金额，不改变历史流水。", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(enabled = draft.valid && draft.changed, onClick = {
                    viewModel.calibrate(original, draft.result(), draft.reason)
                    editing = null
                }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { editing = null }) { Text("取消") } }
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
                    onEdit = { editing = account },
                    onRepay = { onRecordRepayment(account.id) }
                )
            }

            val lastChange = state.calibrations.firstOrNull()?.changedAt
            val latest = state.calibrations.takeWhile { it.changedAt == lastChange }
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("校准记录", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (state.calibrations.size > latest.size) {
                        TextButton(onClick = { showHistory = !showHistory }) {
                            Text(if (showHistory) "只看最近一次" else "查看全部")
                        }
                    }
                }
                if (latest.isEmpty()) Text("暂无校准记录", style = MaterialTheme.typography.bodyMedium)
            }
            items(if (showHistory) state.calibrations else latest) { CalibrationRow(it) }
            item { HorizontalDivider() }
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
                            AccountType.CREDIT -> "校准信用账户"
                            AccountType.LOAN -> "校准贷款"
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
            append("非分期 ${AmountFormatter.toDisplayWithSymbol(used)}  分期 ${AmountFormatter.toDisplayWithSymbol(installment)}")
            account.totalLimit?.let { append("\n可用 ${AmountFormatter.toDisplayWithSymbol(it - totalDebt)}") }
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
    val title = tx.categoryName ?: tx.type.displayLabel(tx.loanParentId)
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

private val calibrationDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

@Composable
internal fun CalibrationRow(entry: Calibration) {
    val label = when (entry.field) {
        "balance" -> "余额"
        "used_amount" -> "非分期待还"
        "installment_amount" -> "分期待还"
        "total_loan" -> "贷款总额"
        "already_paid" -> "已还金额"
        else -> entry.field
    }
    fun amount(value: Long?) = value?.let { AmountFormatter.toDisplayWithSymbol(it) } ?: "未设置"
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Text("$label  ${amount(entry.before)} → ${amount(entry.after)}", style = MaterialTheme.typography.titleSmall)
        Text(calibrationDate.format(Instant.ofEpochMilli(entry.changedAt).atZone(ZoneId.systemDefault())),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        entry.reason?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}
