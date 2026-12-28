package com.example.fangbianjizhang.data.repository

import com.example.fangbianjizhang.data.local.datastore.BackupPreferences
import com.example.fangbianjizhang.data.local.db.entity.*
import com.example.fangbianjizhang.domain.model.*
import com.example.fangbianjizhang.domain.repository.LedgerCounts
import com.example.fangbianjizhang.util.DateUtils
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.time.YearMonth

internal data class LedgerSnapshot(
    val accounts: List<AccountEntity>,
    val categories: List<CategoryEntity>,
    val transactions: List<TransactionEntity>,
    val budgets: List<BudgetEntity>,
    val templates: List<RecurringEntity>,
    val preferences: BackupPreferences?,
    val exportedAt: Long = System.currentTimeMillis(),
    val calibrations: List<CalibrationEntity> = emptyList(),
    val netAssetSnapshots: List<NetAssetSnapshotEntity> = emptyList()
) {
    val counts get() = LedgerCounts(accounts.size, categories.size, transactions.size, budgets.size, templates.size,
        calibrations.size, netAssetSnapshots.size)
}

/** v1 没有还款拆分，v2 加入拆分，v3 保留原始 ID、删除状态和逐表数量，v4 新增校准及借贷关联，v5 保存真实净资产采样。 */
internal object BackupJson {
    private const val VERSION = 5
    private val optionalV1 = setOf("installment_amount", "image_uri", "last_executed_at", "used_part", "installment_part")

    fun encode(data: LedgerSnapshot): String = JSONObject().apply {
        put("schema_version", VERSION)
        put("exported_at", data.exportedAt)
        put("accounts", accountsToJson(data.accounts))
        put("categories", categoriesToJson(data.categories))
        put("transactions", transactionsToJson(data.transactions))
        put("calibrations", calibrationRows(data.calibrations))
        put("net_asset_snapshots", JSONArray().apply {
            data.netAssetSnapshots.forEach { row -> put(JSONObject().apply {
                put("local_date", row.localDate); put("captured_at", row.capturedAt)
                put("zone_id", row.zoneId); put("offset_minutes", row.offsetMinutes); put("source", row.source)
                put("fund_total", row.fundTotal); put("investment_total", row.investmentTotal)
                put("credit_used_total", row.creditUsedTotal); put("loan_remaining_total", row.loanRemainingTotal)
                put("net", row.net)
            }) }
        })
        put("budgets", budgetsToJson(data.budgets))
        put("recurring_templates", recurringToJson(data.templates))
        put("preferences", encodePreferences(requireNotNull(data.preferences)))
        put("counts", JSONObject().apply {
            put("accounts", data.accounts.size)
            put("categories", data.categories.size)
            put("transactions", data.transactions.size)
            put("calibrations", data.calibrations.size)
            put("net_asset_snapshots", data.netAssetSnapshots.size)
            put("budgets", data.budgets.size)
            put("recurring_templates", data.templates.size)
        })
    }.toString()

    fun calibrationRows(rows: List<CalibrationEntity>) = JSONArray().apply {
        rows.forEach { c -> put(JSONObject().apply {
            put("id", c.id); put("account_id", c.accountId); put("field", c.field)
            put("before_value", c.before ?: JSONObject.NULL); put("after_value", c.after ?: JSONObject.NULL)
            put("changed_at", c.changedAt); put("reason", c.reason ?: JSONObject.NULL)
        }) }
    }

    fun encodePreferences(values: BackupPreferences): JSONObject = JSONObject().apply {
        put("theme", values.theme.name)
        put("currency_symbol", values.currencySymbol)
        put("month_start_day", values.monthStartDay)
        put("auto_check_update", values.autoCheckUpdate)
        put("budget_mode", values.budgetMode.name)
    }

    fun decodePreferences(values: JSONObject) = with(values) {
        BackupPreferences(
            theme = enumValueOf<ThemeMode>(text("theme")),
            currencySymbol = text("currency_symbol").also { require(it.isNotBlank()) { "货币符号为空" } },
            monthStartDay = int("month_start_day").also { require(it in 1..31) { "每月起始日无效" } },
            autoCheckUpdate = bool("auto_check_update"),
            budgetMode = enumValueOf<BudgetMode>(text("budget_mode"))
        )
    }

