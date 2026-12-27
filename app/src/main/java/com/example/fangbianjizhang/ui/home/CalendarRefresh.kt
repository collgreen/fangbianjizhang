package com.example.fangbianjizhang.ui.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

/** 回到前台立即刷新；前台持续停留时只在下一次本地午夜唤醒。 */
@Composable
internal fun CalendarRefresh(onDateChanged: (LocalDate, ZoneId) -> Unit) {
    val owner = LocalLifecycleOwner.current
    val refresh by rememberUpdatedState(onDateChanged)
    LaunchedEffect(owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (isActive) {
                val now = ZonedDateTime.now()
                val today = now.toLocalDate()
                refresh(today, now.zone)
                val midnight = today.plusDays(1).atStartOfDay(now.zone)
                delay(Duration.between(now, midnight).toMillis().coerceAtLeast(1))
            }
        }
    }
}
