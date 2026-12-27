package com.example.fangbianjizhang.data.local.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** 本机定期任务的保护点，随校准或整本替换在同一事务写入，不从外部备份导入。 */
@Entity(tableName = "schedule_cutoffs")
data class ScheduleCutoff(
    @PrimaryKey @ColumnInfo(name = "template_id") val templateId: Long,
    @ColumnInfo(name = "protected_through") val protectedThrough: Long
)
