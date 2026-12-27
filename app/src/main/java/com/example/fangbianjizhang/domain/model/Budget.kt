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

/** 一次读取同一份历史快照，首页、统计和设置都按目标月查找最近的生效配置。 */
class BudgetHistory(rows: List<Budget>) {
    private val changes = rows.groupBy { it.yearMonth }
        .mapValuesTo(TreeMap()) { (_, values) -> EffectiveBudget.fromRows(values) }

    fun hasEntry(month: YearMonth): Boolean = changes.containsKey(month.toString())

    fun at(month: YearMonth): EffectiveBudget =
        changes.floorEntry(month.toString())?.value ?: EffectiveBudget()

    fun yearly(year: Int): Long = (1..12).sumOf { at(YearMonth.of(year, it)).total }
}
