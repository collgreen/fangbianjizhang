package com.example.fangbianjizhang.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.entity.TransactionEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class SearchDaoTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()

    @After fun close() = db.close()

    @Before fun seed() = runBlocking {
        val sql = db.openHelper.writableDatabase
        sql.execSQL("""INSERT INTO accounts
            (id,name,type,sub_type,balance,icon,sort_order,include_in_total,is_deleted,created_at,updated_at)
            VALUES (1,'现金','FUND','BANK_CARD',123456,'',1,1,0,1,1),
                   (2,'旧存折','FUND','BANK_CARD',0,'',2,1,1,1,1)""")
        sql.execSQL("""INSERT INTO categories (id,name,type,parent_id,icon,sort_order,is_default,is_deleted,created_at)
            VALUES (1,'餐饮','EXPENSE',NULL,'',1,0,0,1), (2,'咖啡','EXPENSE',1,'',2,0,0,1)""")
        val row = TransactionEntity(id = 1, type = "EXPENSE", amount = 1210, accountId = 1,
            categoryId = 2, transactionDate = 100, createdAt = 1, updatedAt = 1, note = "5%_OFF")
        val dao = db.transactionDao()
        dao.insert(row)
        dao.insert(row.copy(id = 2, type = "TRANSFER", amount = 1211, targetAccountId = 2, categoryId = null, note = null))
        dao.insert(row.copy(id = 3, type = "LOAN_LEND", categoryId = null, counterparty = "小林", note = null, transactionDate = 90))
        dao.insert(row.copy(id = 4, isDeleted = true, deletedAt = 101))
        Unit
    }

    private suspend fun ids(
        text: String = "", keywordAmount: Long? = null, amount: Long? = null, type: String? = null,
        account: Long? = null, category: Long? = null, start: Long = 0, end: Long = 101, limit: Int = 50
    ) = db.searchDao().search(text, keywordAmount, amount, type, account, category, start, end, limit)
        .first().map { it.entry.id }

    @Test fun literalTextSearchAndStablePages() = runBlocking {
        assertEquals(listOf(2L), ids(limit = 1))
        assertEquals(listOf(2L, 1L, 3L), ids())
        for (term in listOf("%", "_", "off", "咖啡", "餐饮")) assertEquals(listOf(1L), ids(term))
        assertEquals(listOf(2L), ids("旧存折"))
        assertEquals(listOf(3L), ids("小林"))
        assertEquals(listOf(2L, 1L, 3L), ids("现金"))
        assertEquals(listOf(1L, 3L), ids("12.10", keywordAmount = 1210))
        assertEquals(emptyList<Long>(), ids("12.10"))
        db.transactionDao().softDelete(1, 200)
        assertEquals(emptyList<Long>(), ids("餐饮"))
    }

    @Test fun combinedFiltersIncludeParentCategoryAndBothTransferAccounts() = runBlocking {
        assertEquals(listOf(1L), ids("off", amount = 1210, type = "EXPENSE", account = 1, category = 1, start = 100, end = 100))
        assertEquals(emptyList<Long>(), ids(amount = 1211, category = 2))
        assertEquals(emptyList<Long>(), ids(type = "EXPENSE", end = 99))
        assertEquals(listOf(2L), ids(account = 2, type = "TRANSFER"))
        assertEquals(listOf(2L), ids(account = 1, type = "TRANSFER"))
        assertEquals(listOf("现金", "旧存折"), db.searchDao().accounts().first().map { it.name })
        assertEquals(listOf("餐饮", "餐饮 / 咖啡"), db.searchDao().categories().first().map { it.name })
    }
}
