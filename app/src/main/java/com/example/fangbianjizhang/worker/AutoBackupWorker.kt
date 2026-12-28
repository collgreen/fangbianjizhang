package com.example.fangbianjizhang.worker

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.example.fangbianjizhang.data.repository.AutoBackupProblem
import com.example.fangbianjizhang.domain.repository.AutoBackupFrequency
import com.example.fangbianjizhang.domain.repository.BackupRepository
import dagger.Lazy
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** 开关只属于当前设备；整本导入不改变用户在本机选择的周期。 */
internal object AutoBackupSchedule {
    const val WORK_NAME = "ledger_auto_backup"
    const val FREQUENCY = "frequency"
    private const val ERROR = "last_error"
    private const val SCHEDULE_ERROR = "schedule_error"
    private val mutex = Mutex()

    private fun prefs(context: Context) = context.getSharedPreferences(WORK_NAME, Context.MODE_PRIVATE)

    fun frequency(context: Context): AutoBackupFrequency {
        val saved = prefs(context).getString(FREQUENCY, null)
        return AutoBackupFrequency.entries.find { it.name == saved } ?: AutoBackupFrequency.OFF
    }

    fun lastError(context: Context): String? = with(prefs(context)) {
        listOfNotNull(getString(SCHEDULE_ERROR, null), getString(ERROR, null)).joinToString("\n").ifBlank { null }
    }

    fun record(context: Context, error: String?) {
        if (!prefs(context).edit().putString(ERROR, error).commit()) {
            Log.w(WORK_NAME, "无法持久化本机备份状态")
        }
    }

    /** 应用启动只校准 WorkManager，不构造仓库、不打开账本。调用方均在 IO 线程。 */
    suspend fun reconcile(context: Context, change: AutoBackupFrequency? = null, name: String = WORK_NAME) {
        mutex.withLock {
            val settings = prefs(context)
            val before = frequency(context)
            val selected = change ?: before
            try {
                if (selected != before) {
                    check(settings.edit().putString(FREQUENCY, selected.name).commit()) { "无法保存备份周期" }
                }
                val wm = WorkManager.getInstance(context)
                val active = wm.getWorkInfosForUniqueWork(name).get().filterNot { it.state.isFinished }
                val tag = "$name:${selected.name}"
                if (selected == AutoBackupFrequency.OFF) {
                    if (active.isNotEmpty()) wm.cancelUniqueWork(name).result.get()
                } else if (active.singleOrNull()?.tags?.contains(tag) != true) {
                    val days = if (selected == AutoBackupFrequency.DAILY) 1L else 7L
                    val request = PeriodicWorkRequestBuilder<AutoBackupWorker>(days, TimeUnit.DAYS)
                        .setInitialDelay(days, TimeUnit.DAYS)
                        .setInputData(workDataOf(FREQUENCY to selected.name))
                        .addTag(tag)
                        .build()
                    wm.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE, request)
                        .result.get()
                }
                if (settings.contains(SCHEDULE_ERROR)) settings.edit().remove(SCHEDULE_ERROR).apply()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val message = "本机备份调度失败，请检查存储空间后重新设置周期"
                if (!settings.edit().putString(FREQUENCY, before.name).putString(SCHEDULE_ERROR, message).commit()) {
                    Log.w(WORK_NAME, "无法持久化本机备份调度错误")
                }
                throw IllegalStateException(message, e)
            }
        }
    }
}

@HiltWorker
class AutoBackupWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: Lazy<BackupRepository>
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val expected = inputData.getString(AutoBackupSchedule.FREQUENCY)
        val finished = runBackup(applicationContext, expected, repository)
        if (finished || runAttemptCount >= 2) Result.success() else Result.retry()
    }

    companion object {
        internal suspend fun runBackup(context: Context, expected: String?, repository: Lazy<BackupRepository>): Boolean {
            return try {
                val current = AutoBackupSchedule.frequency(context)
                // 失效的任务连库也不打开；仓库取得互斥锁后还会复核一次开关。
                if (current == AutoBackupFrequency.OFF || current.name != expected) true
                else {
                    val failure = repository.get().runScheduledBackup(current).exceptionOrNull()
                    // 发布后维护失败已向用户报告，结束本轮，避免立即重试生成重复副本。
                    failure == null || (failure is AutoBackupProblem && failure.published)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                AutoBackupSchedule.record(context, "无法启动本机备份，请检查存储空间及账本状态")
                false
            }
        }
    }
}