    private fun accountsToJson(list: List<AccountEntity>): JSONArray {
        val arr = JSONArray()
        for (a in list) {
            arr.put(JSONObject().apply {
                put("id", a.id); put("name", a.name); put("type", a.type)
                put("sub_type", a.subType); put("balance", a.balance)
                put("total_limit", a.totalLimit ?: JSONObject.NULL)
                put("used_amount", a.usedAmount ?: JSONObject.NULL)
                put("installment_amount", a.installmentAmount ?: JSONObject.NULL)
                put("total_loan", a.totalLoan ?: JSONObject.NULL)
                put("already_paid", a.alreadyPaid ?: JSONObject.NULL)
                put("monthly_payment", a.monthlyPayment ?: JSONObject.NULL)
                put("bill_day", a.billDay ?: JSONObject.NULL)
                put("repayment_day", a.repaymentDay ?: JSONObject.NULL)
                put("icon", a.icon); put("sort_order", a.sortOrder)
                put("include_in_total", a.includeInTotal)
                put("created_at", a.createdAt)
                put("updated_at", a.updatedAt)
                put("is_deleted", a.isDeleted)
                put("deleted_at", a.deletedAt ?: JSONObject.NULL)
            })
        }
        return arr
    }

    private fun categoriesToJson(list: List<CategoryEntity>): JSONArray {
        val arr = JSONArray()
        for (c in list) {
            arr.put(JSONObject().apply {
                put("id", c.id); put("name", c.name); put("type", c.type)
                put("parent_id", c.parentId ?: JSONObject.NULL)
                put("icon", c.icon); put("sort_order", c.sortOrder)
                put("is_default", c.isDefault); put("created_at", c.createdAt)
                put("is_deleted", c.isDeleted)
                put("deleted_at", c.deletedAt ?: JSONObject.NULL)
            })
        }
        return arr
    }

    private fun transactionsToJson(list: List<TransactionEntity>): JSONArray {
        val arr = JSONArray()
        for (t in list) {
            arr.put(JSONObject().apply {
                put("loan_parent_id", t.loanParentId ?: JSONObject.NULL); put("calibration_id", t.calibrationId)
                put("id", t.id); put("type", t.type); put("amount", t.amount)
                put("category_id", t.categoryId ?: JSONObject.NULL)
                put("account_id", t.accountId)
                put("target_account_id", t.targetAccountId ?: JSONObject.NULL)
                put("fee", t.fee)
                put("counterparty", t.counterparty ?: JSONObject.NULL)
                put("due_date", t.dueDate ?: JSONObject.NULL)
                put("note", t.note ?: JSONObject.NULL)
                put("image_uri", t.imageUri ?: JSONObject.NULL)
                put("transaction_date", t.transactionDate)
                put("recurring_id", t.recurringId ?: JSONObject.NULL)
                put("used_part", t.usedPart ?: JSONObject.NULL)
                put("installment_part", t.installmentPart ?: JSONObject.NULL)
                put("created_at", t.createdAt)
                put("updated_at", t.updatedAt)
                put("is_deleted", t.isDeleted)
                put("deleted_at", t.deletedAt ?: JSONObject.NULL)
            })
        }
        return arr
    }

    private fun budgetsToJson(list: List<BudgetEntity>): JSONArray {
        val arr = JSONArray()
        for (b in list) {
            arr.put(JSONObject().apply {
                put("id", b.id)
                put("category_id", b.categoryId ?: JSONObject.NULL)
                put("amount", b.amount); put("year_month", b.yearMonth)
                put("created_at", b.createdAt)
                put("updated_at", b.updatedAt)
            })
        }
        return arr
    }

    private fun recurringToJson(list: List<RecurringEntity>): JSONArray {
        val arr = JSONArray()
        for (r in list) {
            arr.put(JSONObject().apply {
                put("id", r.id); put("name", r.name); put("amount", r.amount)
                put("frequency", r.frequency)
                put("day_of_month", r.dayOfMonth ?: JSONObject.NULL)
                put("day_of_week", r.dayOfWeek ?: JSONObject.NULL)
                put("interval_days", r.intervalDays ?: JSONObject.NULL)
                put("source_account_id", r.sourceAccountId)
                put("target_account_id", r.targetAccountId)
                put("next_due_date", r.nextDueDate)
                put("last_executed_at", r.lastExecutedAt ?: JSONObject.NULL)
                put("is_enabled", r.isEnabled); put("created_at", r.createdAt)
                put("updated_at", r.updatedAt)
                put("is_deleted", r.isDeleted)
            })
        }
        return arr
    }

