package com.example.fangbianjizhang.data.repository

import com.example.fangbianjizhang.data.local.db.exactNet
import com.example.fangbianjizhang.domain.repository.SnapshotSource
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.AccountSubType
import com.example.fangbianjizhang.domain.model.CategoryType
import com.example.fangbianjizhang.domain.model.Frequency
import com.example.fangbianjizhang.domain.model.TransactionType
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

internal fun LedgerSnapshot.checkSnapshotTimes(now: Long) {
    require(netAssetSnapshots.all { it.capturedAt in 1..minOf(now, exportedAt) }) {
        "净资产快照时间晚于备份或设备当前时间，请核对日期和设备时钟"
    }
}

/** 在修改数据库之前检查闭合引用；名称相同不是同一记录，已删除也不等于不存在。 */
internal fun LedgerSnapshot.validate(): List<String> {
    fun <T> List<T>.index(label: String, id: (T) -> Long): Map<Long, T> {
        val index = associateBy(id)
        require(index.size == size && index.keys.all { it in 1 until Long.MAX_VALUE }) {
            "$label 的 ID 缺失、重复或无效，请检查原备份"
        }
        return index
    }
    checkSnapshotTimes(System.currentTimeMillis())
    val dates = mutableSetOf<String>()
    netAssetSnapshots.forEach { row ->
        val time = Instant.ofEpochMilli(row.capturedAt).atZone(ZoneId.of(row.zoneId))
        require(row.localDate == time.toLocalDate().toString() && row.offsetMinutes == time.offset.totalSeconds / 60 &&
            dates.add(row.localDate) && SnapshotSource.entries.any { it.name == row.source }) {
            "净资产快照日期、时区或来源无效，或同日有多条记录"
        }
        require(row.net == exactNet(row.fundTotal, row.investmentTotal, row.creditUsedTotal, row.loanRemainingTotal)) {
            "净资产快照分项与合计不符"
        }
    }
    val accountsById = accounts.index("账户") { it.id }
    val categoriesById = categories.index("分类") { it.id }
    val templatesById = templates.index("定期扣款") { it.id }
    val byId = transactions.index("流水") { it.id }
    val audit = calibrations.index("校准记录") { it.id }
    calibrations.forEach { row ->
        val fields = when (accountsById[row.accountId]?.type) {
            "FUND", "INVESTMENT" -> setOf("balance")
            "CREDIT" -> setOf("used_amount", "installment_amount")
            "LOAN" -> setOf("total_loan", "already_paid")
            else -> emptySet()
        }
        require(row.field in fields && row.before != row.after && row.after != null &&
            row.changedAt > 0 && (row.reason?.length ?: 0) <= 200) { "校准记录 ${row.id} 不完整或账户类型不匹配" }
    }
    val repaid = mutableMapOf<Long, Long>()
    budgets.index("预算") { it.id }
    // 预检既用于文件，也用于恢复前的本机副本。副本直接来自数据库，未经过 JSON 解码。
    accounts.forEach { row ->
        AccountType.valueOf(row.type)
        AccountSubType.valueOf(row.subType)
    }
    categories.forEach { row ->
        CategoryType.valueOf(row.type)
        if (row.parentId != null) {
            val parent = categoriesById[row.parentId]
            require(parent != null && parent.parentId == null && row.type == parent.type) {
                "分类 ${row.id} 缺少有效的上级分类"
            }
        }
    }
    templates.forEach { row ->
        require(row.sourceAccountId in accountsById && row.targetAccountId in accountsById) {
            "定期扣款 ${row.id} 引用的账户缺失，请重新导出完整备份"
        }
        val validPeriod = when (Frequency.valueOf(row.frequency)) {
            Frequency.MONTHLY -> (row.dayOfMonth ?: 0) in 1..31
            Frequency.WEEKLY -> (row.dayOfWeek ?: 0) in 1..7
            Frequency.CUSTOM_DAYS -> (row.intervalDays ?: 0) > 0
        }
        require(validPeriod && row.amount > 0 && row.sourceAccountId != row.targetAccountId) {
            "定期扣款 ${row.id} 的周期、金额或账户无效"
        }
    }
    var uncertainRepayments = 0
    transactions.forEach { row ->
        require(row.calibrationId == 0L || audit[row.calibrationId]?.let {
            it.accountId == row.accountId || it.accountId == row.targetAccountId
        } == true) { "流水 ${row.id} 的校准记录无效" }
        row.loanParentId?.let { id ->
            val parent = byId[id]
            require(parent != null && parent.loanParentId == null && parent.id != row.id) { "归还流水 ${row.id} 缺少有效原单" }
            // 已删除的归还明细仍须保留，但原单后来可能被修改或删除。
            if (!row.isDeleted) {
                require(!parent.isDeleted && parent.accountId == row.accountId && row.recurringId == null &&
                    ((parent.type == "LOAN_LEND" && row.type == "LOAN_BORROW") ||
                     (parent.type == "LOAN_BORROW" && row.type == "LOAN_LEND"))) { "归还流水 ${row.id} 与原单不匹配" }
                val total = Math.addExact(repaid[id] ?: 0L, row.amount)
                require(total <= parent.amount) { "借贷 ${parent.id} 归还超过本金" }
                repaid[id] = total
            }
        }
        val isTransfer = TransactionType.valueOf(row.type) == TransactionType.TRANSFER
        require(isTransfer || (row.targetAccountId == null && row.fee == 0L)) {
            "流水 ${row.id} 不是转账，不能有转入账户或手续费"
        }
        val target = row.targetAccountId?.let { accountsById[it] }
        require(row.accountId in accountsById && (row.targetAccountId == null || target != null) &&
            (!isTransfer || (target != null && row.accountId != target.id))) {
            "流水 ${row.id} 的账户缺失或无效，请重新导出完整备份"
        }
        require(row.categoryId == null || row.categoryId in categoriesById) { "流水 ${row.id} 的分类缺失" }
        require(row.recurringId == null || row.recurringId in templatesById) { "流水 ${row.id} 的定期模板缺失" }
        require(row.amount > 0 && row.fee >= 0 && row.amount <= Long.MAX_VALUE - row.fee) {
            "流水 ${row.id} 的金额或手续费无效"
        }
        val used = row.usedPart
        val installment = row.installmentPart
        if (isTransfer && target?.type == AccountType.CREDIT.name) {
            if (used == null && installment == null) {
                if (!row.isDeleted) uncertainRepayments++
            } else {
                require(used != null && used in 0..row.amount && installment == row.amount - used) {
                    "流水 ${row.id} 的还款拆分不完整或与总额不符，请核对原账单"
                }
            }
        } else {
            require(used == null && installment == null) { "流水 ${row.id} 不是信用还款，不能有还款拆分" }
        }
    }
    budgets.groupBy { it.yearMonth }.forEach { (month, rows) ->
        val valid = if (month.length == 4) month.toIntOrNull() in 1000..9999
        else YearMonth.parse(month).toString() == month
        require(valid) { "预算周期无效：$month" }
        val keys = rows.map { it.categoryId }.toSet()
        require(keys.size == rows.size && (null !in keys || rows.size == 1)) {
            "$month 的预算重复或同时包含总额和分类，请先核对"
        }
        require(rows.all { it.amount >= 0 && (it.categoryId == null || it.categoryId in categoriesById) }) {
            "$month 的预算金额无效或缺少分类"
        }
    }
    return buildList {
        if (preferences == null) add("旧备份不含偏好设置，将保留本机设置。")
        if (uncertainRepayments > 0) add("有 $uncertainRepayments 笔旧还款的拆分不确定，恢复后请在流水中核对。")
    }
}
