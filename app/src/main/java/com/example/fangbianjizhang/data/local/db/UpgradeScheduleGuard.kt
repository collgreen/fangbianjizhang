package com.example.fangbianjizhang.data.local.db

import android.content.Context
import androidx.room.RoomDatabase
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.fangbianjizhang.domain.model.Frequency
import com.example.fangbianjizhang.domain.usecase.recurring.RecurringSchedule

/** 2.2.0 沿用 Room v4。即使 Worker 先开库，也只跳过安装前的旧期，不写流水。 */
internal class UpgradeScheduleGuard(private val context: Context, private val name: String) : RoomDatabase.Callback() {
    override fun onOpen(db: SupportSQLiteDatabase) {
        val prefs = context.getSharedPreferences("schedule_baseline_v220", Context.MODE_PRIVATE)
        if (prefs.contains(name) || !UpgradeSnapshot.exists(context, name)) return
        val installedAt = UpgradeSnapshot.cutoff(context, name)
        val notice = UpgradeNotice(context, name)
        val changes = mutableMapOf<Long, SkippedSchedule>()
        db.beginTransaction()
        try {
            db.query("""SELECT id,frequency,day_of_month,day_of_week,interval_days,next_due_date,name
                     FROM recurring_templates WHERE is_enabled=1 AND is_deleted=0 AND next_due_date <= ?
                     ORDER BY next_due_date,id""", arrayOf(installedAt)).use { c ->
                fun optional(index: Int) = if (c.isNull(index)) null else c.getInt(index)
                while (c.moveToNext()) {
                    val due = c.getLong(5)
                    val next = RecurringSchedule.firstAfter(Frequency.valueOf(c.getString(1)),
                        optional(2), optional(3), optional(4), due, installedAt)
                    changes[c.getLong(0)] = SkippedSchedule(c.getString(6), due, next)
                }
            }
            for ((id, schedule) in changes) {
                db.execSQL("UPDATE recurring_templates SET next_due_date = ? WHERE id = ?", arrayOf(schedule.next, id))
            }
            // 先持久化提示，写失败则回滚。若上次已提交但来不及标记，保留原来的跳期明细。
            if (changes.isNotEmpty() || notice.pending() == null) notice.save(changes.values.toList())
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (!prefs.edit().putLong(name, installedAt).commit()) {
            // commit 失败仍会更新进程内缓存；清掉它，让同一进程的重试也能再次落盘。
            prefs.edit().remove(name).apply()
            error("无法保存升级进度")
        }
    }
}
