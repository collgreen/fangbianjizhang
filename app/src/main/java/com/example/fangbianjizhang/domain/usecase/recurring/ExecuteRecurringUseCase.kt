package com.example.fangbianjizhang.domain.usecase.recurring

import com.example.fangbianjizhang.domain.model.RecurringTemplate
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.AccountRepository
import com.example.fangbianjizhang.domain.repository.RecurringRepository
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import com.example.fangbianjizhang.domain.usecase.transaction.InsertTransactionUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import javax.inject.Inject

data class ExecutionResult(
    val templateId: Long,
    val templateName: String,
    val posted: Int,
    val errorMessage: String? = null
)

class ExecuteRecurringUseCase @Inject constructor(
    private val recurringRepo: RecurringRepository,
    private val accountRepo: AccountRepository,
    private val insertTransaction: InsertTransactionUseCase,
    private val runner: TransactionRunner
) {
    suspend operator fun invoke(now: Long = System.currentTimeMillis()): List<ExecutionResult> =
        recurringRepo.getDueTemplates(now).first().map { template ->
            var posted = 0
            var expected = template.nextDueDate
            try {
                for (index in 0 until RecurringSchedule.MAX_CATCH_UP) {
                    if (expected > now) break
                    val result = executeOne(template, expected) ?: break
                    if (result.inserted) posted++
                    expected = result.next
                }
                ExecutionResult(template.id, template.name, posted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalArgumentException) {
                // 业务校验失败不影响其他模板。存储故障交给 Worker 重试。
                ExecutionResult(template.id, template.name, posted, e.message ?: "记账失败")
            }
        }

    private data class Occurrence(val next: Long, val inserted: Boolean)

    private suspend fun executeOne(original: RecurringTemplate, expected: Long): Occurrence? = runner {
        // 逐期重读，避免补账期间暂停、删除或恢复账本后继续写入旧快照。
        val t = recurringRepo.find(original.id) ?: return@runner null
        if (!t.isEnabled || t.nextDueDate != expected ||
            t != original.copy(nextDueDate = expected, lastExecutedAt = t.lastExecutedAt)) return@runner null
        requireNotNull(accountRepo.getActiveByIdOnce(t.sourceAccountId)) { "来源账户已失效" }
        requireNotNull(accountRepo.getActiveByIdOnce(t.targetAccountId)) { "目标账户已失效" }
        // 与校准、恢复共用写事务。保护点之前的周期不认领为已执行，也不写余额和补偿流水。
        val cutoff = recurringRepo.protectedThrough(t.id)
        if (cutoff != null && expected <= cutoff) {
            val next = RecurringSchedule.firstAfter(t.frequency, t.dayOfMonth, t.dayOfWeek,
                t.intervalDays, expected, cutoff)
            if (!recurringRepo.skip(t.id, expected, next)) return@runner null
            return@runner Occurrence(next, false)
        }
        val next = RecurringSchedule.next(t, expected)
        // 认领、记账、更新余额共享同一 Room 事务；任何一步失败均回滚进度。
        if (!recurringRepo.advance(t.id, expected, next)) return@runner null
        if (recurringRepo.hasOccurrence(t.id, expected)) return@runner Occurrence(next, false)
        insertTransaction(Transaction(
            type = TransactionType.TRANSFER, amount = t.amount,
            accountId = t.sourceAccountId, targetAccountId = t.targetAccountId,
            note = "定期: ${t.name}", transactionDate = expected, recurringId = t.id
        ))
        Occurrence(next, true)
    }
}
