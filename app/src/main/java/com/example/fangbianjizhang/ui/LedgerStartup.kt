package com.example.fangbianjizhang.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.SkippedSchedule
import com.example.fangbianjizhang.data.local.db.UpgradeNotice
import com.example.fangbianjizhang.util.DateUtils
import dagger.Lazy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private sealed interface Startup {
    data object Opening : Startup
    data object Failed : Startup
    data object Ready : Startup
    data class Review(val schedules: List<SkippedSchedule>) : Startup
    data object Dismissing : Startup
}

@Composable
internal fun LedgerStartup(database: Lazy<AppDatabase>, onReady: () -> Unit, content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    var state by remember { mutableStateOf<Startup>(Startup.Opening) }
    LaunchedEffect(state) {
        val current = state
        if (current == Startup.Ready) {
            onReady()
        } else if (current == Startup.Opening || current == Startup.Dismissing) {
            state = try {
                withContext(Dispatchers.IO) {
                    // 强制完成首次开库回调，之后页面和 ViewModel 才可以访问账本。
                    database.get().openHelper.writableDatabase
                    val notice = UpgradeNotice(context, AppDatabase.DB_NAME)
                    if (current == Startup.Dismissing) notice.dismiss()
                    notice.pending()?.let { Startup.Review(it) } ?: Startup.Ready
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Startup.Failed
            }
        }
    }
    if (state == Startup.Ready) {
        content()
        return
    }
    Surface(Modifier.fillMaxSize()) {
        Box(Modifier.safeDrawingPadding().padding(24.dp), contentAlignment = Alignment.Center) {
            when (val current = state) {
                Startup.Failed -> Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("暂时无法打开账本", style = MaterialTheme.typography.headlineSmall)
                    Text("请检查设备剩余空间后重试。如果仍无法打开，请保留应用和数据，避免卸载或清除数据。")
                    Button(onClick = { state = Startup.Opening }) { Text("重试") }
                }
                is Startup.Review -> UpgradeReview(current.schedules) { state = Startup.Dismissing }
                else -> CircularProgressIndicator()
            }
        }
    }
}

@Composable
private fun UpgradeReview(schedules: List<SkippedSchedule>, onDismiss: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item { Text("升级完成", style = MaterialTheme.typography.headlineMedium) }
            item { Text("已保留升级前的账户余额和手动校准金额，没有按旧流水重新算账。") }
            if (schedules.isNotEmpty()) {
                item { Text("以下 ${schedules.size} 个定期模板已跳过升级前到期的扣款，没有自动补扣。") }
                items(schedules) { schedule ->
                    Column {
                        Text(schedule.name, style = MaterialTheme.typography.titleMedium)
                        Text("原到期日：${DateUtils.toLocalDate(schedule.due)}")
                        Text("升级后首期：${DateUtils.toLocalDate(schedule.next)}")
                    }
                }
                item { Text("请先核对流水和余额。若余额已包含这笔扣款，无需补录。确有漏记时，点首页「＋」，选择「记账日」后手动补录。补录会改变余额。") }
            }
        }
        Button(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("我知道了") }
    }
}
