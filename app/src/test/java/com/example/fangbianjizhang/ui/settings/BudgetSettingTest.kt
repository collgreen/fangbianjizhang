package com.example.fangbianjizhang.ui.settings

import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.model.Category
import com.example.fangbianjizhang.domain.model.CategoryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BudgetSettingTest {
    @Test
    fun `inherit and stop have different persistence intents even with a previous draft`() {
        val draft = BudgetSettingUiState(mode = BudgetMode.TOTAL, totalBudget = "1000")
        assertNull(draft.copy(inherit = true).toBudget())
        val stopped = requireNotNull(draft.copy(mode = BudgetMode.NONE).toBudget())
        assertEquals(BudgetMode.NONE, stopped.mode)
        assertEquals(0L, stopped.total)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `empty active mode cannot erase this month or reactivate last month`() {
        BudgetSettingUiState(mode = BudgetMode.TOTAL, totalBudget = "").toBudget()
    }

    @Test(expected = IllegalArgumentException::class)
    fun `annual input that rounds to a stop marker is rejected`() {
        BudgetSettingUiState(mode = BudgetMode.TOTAL, totalBudget = "0.05", inputYearly = true).toBudget()
    }

    @Test
    fun `yearly category input rounds to cents and excludes categories removed from the form`() {
        val result = requireNotNull(BudgetSettingUiState(
            mode = BudgetMode.PER_CATEGORY,
            categories = listOf(Category(1, "餐饮", CategoryType.EXPENSE, icon = "")),
            categoryBudgets = mapOf(1L to "1200.06", 2L to "500"),
            inputYearly = true
        ).toBudget())
        assertEquals(100_01L, result.total)
        assertEquals(mapOf(1L to 100_01L), result.categories)
    }
}
