package com.example.fangbianjizhang.ui.record

import android.app.DatePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.util.AmountFormatter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Composable
fun TypeTabs(current: TransactionType, onSelect: (TransactionType) -> Unit) {
    val types = TransactionType.entries
    TabRow(selectedTabIndex = types.indexOf(current)) {
        types.forEach { type ->
            Tab(selected = current == type, onClick = { onSelect(type) }, text = { Text(type.label) })
        }
    }
}

@Composable
fun AmountDisplay(amount: String) {
    val displayText = "${AmountFormatter.currencySymbol} ${amount.ifEmpty { "0.00" }}"
    val fontSize = when {
        displayText.length > 18 -> 20.sp
        displayText.length > 14 -> 24.sp
        else -> 30.sp // headlineLarge default ~30sp
    }
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp),
        contentAlignment = Alignment.CenterEnd
    ) {
        Text(
            text = displayText,
            fontSize = fontSize,
            fontWeight = FontWeight.Bold,
            maxLines = 1
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CategoryGrid(state: RecordUiState, vm: RecordViewModel) {
    Column {
        LazyVerticalGrid(
            columns = GridCells.Fixed(5),
            modifier = Modifier.heightIn(max = 160.dp),
            contentPadding = PaddingValues(8.dp)
        ) {
            items(state.orderedCategories, key = { it.id }) { cat ->
                val selected = cat.id == state.categoryId
                Box(
                    Modifier
                        .padding(4.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            if (selected) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainerLow
                        )
                        .combinedClickable(
                            onClick = { vm.selectCategory(cat.id) },
                            onLongClickLabel = if (cat.id in state.pinned) "取消置顶" else "置顶分类",
                            onLongClick = { vm.togglePinned(cat.id) }
                        )
                        .padding(vertical = 10.dp, horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        if (cat.id in state.pinned) "★${cat.name}" else cat.name,
                        style = MaterialTheme.typography.labelMedium,
                        textAlign = TextAlign.Center,
                        color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer
                               else MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
        // Sub-categories row
        if (state.subCategories.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.subCategories.forEach { sub ->
                    FilterChip(
                        selected = sub.id == state.subCategoryId,
                        onClick = { vm.selectSubCategory(sub.id) },
                        label = { Text(sub.name) }
                    )
                }
            }
        }
    }
}

@Composable
fun AccountSelector(state: RecordUiState, vm: RecordViewModel) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        val sources = state.sources
        val transfer = state.type == TransactionType.TRANSFER
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text(if (transfer) "转出账户" else "账户", style = MaterialTheme.typography.labelMedium)
            if (sources.any { it.id == state.accountId }) {
                TextButton(onClick = vm::toggleDefault, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text(if (state.defaultAccountId == state.accountId) "取消默认" else "设为默认账户")
                }
            }
        }
        if (state.isEditMode && state.accountId != null && sources.none { it.id == state.accountId }) {
            Text("原账户已停用或不支持此类型，仅可保留历史记录", style = MaterialTheme.typography.bodySmall)
        } else if (sources.isEmpty()) {
            Text("暂无支持${state.type.label}的账户", style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            sources.forEach { acc ->
                FilterChip(
                    selected = acc.id == state.accountId,
                    onClick = { vm.selectAccount(acc.id) },
                    label = {
                        val suffix = when (acc.id) {
                            state.defaultAccountId -> " · 默认"
                            state.recentAccountId -> " · 最近"
                            else -> ""
                        }
                        Text(acc.name + suffix)
                    }
                )
            }
        }
        if (transfer) {
            Spacer(Modifier.height(8.dp))
            Text("转入账户", style = MaterialTheme.typography.labelMedium)
            if (state.isEditMode && state.targetAccountId != null && state.accounts.none { it.id == state.targetAccountId }) {
                Text("原转入账户已停用，仅可保留历史记录", style = MaterialTheme.typography.bodySmall)
            }
            Row(
                Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                state.accounts.filter { it.id != state.accountId }.forEach { acc ->
                    FilterChip(
                        selected = acc.id == state.targetAccountId,
                        onClick = { vm.selectTargetAccount(acc.id) },
                        label = { Text(acc.name) }
                    )
                }
            }
        }
    }
}

@Composable
fun NoteField(note: String, onNoteChange: (String) -> Unit) {
    OutlinedTextField(
        value = note,
        onValueChange = onNoteChange,
        label = { Text("备注") },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        singleLine = true,
        shape = RoundedCornerShape(10.dp)
    )
}

@Composable
fun RecordDetails(state: RecordUiState, vm: RecordViewModel) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            if (state.original?.recurringId == null) {
                DateField("记账日", state.date, state.date, vm::setDate)
            } else {
                val due = Instant.ofEpochMilli(state.date).atZone(ZoneId.systemDefault()).toLocalDate()
                Text("定期扣款日：$due（固定）")
            }
            if (state.isLoan) {
                DateField("到期日", state.dueDate, state.date, vm::setDueDate)
                if (state.dueDate != null) TextButton(onClick = { vm.setDueDate(null) }) { Text("清除到期日") }
            }
        }
        if (state.isLoan) {
            OutlinedTextField(
                value = state.counterparty, onValueChange = vm::setCounterparty,
                label = { Text(if (state.type == TransactionType.LOAN_BORROW) "向谁借入" else "借给谁") },
                singleLine = true, modifier = Modifier.fillMaxWidth()
            )
        }
        if (state.type == TransactionType.TRANSFER) {
            MoneyField("转账手续费（可选）", state.fee, vm::setFee)
        }
        if (state.needsSplitReview) RepaymentReview(state, vm)
    }
}

