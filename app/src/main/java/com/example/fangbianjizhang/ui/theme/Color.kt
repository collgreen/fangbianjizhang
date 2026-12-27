package com.example.fangbianjizhang.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

// 主色 - 清新绿
val PrimaryGreen = Color(0xFF146C39)
val PrimaryGreenDark = Color(0xFF66D980)
val OnPrimary = Color.White
val PrimaryContainer = Color(0xFFD4F5DC)
val OnPrimaryContainer = Color(0xFF0A3A18)
val PrimaryContainerDark = Color(0xFF1B5E2E)
val OnPrimaryContainerDark = Color(0xFFB8F0C8)

// 表面色
val SurfaceLight = Color(0xFFF6F9F7)
val SurfaceVariantLight = Color(0xFFFFFFFF)
val SurfaceDark = Color(0xFF111714)
val SurfaceVariantDark = Color(0xFF1C2420)
val SurfaceContainerLight = Color(0xFFEEF2EF)
val SurfaceContainerDark = Color(0xFF1C2420)

// 所有页面跟随应用内设置的主题（它可以与系统深浅色不同）。
val IncomeGreen: Color @Composable get() = MaterialTheme.colorScheme.primary
val ExpenseRed: Color @Composable get() = MaterialTheme.colorScheme.error
val WarningOrange: Color @Composable get() = MaterialTheme.colorScheme.tertiary

val OutlineLight = Color(0xFF707B73)
val OutlineDark = Color(0xFF929F97)
