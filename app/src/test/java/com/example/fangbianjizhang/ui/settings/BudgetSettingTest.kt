package com.example.fangbianjizhang.ui.settings

import com.example.fangbianjizhang.data.local.db.dao.CategoryTotal
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.model.Category
import com.example.fangbianjizhang.domain.model.CategoryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BudgetSettingTest {
    @Test
    fun `inherit and stop have different persistence intents even with a previous draft`() {
        val draft = BudgetDraft(mode = BudgetMode.TOTAL, totalBudget = "1000")
        assertNull(draft.copy(inherit = true).toBudget(emptyList(), "月预算"))
        val stopped = requireNotNull(draft.copy(mode = BudgetMode.NONE).toBudget(emptyList(), "月预算"))
        assertEquals(BudgetMode.NONE, stopped.mode)
        assertEquals(0L, stopped.total)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `empty active mode cannot erase this month or reactivate last month`() {
        BudgetDraft(mode = BudgetMode.TOTAL, totalBudget = "").toBudget(emptyList(), "月预算")
    }

    @Test
    fun `annual input retains the last cent without monthly rounding`() {
        val draft = BudgetDraft(mode = BudgetMode.TOTAL, totalBudget = "0.05")
        assertEquals(5L, requireNotNull(draft.toBudget(emptyList(), "年预算")).total)
    }

    private val categories = listOf(Category(1, "餐饮", CategoryType.EXPENSE, icon = ""),
        Category(3, "住宿", CategoryType.EXPENSE, icon = ""))

    @Test
    fun `annual category input is exact and excludes categories removed from the form`() {
        val result = requireNotNull(BudgetDraft(
            mode = BudgetMode.PER_CATEGORY,
            categoryBudgets = mapOf(1L to "1200.06", 2L to "500")
        ).toBudget(categories, "年预算"))
        assertEquals(1200_06L, result.total)
        assertEquals(mapOf(1L to 1200_06L), result.categories)
    }

    @Test
    fun `balances distinguish overspending from no budget and retain zero spend categories`() {
        val rows = categoryBalances(categories, mapOf(1L to 100L, 2L to 50L),
            listOf(CategoryTotal(1, "餐饮", "", 150), CategoryTotal(3, "住宿", "", 50),
                CategoryTotal(4, "旧分类", "", 20), CategoryTotal(-1, "未分类", "", 10))).associateBy { it.id }
        assertEquals(-50L, rows.getValue(1).remaining)
        assertEquals(50L, rows.getValue(2).remaining)
        assertNull(rows.getValue(3).remaining)
        assertEquals(20L, rows.getValue(4).spent)
        assertNull(rows[-1L])
    }
}
