package com.example.fangbianjizhang.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.util.AmountFormatter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BudgetSettingScreen(
    onBack: () -> Unit,
    viewModel: BudgetSettingViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var confirmChange by remember { mutableStateOf(false) }
    val effectiveMode = if (state.inherit) state.previousBudget.mode else state.mode
    if (confirmChange) {
        AlertDialog(
            onDismissRequest = { confirmChange = false },
            title = { Text("更改本月预算？") },
            text = { Text("将替换本月的预算设置，后续月份会沿用新设置。之前月份不受影响。") },
            confirmButton = {
                TextButton(onClick = { confirmChange = false; viewModel.save() }) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { confirmChange = false }) { Text("取消") } }
        )
    }

    LaunchedEffect(state.saved) {
        if (state.saved) onBack()
    }

    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            viewModel.clearError()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("预算设置") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
                    }
                },
                actions = {
                    TextButton(
                        enabled = !state.loading && !state.saving,
                        onClick = {
                            if (state.initialMode != BudgetMode.NONE && effectiveMode != state.initialMode) {
                                confirmChange = true
                            } else viewModel.save()
                        }
                    ) { Text("保存") }
                }
            )
        }
    ) { padding ->
        if (state.loading || state.saving) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item { ModeSelector(state, viewModel::setMode, viewModel::setInherit) }
            if (state.inherit) return@LazyColumn

            if (state.mode != BudgetMode.NONE) {
                item { PeriodToggle(state.inputYearly) { viewModel.setInputYearly(it) } }
            }

            val periodLabel = if (state.inputYearly) "每年" else "每月"

            if (state.mode == BudgetMode.TOTAL) {
                item {
                    OutlinedTextField(
                        value = state.totalBudget,
                        onValueChange = { viewModel.setTotalAmount(it) },
                        label = { Text("${periodLabel}总预算 (元)") },
                        supportingText = if (state.inputYearly) {
                            { Text("月年联动：保存时换算为每月预算（÷12），首页同时展示月度与年度进度") }
                        } else null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            if (state.mode == BudgetMode.PER_CATEGORY) {
                items(state.categories, key = { it.id }) { cat ->
                    OutlinedTextField(
                        value = state.categoryBudgets[cat.id] ?: "",
                        onValueChange = { viewModel.setCategoryAmount(cat.id, it) },
                        label = { Text("${cat.icon} ${cat.name}（$periodLabel）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun PeriodToggle(inputYearly: Boolean, onSelect: (Boolean) -> Unit) {
    Column {
        Text("输入口径", style = MaterialTheme.typography.titleSmall)
        Spacer(Modifier.height(8.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = !inputYearly,
                onClick = { onSelect(false) },
                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2)
            ) { Text("按月") }
            SegmentedButton(
                selected = inputYearly,
                onClick = { onSelect(true) },
                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2)
            ) { Text("按年") }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "按年输入时换算为每月金额，从本月生效。年度预算合计按各月实际设置计算。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ModeSelector(
    state: BudgetSettingUiState,
    onSelect: (BudgetMode) -> Unit,
    onInherit: () -> Unit
) {
    Column {
        Text("${state.month.year}年${state.month.monthValue}月预算", style = MaterialTheme.typography.titleSmall)
        val previous = state.previousBudget
        val label = if (previous.mode == BudgetMode.NONE) "未设置预算"
        else "${previous.mode.displayName()} ${AmountFormatter.toDisplayWithSymbol(previous.total)}"
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RadioButton(selected = state.inherit, onClick = onInherit)
            Text("承接上月（$label）", Modifier.padding(start = 4.dp))
        }
        Spacer(Modifier.height(8.dp))
        BudgetMode.entries.forEach { mode ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(
                    selected = !state.inherit && mode == state.mode,
                    onClick = { onSelect(mode) }
                )
                Text(
                    text = mode.displayName(),
                    modifier = Modifier.padding(start = 4.dp)
                )
            }
        }
    }
}

private fun BudgetMode.displayName() = when (this) {
    BudgetMode.NONE -> "从本月停用"
    BudgetMode.TOTAL -> "总额预算"
    BudgetMode.PER_CATEGORY -> "分类预算"
}
