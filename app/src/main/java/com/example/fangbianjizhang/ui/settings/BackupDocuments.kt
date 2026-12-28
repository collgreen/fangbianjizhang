package com.example.fangbianjizhang.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed

internal enum class DocumentAction { ENCRYPT, PLAIN, CSV, IMPORT }

internal class BackupDocuments(
    val launch: (DocumentAction) -> Unit,
    val result: Uri?,
    val action: DocumentAction?,
    val consume: () -> Unit
)

internal val LocalDocuments = staticCompositionLocalOf<BackupDocuments> { error("缺少文件选择入口") }

/** 选择器在锁层外注册，返回时仅暂存系统授权的 URI；解锁后才把它交给设置页。 */
@Composable
internal fun rememberBackupDocuments(): BackupDocuments {
    var result by rememberSaveable { mutableStateOf<Uri?>(null) }
    var action by rememberSaveable { mutableStateOf<DocumentAction?>(null) }
    fun receive(kind: DocumentAction, uri: Uri?) {
        result = uri
        action = if (uri == null) null else kind
    }
    val encrypted = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) {
        receive(DocumentAction.ENCRYPT, it)
    }
    val plain = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        receive(DocumentAction.PLAIN, it)
    }
    val csv = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) {
        receive(DocumentAction.CSV, it)
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        receive(DocumentAction.IMPORT, it)
    }
    return BackupDocuments(launch = { kind ->
        when (kind) {
            DocumentAction.ENCRYPT -> encrypted.launch("fangbianjizhang_backup.fbjz")
            DocumentAction.PLAIN -> plain.launch("fangbianjizhang_backup.json")
            DocumentAction.CSV -> csv.launch("fangbianjizhang_transactions.csv")
            DocumentAction.IMPORT -> restore.launch(arrayOf("*/*"))
        }
    }, result, action, consume = { result = null; action = null })
}

@Composable
internal fun DeliverDocument(documents: BackupDocuments, viewModel: SettingsViewModel) {
    val uri = documents.result ?: return
    val action = documents.action ?: return
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(uri, action, lifecycle) {
        lifecycle.withResumed {
            documents.consume()
            when (action) {
                DocumentAction.ENCRYPT -> viewModel.requestPassword(uri, creating = true)
                DocumentAction.PLAIN -> viewModel.exportPlainJson(uri)
                DocumentAction.CSV -> viewModel.exportCsv(uri)
                DocumentAction.IMPORT -> viewModel.requestPassword(uri, creating = false)
            }
        }
    }
}
