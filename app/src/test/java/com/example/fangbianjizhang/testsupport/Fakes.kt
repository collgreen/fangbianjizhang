package com.example.fangbianjizhang.testsupport

import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.AccountCalibration
import com.example.fangbianjizhang.domain.model.Calibration
import com.example.fangbianjizhang.domain.model.changesTo
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.repository.AccountRepository
import com.example.fangbianjizhang.domain.repository.NetAsset
import com.example.fangbianjizhang.domain.repository.TransactionRepository
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** 内存版账户仓库，语义与 DAO 保持一致（含 COALESCE 的 NULL 兜底行为） */
class FakeAccountRepository(vararg accounts: Account) : AccountRepository {

    private val store = accounts.associateBy { it.id }.toMutableMap()

    private val deleted = mutableSetOf<Long>()
    override suspend fun getActiveByIdOnce(id: Long): Account? = store[id]?.takeUnless { id in deleted }

    fun get(id: Long): Account = store.getValue(id)

    fun snapshot(): Map<Long, Account> = store.toMap()

    internal fun rollbackPoint(): () -> Unit {
        val rows = snapshot()
        val archived = deleted.toSet()
        return {
            store.clear()
            store.putAll(rows)
            deleted.clear()
            deleted.addAll(archived)
        }
    }

    override suspend fun getByIdOnce(id: Long): Account? = store[id]

    override suspend fun updateBalance(id: Long, delta: Long) {
        store[id]?.let { store[id] = it.copy(balance = it.balance + delta) }
    }

    override suspend fun updateUsedAmount(id: Long, delta: Long) {
        store[id]?.let { store[id] = it.copy(usedAmount = (it.usedAmount ?: 0) + delta) }
    }

    override suspend fun updateInstallmentAmount(id: Long, delta: Long) {
        store[id]?.let { store[id] = it.copy(installmentAmount = (it.installmentAmount ?: 0) + delta) }
    }

    override suspend fun updateAlreadyPaid(id: Long, delta: Long) {
        store[id]?.let { store[id] = it.copy(alreadyPaid = (it.alreadyPaid ?: 0) + delta) }
    }

    private val history = mutableMapOf<Long, List<Calibration>>()
    override fun allCalibrations() = flowOf(history.flatMap { (id, entries) ->
        entries.map { AccountCalibration(get(id).name, id in deleted, it) }
    }.sortedByDescending { it.entry.changedAt })
    override fun calibrations(id: Long) = flowOf(history[id].orEmpty())
    override suspend fun update(expected: Account, account: Account, reason: String?) {
        check(getActiveByIdOnce(expected.id) == expected)
        history[expected.id] = expected.changesTo(account, reason, System.currentTimeMillis()) + history[expected.id].orEmpty()
        store[expected.id] = account
    }

    override fun getAllActive(): Flow<List<Account>> = flowOf(store.values.filterNot { it.id in deleted })
    override fun getByType(type: AccountType): Flow<List<Account>> =
        flowOf(store.values.filter { it.type == type && it.id !in deleted })
    override fun getById(id: Long): Flow<Account?> = flowOf(store[id])
    override suspend fun insert(account: Account): Long {
        store[account.id] = account
        return account.id
    }
    suspend fun update(account: Account) = update(get(account.id), account)
    override suspend fun softDelete(id: Long) { deleted.add(id) }
    override fun getNetAsset(): Flow<NetAsset> = flowOf(NetAsset(0, 0, 0, 0))
}

/** 内存版流水仓库 */
class FakeTransactionRepository : TransactionRepository {

    private val store = mutableMapOf<Long, Transaction>()
    private var nextId = 1L

    private val deleted = mutableSetOf<Long>()
    fun get(id: Long): Transaction? = store[id]?.takeUnless { id in deleted }
    fun all(): List<Transaction> = store.values.filterNot { it.id in deleted }

    internal fun rollbackPoint(): () -> Unit {
        val rows = store.toMap()
        val archived = deleted.toSet()
        val sequence = nextId
        return {
            store.clear()
            store.putAll(rows)
            deleted.clear()
            deleted.addAll(archived)
            nextId = sequence
        }
    }

    override suspend fun getByIdOnce(id: Long): Transaction? = get(id)

    override fun loans() = flowOf(all().filter { it.type.name.startsWith("LOAN_") })
    override suspend fun paid(id: Long) = all().filter { it.loanParentId == id }.sumOf { it.amount }
    override suspend fun calibrationId(source: Long, target: Long?) = 0L
    override suspend fun insert(transaction: Transaction): Long {
        val id = if (transaction.id > 0) transaction.id else nextId++
        store[id] = transaction.copy(id = id, createdAt = 1)
        return id
    }

    override suspend fun update(transaction: Transaction) {
        check(get(transaction.id) != null)
        store[transaction.id] = transaction
    }

    override suspend fun softDelete(id: Long): Boolean = id in store && deleted.add(id)

    override fun getByDateRange(start: Long, end: Long): Flow<List<Transaction>> =
        flowOf(all())
    override fun getByAccount(accountId: Long): Flow<List<Transaction>> =
        flowOf(all().filter { it.accountId == accountId || it.targetAccountId == accountId })
    override fun getDailySummary(start: Long, end: Long) =
        throw UnsupportedOperationException("not used in tests")
    override fun getById(id: Long): Flow<Transaction?> = flowOf(get(id))
}

/** 模拟用例失败时回滚；真实事务和并发控制由 Room 集成测试验证。 */
class FakeTransactionRunner(
    private val accounts: FakeAccountRepository? = null,
    private val transactions: FakeTransactionRepository? = null
) : TransactionRunner {
    override suspend fun <T> invoke(block: suspend () -> T): T {
        val undoAccounts = accounts?.rollbackPoint()
        val undoTransactions = transactions?.rollbackPoint()
        try {
            return block()
        } catch (failure: Throwable) {
            undoAccounts?.invoke()
            undoTransactions?.invoke()
            throw failure
        }
    }
}
