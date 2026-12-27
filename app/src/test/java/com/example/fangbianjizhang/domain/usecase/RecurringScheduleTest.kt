package com.example.fangbianjizhang.domain.usecase

import com.example.fangbianjizhang.domain.model.Frequency
import com.example.fangbianjizhang.domain.model.RecurringTemplate
import com.example.fangbianjizhang.domain.usecase.recurring.RecurringSchedule
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class RecurringScheduleTest {
    private fun date(text: String) = LocalDate.parse(text).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val template = RecurringTemplate(
        name = "还款", amount = 10000, frequency = Frequency.MONTHLY, dayOfMonth = 5,
        sourceAccountId = 1, targetAccountId = 2, nextDueDate = date("2026-01-05")
    )

    @Test fun `resume skips all paused dates unless user explicitly requests them`() {
        val plan = RecurringSchedule.resume(template, date("2026-03-06"))
        assertEquals(listOf("2026-01-05", "2026-02-05", "2026-03-05").map(::date), plan.missed)
        assertEquals(date("2026-04-05"), plan.next)
    }

    @Test fun `short February does not change original payment day`() {
        val t = template.copy(dayOfMonth = 31, nextDueDate = date("2024-01-31"))
        val plan = RecurringSchedule.resume(t, date("2024-02-29"))
        assertEquals(date("2024-02-29"), plan.missed.last())
        assertEquals(date("2024-03-31"), plan.next)
    }

    @Test fun `long pause keeps custom cadence and caps optional backfill`() {
        val t = template.copy(frequency = Frequency.CUSTOM_DAYS, intervalDays = 2)
        val plan = RecurringSchedule.resume(t, date("2026-04-05"))
        assertEquals(date("2026-04-07"), plan.next)
        assertEquals(true, plan.tooMany)
    }
}
