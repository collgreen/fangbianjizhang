package com.example.fangbianjizhang.ui.loans

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fangbianjizhang.util.AmountFormatter
import com.example.fangbianjizhang.util.DateUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LoansScreen(onBack: () -> Unit, onOpen: (Long) -> Unit, vm: LoansViewModel = hiltViewModel()) {
    val rows by vm.loans.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    var settled by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Loan?>(null) }
    val host = remember { SnackbarHostState() }
    LaunchedEffect(message) { message?.let { host.showSnackbar(it); vm.dismiss() } }
    Scaffold(topBar = {
        TopAppBar(title = { Text("借贷明细") }, navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") }
        })
    }, snackbarHost = { SnackbarHost(host) }) { padding ->
        val filtered = rows.orEmpty().filter { (it.remaining == 0L) == settled }
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(!settled, { settled = false }, { Text("未结清") })
                    FilterChip(settled, { settled = true }, { Text("已结清") })
                }
                Text("只统计在这里登记的归还和收回。旧账若已手动计入余额，请勿重复登记。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (rows == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else if (filtered.isEmpty()) item { Text(if (settled) "暂无已结清记录" else "暂无未结借贷，可在记账页选择借入或借出。") }
            items(filtered, key = { it.original.id }) { loan ->
                LoanCard(loan, busy, onOpen) { selected = loan }
            }
        }
    }
    selected?.let { loan ->
        var amount by remember(loan) { mutableStateOf("") }
        val value = AmountFormatter.parse(amount) ?: 0L
        AlertDialog(onDismissRequest = { selected = null }, title = { Text("登记${loan.action}") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${loan.account} 将${if (loan.outgoing) "扣除" else "增加"}实际${loan.action}金额。")
                Text("待${loan.action} ${AmountFormatter.toDisplayWithSymbol(loan.remaining)}")
                OutlinedTextField(value = amount, onValueChange = {
                    if (it.matches(Regex("[0-9]{0,12}(\\.[0-9]{0,2})?"))) amount = it
                }, singleLine = true, label = { Text("本次金额") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = amount.isNotEmpty() && value !in 1..loan.remaining)
                TextButton(onClick = { amount = AmountFormatter.toDisplay(loan.remaining) }) { Text("填入全部未结金额") }
            }
        }, confirmButton = {
            TextButton(enabled = !busy && value in 1..loan.remaining, onClick = { selected = null; vm.pay(loan, value) }) {
                Text(if (value == loan.remaining) "确认结清" else "确认${loan.action}")
            }
        }, dismissButton = { TextButton(onClick = { selected = null }) { Text("取消") } })
    }
}

@Composable
private fun LoanCard(loan: Loan, busy: Boolean, onOpen: (Long) -> Unit, onPay: () -> Unit) {
    val original = loan.original
    var expanded by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("${original.type.label} · ${original.counterparty.orEmpty().ifBlank { "未填对方" }}", style = MaterialTheme.typography.titleMedium)
            Text("${DateUtils.toLocalDate(original.transactionDate)} · ${loan.account ?: "账户已停用"}", style = MaterialTheme.typography.bodySmall)
            original.note?.takeIf(String::isNotBlank)?.let { Text(it) }
            original.dueDate?.let { Text("到期 ${DateUtils.toLocalDate(it)}", style = MaterialTheme.typography.bodySmall) }
            Text("本金 ${AmountFormatter.toDisplayWithSymbol(original.amount)}")
            Text(if (loan.remaining == 0L) "已结清" else "待${loan.action} ${AmountFormatter.toDisplayWithSymbol(loan.remaining)}",
                style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onOpen(original.id) }) { Text("原单") }
                if (loan.payments.isNotEmpty()) TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起" else "明细 ${loan.payments.size}")
                }
                Spacer(Modifier.weight(1f))
                if (loan.remaining > 0 && loan.account != null) Button(onClick = onPay, enabled = !busy) { Text(loan.action) }
            }
            if (expanded) loan.payments.forEach { item ->
                TextButton(onClick = { onOpen(item.id) }) {
                    Text("${DateUtils.toLocalDate(item.transactionDate)} · ${loan.action} ${AmountFormatter.toDisplayWithSymbol(item.amount)}")
                }
            }
        }
    }
}
