package com.example.fangbianjizhang.ui.forecast

import androidx.lifecycle.ViewModel
import androidx.room.InvalidationTracker
import androidx.room.withTransaction
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.mapper.toDomain
import com.example.fangbianjizhang.domain.repository.RecurringRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import javax.inject.Inject

// 每次读账产生新身份，即使恢复后账户 ID、金额和日期恰好相同，也不能沿用表单。
internal class ForecastSession(val data: Forecast?)

@HiltViewModel
class ForecastViewModel @Inject constructor(
    private val db: AppDatabase,
    private val recurring: RecurringRepository
) : ViewModel() {
    internal val sessions: Flow<ForecastSession> = callbackFlow<Unit> {
        val observer = object : InvalidationTracker.Observer("accounts", "recurring_templates", "transactions", "schedule_cutoffs") {
            override fun onInvalidated(tables: Set<String>) { trySend(Unit) }
        }
        db.invalidationTracker.addObserver(observer)
        trySend(Unit)
        awaitClose { db.invalidationTracker.removeObserver(observer) }
    }.conflate().map {
        ForecastSession(db.withTransaction {
            val accounts = db.accountDao().getAllActiveList().map { it.toDomain() }
            val templates = db.recurringDao().getAllActiveList().filter { it.isEnabled }.mapNotNull { recurring.find(it.id) }
            Forecast.read(LocalDate.now(), accounts, templates, recurring::protectedThrough, recurring::hasOccurrence)
        })
    }.catch { emit(ForecastSession(null)) }.flowOn(Dispatchers.IO)
}
