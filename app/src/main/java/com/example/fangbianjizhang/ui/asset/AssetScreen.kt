package com.example.fangbianjizhang.ui.asset

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.ui.theme.ExpenseRed
import com.example.fangbianjizhang.ui.theme.LedgerCard
import com.example.fangbianjizhang.ui.theme.LedgerRow
import com.example.fangbianjizhang.ui.theme.LedgerSummary
import com.example.fangbianjizhang.util.AmountFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssetScreen(
    onOpenAccount: (Long) -> Unit = {},
    viewModel: AssetViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    if (state.isLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }
        return
    }

    var historyOpen by remember { mutableStateOf(false) }
    if (historyOpen) {
        val entries by viewModel.calibrations.collectAsStateWithLifecycle(initialValue = null)
        ModalBottomSheet(onDismissRequest = { historyOpen = false }) {
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text("校准记录", style = MaterialTheme.typography.titleLarge) }
                val rows = entries
                if (rows == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                else if (rows.isEmpty()) item { Text("暂无校准记录。调整账户金额后，前后金额和原因会显示在这里。") }
                else items(rows) { row ->
                    Text(row.name + if (row.deleted) "（已停用）" else "", style = MaterialTheme.typography.titleMedium)
                    CalibrationRow(row.entry)
                    HorizontalDivider()
                }
            }
        }
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { NetAssetHeader(state) }
        item {
            LedgerRow {
                Column {
                    Text("信用待还  " + AmountFormatter.toDisplayWithSymbol(state.netAsset.creditUsedTotal),
                        style = MaterialTheme.typography.bodyMedium)
                    Text("贷款剩余  " + AmountFormatter.toDisplayWithSymbol(state.netAsset.loanRemainingTotal),
                        style = MaterialTheme.typography.bodyMedium)
                }
                OutlinedButton(onClick = { historyOpen = true }) { Text("校准记录") }
            }
        }
        item { AccountGroup("资金账户", state.fundAccounts) { FundAccountItem(it) { onOpenAccount(it.id) } } }
        item { AccountGroup("信用账户", state.creditAccounts) { CreditAccountItem(it) { onOpenAccount(it.id) } } }
        item { AccountGroup("投资账户", state.investmentAccounts) { FundAccountItem(it) { onOpenAccount(it.id) } } }
        item { AccountGroup("贷款账户", state.loanAccounts) { LoanAccountItem(it) { onOpenAccount(it.id) } } }
    }
}

@Composable
private fun NetAssetHeader(state: AssetUiState) {
    val net = state.netAsset
    LedgerSummary(
        title = "净资产",
        amount = AmountFormatter.toDisplayWithSymbol(net.net),
        firstLabel = "总资产",
        firstAmount = AmountFormatter.toDisplayWithSymbol(net.fundTotal + net.investmentTotal),
        firstColor = MaterialTheme.colorScheme.primary,
        secondLabel = "总负债",
        secondAmount = AmountFormatter.toDisplayWithSymbol(net.creditUsedTotal + net.loanRemainingTotal),
        secondColor = ExpenseRed
    )
}

@Composable
private fun AccountGroup(
    title: String,
    accounts: List<Account>,
    itemContent: @Composable (Account) -> Unit
) {
    var expanded by remember { mutableStateOf(true) }
    LedgerCard {
        Column(Modifier.animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))) {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(if (expanded) "▼" else "▶", style = MaterialTheme.typography.bodyMedium)
            }
            if (expanded) {
                HorizontalDivider()
                if (accounts.isEmpty()) {
                    Text("暂无账户", Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
                } else {
                    accounts.forEach { itemContent(it) }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun FundAccountItem(account: Account, onClick: () -> Unit) {
    LedgerRow(Modifier.clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(account.icon, Modifier.padding(end = 8.dp))
            Text(account.name, style = MaterialTheme.typography.bodyLarge)
        }
        Text(AmountFormatter.toDisplayWithSymbol(account.balance), style = MaterialTheme.typography.titleMedium)
    }
}

@Composable
private fun CreditAccountItem(account: Account, onClick: () -> Unit) {
    val used = account.usedAmount ?: 0
    val installment = account.installmentAmount ?: 0
    val totalDebt = used + installment
    val available = account.totalLimit?.minus(totalDebt)
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp)) {
        LedgerRow {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(account.icon, Modifier.padding(end = 8.dp))
                Text(account.name, style = MaterialTheme.typography.bodyLarge)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("待还 ${AmountFormatter.toDisplayWithSymbol(totalDebt)}", style = MaterialTheme.typography.titleMedium, color = ExpenseRed)
                if (available != null) Text("可用 ${AmountFormatter.toDisplayWithSymbol(available)}", style = MaterialTheme.typography.bodyMedium)
            }
        }
        LedgerRow(Modifier.padding(start = 28.dp, top = 4.dp)) {
            Text(
                "非分期 ${AmountFormatter.toDisplayWithSymbol(used)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (installment != 0L) {
                Text(
                    "分期 ${AmountFormatter.toDisplayWithSymbol(installment)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (account.billDay != null && account.repaymentDay != null) {
            Text(
                "账单日${account.billDay}号  还款日${account.repaymentDay}号",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 28.dp, top = 2.dp)
            )
        }
    }
}

@Composable
private fun LoanAccountItem(account: Account, onClick: () -> Unit) {
    val remaining = (account.totalLoan ?: 0) - (account.alreadyPaid ?: 0)
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp)) {
        LedgerRow {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(account.icon, Modifier.padding(end = 8.dp))
                Text(account.name, style = MaterialTheme.typography.bodyLarge)
            }
            Text("剩余 ${AmountFormatter.toDisplayWithSymbol(remaining)}", style = MaterialTheme.typography.titleMedium, color = ExpenseRed)
        }
        Text("总额 " + AmountFormatter.toDisplayWithSymbol(account.totalLoan ?: 0) +
            "  已还 " + AmountFormatter.toDisplayWithSymbol(account.alreadyPaid ?: 0),
            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 28.dp, top = 4.dp))
        if (account.monthlyPayment != null && account.repaymentDay != null) {
            Text(
                "月供 ${AmountFormatter.toDisplayWithSymbol(account.monthlyPayment)}  每月${account.repaymentDay}号",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(start = 28.dp, top = 2.dp)
            )
        }
    }
}

