package com.example.fangbianjizhang.data.local.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "calibrations", indices = [Index("account_id")])
data class CalibrationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "account_id") val accountId: Long,
    val field: String,
    @ColumnInfo(name = "before_value") val before: Long?,
    @ColumnInfo(name = "after_value") val after: Long?,
    @ColumnInfo(name = "changed_at") val changedAt: Long,
    val reason: String?
) {
    companion object {
        const val MIGRATION_SQL = """CREATE TABLE IF NOT EXISTS `calibrations` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `account_id` INTEGER NOT NULL,
            `field` TEXT NOT NULL, `before_value` INTEGER, `after_value` INTEGER,
            `changed_at` INTEGER NOT NULL, `reason` TEXT)"""
        const val INDEX_SQL = "CREATE INDEX IF NOT EXISTS `index_calibrations_account_id` ON `calibrations` (`account_id`)"
    }
}
