package com.example.fangbianjizhang.ui.statistics

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.entity.CategoryEntity
import com.example.fangbianjizhang.data.local.db.entity.TransactionEntity
import com.example.fangbianjizhang.data.repository.TransactionRepositoryImpl
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class StatisticsReportRoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()

    @After fun close() = db.close()

    @Test fun reportMatchesDailyTotalsAndParentRankingAcrossTransfersAndLoanRepayments() = runBlocking {
        val dao = db.transactionDao()
        val period = StatisticsPeriod(today = LocalDate.of(2024, 2, 29))
        val (start, end) = period.bounds
        val parent = CategoryEntity(id = 1, name = "餐饮", type = "EXPENSE", icon = "", createdAt = 1)
        db.categoryDao().insertAll(listOf(parent, parent.copy(id = 2, parentId = 1, name = "早餐")))
        val row = TransactionEntity(
            type = "EXPENSE", amount = 30_00, accountId = 1, transactionDate = start, createdAt = 1, updatedAt = 1
        )
        dao.insert(row.copy(categoryId = 1))
        dao.insert(row.copy(categoryId = 2, amount = 10_01))
        dao.insert(row.copy(amount = 1))
        dao.insert(row.copy(type = "INCOME", amount = 100_00))
        val transfer = row.copy(type = "TRANSFER", targetAccountId = 2, amount = 99_99, transactionDate = end)
        dao.insert(transfer)
        val feeId = dao.insert(transfer.copy(fee = 1))
        val loan = dao.insert(row.copy(type = "LOAN_BORROW"))
        dao.insert(row.copy(type = "LOAN_LEND", loanParentId = loan, amount = 15_01))
        dao.insert(row.copy(isDeleted = true, deletedAt = end))
        dao.insert(row.copy(transactionDate = start - 1, amount = 60_00))
        dao.insert(row.copy(transactionDate = end + 1))
        dao.insert(row.copy(transactionDate = period.shift(-12).bounds.second, amount = 88_00))

        val reports = StatsRepo(dao)
        val result = reports.report(period).first()
        assertEquals(40_03L, result.current.expense)
        assertEquals(100_00L, result.current.income)
        assertEquals(40_01L, result.current.categoryAmount(StatType.EXPENSE, 1))
        assertEquals(1L, result.current.categoryAmount(StatType.EXPENSE, -1))
        assertEquals(1L, result.current.categoryAmount(StatType.EXPENSE, -2))
        assertEquals(1L, result.trend.last().totals.expense)
        assertEquals(60_00L, result.comparisons.first().totals.expense)
        assertEquals(88_00L, result.comparisons.last().totals.expense)
        val days = TransactionRepositoryImpl(dao).getDailySummary(start, end).first()
        assertEquals(days.sumOf { it.totalExpense }, result.current.expense)
        assertEquals(days.sumOf { it.totalIncome }, result.current.income)
        val categories = dao.getCategoryStats(start, end, "EXPENSE").first()
        assertEquals(expenseCategories(categories, dao.getTransferFeeTotal(start, end).first()), result.current.expenses)
        dao.softDelete(feeId, end)
        assertEquals(40_02L, reports.report(period).first().current.expense)
    }
}
