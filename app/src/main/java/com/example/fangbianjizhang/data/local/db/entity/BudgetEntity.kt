package com.example.fangbianjizhang.data.local.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "budgets",
    indices = [
        Index("year_month"),
        // 注意：SQLite 唯一索引不约束 NULL（总预算行 category_id 为 NULL），
        // 总预算的唯一性由 BudgetRepositoryImpl 在事务内保证
        Index(value = ["year_month", "category_id"], unique = true)
    ]
)
data class BudgetEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "category_id") val categoryId: Long? = null,
    val amount: Long,
    @ColumnInfo(name = "year_month") val yearMonth: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)
