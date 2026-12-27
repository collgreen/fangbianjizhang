package com.example.fangbianjizhang.ui.forecast

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.util.AmountFormatter

private fun money(amount: Long) = AmountFormatter.toDisplayWithSymbol(amount)

@Composable
fun ForecastCard() {
    var open by remember { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth().clickable { open = true }) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("本月可支配金额", style = MaterialTheme.typography.titleSmall)
                Hint("核对信用账单、贷款和固定支出")
            }
            Text("试算 ›", color = MaterialTheme.colorScheme.primary)
        }
    }
    if (open) {
        val vm = hiltViewModel<ForecastViewModel>()
        val session by vm.sessions.collectAsStateWithLifecycle(initialValue = null)
        key(session) {
            val data = session?.data
            var editing by remember { mutableStateOf<Account?>(null) }
            val back = { if (editing == null) open = false else editing = null }
            Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                    Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 18.dp)) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(editing?.name ?: "本月可支配金额", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                            TextButton(onClick = back) { Text(if (editing == null) "关闭" else "取消") }
                        }
                        when {
                            session == null -> CircularProgressIndicator()
                            data == null -> Text("无法读取预测数据，请核对账户和排期后重新打开。")
                            else -> ForecastContent(data, editing) { editing = it }
                        }
                    }
                }
            }
        }
    }
}

private data class Confirmed(val input: PlanInput, val plan: DebtPlan)

@Composable
private fun ForecastContent(data: Forecast, editing: Account?, edit: (Account?) -> Unit) {
    val confirmed = remember { mutableStateMapOf<Long, Confirmed>() }
    var other by remember { mutableStateOf("") }
    if (editing != null) {
        PlanEditor(editing, data, confirmed[editing.id]?.input ?: PlanInput(editing)) {
            confirmed[editing.id] = it
            edit(null)
        }
        return
    }
    val extra = if (other.isEmpty()) 0L else other.money()
    val result = try {
        extra?.let { data.calc(confirmed.mapValues { it.value.plan }, it) }
    } catch (_: ArithmeticException) { null }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("${data.today} 至月底 · 含逾期未记")
                    if (result != null) {
                        Text("估算可支配 ${money(result.disposable)}", style = MaterialTheme.typography.titleLarge)
                        Text("资金 ${money(data.funds)} − 确认待付 ${money(result.payable)}")
                        if (result.missing != 0) Text("${result.missing} 项待核对，未计部分会使估算偏高")
                    } else Text(if (extra == null) "请核对其他固定支出" else "金额超出试算范围")
                }
            }
        }
        item { Hint("只用计入总额的资金余额，扣除转出到其他类型或不计总额账户的定期款及下方待付。投资余额、个人借贷和未来收入不计。关闭或账本变动后清空输入，不会记账。") }
        item { Text("定期预留  ${money(data.fixed)}", style = MaterialTheme.typography.titleMedium) }
        items(data.payments) { payment ->
            Text("${payment.name} → ${payment.target.name}　${money(payment.total)}")
            val overdue = payment.dates.count { it < data.today }
            Hint("${payment.dates.first()} 起 · ${payment.dates.size} 期 × ${money(payment.amount)}" + if (overdue > 0) "（含 $overdue 期已过期）" else "")
        }
        items(data.pending) { Text(it, color = MaterialTheme.colorScheme.error) }
        item {
            NumberField("其他未记固定支出（不含定期和还款）", other, invalid = extra == null) { other = it }
        }
        if (data.debts.isNotEmpty()) item {
            Text("信用账单与贷款", style = MaterialTheme.typography.titleMedium)
            Hint("逐户填写从上述资金还款的金额。已预留的同户定期只扣一次，未核对的账户仅计定期。")
        }
        items(data.debts, key = { it.id }) { a ->
            val saved = confirmed[a.id]?.plan
            OutlinedCard(onClick = { edit(a) }, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text("${a.name} · ${if (a.type == AccountType.CREDIT) "信用" else "贷款"}", style = MaterialTheme.typography.titleSmall)
                    data.scheduled[a.id]?.let { Hint("定期已预留 ${money(it)}") }
                    if (saved == null) Text("待补充 ›", color = MaterialTheme.colorScheme.primary)
                    else PlanSummary(saved, data)
                }
            }
        }
    }
}

