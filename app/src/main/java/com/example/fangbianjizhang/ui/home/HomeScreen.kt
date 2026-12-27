package com.example.fangbianjizhang.ui.home

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.fangbianjizhang.domain.model.BudgetMode
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.DailySummary
import com.example.fangbianjizhang.util.DateUtils

private val mottoList = listOf(
    "记账的人运气都不会太差，因为钱知道你在乎它。",
    "你和有钱人之间，可能就差一个记账的习惯。",
    "每一笔记录都是在给未来的自己攒底气。",
    "钱不是省出来的，但一定是记出来的。",
    "今天记下的每一分，都是明天少叹的每一口气。",
    "月光族的反义词不是有钱人，是记账的人。",
    "你不理财，财不理你。你不记账，账不饶你。",
    "坚持记账一个月，你会发现钱都花哪了。坚持三个月，钱就不敢乱跑了。",
    "别人刷短视频上瘾，你记账上瘾，段位不一样。",
    "富人的秘密：不是赚得多，而是每一笔都心里有数。",
    "打工人最大的安全感，不是存款六位数，而是知道每一位数怎么来的。",
    "记账不会让你变有钱，但不记账一定让你变穷得稀里糊涂。",
    "你以为记的是账，其实记的是对生活的掌控感。",
    "能坚持记账的人，自律程度已经打败了90%的人。",
    "今日份记账已完成，离财务自由又近了0.01%。",
    "有人靠运气暴富，有人靠记账慢富，后者更持久。",
    "钱包瘦了不可怕，可怕的是瘦了都不知道。",
    "记账就像健身，刚开始痛苦，坚持下来真香。",
    "每天记账三分钟，少走弯路一整年。",
    "你的账本，就是你最真实的人生纪录片。"
)

@Composable
fun HomeScreen(
    onEditTransaction: (Long) -> Unit = {},
    onSetBudget: () -> Unit = {},
    onRepeatTransaction: (Long) -> Unit = {},
    onLoans: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel()
) {
    CalendarRefresh(viewModel::refreshDate)
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val message by viewModel.message.collectAsStateWithLifecycle()
    val motto = remember { mottoList.random() }
    var deleteTarget by remember { mutableStateOf<Transaction?>(null) }
    val context = androidx.compose.ui.platform.LocalContext.current

    val settings = remember(context) { DisplaySettings(context) }
    val feedState = rememberLazyListState()
    var searching by rememberSaveable { mutableStateOf(false) }
    var actionTarget by remember { mutableStateOf<Transaction?>(null) }
    LaunchedEffect(message) {
        message?.let {
            android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show()
            viewModel.clearMessage()
        }
    }

    if (state.isLoading) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }
        return
    }

    CompositionLocalProvider(LocalHomeDisplay provides settings.value) {
        actionTarget?.let { tx ->
            AlertDialog(
                onDismissRequest = { actionTarget = null },
                title = { Text(transactionTitle(tx)) },
                text = {
                    Column {
                        if (tx.loanParentId == null) TextButton(onClick = {
                            actionTarget = null
                            onRepeatTransaction(tx.id)
                        }) { Text("再记一笔") }
                        TextButton(onClick = { actionTarget = null; deleteTarget = tx }) {
                            Text("删除记录", color = MaterialTheme.colorScheme.error)
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { actionTarget = null }) { Text("取消") } }
            )
        }
        deleteTarget?.let { tx ->
            DeleteConfirmDialog(
                tx = tx,
                onConfirm = {
                    viewModel.deleteTransaction(tx.id)
                    deleteTarget = null
                },
                onDismiss = { deleteTarget = null }
            )
        }

        if (searching) {
            SearchScreen(settings, { searching = false }, onEditTransaction, { actionTarget = it })
        } else {
            HomeFeed(state, viewModel, feedState, settings, motto, { searching = true }, onLoans,
                onEditTransaction, onSetBudget, { actionTarget = it })
        }
    }
}

