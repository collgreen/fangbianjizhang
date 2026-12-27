package com.example.fangbianjizhang.ui.home

import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.fangbianjizhang.util.AmountFormatter

internal enum class HomeCard(val title: String) {
    Motto("每日一句"), Summary("月度收支"), Budget("预算进度"), Reminders("还款提醒")
}

internal data class HomeDisplay(val hidden: Boolean = false, val cards: Set<HomeCard> = HomeCard.entries.toSet()) {
    fun amount(value: Long, sign: String = "") = if (hidden) "••••" else sign + AmountFormatter.toDisplayWithSymbol(value)
}

internal val LocalHomeDisplay = compositionLocalOf { HomeDisplay(hidden = true) }

/** 本机独立显示偏好；首次绘制前读取隐私开关，避免重启时闪现金额。 */
internal class DisplaySettings(context: Context) {
    private val prefs = context.getSharedPreferences("home_display", Context.MODE_PRIVATE)
    var value by mutableStateOf(HomeDisplay(
        hidden = prefs.getBoolean("hidden", false),
        cards = HomeCard.entries.filterTo(mutableSetOf()) { prefs.getBoolean(it.name, true) }
    ))
        private set

    fun togglePrivacy() {
        value = value.copy(hidden = !value.hidden)
        prefs.edit().putBoolean("hidden", value.hidden).apply()
    }

    fun setCard(card: HomeCard, visible: Boolean) {
        value = value.copy(cards = if (visible) value.cards + card else value.cards - card)
        prefs.edit().putBoolean(card.name, visible).apply()
    }
}

@Composable
internal fun PrivacyButton(settings: DisplaySettings) {
    IconButton(onClick = settings::togglePrivacy) {
        if (settings.value.hidden) Icon(Icons.Outlined.VisibilityOff, "显示首页金额")
        else Icon(Icons.Outlined.Visibility, "隐藏首页金额")
    }
}

@Composable
internal fun HomeTools(settings: DisplaySettings, onSearch: () -> Unit, onLoans: () -> Unit) {
    var configure by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalButton(onClick = onSearch, modifier = Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) {
            Icon(Icons.Outlined.Search, null, Modifier.size(20.dp))
            Spacer(Modifier.width(4.dp))
            Text("搜索流水")
        }
        TextButton(onClick = onLoans) { Text("借贷") }
        PrivacyButton(settings)
        IconButton(onClick = { configure = true }) { Icon(Icons.Outlined.Tune, "首页卡片设置") }
    }
    if (configure) AlertDialog(
        onDismissRequest = { configure = false },
        title = { Text("首页卡片") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                HomeCard.entries.forEach { card ->
                    val visible = card in settings.value.cards
                    Row(Modifier.fillMaxWidth().toggleable(visible, role = Role.Switch,
                        onValueChange = { settings.setCard(card, it) }).heightIn(min = 52.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(card.title, Modifier.weight(1f))
                        Switch(visible, onCheckedChange = null)
                    }
                }
                Text("只在本机生效。隐藏金额适用于首页和搜索，打开编辑页仍可查看金额。",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { configure = false }) { Text("完成") } }
    )
}
