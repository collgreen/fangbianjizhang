package com.example.fangbianjizhang.data.local.db

import com.example.fangbianjizhang.data.local.db.dao.NetAssetSnapshotDao
import com.example.fangbianjizhang.data.local.db.entity.NetAssetSnapshotEntity
import com.example.fangbianjizhang.data.local.db.dao.SearchDao
import com.example.fangbianjizhang.data.local.db.entity.CalibrationEntity
import com.example.fangbianjizhang.data.local.db.entity.ScheduleCutoff
import androidx.room.Database
import com.example.fangbianjizhang.data.local.db.dao.BackupDao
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
        RecurringEntity::class,
        CalibrationEntity::class,
        ScheduleCutoff::class,
        NetAssetSnapshotEntity::class
    ],
    version = 6,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun netAssetSnapshotDao(): NetAssetSnapshotDao
    abstract fun searchDao(): SearchDao
    abstract fun backupDao(): BackupDao
    abstract fun accountDao(): AccountDao
    abstract fun transactionDao(): TransactionDao
    abstract fun categoryDao(): CategoryDao
    abstract fun budgetDao(): BudgetDao
    abstract fun recurringDao(): RecurringDao

    companion object {
        const val DB_NAME = "fangbianjizhang.db"

        // 迁移只建空表。当前账本首次安全开库后才采样，升级副本和缺失日期保持原样。
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(NetAssetSnapshotEntity.MIGRATION_SQL)
            }
        }

        // 只扩展结构，不根据历史流水推算余额、还款归属或校准记录。
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(CalibrationEntity.MIGRATION_SQL)
                db.execSQL(CalibrationEntity.INDEX_SQL)
                db.execSQL("CREATE TABLE schedule_cutoffs (template_id INTEGER NOT NULL PRIMARY KEY, protected_through INTEGER NOT NULL)")
                db.execSQL("ALTER TABLE transactions ADD COLUMN loan_parent_id INTEGER")
                db.execSQL("ALTER TABLE transactions ADD COLUMN calibration_id INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX index_transactions_loan_parent_id ON transactions(loan_parent_id)")
            }
        }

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
                // 已校准的账户是唯一基准，迁移不得回放流水或写回任何账户金额（包括 NULL）。
                // 空负债只在查询或后续实际记账的增量表达式中按零处理。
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