@Composable
private fun HomeFeed(
    state: HomeUiState, viewModel: HomeViewModel, feedState: LazyListState, settings: DisplaySettings, motto: String,
    onSearch: () -> Unit, onLoans: () -> Unit, onEditTransaction: (Long) -> Unit,
    onSetBudget: () -> Unit, onActions: (Transaction) -> Unit
) {
    val cards = settings.value.cards
    LazyColumn(
        state = feedState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 92.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item { HomeTools(settings, onSearch, onLoans) }
        item { MonthSelector(state, viewModel) }
        if (HomeCard.Motto in cards) item { MottoCard(motto) }
        if (HomeCard.Summary in cards) item { MonthlySummaryCard(state) }
        if (HomeCard.Budget in cards) item { BudgetCard(state.budgetStatus, onSetBudget) }

        if (HomeCard.Reminders in cards && state.repaymentReminders.isNotEmpty()) {
            item { RepaymentSection(state.repaymentReminders) }
        }

        val accountNames = state.accounts.associate { it.id to it.name }
        state.dailySummaries.forEach { summary ->
            item {
                Card(
                    Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column {
                        DayHeader(summary)
                        summary.transactions.forEach { tx ->
                            TransactionItem(
                                tx = tx,
                                accountText = accountText(tx, accountNames),
                                onClick = { onEditTransaction(tx.id) },
                                onLongClick = { onActions(tx) }
                            )
                        }
                    }
                }
            }
        }

        if (state.dailySummaries.isEmpty()) {
            item {
                Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "暂无记录，点击 + 开始记账",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun MottoCard(motto: String) {
    Text(
        text = motto,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
    )
}

@Composable
private fun MonthSelector(state: HomeUiState, vm: HomeViewModel) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = { vm.prevMonth() }) { Text("◀") }
        Text("${state.year}年${state.month}月", style = MaterialTheme.typography.headlineMedium)
        TextButton(onClick = { vm.nextMonth() }) { Text("▶") }
    }
}

@Composable
private fun MonthlySummaryCard(state: HomeUiState) {
    Card(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("本月支出", style = MaterialTheme.typography.labelMedium)
                Text(
                    LocalHomeDisplay.current.amount(state.monthlyExpense),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("本月收入", style = MaterialTheme.typography.labelMedium)
                Text(
                    LocalHomeDisplay.current.amount(state.monthlyIncome),
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("结余", style = MaterialTheme.typography.labelMedium)
                Text(
                    LocalHomeDisplay.current.amount(state.monthlyIncome - state.monthlyExpense),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

@Composable
private fun BudgetCard(budget: BudgetStatus, onSetBudget: () -> Unit = {}) {
    if (budget.mode == BudgetMode.NONE) {
        Button(
            onClick = onSetBudget,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            )
        ) {
            Text("设置当前月预算", modifier = Modifier.padding(vertical = 4.dp))
        }
        if (budget.yearlyBudget == 0L) return
        Spacer(Modifier.height(10.dp))
    }

    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp).animateContentSize(spring(stiffness = Spring.StiffnessLow))) {
            if (budget.mode != BudgetMode.NONE) {
                BudgetProgress(title = "本月预算", budget = budget.budget, spent = budget.spent)
                if (budget.yearlyBudget > 0) Spacer(Modifier.height(14.dp))
            }
            if (budget.yearlyBudget > 0) {
                BudgetProgress(title = "年度预算", budget = budget.yearlyBudget, spent = budget.yearlySpent)
            }
        }
    }
}

@Composable
private fun BudgetProgress(title: String, budget: Long, spent: Long) {
    if (LocalHomeDisplay.current.hidden) {
        Text("$title  ••••", style = MaterialTheme.typography.titleMedium)
        return
    }
    val ratio = if (budget > 0) spent.toFloat() / budget else 0f
    val progressColor = when {
        ratio > 1f -> MaterialTheme.colorScheme.error
        ratio > 0.8f -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.primary
    }
    Text(title, style = MaterialTheme.typography.labelMedium)
    Spacer(Modifier.height(6.dp))
    Text(
        "已用 ${LocalHomeDisplay.current.amount(spent)} / ${LocalHomeDisplay.current.amount(budget)}",
        style = MaterialTheme.typography.titleMedium
    )
    Spacer(Modifier.height(10.dp))
    LinearProgressIndicator(
        progress = { ratio.coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
        color = progressColor,
        trackColor = MaterialTheme.colorScheme.surfaceContainerLow
    )
    Spacer(Modifier.height(6.dp))
    val remaining = budget - spent
    Text(
        if (remaining >= 0) "剩余 ${LocalHomeDisplay.current.amount(remaining)}"
        else "超支 ${LocalHomeDisplay.current.amount(-remaining)}",
        style = MaterialTheme.typography.bodySmall,
        color = if (remaining >= 0) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error
    )
}

@Composable
private fun DayHeader(summary: DailySummary) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(DateUtils.formatDay(summary.dayTimestamp), style = MaterialTheme.typography.titleSmall)
        Column(horizontalAlignment = Alignment.End) {
            Text("支 ${LocalHomeDisplay.current.amount(summary.totalExpense)}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium)
            Text("收 ${LocalHomeDisplay.current.amount(summary.totalIncome)}", color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun RepaymentSection(reminders: List<RepaymentReminder>) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("还款提醒", style = MaterialTheme.typography.titleSmall)
            reminders.forEach { r ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(r.accountName, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "每月${r.repaymentDay}日 · ${if (r.isCredit) "信用" else "贷款"}",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            if (r.daysLeft == 0) "今天到期" else "${r.daysLeft}天后",
                            color = if (r.daysLeft <= 3) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        if (r.amount > 0) {
                            Text(
                                "需还 ${LocalHomeDisplay.current.amount(r.amount)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 列表项的账户展示文案：转账显示“转出 → 转入”，其余显示交易账户名 */
private fun accountText(tx: Transaction, accountNames: Map<Long, String>): String? {
    // 账户列表尚未加载时不显示，避免闪现占位文案；已删除账户显示占位
    if (accountNames.isEmpty()) return null
    val from = accountNames[tx.accountId] ?: "未知账户"
    return if (tx.type == TransactionType.TRANSFER) {
        val to = tx.targetAccountId?.let { accountNames[it] ?: "未知账户" }
        if (to != null) "$from → $to" else from
    } else {
        from
    }
}

internal fun transactionTitle(tx: Transaction) = tx.categoryName ?: tx.type.displayLabel(tx.loanParentId)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TransactionItem(
    tx: Transaction,
    accountText: String?,
    onClick: () -> Unit,
    onLongClick: () -> Unit
) {
    val isExpense = tx.type == TransactionType.EXPENSE || tx.type == TransactionType.LOAN_LEND
    val isTransfer = tx.type == TransactionType.TRANSFER
    val color = when {
        isTransfer -> MaterialTheme.colorScheme.onSurface
        isExpense -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    val sign = when {
        isTransfer -> ""
        isExpense -> "-"
        else -> "+"
    }
    val title = transactionTitle(tx)
    val hidden = LocalHomeDisplay.current.hidden
    val subtitle = listOfNotNull(
        accountText,
        if (isTransfer && tx.fee > 0) "手续费 ${LocalHomeDisplay.current.amount(tx.fee)}" else null,
        tx.counterparty?.takeIf { it.isNotBlank() },
        tx.dueDate?.let { "到期 ${DateUtils.toLocalDate(it)}" },
        tx.note?.takeIf { !hidden && it.isNotBlank() }
    ).joinToString(" · ")

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Text(
            LocalHomeDisplay.current.amount(tx.amount, sign),
            color = color,
            style = MaterialTheme.typography.titleSmall
        )
    }
}

@Composable
private fun DeleteConfirmDialog(
    tx: Transaction,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    val isExpense = tx.type == TransactionType.EXPENSE || tx.type == TransactionType.LOAN_LEND
    val sign = if (isExpense) "-" else if (tx.type == TransactionType.TRANSFER) "" else "+"
    val typeName = transactionTitle(tx)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("删除记录") },
        text = {
            Text("确定删除这笔记录吗？\n\n$typeName  ${LocalHomeDisplay.current.amount(tx.amount, sign)}\n\n删除后账户余额将自动回退。")
        },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text("删除", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        }
    )
}

