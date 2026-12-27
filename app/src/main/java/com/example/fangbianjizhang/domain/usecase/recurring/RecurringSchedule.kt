package com.example.fangbianjizhang.domain.usecase.recurring

import com.example.fangbianjizhang.domain.model.Frequency
import com.example.fangbianjizhang.domain.model.RecurringTemplate
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

object RecurringSchedule {
    const val MAX_CATCH_UP = 36
    data class ResumePlan(val missed: List<Long>, val next: Long, val tooMany: Boolean)

    private fun local(time: Long) = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
    private fun LocalDate.start() = atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    fun next(t: RecurringTemplate, due: Long): Long = firstAfter(t.frequency, t.dayOfMonth,
        t.dayOfWeek, t.intervalDays, due, due)

    // 按日历推进，不用固定的 24 小时；自定义间隔保留原来的相位。
    fun firstAfter(frequency: Frequency, dayOfMonth: Int?, dayOfWeek: Int?, intervalDays: Int?,
                   due: Long, cutoff: Long): Long {
        val anchor = local(due)
        val today = local(cutoff)
        return when (frequency) {
            Frequency.MONTHLY -> {
                val day = dayOfMonth ?: anchor.dayOfMonth
                fun inMonth(date: LocalDate) = date.withDayOfMonth(day.coerceIn(1, date.lengthOfMonth()))
                inMonth(today).takeIf { it.isAfter(today) } ?: inMonth(today.plusMonths(1))
            }
            Frequency.WEEKLY -> today.with(TemporalAdjusters.next(DayOfWeek.of(dayOfWeek ?: anchor.dayOfWeek.value)))
            Frequency.CUSTOM_DAYS -> {
                val interval = (intervalDays ?: 30).coerceAtLeast(1).toLong()
                anchor.plusDays((ChronoUnit.DAYS.between(anchor, today) / interval + 1) * interval)
            }
        }.start()
    }

    fun resume(t: RecurringTemplate, now: Long): ResumePlan {
        val missed = mutableListOf<Long>()
        var due = t.nextDueDate
        while (due <= now && missed.size < MAX_CATCH_UP) {
            missed += due
            due = next(t, due)
        }
        val tooMany = due <= now
        if (tooMany) due = firstAfter(t.frequency, t.dayOfMonth, t.dayOfWeek, t.intervalDays, due, now)
        return ResumePlan(missed, due, tooMany)
    }
}