@Composable
private fun DateField(label: String, value: Long?, fallback: Long, onSelect: (Long) -> Unit) {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val initial = Instant.ofEpochMilli(value ?: fallback).atZone(zone)
    TextButton(onClick = {
        DatePickerDialog(context, { _, year, month, day ->
            // 直接使用日历的本地年月日，保留交易原时刻，避免 UTC 午夜偏移到前一天。
            val date = LocalDate.of(year, month + 1, day)
            onSelect(date.atTime(initial.toLocalTime()).atZone(zone).toInstant().toEpochMilli())
        }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
    }) {
        Text("$label：${if (value == null) "未设置" else initial.toLocalDate().toString()}")
    }
}

@Composable
private fun MoneyField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange,
        label = { Text(label) }, prefix = { Text(AmountFormatter.currencySymbol) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true, isError = value.isNotBlank() && parseMoneyField(value) == null,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun RepaymentReview(state: RecordUiState, vm: RecordViewModel) {
    val old = state.original ?: return
    if (old.usedPart != null || old.installmentPart != null) {
        Text("原还款拆分与总额不符。请按原账单核对；如有溢缴款，不要把差额填作还款。",
            color = MaterialTheme.colorScheme.error)
    } else {
        Text("这笔旧还款缺少账单和分期明细。修改金额或删除前，请先核对原账单。")
    }
    var open by rememberSaveable { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }, enabled = !state.isBusy) { Text("核对原还款") }
    if (open) {
        var used by rememberSaveable { mutableStateOf("") }
        var installment by rememberSaveable { mutableStateOf("") }
        val u = parseMoneyField(used)
        val i = parseMoneyField(installment)
        val valid = u != null && i != null && u + i == old.amount
        AlertDialog(
            onDismissRequest = { open = false }, title = { Text("核对原还款") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("按原账单填写，合计须为 ${AmountFormatter.toDisplayWithSymbol(old.amount)}。确认后立即保存拆分，不改余额。")
                    MoneyField("原还款冲抵账单", used) { used = it }
                    MoneyField("原还款冲抵分期", installment) { installment = it }
                }
            },
            confirmButton = {
                TextButton(enabled = valid && !state.isBusy, onClick = {
                    vm.confirmRepaymentSplit(checkNotNull(u), checkNotNull(i))
                    open = false
                }) { Text("核对无误，保存拆分") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } }
        )
    }
}
