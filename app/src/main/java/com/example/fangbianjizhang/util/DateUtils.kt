package com.example.fangbianjizhang.util

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

object DateUtils {
    /** 查询使用本地日历日闭区间，按下一天零点反推末毫秒，兼容夏令时。 */
    fun dateRange(first: LocalDate, last: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Pair<Long, Long> {
        require(!first.isAfter(last)) { "结束日期不能早于开始日期" }
        val start = first.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = last.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        return start to end
    }

    fun monthRange(year: Int, month: Int): Pair<Long, Long> {
        val ym = YearMonth.of(year, month)
        return dateRange(ym.atDay(1), ym.atEndOfMonth())
    }

    fun yearRange(year: Int): Pair<Long, Long> =
        dateRange(LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31))

    fun dayRange(timestamp: Long): Pair<Long, Long> = toLocalDate(timestamp).let { dateRange(it, it) }

    fun toLocalDate(timestamp: Long): LocalDate =
        Instant.ofEpochMilli(timestamp).atZone(ZoneId.systemDefault()).toLocalDate()

    fun formatDay(timestamp: Long): String {
        val date = toLocalDate(timestamp)
        val dow = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.CHINESE)
        return "${date.monthValue}月${date.dayOfMonth}日 $dow"
    }

    fun currentYearMonth(): String = YearMonth.now().toString()
}
