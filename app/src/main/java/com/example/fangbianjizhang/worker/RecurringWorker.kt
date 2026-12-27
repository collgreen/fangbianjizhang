package com.example.fangbianjizhang.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.fangbianjizhang.R
import com.example.fangbianjizhang.domain.usecase.recurring.ExecuteRecurringUseCase
import dagger.Lazy
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@HiltWorker
class RecurringWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val executeRecurring: Lazy<ExecuteRecurringUseCase>
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            val results = withContext(Dispatchers.IO) { executeRecurring.get().invoke() }
            val posted = results.sumOf { it.posted }
            val failures = results.filter { it.errorMessage != null }
            if (posted > 0 || failures.isNotEmpty()) {
                val first = failures.firstOrNull()?.let { "${it.templateName}：${it.errorMessage}" }
                showNotification(posted, failures.size, first)
            }
            // 业务失败（如账户被删）重试也不会成功，只通知不重试；
            // 每期执行已是原子事务，即便重试也不会重复扣款
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.retry()
        }
    }

    private fun showNotification(success: Int, failed: Int, firstError: String?) {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(CHANNEL_ID, "定期扣款", NotificationManager.IMPORTANCE_DEFAULT)
        nm.createNotificationChannel(channel)

        val text = buildString {
            if (success > 0) append("成功执行 $success 笔")
            if (failed > 0) {
                if (success > 0) append("，")
                append("$failed 个模板未完成。$firstError")
            }
        }
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("定期扣款")
            .setContentText(text)
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        const val WORK_NAME = "recurring_check"
        private const val CHANNEL_ID = "recurring_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
