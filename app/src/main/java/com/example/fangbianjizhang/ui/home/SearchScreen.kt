package com.example.fangbianjizhang.ui.home

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Clear
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fangbianjizhang.data.local.db.dao.SearchOption
import com.example.fangbianjizhang.data.mapper.toDomain
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.util.DateUtils
import java.time.LocalDate

@Composable
internal fun SearchScreen(
    settings: DisplaySettings,
    onBack: () -> Unit,
    onEdit: (Long) -> Unit,
    onActions: (Transaction) -> Unit,
    vm: SearchViewModel = hiltViewModel()
) {
    val hidden = settings.value.hidden
    val query by vm.request.collectAsStateWithLifecycle()
    val results by vm.results.collectAsStateWithLifecycle()
    var configure by remember { mutableStateOf(false) }
    // 修改条件回到首条；翻页或从编辑页返回时保留正在查看的位置。
    val list = key(query.input, query.filters) { rememberLazyListState() }
    fun close() { vm.clear(); onBack() }
    BackHandler { close() }
    CalendarRefresh { _, zone -> vm.zone(zone) }
    LaunchedEffect(hidden) { vm.privacy(hidden) }
    if (query.hidden != hidden) return
    if (configure) {
        val accounts by vm.accounts.collectAsStateWithLifecycle()
        val categories by vm.categories.collectAsStateWithLifecycle()
        FilterDialog(query.filters, hidden, accounts, categories,
            onApply = { vm.setFilters(it); configure = false }, onDismiss = { configure = false })
    }
    Column(Modifier.fillMaxSize().imePadding().padding(horizontal = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = ::close) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "退出搜索") }
            Text("搜索流水", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            PrivacyButton(settings)
            TextButton(onClick = { configure = true }) {
                Text(if (query.filters.count == 0) "筛选" else "筛选 · ${query.filters.count}")
            }
        }
        OutlinedTextField(query.input, vm::setInput, Modifier.fillMaxWidth(), singleLine = true,
            placeholder = { Text(if (hidden) "备注、分类、账户、对方" else "备注、分类、账户、对方或金额") },
            trailingIcon = {
                if (query.input.isNotEmpty()) IconButton(onClick = { vm.setInput("") }) { Icon(Icons.Outlined.Clear, "清空搜索词") }
            })
        val page = results?.takeIf { it.request == query }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = 92.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (query.filters.count > 0) item {
                val f = query.filters
                val summary = listOfNotNull(f.type?.label, f.account?.name, f.category?.name,
                    f.from?.let { "$it 起" }, f.until?.let { "至 $it" },
                    if (hidden) null else exactAmount(f.amount)?.let { settings.value.amount(it) })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(summary.joinToString(" · "), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { vm.setFilters(SearchFilters()) }) { Text("清除筛选") }
                }
            }
            when {
                page == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                page.rows.isEmpty() -> item { Text("未找到流水，试试其他关键词或筛选条件。", Modifier.padding(16.dp)) }
                else -> {
                    item { Text("已显示 ${page.rows.size} 笔 · 长按可再记一笔或删除", Modifier.padding(vertical = 4.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    items(page.rows, key = { it.entry.id }) { row ->
                        val tx = row.entry.toDomain().copy(categoryName = row.categoryName)
                        val accounts = listOfNotNull(row.fromName, row.toName).joinToString(" → ")
                        Card(Modifier.fillMaxWidth()) {
                            Text(DateUtils.toLocalDate(tx.transactionDate).toString(),
                                Modifier.padding(start = 14.dp, top = 10.dp), style = MaterialTheme.typography.labelMedium)
                            TransactionItem(tx, accounts, { onEdit(tx.id) }, { onActions(tx) })
                        }
                    }
                    if (page.hasMore) item { TextButton(onClick = vm::more, modifier = Modifier.fillMaxWidth()) { Text("加载更多") } }
                }
            }
        }
    }
}

@Composable
private fun FilterDialog(
    initial: SearchFilters, hidden: Boolean, accounts: List<SearchOption>, categories: List<SearchOption>,
    onApply: (SearchFilters) -> Unit, onDismiss: () -> Unit
) {
    var draft by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("筛选流水") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FilterChoice("类型", draft.type, TransactionType.entries, { it.label }) { draft = draft.copy(type = it) }
                FilterChoice("账户", draft.account, accounts, { it.name }) { draft = draft.copy(account = it) }
                FilterChoice("分类", draft.category, categories, { it.name }) { draft = draft.copy(category = it) }
                FilterDate("开始日期", draft.from) { draft = draft.copy(from = it) }
                FilterDate("结束日期", draft.until) { draft = draft.copy(until = it) }
                if (!draft.datesValid) Text("结束日期不能早于开始日期", color = MaterialTheme.colorScheme.error)
                if (!hidden) {
                    OutlinedTextField(value = draft.amount, onValueChange = { draft = draft.copy(amount = it) },
                        label = { Text("准确金额（可选）") }, singleLine = true, isError = !draft.amountValid,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                    if (!draft.amountValid) Text("请输入有效金额，最多两位小数", color = MaterialTheme.colorScheme.error)
                }
                TextButton(onClick = { draft = SearchFilters() }) { Text("重置条件") }
            }
        },
        confirmButton = { TextButton(onClick = { onApply(draft) }, enabled = draft.datesValid && draft.amountValid) { Text("应用") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

@Composable
private fun FilterDate(title: String, value: LocalDate?, onSelect: (LocalDate?) -> Unit) {
    val context = LocalContext.current
    val date = value ?: LocalDate.now()
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = {
            DatePickerDialog(context, { _, year, month, day -> onSelect(LocalDate.of(year, month + 1, day)) },
                date.year, date.monthValue - 1, date.dayOfMonth).show()
        }) { Text("$title：${value ?: "不限"}") }
        if (value != null) IconButton(onClick = { onSelect(null) }) { Icon(Icons.Outlined.Clear, "清除$title") }
    }
}

@Composable
private fun <T : Any> FilterChoice(title: String, value: T?, options: List<T>, name: (T) -> String, onSelect: (T?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }) { Text("$title：${value?.let(name) ?: "全部"} ▾") }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }, modifier = Modifier.heightIn(max = 300.dp)) {
            DropdownMenuItem(text = { Text("全部") }, onClick = { onSelect(null); expanded = false })
            options.forEach { option ->
                DropdownMenuItem(text = { Text(name(option)) }, onClick = { onSelect(option); expanded = false })
            }
        }
    }
}