    fun decode(json: String): LedgerSnapshot {
        val reader = JSONTokener(json)
        val root = reader.nextValue() as? JSONObject ?: error("请选择完整的账本备份")
        require(reader.nextClean() == '\u0000') { "备份末尾包含多余内容" }
        val version = root.int("schema_version")
        require(version in 1..VERSION) { "暂不支持备份版本 $version，请检查应用版本" }
        val exportedAt = root.long("exported_at")
        val legacy = version < 3
        if (version < 4) {
            require(!root.has("calibrations") || root.getJSONArray("calibrations").length() == 0) {
                "旧版备份含校准记录，请核对文件版本"
            }
        }
        val counts = if (legacy) null else root.getJSONObject("counts")
        if (version < 5) {
            require(!root.has("net_asset_snapshots") && root.optJSONObject("counts")?.has("net_asset_snapshots") != true) {
                "旧版备份含净资产快照，请核对文件版本"
            }
        }
        val prefs = if (version == 1 && !root.has("preferences")) null
            else decodePreferences(root.getJSONObject("preferences"))

        fun <T> rows(key: String, parse: JSONObject.() -> T): List<T> {
            val list = root.getJSONArray(key)
            require(counts == null || list.length() == counts.int(key)) { "$key 数量与备份清单不符" }
            return List(list.length()) { list.getJSONObject(it).parse() }
        }
        // 旧版从未写过的字段才允许缺失；新版的显式 null 与字段被截掉不能混为一谈。
        fun JSONObject.absent(key: String): Boolean {
            require(has(key) || (legacy && key == "deleted_at") || (version == 1 && key in optionalV1)) {
                "备份缺少字段 $key"
            }
            return isNull(key)
        }
        fun JSONObject.optionalLong(key: String) = if (absent(key)) null else long(key)
        fun JSONObject.optionalInt(key: String) = if (absent(key)) null else int(key)
        fun JSONObject.optionalText(key: String) = if (absent(key)) null else text(key)
        fun JSONObject.deleted() = !legacy && bool("is_deleted")
        fun JSONObject.updated() = long(if (legacy) "created_at" else "updated_at")
        val accounts = rows("accounts") {
            val accountType = enumValueOf<AccountType>(text("type"))
            fun debt(key: String, type: AccountType) = optionalLong(key) ?: if (legacy && accountType == type) 0L else null
            AccountEntity(
                id = long("id"), name = text("name"), type = accountType.name,
                subType = enumValueOf<AccountSubType>(text("sub_type")).name, balance = long("balance"),
                totalLimit = optionalLong("total_limit"), usedAmount = debt("used_amount", AccountType.CREDIT),
                installmentAmount = debt("installment_amount", AccountType.CREDIT),
                totalLoan = optionalLong("total_loan"), alreadyPaid = debt("already_paid", AccountType.LOAN),
                monthlyPayment = optionalLong("monthly_payment"), billDay = optionalInt("bill_day"),
                repaymentDay = optionalInt("repayment_day"), icon = text("icon"), sortOrder = int("sort_order"),
                includeInTotal = bool("include_in_total"), isDeleted = deleted(), deletedAt = optionalLong("deleted_at"),
                createdAt = long("created_at"), updatedAt = updated()
            )
        }
        val categories = rows("categories") {
            CategoryEntity(
                id = long("id"), name = text("name"), type = enumValueOf<CategoryType>(text("type")).name,
                parentId = optionalLong("parent_id"), icon = text("icon"), sortOrder = int("sort_order"),
                isDefault = bool("is_default"), isDeleted = deleted(), deletedAt = optionalLong("deleted_at"),
                createdAt = long("created_at")
            )
        }
        val templates = rows("recurring_templates") {
            RecurringEntity(
                id = long("id"), name = text("name"), amount = long("amount"),
                frequency = enumValueOf<Frequency>(text("frequency")).name,
                dayOfMonth = optionalInt("day_of_month"), dayOfWeek = optionalInt("day_of_week"),
                intervalDays = optionalInt("interval_days"), sourceAccountId = long("source_account_id"),
                targetAccountId = long("target_account_id"), nextDueDate = long("next_due_date"),
                lastExecutedAt = optionalLong("last_executed_at"), isEnabled = bool("is_enabled"),
                isDeleted = deleted(), createdAt = long("created_at"), updatedAt = updated()
            )
        }
        val transactions = rows("transactions") {
            if (version < 4) require(isNull("loan_parent_id") && (!has("calibration_id") || long("calibration_id") == 0L)) {
                "旧版备份含借贷或校准关联，请核对文件版本"
            }
            TransactionEntity(
                id = long("id"), type = enumValueOf<TransactionType>(text("type")).name,
                amount = long("amount"), categoryId = optionalLong("category_id"), accountId = long("account_id"),
                targetAccountId = optionalLong("target_account_id"), fee = long("fee"),
                counterparty = optionalText("counterparty"), dueDate = optionalLong("due_date"),
                note = optionalText("note"), imageUri = optionalText("image_uri"),
                loanParentId = if (version >= 4) optionalLong("loan_parent_id") else null,
                calibrationId = if (version >= 4) long("calibration_id") else 0L,
                transactionDate = long("transaction_date"), recurringId = optionalLong("recurring_id"),
                usedPart = optionalLong("used_part"), installmentPart = optionalLong("installment_part"),
                isDeleted = deleted(), deletedAt = optionalLong("deleted_at"),
                createdAt = long("created_at"), updatedAt = updated()
            )
        }
        val budgets = rows("budgets") {
            BudgetEntity(
                id = long("id"), categoryId = optionalLong("category_id"), amount = long("amount"),
                yearMonth = text("year_month"), createdAt = long("created_at"), updatedAt = updated()
            )
        }
        val calibrations = if (version < 4) emptyList() else rows("calibrations") {
            CalibrationEntity(id = long("id"), accountId = long("account_id"), field = text("field"),
                before = optionalLong("before_value"), after = optionalLong("after_value"),
                changedAt = long("changed_at"), reason = optionalText("reason"))
        }
        val snapshots = if (version < 5) emptyList() else rows("net_asset_snapshots") {
            NetAssetSnapshotEntity(
                localDate = text("local_date"), capturedAt = long("captured_at"), zoneId = text("zone_id"),
                offsetMinutes = int("offset_minutes"), source = text("source"), fundTotal = long("fund_total"),
                investmentTotal = long("investment_total"), creditUsedTotal = long("credit_used_total"),
                loanRemainingTotal = long("loan_remaining_total"), net = long("net")
            )
        }
        val history = if (legacy && prefs?.budgetMode == BudgetMode.NONE) {
            migrateDisabledBudget(budgets, exportedAt)
        } else budgets
        return LedgerSnapshot(accounts, categories, transactions, history, templates, prefs, exportedAt, calibrations, snapshots)
    }

