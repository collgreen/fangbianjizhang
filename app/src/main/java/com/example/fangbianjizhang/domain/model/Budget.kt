package com.example.fangbianjizhang.domain.model

import java.time.YearMonth
import java.util.TreeMap

data class Budget(
    val id: Long = 0,
    val categoryId: Long? = null,
    val amount: Long,
    val yearMonth: String
)

/** 没有记录时沿用上月；零元总额行表示从该月起停用，必须保留这个分界。 */
data class EffectiveBudget(
    val mode: BudgetMode = BudgetMode.NONE,
    val total: Long = 0,
    val categories: Map<Long, Long> = emptyMap()
) {
    companion object {
        fun fromRows(rows: List<Budget>): EffectiveBudget {
            val total = rows.firstOrNull { it.categoryId == null }
            if (total != null) {
                return if (total.amount > 0) EffectiveBudget(BudgetMode.TOTAL, total.amount)
                else EffectiveBudget()
            }
            val categories = rows.associate { requireNotNull(it.categoryId) to it.amount }
            return if (categories.isEmpty()) EffectiveBudget()
            else EffectiveBudget(BudgetMode.PER_CATEGORY, categories.values.sum(), categories)
        }
    }
}

/** YYYY 是独立的自然年额度，YYYY-MM 才参与逐月继承。旧月记录无法推断原来的输入口径。 */
class BudgetHistory(rows: List<Budget>) {
    private val changes = TreeMap<String, EffectiveBudget>()
    private val years = mutableMapOf<Int, EffectiveBudget>()

    init {
        rows.groupBy { it.yearMonth }.forEach { (period, values) ->
            val budget = EffectiveBudget.fromRows(values)
            if (period.length == 4) years[period.toInt()] = budget else changes[period] = budget
        }
    }

    fun hasEntry(month: YearMonth): Boolean = changes.containsKey(month.toString())

    fun at(month: YearMonth): EffectiveBudget =
        changes.floorEntry(month.toString())?.value ?: EffectiveBudget()

    fun explicitAnnual(year: Int): EffectiveBudget = years[year] ?: EffectiveBudget()

    fun annual(year: Int): EffectiveBudget {
        val explicit = explicitAnnual(year)
        val categories = mutableMapOf<Long, Long>()
        var unallocated = 0L
        for (month in 1..12) {
            val budget = at(YearMonth.of(year, month))
            if (budget.mode == BudgetMode.TOTAL) unallocated += budget.total
            budget.categories.forEach { (id, amount) -> categories[id] = (categories[id] ?: 0L) + amount }
        }
        // 同一分类只算一次。年总额控制全年上限，不抹掉月分类累计提供的分类参考值。
        categories.putAll(explicit.categories)
        val total = if (explicit.mode == BudgetMode.TOTAL) explicit.total else unallocated + categories.values.sum()
        val mode = when {
            total == 0L -> BudgetMode.NONE
            categories.isEmpty() || explicit.mode == BudgetMode.TOTAL -> BudgetMode.TOTAL
            else -> BudgetMode.PER_CATEGORY
        }
        return EffectiveBudget(mode, total, categories)
    }

    fun yearly(year: Int): Long = annual(year).total
}
