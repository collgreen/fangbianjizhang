package com.example.fangbianjizhang.di

import com.example.fangbianjizhang.data.local.db.RoomTransactionRunner
import com.example.fangbianjizhang.data.repository.*
import com.example.fangbianjizhang.domain.repository.*
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds @Singleton abstract fun bindAccountRepo(impl: AccountRepositoryImpl): AccountRepository
    @Binds @Singleton abstract fun bindTransactionRepo(impl: TransactionRepositoryImpl): TransactionRepository
    @Binds @Singleton abstract fun bindCategoryRepo(impl: CategoryRepositoryImpl): CategoryRepository
    @Binds @Singleton abstract fun bindBudgetRepo(impl: BudgetRepositoryImpl): BudgetRepository
    @Binds @Singleton abstract fun bindRecurringRepo(impl: RecurringRepositoryImpl): RecurringRepository
    @Binds @Singleton abstract fun bindBackupRepo(impl: BackupRepositoryImpl): BackupRepository
    @Binds @Singleton abstract fun bindTransactionRunner(impl: RoomTransactionRunner): TransactionRunner
}
