package com.example.fangbianjizhang.data.repository

import com.example.fangbianjizhang.data.local.datastore.BackupPreferences
import com.example.fangbianjizhang.data.local.db.entity.*
import com.example.fangbianjizhang.domain.model.TransactionType
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** 只比较持久化字段，不用两侧流水重算余额。名称可重复，历史点按采样地日期匹配。 */
internal fun restoreDifferences(before: LedgerSnapshot, data: LedgerSnapshot): List<String> = buildList {
    compare("账户", before.accounts, data.accounts, AccountEntity::id, { it.name }) {
        money("余额", AccountEntity::balance)
        money("非分期待还", AccountEntity::usedAmount)
        money("分期待还", AccountEntity::installmentAmount)
        money("贷款总额", AccountEntity::totalLoan)
        money("已还金额", AccountEntity::alreadyPaid)
        money("信用额度", AccountEntity::totalLimit)
        money("每月还款", AccountEntity::monthlyPayment)
        field("名称", AccountEntity::name)
        field("类型", AccountEntity::type, ::label)
        field("子类", AccountEntity::subType, ::label)
        field("账单日", AccountEntity::billDay)
        field("还款日", AccountEntity::repaymentDay)
        field("计入总额", AccountEntity::includeInTotal)
        field("图标", AccountEntity::icon)
        field("排序", AccountEntity::sortOrder)
        status(AccountEntity::isDeleted, AccountEntity::deletedAt)
        time("创建时间", AccountEntity::createdAt)
        time("修改时间", AccountEntity::updatedAt)
    }
    val oldCredit = before.accounts.filter { it.type == "CREDIT" }.mapTo(hashSetOf()) { it.id }
    val newCredit = data.accounts.filter { it.type == "CREDIT" }.mapTo(hashSetOf()) { it.id }
    compare("流水", before.transactions, data.transactions, TransactionEntity::id,
        { TransactionType.valueOf(it.type).displayLabel(it.loanParentId) }) {
        money("金额", TransactionEntity::amount)
        money("手续费", TransactionEntity::fee)
        field("类型", TransactionEntity::type, ::label)
        time("记账时间", TransactionEntity::transactionDate)
        field("账户", TransactionEntity::accountId)
        field("转入账户", TransactionEntity::targetAccountId)
        field("分类", TransactionEntity::categoryId)
        val repayment = old?.targetAccountId in oldCredit || new?.targetAccountId in newCredit
        money("还款拆分·已用", TransactionEntity::usedPart, repayment)
        money("还款拆分·分期", TransactionEntity::installmentPart, repayment)
        field("借贷原单", TransactionEntity::loanParentId)
        field("校准序号", TransactionEntity::calibrationId)
        field("定期模板", TransactionEntity::recurringId)
        field("对方", TransactionEntity::counterparty)
        time("到期时间", TransactionEntity::dueDate)
        field("备注", TransactionEntity::note)
        field("图片", TransactionEntity::imageUri)
        status(TransactionEntity::isDeleted, TransactionEntity::deletedAt)
        time("创建时间", TransactionEntity::createdAt)
        time("修改时间", TransactionEntity::updatedAt)
    }
    compare("校准", before.calibrations, data.calibrations, CalibrationEntity::id) {
        field("账户", CalibrationEntity::accountId)
        field("字段", CalibrationEntity::field, ::label)
        money("校准前", CalibrationEntity::before, true)
        money("校准后", CalibrationEntity::after, true)
        time("校准时间", CalibrationEntity::changedAt)
        field("原因", CalibrationEntity::reason)
    }
    compare("定期", before.templates, data.templates, RecurringEntity::id, { it.name }) {
        money("金额", RecurringEntity::amount)
        time("下次执行", RecurringEntity::nextDueDate)
        time("上次执行", RecurringEntity::lastExecutedAt)
        field("名称", RecurringEntity::name)
        field("启用", RecurringEntity::isEnabled)
        field("转出账户", RecurringEntity::sourceAccountId)
        field("转入账户", RecurringEntity::targetAccountId)
        field("周期", RecurringEntity::frequency, ::label)
        field("每月几号", RecurringEntity::dayOfMonth)
        field("星期", RecurringEntity::dayOfWeek)
        field("间隔天数", RecurringEntity::intervalDays)
        status(RecurringEntity::isDeleted)
        time("创建时间", RecurringEntity::createdAt)
        time("修改时间", RecurringEntity::updatedAt)
    }
    compare("净资产记录", before.netAssetSnapshots, data.netAssetSnapshots, NetAssetSnapshotEntity::localDate) {
        money("净资产", NetAssetSnapshotEntity::net)
        money("资金", NetAssetSnapshotEntity::fundTotal)
        money("投资", NetAssetSnapshotEntity::investmentTotal)
        money("信用负债", NetAssetSnapshotEntity::creditUsedTotal)
        money("待还贷款", NetAssetSnapshotEntity::loanRemainingTotal)
        time("采样时间", NetAssetSnapshotEntity::capturedAt)
        field("时区", NetAssetSnapshotEntity::zoneId)
        field("时差（分钟）", NetAssetSnapshotEntity::offsetMinutes)
        field("来源", NetAssetSnapshotEntity::source, ::label)
    }
    compare("预算", before.budgets, data.budgets, BudgetEntity::id, { it.yearMonth }) {
        money("金额", BudgetEntity::amount)
        field("预算周期", BudgetEntity::yearMonth)
        field("分类", BudgetEntity::categoryId)
        time("创建时间", BudgetEntity::createdAt)
        time("修改时间", BudgetEntity::updatedAt)
    }
    compare("分类", before.categories, data.categories, CategoryEntity::id, { it.name }) {
        field("名称", CategoryEntity::name)
        field("类型", CategoryEntity::type, ::label)
        field("上级分类", CategoryEntity::parentId)
        field("默认分类", CategoryEntity::isDefault)
        field("图标", CategoryEntity::icon)
        field("排序", CategoryEntity::sortOrder)
        status(CategoryEntity::isDeleted, CategoryEntity::deletedAt)
        time("创建时间", CategoryEntity::createdAt)
    }
    // 老备份缺少偏好时保持本机设置，不应提示用户将被清空。
    if (data.preferences != null && before.preferences != data.preferences) {
        val changes = Fields(before.preferences, data.preferences).apply {
            field("主题", BackupPreferences::theme) { label(it.name) }
            field("货币符号", BackupPreferences::currencySymbol)
            field("每月起始日", BackupPreferences::monthStartDay)
            field("自动检查更新", BackupPreferences::autoCheckUpdate)
            field("预算模式", BackupPreferences::budgetMode) { label(it.name) }
        }
        add("修改偏好设置：$changes")
    }
}

