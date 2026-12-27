package com.example.fangbianjizhang.data.local.db

import android.database.Cursor
import android.util.Log
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.fangbianjizhang.data.local.db.dao.AccountDao
import com.example.fangbianjizhang.domain.repository.SnapshotSource
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.time.Clock

/** 只在当前账本的安全开库回调、业务提交后的独立事务中运行。升级工作副本不注册。 */
internal object NetAssetRecorder : RoomDatabase.Callback() {
    override fun onOpen(db: SupportSQLiteDatabase) = bestEffort {
        // onOpen 尚不能通过 Room DAO 重入开库；使用回调已持有的连接。
        db.beginTransaction()
        try {
            record(db, SnapshotSource.OPEN, Clock.systemDefaultZone())
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    suspend fun capture(db: AppDatabase, source: SnapshotSource, clock: Clock? = null) = withContext(NonCancellable) {
        bestEffort {
            db.withTransaction {
                // 在取得写锁后再取时间、时区和当时的全量余额，不能带入旧账本或旧流水日期。
                record(db.openHelper.writableDatabase, source, clock ?: Clock.systemDefaultZone())
            }
        }
    }

    private inline fun bestEffort(block: () -> Unit) {
        try {
            block()
        } catch (e: Exception) {
            // 不记录金额或账户信息。已提交的业务不能因采样失败显示失败或触发 Worker 重试。
            Log.w("NetAssetRecorder", "跳过本次净资产采样：" + e.javaClass.simpleName)
        }
    }

    private fun record(db: SupportSQLiteDatabase, source: SnapshotSource, clock: Clock) {
        val now = clock.instant().atZone(clock.zone)
        val date = now.toLocalDate().toString()
        val capturedAt = now.toInstant().toEpochMilli()
        val totals = db.query(AccountDao.NET_ASSET_SQL).use { row ->
            check(row.moveToFirst())
            LongArray(4) { index ->
                // SQLite 的整数运算溢出可能升格为 REAL，不能截断后当成精确到分的快照。
                check(row.getType(index) == Cursor.FIELD_TYPE_INTEGER)
                row.getLong(index)
            }
        }
        val net = exactNet(totals[0], totals[1], totals[2], totals[3])
        // API 26 也支持此写法。系统时钟回拨或跨时区撞到同一自然日时，较早的采样不覆盖较新点。
        db.execSQL("""INSERT OR REPLACE INTO net_asset_snapshots
            (local_date,captured_at,zone_id,offset_minutes,source,fund_total,investment_total,credit_used_total,loan_remaining_total,net)
            SELECT ?,?,?,?,?,?,?,?,?,? WHERE NOT EXISTS
            (SELECT 1 FROM net_asset_snapshots WHERE local_date=? AND captured_at>?)""",
            arrayOf(date, capturedAt, clock.zone.id, now.offset.totalSeconds / 60, source.name,
                totals[0], totals[1], totals[2], totals[3], net, date, capturedAt))
    }
}

internal fun exactNet(fund: Long, investment: Long, credit: Long, loan: Long): Long =
    Math.subtractExact(Math.subtractExact(Math.addExact(fund, investment), credit), loan)
