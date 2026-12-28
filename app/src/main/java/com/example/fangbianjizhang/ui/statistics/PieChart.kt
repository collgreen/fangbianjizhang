package com.example.fangbianjizhang.ui.statistics

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlin.math.atan2
import kotlin.math.roundToInt

private val pieColors = listOf(
    Color(0xFF2DB84D), Color(0xFFE8453C), Color(0xFFF5A623),
    Color(0xFF5B8DEF), Color(0xFF9B59B6), Color(0xFF1ABC9C),
    Color(0xFFE67E22), Color(0xFFE84393), Color(0xFF00B894),
    Color(0xFF6C5CE7)
)

internal fun shareLabel(fraction: Float): String {
    val tenths = (fraction * 1000).roundToInt()
    return when {
        fraction <= 0f -> "0%"
        fraction >= 1f -> "100%"
        tenths == 0 -> "<0.1%"
        tenths == 1000 -> ">99.9%"
        tenths % 10 == 0 -> "${tenths / 10}%"
        else -> "${tenths / 10}.${tenths % 10}%"
    }
}

@Composable
fun PieChart(
    slices: List<Float>,
    modifier: Modifier = Modifier,
    labels: List<String> = emptyList()
) {
    val total = slices.sum()
    if (total <= 0f) return
    val shares = slices.map { it / total }
    val largest = shares.indices.maxBy { shares[it] }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.weight(0.48f), contentAlignment = Alignment.Center) {
            Ring(shares)
            Column(Modifier.fillMaxWidth(0.58f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(labels.getOrNull(largest).orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(shareLabel(shares[largest]), style = MaterialTheme.typography.titleMedium)
            }
        }
        Column(Modifier.weight(0.52f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            shares.forEachIndexed { index, share ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.size(10.dp).background(pieColors[index % pieColors.size], CircleShape))
                    Text(labels.getOrNull(index) ?: "${index + 1}", Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(shareLabel(share), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

@Composable
private fun Ring(shares: List<Float>) {
    var rotationAngle by remember { mutableFloatStateOf(0f) }
    Canvas(
        modifier = Modifier.widthIn(max = 220.dp).fillMaxWidth().aspectRatio(1f)
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    val center = Offset(size.width / 2f, size.height / 2f)
                    val pos = change.position
                    val prev = pos - dragAmount
                    val a1 = atan2(prev.y - center.y, prev.x - center.x)
                    val a2 = atan2(pos.y - center.y, pos.x - center.x)
                    rotationAngle += Math.toDegrees((a2 - a1).toDouble()).toFloat()
                }
            }
    ) {
        val strokeWidth = size.minDimension * 0.17f
        val diameter = size.minDimension - strokeWidth
        var startAngle = -90f + rotationAngle
        shares.forEachIndexed { index, share ->
            val sweep = share * 360f
            drawArc(
                color = pieColors[index % pieColors.size],
                startAngle = startAngle,
                sweepAngle = sweep,
                useCenter = false,
                topLeft = Offset(strokeWidth / 2, strokeWidth / 2),
                size = Size(diameter, diameter),
                style = Stroke(width = strokeWidth)
            )
            startAngle += sweep
        }
    }
}
