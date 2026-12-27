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
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fangbianjizhang.domain.model.TransactionType

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RecordScreen(
    onBack: () -> Unit,
    viewModel: RecordViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val keyboardVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    var showDeleteConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(state.saved, state.deleted) {
        if (state.saved || state.deleted) onBack()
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
            title = { if (state.isEditMode) Text("编辑明细") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.Default.Close, "关闭")
                }
            },
            actions = {
                if (state.isEditMode) {
                    IconButton(
                        onClick = { showDeleteConfirm = true },
                        enabled = !state.isBusy && !state.needsSplitReview
                    ) {
                        Icon(Icons.Default.Delete, "删除", tint = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(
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

        // Scrollable content area
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState())
        ) {
            TypeTabs(state.type, viewModel::setType)
            AmountDisplay(state.amount)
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
