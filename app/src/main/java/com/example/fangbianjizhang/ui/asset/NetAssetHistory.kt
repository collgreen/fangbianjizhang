package com.example.fangbianjizhang.ui.asset

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.dp
import com.example.fangbianjizhang.data.local.db.entity.NetAssetSnapshotEntity
import com.example.fangbianjizhang.util.AmountFormatter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

@Composable
internal fun NetAssetHistory(points: List<NetAssetSnapshotEntity>) {
    var expanded by remember { mutableStateOf(false) }
    // 跨时区向西旅行时，最后采样的日期可能早于上一条；图表仍按采样地自然日排列。
    val byTime = remember(points) { points.sortedByDescending { it.capturedAt } }
    val latest = byTime.firstOrNull()
    Card(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("净资产趋势", style = MaterialTheme.typography.titleSmall)
                Text(if (expanded) "收起" else "查看记录", color = MaterialTheme.colorScheme.primary)
            }
            if (latest == null) {
                Text("暂无实测记录", style = MaterialTheme.typography.bodySmall)
            } else {
                val delta = byTime.getOrNull(1)?.let {
                    (latest.net.toBigInteger() - it.net.toBigInteger()).toBigDecimal(2)
                }
                val change = when {
                    delta == null -> "首个记录，暂无对比"
                    delta.signum() > 0 -> "比上次记录增加 $delta"
                    delta.signum() < 0 -> "比上次记录减少 ${delta.abs()}"
                    else -> "与上次记录持平"
                }
                Text("${latest.localDate} · $change", style = MaterialTheme.typography.bodyMedium)
                if (points.size > 1) RecentTrend(points)
            }
            if (expanded) {
                Text("按采样地日期保留当天最后一次记录，空白日期没有采样。", style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 280.dp)) {
                    items(byTime, key = { it.localDate }) { point ->
                        val instant = Instant.ofEpochMilli(point.capturedAt)
                        val time = instant.atOffset(ZoneOffset.ofTotalSeconds(point.offsetMinutes * 60))
                        HorizontalDivider(Modifier.padding(vertical = 8.dp))
                        Text("${point.localDate}  ${time.format(DateTimeFormatter.ofPattern("HH:mm"))}  ${point.zoneId}",
                            style = MaterialTheme.typography.labelMedium)
                        Text(AmountFormatter.toDisplayWithSymbol(point.net), style = MaterialTheme.typography.titleMedium)
                        Text("资金 ${AmountFormatter.toDisplay(point.fundTotal)}  ·  投资 ${AmountFormatter.toDisplay(point.investmentTotal)}\n" +
                            "信用负债 ${AmountFormatter.toDisplay(point.creditUsedTotal)}  ·  贷款待还 ${AmountFormatter.toDisplay(point.loanRemainingTotal)}",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

/** 横坐标使用自然日间隔，隔天没有实测记录时断开曲线。 */
@Composable
private fun RecentTrend(points: List<NetAssetSnapshotEntity>) {
    val last = LocalDate.parse(points.last().localDate)
    val start = maxOf(last.minusDays(29), LocalDate.parse(points.first().localDate))
    val data = points.takeLast(30).filter { it.localDate >= start.toString() }
    val low = data.minOf { it.net }.toDouble()
    val span = data.maxOf { it.net }.toDouble() - low
    val color = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(86.dp).padding(5.dp)) {
        for (i in 0..2) {
            val y = size.height * i / 2
            drawLine(grid, Offset(0f, y), Offset(size.width, y))
        }
        var previous: Offset? = null
        var previousDay: Long? = null
        for (point in data) {
            val day = LocalDate.parse(point.localDate).toEpochDay()
            val x = size.width * (day - start.toEpochDay()) / (last.toEpochDay() - start.toEpochDay())
            val y = if (span == 0.0) size.height / 2 else size.height * (1 - (point.net - low) / span).toFloat()
            val here = Offset(x, y)
            if (previousDay == day - 1) previous?.let { drawLine(color, it, here, 2.dp.toPx()) }
            drawCircle(color, 3.dp.toPx(), here)
            previous = here
            previousDay = day
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(start.toString(), style = MaterialTheme.typography.labelSmall)
        Text("${data.size} 个实测点", style = MaterialTheme.typography.labelSmall)
        Text(last.toString(), style = MaterialTheme.typography.labelSmall)
    }
}
