package com.example.fangbianjizhang.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.fangbianjizhang.data.local.db.dao.AccountDao
import com.example.fangbianjizhang.data.local.db.dao.BudgetDao
import com.example.fangbianjizhang.data.local.db.dao.CategoryDao
import com.example.fangbianjizhang.data.local.db.dao.RecurringDao
import com.example.fangbianjizhang.data.local.db.dao.TransactionDao
import com.example.fangbianjizhang.data.local.db.entity.AccountEntity
import com.example.fangbianjizhang.data.local.db.entity.BudgetEntity
import com.example.fangbianjizhang.data.local.db.entity.CategoryEntity
import com.example.fangbianjizhang.data.local.db.entity.RecurringEntity
import com.example.fangbianjizhang.data.local.db.entity.TransactionEntity

@Database(
    entities = [
        AccountEntity::class,
        TransactionEntity::class,
        CategoryEntity::class,
        BudgetEntity::class,
        RecurringEntity::class
    ],
    version = 4,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun transactionDao(): TransactionDao
    abstract fun categoryDao(): CategoryDao
    abstract fun budgetDao(): BudgetDao
    abstract fun recurringDao(): RecurringDao

    companion object {
        const val DB_NAME = "fangbianjizhang.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE accounts ADD COLUMN installment_amount INTEGER DEFAULT NULL")
            }
        }

        /**
         * 原 v3 迁移包含一次性的"余额修复"数据订正，但它无法区分数据是旧 bug 代码
         * 还是修复后代码写入的，会对后者造成二次损坏，已废弃。
         * 保留空迁移仅为让已升到 v3 的设备平滑过渡；余额正确性改由 v4 起的
         * 统一余额服务（BalanceAdjuster + 事务）从源头保证。
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // no-op：仅提升版本号
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 信用卡还款拆分记录，用于删除/编辑时精确回退
                db.execSQL("ALTER TABLE transactions ADD COLUMN used_part INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE transactions ADD COLUMN installment_part INTEGER DEFAULT NULL")
                // 归一化 NULL 负债字段，防止 "NULL + delta = NULL" 静默丢失记账
                db.execSQL("UPDATE accounts SET used_amount = COALESCE(used_amount, 0) WHERE type = 'CREDIT'")
                db.execSQL("UPDATE accounts SET installment_amount = COALESCE(installment_amount, 0) WHERE type = 'CREDIT'")
                db.execSQL("UPDATE accounts SET already_paid = COALESCE(already_paid, 0) WHERE type = 'LOAN'")
                // 预算去重（保留最新一条）后建立唯一索引，防止重复行使 SUM 翻倍
                db.execSQL(
                    """
                    DELETE FROM budgets WHERE id NOT IN (
                        SELECT MAX(id) FROM budgets GROUP BY year_month, COALESCE(category_id, -1)
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_budgets_year_month_category_id` " +
                        "ON `budgets` (`year_month`, `category_id`)"
                )
            }
        }
    }
}
