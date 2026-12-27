package com.example.fangbianjizhang.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.fangbianjizhang.BuildConfig
import com.example.fangbianjizhang.MainActivity
import com.example.fangbianjizhang.R
import com.example.fangbianjizhang.data.local.datastore.PreferencesManager
import com.example.fangbianjizhang.util.UpdateSupport
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.util.UUID

/** 最多尝试三次，随后等待下一次周期任务。请求期间关闭开关也不再通知。 */
internal suspend fun shouldRetryUpdate(
    attempt: Int,
    enabled: suspend () -> Boolean,
    fetchVersion: () -> String?,
    notifyVersion: (String) -> Unit
): Boolean = try {
    if (!enabled()) false else {
        val version = fetchVersion()
        if (version != null && UpdateSupport.isNewerVersion(version, BuildConfig.VERSION_NAME) && enabled()) {
            notifyVersion(version)
        }
        version == null && attempt < 2
    }
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    attempt < 2
}

@HiltWorker
class UpdateCheckWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val prefs: PreferencesManager
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val retry = shouldRetryUpdate(runAttemptCount, { prefs.autoCheckUpdate.first() },
            { UpdateSupport.fetchLatest()?.version }, ::showUpdateNotification)
        if (retry) Result.retry() else Result.success()
    }

    private fun showUpdateNotification(version: String) {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, "版本更新", NotificationManager.IMPORTANCE_DEFAULT))
        val intent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            action = ACTION_CHECK
            val token = UUID.randomUUID().toString()
            check(notificationPrefs(applicationContext).edit().putString(TOKEN, token).commit())
            putExtra(TOKEN, token)
        }
        val pending = PendingIntent.getActivity(applicationContext, NOTIFICATION_ID, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("发现新版本 v$version")
            .setContentText("点击进入设置，重新检查并确认更新")
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()
        nm.notify(NOTIFICATION_ID, notification)
    }

    companion object {
        const val WORK_NAME = "update_check"
        private const val CHANNEL_ID = "update_channel"
        private const val NOTIFICATION_ID = 1002
        private const val ACTION_CHECK = "com.example.fangbianjizhang.CHECK_UPDATE"
        private const val TOKEN = "notificationId"
        private fun notificationPrefs(context: Context) = context.getSharedPreferences(CHANNEL_ID, Context.MODE_PRIVATE)

        // 桌面入口对外导出。只接受本机最后一次通知，不读取外部版本号、文件或下载地址。
        internal fun consumeCheck(context: Context, intent: Intent): Boolean {
            if (intent.action != ACTION_CHECK) return false
            val token = intent.getStringExtra(TOKEN) ?: return false
            val prefs = notificationPrefs(context)
            if (prefs.getString(TOKEN, null) != token) return false
            prefs.edit().remove(TOKEN).apply()
            return true
        }
    }
}
