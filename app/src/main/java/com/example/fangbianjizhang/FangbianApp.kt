package com.example.fangbianjizhang

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.util.AmountFormatter
import com.example.fangbianjizhang.worker.AutoBackupSchedule
import com.example.fangbianjizhang.worker.RecurringWorker
import com.example.fangbianjizhang.worker.UpdateCheckWorker
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject

@HiltAndroidApp
class FangbianApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var prefs: PreferencesManager

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        // 货币符号设置全局生效
        appScope.launch {
            prefs.currencySymbol.collect { AmountFormatter.currencySymbol = it }
        }
        scheduleWorkers()
    }

    private fun scheduleWorkers() {
        val wm = WorkManager.getInstance(this)
        appScope.launch(Dispatchers.IO) {
            try {
                AutoBackupSchedule.reconcile(this@FangbianApp)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 调度失败已记录在本机备份状态，仍允许进入应用检查账本。
            }
        }

        val recurringWork = PeriodicWorkRequestBuilder<RecurringWorker>(
            1, TimeUnit.DAYS
        ).build()
        wm.enqueueUniquePeriodicWork(
            RecurringWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            recurringWork
        )

        val updateWork = PeriodicWorkRequestBuilder<UpdateCheckWorker>(
            1, TimeUnit.DAYS
        ).setConstraints(
            Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
        ).build()
        wm.enqueueUniquePeriodicWork(
            UpdateCheckWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            updateWork
        )
    }
}
