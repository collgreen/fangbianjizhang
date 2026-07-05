package com.example.fangbianjizhang.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.fangbianjizhang.R
import com.example.fangbianjizhang.util.UpdateSupport
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

@HiltWorker
class UpdateCheckWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        return try {
            val latest = UpdateSupport.fetchLatest() ?: return Result.success()
            val current = applicationContext.packageManager
                .getPackageInfo(applicationContext.packageName, 0).versionName ?: return Result.success()
            // 语义化版本比较：仅远端严格更高才提示
            if (UpdateSupport.isNewerVersion(latest.version, current)) {
                showUpdateNotification(latest.version, latest.apkUrl)
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private fun showUpdateNotification(version: String, downloadUrl: String?) {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE)
                as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID, "版本更新", NotificationManager.IMPORTANCE_DEFAULT
        )
        nm.createNotificationChannel(channel)

        val builder = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("发现新版本 v$version")
            .setContentText("点击下载更新")
            .setAutoCancel(true)

        if (downloadUrl != null) {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl))
            val pi = android.app.PendingIntent.getActivity(
                applicationContext, 0, intent,
                android.app.PendingIntent.FLAG_IMMUTABLE
            )
            builder.setContentIntent(pi)
        }

        nm.notify(NOTIFICATION_ID, builder.build())
    }

    companion object {
        const val WORK_NAME = "update_check"
        private const val CHANNEL_ID = "update_channel"
        private const val NOTIFICATION_ID = 1002
    }
}
