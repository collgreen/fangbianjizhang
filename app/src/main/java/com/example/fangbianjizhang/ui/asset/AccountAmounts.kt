package com.example.fangbianjizhang.ui.asset

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.Calibration
import com.example.fangbianjizhang.util.AmountFormatter

private val moneyPattern = Regex("""(?:[0-9]+(?:\.[0-9]{0,2})?|\.[0-9]{1,2})""")

/** 校准不能靠四舍五入或回退到 0 猜测用户输入。 */
internal fun parseAccountAmount(text: String, signed: Boolean = false): Long? {
    val raw = text.trim()
    val negative = signed && raw.startsWith('-')
    val digits = if (negative) raw.drop(1) else raw
    if (!moneyPattern.matches(digits)) return null
    return AmountFormatter.parse(digits)?.let { if (negative) -it else it }
}

internal class AccountAmounts(private val initial: Account) {
    internal class Field(val label: String, val original: Long?, val signed: Boolean = false) {
        val start = original?.let(AmountFormatter::toDisplay).orEmpty()
        var text by mutableStateOf(start)
        val value get() = if (text == start) original else parseAccountAmount(text, signed)
        val invalid get() = value == null && (original != null || text.isNotBlank())
    }

    private val balance = Field("余额", initial.balance, signed = true)
    // 银行的总待还已包含分期；只有保存时才拆成记账所用的两项。历史溢缴保留原分项。
    private val splitEntry = (initial.usedAmount ?: 0) < 0 || (initial.installmentAmount ?: 0) < 0
    val credit = when {
        splitEntry -> Field("非分期（负数为溢缴）", initial.usedAmount, signed = (initial.usedAmount ?: 0L) < 0L)
        else -> Field("总待还（含分期）", if (initial.usedAmount == null && initial.installmentAmount == null) null
            else (initial.usedAmount ?: 0L) + (initial.installmentAmount ?: 0L))
    }
    private val installment = Field(if (splitEntry) "分期待还" else "其中：分期待还", initial.installmentAmount)
    private val invalidSplit get() = initial.type == AccountType.CREDIT && !splitEntry &&
        (installment.value ?: 0L) > (credit.value ?: 0L)
    private val nonInstallment: Long? get() = when {
        splitEntry -> credit.value
        credit.value == credit.original && installment.value == installment.original -> initial.usedAmount
        else -> (credit.value ?: 0L) - (installment.value ?: 0L)
    }
    private val total = Field("贷款总额", initial.totalLoan)
    private val paid = Field("已还金额", initial.alreadyPaid)
    private val fields = when (initial.type) {
        AccountType.CREDIT -> listOf(credit, installment)
        AccountType.LOAN -> listOf(total, paid)
        else -> listOf(balance)
    }
    var reason by mutableStateOf("")
    private val overpaid get() = initial.type == AccountType.LOAN &&
        (paid.value != paid.original || total.value != total.original) && (paid.value ?: 0) > (total.value ?: 0)
    val valid get() = fields.none { it.invalid } && !overpaid && !invalidSplit
    val changed get() = fields.any { it.value != it.original }

    fun result(): Account {
        check(valid)
        return when (initial.type) {
            AccountType.CREDIT -> initial.copy(usedAmount = nonInstallment, installmentAmount = installment.value)
            AccountType.LOAN -> initial.copy(totalLoan = total.value, alreadyPaid = paid.value)
            else -> initial.copy(balance = checkNotNull(balance.value))
        }
    }

    @Composable
    fun Inputs() {
        for (field in fields) {
            val error = when {
                field.invalid -> "请输入有效金额，最多两位小数"
                field === installment && invalidSplit -> "分期待还不能大于总待还"
                field === paid && overpaid -> "已还金额不能超过贷款总额"
                else -> null
            }
            OutlinedTextField(
                value = field.text, onValueChange = { field.text = it },
                label = { Text("${field.label} (元)") },
                isError = error != null,
                supportingText = error?.let { { Text(it) } },
                trailingIcon = if (!field.signed) null else {
                    { TextButton(onClick = {
                        field.text = if (field.text.startsWith('-')) field.text.drop(1) else "-${field.text}"
                    }) { Text("±") } }
                },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (initial.type == AccountType.CREDIT && valid) {
            val ordinary = nonInstallment ?: 0L
            val part = installment.value ?: 0L
            fun money(fen: Long) = AmountFormatter.toDisplayWithSymbol(fen)
            Text("非分期 ${money(ordinary)} + 分期 ${money(part)} = 总待还 ${money(ordinary + part)}")
        }
        if (initial.type == AccountType.LOAN && valid) {
            Text("剩余待还 ${AmountFormatter.toDisplayWithSymbol((total.value ?: 0) - (paid.value ?: 0))}")
        }
        if (initial.id != 0L && changed) {
            Text("校准前已到期的相关定期扣款不会自动补扣，请核对后按需补录。")
            OutlinedTextField(value = reason, onValueChange = { reason = it.take(Calibration.MAX_REASON_LENGTH) },
                label = { Text("校准原因（选填）") }, maxLines = 3, modifier = Modifier.fillMaxWidth())
        }
    }
}
