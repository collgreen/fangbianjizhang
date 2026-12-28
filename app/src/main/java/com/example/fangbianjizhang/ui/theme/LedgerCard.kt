package com.example.fangbianjizhang.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun LedgerCard(content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerHighest, contentColor = colors.onSurface),
        border = BorderStroke(1.dp, colors.outlineVariant),
        content = content
    )
}

/** 金额按实际文本宽度排版，窄屏或大字号下整项移到下一行。 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LedgerRow(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) { content() }
}

@Composable
internal fun LedgerSummary(
    title: String, amount: String,
    firstLabel: String, firstAmount: String, firstColor: Color,
    secondLabel: String, secondAmount: String, secondColor: Color
) {
    val colors = MaterialTheme.colorScheme
    LedgerCard {
        Column(
            Modifier.fillMaxWidth().background(colors.primary).padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.onPrimary)
            Text(amount, style = MaterialTheme.typography.headlineLarge, color = colors.onPrimary)
        }
        LedgerRow(Modifier.padding(horizontal = 20.dp, vertical = 14.dp)) {
            SummaryItem(firstLabel, firstAmount, firstColor)
            SummaryItem(secondLabel, secondAmount, secondColor)
        }
    }
}

@Composable
private fun SummaryItem(label: String, amount: String, color: Color) {
    Column(Modifier.padding(end = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(amount, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = color)
    }
}