    private fun migrateDisabledBudget(budgets: List<BudgetEntity>, exportedAt: Long): List<BudgetEntity> {
        val month = YearMonth.from(DateUtils.toLocalDate(exportedAt)).toString()
        val last = budgets.filter { it.yearMonth.length != 4 && it.yearMonth <= month }.maxOfOrNull { it.yearMonth } ?: return budgets
        if (budgets.any { it.yearMonth == last && it.categoryId == null && it.amount == 0L }) return budgets
        require(last != month) { "旧备份中 $month 的预算与停用状态冲突，请先核对" }
        val id = Math.addExact(budgets.maxOf { it.id }, 1L)
        return budgets + BudgetEntity(id, null, 0, month, exportedAt, exportedAt)
    }

    // JSONObject 的 getLong/optLong 会把数值字符串和小数转为整数，金额与 ID 禁止这种转换。
    private fun JSONObject.long(key: String): Long = when (val value = get(key)) {
        is Int -> value.toLong()
        is Long -> value
        else -> error("$key 应为整数")
    }
    private fun JSONObject.int(key: String) = Math.toIntExact(long(key))
    private fun JSONObject.bool(key: String) = get(key) as? Boolean ?: error("$key 应为布尔值")
    private fun JSONObject.text(key: String) = get(key) as? String ?: error("$key 应为文本")
}