@Composable
private fun PlanSummary(plan: DebtPlan, data: Forecast) {
    val overdue = plan.due > 0 && plan.dueDate < data.today
    plan.bill?.let { Hint("本月账单日 $it · 其中待付分期 ${money(requireNotNull(plan.installment))}") }
    Text("${plan.dueDate} 待付 ${money(plan.due)}" + if (overdue) "（还款日已过）" else "")
    if (plan.principal != null) Hint("本金 ${money(plan.principal)} · 利息 ${money(requireNotNull(plan.interest))}")
    if (plan.end != null) {
        Hint("下月起剩 ${plan.laterTerms} 期，每期 ${money(plan.laterAmount)}，至 ${plan.end}")
        plan.nextInterest?.let { Hint("下月估算本金 ${money(plan.laterAmount - it)} · 利息 ${money(it)}") }
    } else Hint("下月起剩 0 期")
}

@Composable
private fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun NumberField(label: String, value: String, integer: Boolean = false, invalid: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= 15) change(it) }, Modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true, isError = invalid,
        keyboardOptions = KeyboardOptions(keyboardType = if (integer) KeyboardType.Number else KeyboardType.Decimal))
}

@Composable
private fun PlanEditor(account: Account, data: Forecast, initial: PlanInput, confirm: (Confirmed) -> Unit) {
    val credit = account.type == AccountType.CREDIT
    val reserved = data.scheduled[account.id] ?: 0L
    var input by remember { mutableStateOf(initial) }
    val preview = runCatching { input.plan(data.today, credit, reserved) }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(if (credit) "本月信用账单" else "本月贷款本息", style = MaterialTheme.typography.titleMedium)
        Hint("只填截至本月底尚未记账、由计入总额的资金支付的金额。含逾期，扣除已还，已付清填 0。短月按月末。")
        if (reserved > 0L) Text("本月合计应含同户定期 ${money(reserved)}")
        if (credit) NumberField("账单日（1–31）", input.billDay, true) { input = input.copy(billDay = it) }
        NumberField("还款日（1–31）", input.repaymentDay, true) { input = input.copy(repaymentDay = it) }
        NumberField(if (credit) "账单待付总额（含分期）" else "未记本金", input.amount) { input = input.copy(amount = it) }
        NumberField(if (credit) "其中分期（含费用）" else "未记利息", input.part) { input = input.copy(part = it) }
        Text(if (credit) "后续分期计划" else "后续月供计划", style = MaterialTheme.typography.titleMedium)
        NumberField("下月起剩余期数（无则填 0）", input.terms, true) { input = input.copy(terms = it) }
        if ((input.terms.toIntOrNull() ?: 0) > 0) {
            NumberField(if (credit) "每月分期（含费用）" else "月供（含利息）", input.monthly) { input = input.copy(monthly = it) }
            if (!credit) {
                Hint("可选：按月底剩余本金 × 年利率 ÷ 12 估算下月利息，仅适用按月计息的固定月供。")
                NumberField("月底剩余本金", input.principalAfter) { input = input.copy(principalAfter = it) }
                NumberField("年利率（%）", input.rate) { input = input.copy(rate = it) }
            }
        }
        val plan = preview.getOrNull()
        if (plan == null) Hint(preview.exceptionOrNull()?.message ?: "请核对金额") else PlanSummary(plan, data)
        Button(onClick = { if (plan != null) confirm(Confirmed(input, plan)) }, enabled = plan != null, modifier = Modifier.fillMaxWidth()) {
            Text("确认未记金额并试算")
        }
    }
}
