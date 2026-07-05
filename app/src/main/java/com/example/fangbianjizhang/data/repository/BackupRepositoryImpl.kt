package com.example.fangbianjizhang.data.repository

import android.content.Context
import android.net.Uri
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.data.local.db.dao.*
import com.example.fangbianjizhang.data.local.db.entity.*
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.model.ThemeMode
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.BackupRepository
import com.example.fangbianjizhang.domain.repository.ImportConflict
import com.example.fangbianjizhang.domain.repository.ImportSummary
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import com.example.fangbianjizhang.util.AmountFormatter
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject

class BackupRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val accountDao: AccountDao,
    private val categoryDao: CategoryDao,
    private val transactionDao: TransactionDao,
    private val budgetDao: BudgetDao,
    private val recurringDao: RecurringDao,
    private val prefs: PreferencesManager,
    private val runner: TransactionRunner
) : BackupRepository {

    override suspend fun exportJson(outputUri: Uri, password: String?): Result<Unit> =
        runCatching {
            val json = buildExportJson()
            val bytes = if (password != null) encrypt(json, password) else json.toByteArray()
            context.contentResolver.openOutputStream(outputUri)?.use { it.write(bytes) }
                ?: error("无法打开输出文件")
        }

    override suspend fun checkImportConflicts(inputUri: Uri, password: String?): Result<ImportConflict> =
        runCatching {
            val root = readJson(inputUri, password)
            val names = mutableListOf<String>()
            val accounts = root.optJSONArray("accounts")
            if (accounts != null) for (i in 0 until accounts.length()) {
                val name = accounts.getJSONObject(i).getString("name")
                if (accountDao.getByName(name) != null) names.add(name)
            }
            ImportConflict(names)
        }

    override suspend fun importJson(inputUri: Uri, password: String?, overwriteAccounts: Boolean): Result<ImportSummary> =
        runCatching {
            val root = readJson(inputUri, password)
            val version = root.optInt("schema_version", 1)
            require(version in 1..EXPORT_SCHEMA_VERSION) {
                "备份文件版本($version)不受支持，请升级 App 后再导入"
            }
            // 整个导入包在一个事务里：任何一条解析失败全部回滚，不会留下半个账本
            runner { parseAndImport(root, overwriteAccounts) }
        }

    private fun readJson(uri: Uri, password: String?): JSONObject {
        val bytes = readBytesLimited(uri)
        val json = if (password != null) decrypt(bytes, password) else String(bytes)
        return JSONObject(json)
    }

    /** 限制导入文件大小，避免一次性读入超大文件 OOM */
    private fun readBytesLimited(uri: Uri): ByteArray {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n == -1) break
                total += n
                if (total > MAX_IMPORT_BYTES) error("文件过大（超过 50MB）")
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        } ?: error("无法打开输入文件")
    }

    override suspend fun exportCsv(outputUri: Uri, start: Long, end: Long): Result<Unit> =
        runCatching {
            val transactions = transactionDao.getByDateRangeList(start, end)
            val categories = categoryDao.getAllActiveList().associateBy { it.id }
            val accounts = accountDao.getAllActiveList().associateBy { it.id }
            context.contentResolver.openOutputStream(outputUri)?.use { os ->
                BufferedWriter(OutputStreamWriter(os, Charsets.UTF_8)).use { w ->
                    w.write("﻿") // BOM for Excel
                    w.write("日期,类型,金额,分类,账户,备注,对方\n")
                    for (t in transactions) {
                        val cat = t.categoryId?.let { categories[it]?.name } ?: ""
                        val acc = accounts[t.accountId]?.name ?: ""
                        val amt = AmountFormatter.toDisplay(t.amount)
                        val typeLabel = runCatching { TransactionType.valueOf(t.type).label }
                            .getOrDefault(t.type)
                        val date = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.CHINA)
                            .format(java.util.Date(t.transactionDate))
                        w.write(
                            listOf(
                                date, typeLabel, amt,
                                csvField(cat), csvField(acc),
                                csvField(t.note), csvField(t.counterparty)
                            ).joinToString(",") + "\n"
                        )
                    }
                }
            } ?: error("无法打开输出文件")
        }

    /**
     * CSV 字段转义：双引号包裹 + 引号翻倍，含逗号/换行不再错列；
     * = + - @ 开头的内容前置单引号，防止 Excel 公式注入
     */
    private fun csvField(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        val guarded = if (raw.first() in "=+-@") "'$raw" else raw
        return "\"${guarded.replace("\"", "\"\"")}\""
    }

    private suspend fun buildExportJson(): String {
        val root = JSONObject()
        root.put("schema_version", EXPORT_SCHEMA_VERSION)
        root.put("exported_at", System.currentTimeMillis())
        root.put("accounts", accountsToJson(accountDao.getAllActiveList()))
        root.put("categories", categoriesToJson(categoryDao.getAllActiveList()))
        root.put("transactions", transactionsToJson(transactionDao.getAllActiveList()))
        root.put("budgets", budgetsToJson(budgetDao.getAllList()))
        root.put("recurring_templates", recurringToJson(recurringDao.getAllActiveList()))
        root.put("preferences", JSONObject().apply {
            put("theme", prefs.theme.first().name)
            put("currency_symbol", prefs.currencySymbol.first())
            put("month_start_day", prefs.monthStartDay.first())
            put("auto_check_update", prefs.autoCheckUpdate.first())
            put("budget_mode", prefs.budgetMode.first().name)
        })
        return root.toString(2)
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
            })
        }
        return arr
    }

    private fun transactionsToJson(list: List<TransactionEntity>): JSONArray {
        val arr = JSONArray()
        for (t in list) {
            arr.put(JSONObject().apply {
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
            })
        }
        return arr
    }

    /**
     * 导入策略（幂等）：
     * - 账户按名称去重（原有行为）
     * - 分类按 (类型, 父分类, 名称) 匹配已有分类复用，不重复插入默认分类
     * - 流水/预算按业务键去重，重复导入同一文件不会翻倍
     * - 引用的账户无法映射时跳过该条并计数，绝不回退旧 ID（会挂到种子账户上造成错账）
     */
    private suspend fun parseAndImport(root: JSONObject, overwrite: Boolean): ImportSummary {
        val now = System.currentTimeMillis()
        var acctCount = 0; var catCount = 0; var txnCount = 0
        var budgetCount = 0; var recurringCount = 0; var skipped = 0

        // old ID → new ID mappings
        val acctIdMap = mutableMapOf<Long, Long>()
        val catIdMap = mutableMapOf<Long, Long>()
        val recIdMap = mutableMapOf<Long, Long>()

        // ---------- 账户 ----------
        val accounts = root.optJSONArray("accounts")
        if (accounts != null) for (i in 0 until accounts.length()) {
            val o = accounts.getJSONObject(i)
            val oldId = o.optLong("id", 0)
            val entity = parseAccountJson(o, now)
            val existing = accountDao.getByName(entity.name)
            val newId = if (existing != null && overwrite) {
                accountDao.update(entity.copy(id = existing.id, createdAt = existing.createdAt))
                existing.id
            } else if (existing != null) {
                existing.id
            } else {
                accountDao.insert(entity)
            }
            if (oldId != 0L) acctIdMap[oldId] = newId
            acctCount++
        }

        // ---------- 分类（父先子后，两遍；按 类型|父|名 复用已有） ----------
        val existingCatKey = mutableMapOf<String, Long>()
        for (c in categoryDao.getAllActiveList()) {
            existingCatKey["${c.type}|${c.parentId ?: 0}|${c.name}"] = c.id
        }
        val categories = root.optJSONArray("categories")
        if (categories != null) {
            val parents = mutableListOf<JSONObject>()
            val children = mutableListOf<JSONObject>()
            for (i in 0 until categories.length()) {
                val o = categories.getJSONObject(i)
                if (o.isNull("parent_id")) parents.add(o) else children.add(o)
            }
            for (o in parents + children) {
                val oldId = o.optLong("id", 0)
                val oldParentId = o.optLongNull("parent_id")
                // 子分类的父必须已映射；映射不到则按一级分类导入（不回退旧 ID）
                val newParentId = oldParentId?.let { catIdMap[it] }
                val key = "${o.getString("type")}|${newParentId ?: 0}|${o.getString("name")}"
                val newId = existingCatKey[key] ?: categoryDao.insert(
                    CategoryEntity(
                        name = o.getString("name"), type = o.getString("type"),
                        parentId = newParentId,
                        icon = o.getString("icon"), sortOrder = o.optInt("sort_order", 0),
                        isDefault = o.optBoolean("is_default", false), createdAt = now
                    )
                ).also { existingCatKey[key] = it; catCount++ }
                if (oldId != 0L) catIdMap[oldId] = newId
            }
        }

        // ---------- 定期扣款模板（先于流水导入，流水的 recurring_id 需要映射） ----------
        val existingRecNames = recurringDao.getAllActiveList().map { it.name }.toMutableSet()
        val recurring = root.optJSONArray("recurring_templates")
        if (recurring != null) for (i in 0 until recurring.length()) {
            val o = recurring.getJSONObject(i)
            val oldId = o.optLong("id", 0)
            val src = acctIdMap[o.getLong("source_account_id")]
            val tgt = acctIdMap[o.getLong("target_account_id")]
            if (src == null || tgt == null) { skipped++; continue }
            if (o.getString("name") in existingRecNames) { skipped++; continue }
            val newId = recurringDao.insert(RecurringEntity(
                name = o.getString("name"), amount = o.getLong("amount"),
                frequency = o.getString("frequency"),
                dayOfMonth = o.optIntNull("day_of_month"),
                dayOfWeek = o.optIntNull("day_of_week"),
                intervalDays = o.optIntNull("interval_days"),
                sourceAccountId = src,
                targetAccountId = tgt,
                nextDueDate = o.getLong("next_due_date"),
                lastExecutedAt = o.optLongNull("last_executed_at"),
                isEnabled = o.optBoolean("is_enabled", true),
                createdAt = now, updatedAt = now
            ))
            existingRecNames.add(o.getString("name"))
            if (oldId != 0L) recIdMap[oldId] = newId
            recurringCount++
        }

        // ---------- 流水（严格映射 + 业务键去重） ----------
        val existingTxnKeys = transactionDao.getAllActiveList()
            .map { txnKey(it.type, it.amount, it.accountId, it.transactionDate, it.note) }
            .toMutableSet()
        val transactions = root.optJSONArray("transactions")
        if (transactions != null) for (i in 0 until transactions.length()) {
            val o = transactions.getJSONObject(i)
            val accountId = acctIdMap[o.getLong("account_id")]
            if (accountId == null) { skipped++; continue }
            val oldTargetId = o.optLongNull("target_account_id")
            val targetId = oldTargetId?.let { acctIdMap[it] }
            if (oldTargetId != null && targetId == null) { skipped++; continue }
            val key = txnKey(
                o.getString("type"), o.getLong("amount"), accountId,
                o.getLong("transaction_date"), o.optStringNull("note")
            )
            if (key in existingTxnKeys) { skipped++; continue }
            transactionDao.insert(TransactionEntity(
                type = o.getString("type"), amount = o.getLong("amount"),
                categoryId = o.optLongNull("category_id")?.let { catIdMap[it] },
                accountId = accountId,
                targetAccountId = targetId,
                fee = o.optLong("fee", 0),
                counterparty = o.optStringNull("counterparty"),
                dueDate = o.optLongNull("due_date"),
                note = o.optStringNull("note"),
                imageUri = o.optStringNull("image_uri"),
                transactionDate = o.getLong("transaction_date"),
                recurringId = o.optLongNull("recurring_id")?.let { recIdMap[it] },
                usedPart = o.optLongNull("used_part"),
                installmentPart = o.optLongNull("installment_part"),
                createdAt = now, updatedAt = now
            ))
            existingTxnKeys.add(key)
            txnCount++
        }

        // ---------- 预算（按 年月|分类 去重，已有的不覆盖） ----------
        val existingBudgetKeys = budgetDao.getAllList()
            .map { "${it.yearMonth}|${it.categoryId ?: 0}" }
            .toMutableSet()
        val budgets = root.optJSONArray("budgets")
        if (budgets != null) for (i in 0 until budgets.length()) {
            val o = budgets.getJSONObject(i)
            val oldCatId = o.optLongNull("category_id")
            val newCatId = oldCatId?.let { catIdMap[it] }
            if (oldCatId != null && newCatId == null) { skipped++; continue }
            val key = "${o.getString("year_month")}|${newCatId ?: 0}"
            if (key in existingBudgetKeys) { skipped++; continue }
            budgetDao.insert(BudgetEntity(
                categoryId = newCatId,
                amount = o.getLong("amount"),
                yearMonth = o.getString("year_month"),
                createdAt = now, updatedAt = now
            ))
            existingBudgetKeys.add(key)
            budgetCount++
        }

        // ---------- 偏好设置 ----------
        val prefsObj = root.optJSONObject("preferences")
        if (prefsObj != null) {
            prefsObj.optString("theme", "").takeIf { it.isNotEmpty() }?.let {
                runCatching { prefs.setTheme(ThemeMode.valueOf(it)) }
            }
            prefsObj.optString("currency_symbol", "").takeIf { it.isNotEmpty() }?.let {
                prefs.setCurrency(it)
            }
            if (prefsObj.has("month_start_day")) {
                prefs.setMonthStartDay(prefsObj.getInt("month_start_day"))
            }
            if (prefsObj.has("auto_check_update")) {
                prefs.setAutoCheckUpdate(prefsObj.getBoolean("auto_check_update"))
            }
            prefsObj.optString("budget_mode", "").takeIf { it.isNotEmpty() }?.let {
                runCatching { prefs.setBudgetMode(BudgetMode.valueOf(it)) }
            }
        }

        return ImportSummary(acctCount, catCount, txnCount, budgetCount, recurringCount, skipped)
    }

    private fun txnKey(type: String, amount: Long, accountId: Long, date: Long, note: String?) =
        "$type|$amount|$accountId|$date|${note ?: ""}"

    private fun parseAccountJson(o: JSONObject, now: Long) = AccountEntity(
        name = o.getString("name"), type = o.getString("type"),
        subType = o.getString("sub_type"), balance = o.getLong("balance"),
        totalLimit = o.optLongNull("total_limit"),
        // 负债字段归一为 0：NULL 会让后续 "used_amount + delta" 永远为 NULL，静默丢失记账
        usedAmount = if (o.getString("type") == "CREDIT") (o.optLongNull("used_amount") ?: 0) else o.optLongNull("used_amount"),
        installmentAmount = if (o.getString("type") == "CREDIT") (o.optLongNull("installment_amount") ?: 0) else o.optLongNull("installment_amount"),
        totalLoan = o.optLongNull("total_loan"),
        alreadyPaid = if (o.getString("type") == "LOAN") (o.optLongNull("already_paid") ?: 0) else o.optLongNull("already_paid"),
        monthlyPayment = o.optLongNull("monthly_payment"),
        billDay = o.optIntNull("bill_day"),
        repaymentDay = o.optIntNull("repayment_day"),
        icon = o.getString("icon"), sortOrder = o.optInt("sort_order", 0),
        includeInTotal = o.optBoolean("include_in_total", true),
        createdAt = now, updatedAt = now
    )

    private fun JSONObject.optLongNull(key: String): Long? =
        if (isNull(key)) null else optLong(key)

    private fun JSONObject.optIntNull(key: String): Int? =
        if (isNull(key)) null else optInt(key)

    private fun JSONObject.optStringNull(key: String): String? =
        if (isNull(key)) null else optString(key)

    // ---------- 加密 ----------
    // 新格式：AES-GCM（带认证标签，篡改密文会解密失败而不是解出乱码数据）
    // 旧格式（无魔数前缀）：AES-CBC，仅保留解密兼容

    private fun encrypt(data: String, password: String): ByteArray {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val key = deriveKey(password, salt, GCM_ITERATIONS)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(data.toByteArray())
        return GCM_MAGIC + salt + iv + encrypted
    }

    private fun decrypt(data: ByteArray, password: String): String {
        val isGcm = data.size > GCM_MAGIC.size + 28 &&
            data.copyOfRange(0, GCM_MAGIC.size).contentEquals(GCM_MAGIC)
        return if (isGcm) {
            val base = GCM_MAGIC.size
            val salt = data.copyOfRange(base, base + 16)
            val iv = data.copyOfRange(base + 16, base + 28)
            val encrypted = data.copyOfRange(base + 28, data.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                deriveKey(password, salt, GCM_ITERATIONS),
                GCMParameterSpec(128, iv)
            )
            String(cipher.doFinal(encrypted))
        } else {
            // 旧版 CBC 备份兼容
            val salt = data.copyOfRange(0, 16)
            val iv = data.copyOfRange(16, 32)
            val encrypted = data.copyOfRange(32, data.size)
            val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
            cipher.init(
                Cipher.DECRYPT_MODE,
                deriveKey(password, salt, LEGACY_ITERATIONS),
                IvParameterSpec(iv)
            )
            String(cipher.doFinal(encrypted))
        }
    }

    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, 256)
        val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        return SecretKeySpec(bytes, "AES")
    }

    companion object {
        /** 备份文件格式版本：v2 起包含 used_part / installment_part */
        private const val EXPORT_SCHEMA_VERSION = 2
        private const val MAX_IMPORT_BYTES = 50L * 1024 * 1024
        private val GCM_MAGIC = "FBJZ2".toByteArray(Charsets.US_ASCII)
        /** OWASP 2023 建议 PBKDF2-HmacSHA256 迭代 ≥ 210000 */
        private const val GCM_ITERATIONS = 210_000
        private const val LEGACY_ITERATIONS = 65_536
    }
}
