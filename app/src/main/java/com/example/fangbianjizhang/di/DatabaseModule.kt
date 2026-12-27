package com.example.fangbianjizhang.di

import android.content.Context
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.NetAssetRecorder
import com.example.fangbianjizhang.data.local.db.SeedDatabaseCallback
import com.example.fangbianjizhang.data.local.db.UpgradeScheduleGuard
import com.example.fangbianjizhang.data.local.db.UpgradeSnapshot
import com.example.fangbianjizhang.data.local.db.dao.BackupDao
import com.example.fangbianjizhang.data.local.db.dao.AccountDao
import com.example.fangbianjizhang.data.local.db.dao.BudgetDao
import com.example.fangbianjizhang.data.local.db.dao.CategoryDao
import com.example.fangbianjizhang.data.local.db.dao.RecurringDao
import com.example.fangbianjizhang.data.local.db.dao.TransactionDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        buildDatabase(context, AppDatabase.DB_NAME)

    internal fun buildDatabase(context: Context, name: String): AppDatabase {
        UpgradeSnapshot.ensure(context, name)
        val missing = !context.getDatabasePath(name).exists()
        check(!missing || !UpgradeSnapshot.exists(context, name)) { "账本主文件缺失" }
        return UpgradeSnapshot.builder(context, name, allowCreate = missing)
            .addCallback(SeedDatabaseCallback())
            .addCallback(UpgradeScheduleGuard(context, name))
            .addCallback(NetAssetRecorder)
            .build()
    }

    @Provides fun provideBackupDao(db: AppDatabase): BackupDao = db.backupDao()
    @Provides fun provideAccountDao(db: AppDatabase): AccountDao = db.accountDao()
    @Provides fun provideTransactionDao(db: AppDatabase): TransactionDao = db.transactionDao()
    @Provides fun provideCategoryDao(db: AppDatabase): CategoryDao = db.categoryDao()
    @Provides fun provideBudgetDao(db: AppDatabase): BudgetDao = db.budgetDao()
    @Provides fun provideRecurringDao(db: AppDatabase): RecurringDao = db.recurringDao()
}
