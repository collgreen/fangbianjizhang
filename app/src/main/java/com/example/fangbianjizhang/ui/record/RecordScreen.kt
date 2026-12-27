package com.example.fangbianjizhang.ui.record

import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.util.AmountFormatter
import com.example.fangbianjizhang.util.DateUtils

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordScreen(
    onBack: () -> Unit,
    onRepeat: (Long) -> Unit,
    onCreated: (Long) -> Unit,
    viewModel: RecordViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(state.saved, state.deleted) {
        val created = state.createdId
        if (created != null) onCreated(created) else if (state.saved || state.deleted) onBack()
    }

    LaunchedEffect(state.errorMessage) {
        state.errorMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            viewModel.clearError()
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        // Top bar
        TopAppBar(
            title = {
                when {
                    state.isLinkedRepayment -> Text("还款明细")
                    state.isEditMode -> Text("编辑明细", maxLines = 1)
                    state.isRepeat -> Text("再记一笔")
                }
            },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.Close, "关闭")
                }
            },
            actions = {
                if (state.isEditMode) {
                    if (!state.isLinkedRepayment) {
                        TextButton(onClick = { state.original?.let { onRepeat(it.id) } }, enabled = !state.isBusy) {
                            Text("再记一笔")
                        }
                    }
                    IconButton(
                        onClick = { showDeleteConfirm = true },
                        enabled = !state.isBusy && !state.needsSplitReview
                    ) {
                        Icon(Icons.Default.Delete, "删除", tint = MaterialTheme.colorScheme.error)
                    }
                }
                if (!state.isLinkedRepayment) TextButton(
                    onClick = { viewModel.save() },
                    enabled = !state.isBusy && state.amount.isNotBlank()
                ) { Text("保存") }
            }
        )

        if (state.isLoading || state.loadFailed) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                if (state.isLoading) CircularProgressIndicator()
                else Text("无法打开这笔流水，请返回后重试。")
            }
            return@Column
        }

        if (showDeleteConfirm) {
            AlertDialog(
                onDismissRequest = { showDeleteConfirm = false },
                title = { Text("删除记录") },
                text = { Text("确定删除这笔记录吗？删除后账户余额将自动回退。") },
                confirmButton = {
                    TextButton(onClick = {
                        showDeleteConfirm = false
                        viewModel.delete()
                    }) { Text("删除", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { showDeleteConfirm = false }) { Text("取消") }
                }
            )
        }

        if (state.isLinkedRepayment) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                AmountDisplay(state.amount)
                Text("这笔还款已关联原借贷。如需修改，请先删除，再从原借贷记录重新还款。")
                Text("账户：${state.accounts.find { it.id == state.accountId }?.name ?: "已停用"}")
                Text("记账日：${DateUtils.toLocalDate(state.date)}")
                if (state.counterparty.isNotBlank()) Text("对方：${state.counterparty}")
                if (state.note.isNotBlank()) Text("备注：${state.note}")
            }
            return@Column
        }

        // Scrollable content area
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState())
        ) {
            TypeTabs(state.type, viewModel::setType)
            if (state.repeatAmount != null && state.amount.isEmpty()) {
                TextButton(onClick = viewModel::usePreviousAmount,
                    modifier = Modifier.align(Alignment.End).padding(horizontal = 12.dp)) {
                    Text("填入原金额 ${AmountFormatter.toDisplayWithSymbol(checkNotNull(state.repeatAmount))}")
                }
            } else AmountDisplay(state.amount)
            state.selectionError()?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
            }
            if (state.type == TransactionType.EXPENSE || state.type == TransactionType.INCOME) {
                CategoryGrid(state, viewModel)
            }
            AccountSelector(state, viewModel)
            RecordDetails(state, viewModel)
            NoteField(state.note, viewModel::setNote)
        }

        // Number pad fixed at bottom
        if (!keyboardVisible) NumberPad(viewModel)
    }
}