private fun <T : Any, K : Any> MutableList<String>.compare(
    table: String, current: List<T>, incoming: List<T>, key: (T) -> K,
    title: (T) -> String? = { null }, describe: Fields<T>.() -> Unit
) {
    fun show(old: T?, new: T?) {
        if (old == new) return
        val row = old ?: checkNotNull(new)
        val action = when { old == null -> "新增"; new == null -> "移除"; else -> "修改" }
        val id = key(row).let { if (it is Long) "#$it" else it.toString() }
        val name = title(row)?.let { " · $it" }.orEmpty()
        add("$action$table $id$name：${Fields(old, new).apply(describe)}")
    }
    val remaining = incoming.associateByTo(linkedMapOf(), key)
    for (row in current) show(row, remaining.remove(key(row)))
    for (row in remaining.values) show(null, row)
}

private val timestampFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss.SSS XXX", Locale.CHINA)

private class Fields<T : Any>(val old: T?, val new: T?) {
    private val parts = mutableListOf<String>()

    fun <V : Any> field(name: String, get: (T) -> V?, format: (V) -> String = ::display) =
        add(name, get, false, format)

    fun money(name: String, get: (T) -> Long?, includeEmpty: Boolean = false) =
        add(name, get, includeEmpty) { BigDecimal.valueOf(it, 2).toPlainString() }

    fun time(name: String, get: (T) -> Long?) =
        field(name, get) { timestampFormat.format(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault())) }

    fun status(deleted: (T) -> Boolean, whenDeleted: ((T) -> Long?)? = null) {
        field("状态", deleted) { if (it) "已删除" else "正常" }
        if (whenDeleted != null) time("删除时间", whenDeleted)
    }

    private fun <V : Any> add(name: String, get: (T) -> V?, includeEmpty: Boolean, format: (V) -> String) {
        val left = old?.let(get)
        val right = new?.let(get)
        if (old != null && new != null && left == right) return
        if (left == null && right == null && !includeEmpty) return
        fun text(value: V?) = value?.let(format) ?: "未记录"
        val detail = when {
            old == null -> text(right)
            new == null -> text(left)
            else -> "${text(left)} → ${text(right)}"
        }
        parts += "$name $detail"
    }

    override fun toString() = parts.joinToString("；")
}

private fun display(value: Any): String = when (value) {
    is Boolean -> if (value) "是" else "否"
    is String -> "「$value」"
    else -> value.toString()
}

private val labels = mapOf(
    "FUND" to "资金", "CREDIT" to "信用", "INVESTMENT" to "投资", "LOAN" to "贷款",
    "BANK_CARD" to "银行卡", "WECHAT" to "微信", "ALIPAY" to "支付宝", "CREDIT_CARD" to "信用卡",
    "HUABEI" to "花呗", "BAITIAO" to "白条", "PENSION" to "养老金", "FIXED_DEPOSIT" to "定期存款",
    "STOCK" to "股票", "FUTURES" to "期货", "MORTGAGE" to "房贷", "CAR_LOAN" to "车贷", "CONSUMER_LOAN" to "消费贷",
    "MONTHLY" to "每月", "WEEKLY" to "每周", "CUSTOM_DAYS" to "自定义天数",
    "balance" to "余额", "used_amount" to "非分期待还", "installment_amount" to "分期待还",
    "total_loan" to "贷款总额", "already_paid" to "已还金额",
    "OPEN" to "打开账本", "POST" to "记账", "EDIT" to "编辑", "UNDO" to "撤销", "RECURRING" to "定期入账",
    "CALIBRATION" to "校准", "ACCOUNT_CREATED" to "新建账户", "ACCOUNT_DELETED" to "删除账户", "RESTORE" to "恢复",
    "LIGHT" to "浅色", "DARK" to "深色", "SYSTEM" to "跟随系统",
    "NONE" to "停用", "TOTAL" to "总预算", "PER_CATEGORY" to "分类预算"
) + TransactionType.entries.associate { it.name to it.label }

private fun label(value: String): String = labels[value] ?: value
