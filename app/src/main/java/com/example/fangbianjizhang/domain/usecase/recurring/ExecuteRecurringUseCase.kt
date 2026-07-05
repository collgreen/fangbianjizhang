package com.example.fangbianjizhang.domain.usecase.recurring

import com.example.fangbianjizhang.domain.model.Frequency
import com.example.fangbianjizhang.domain.model.RecurringTemplate
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.model.TransactionType
import com.example.fangbianjizhang.domain.repository.AccountRepository
import com.example.fangbianjizhang.domain.repository.RecurringRepository
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import com.example.fangbianjizhang.domain.usecase.transaction.InsertTransactionUseCase
import kotlinx.coroutines.flow.first
import java.time.Instant
import java.time.ZoneId
import javax.inject.Inject

data class ExecutionResult(
    val templateId: Long,
    val templateName: String,
    val success: Boolean,
    val errorMessage: String? = null
)

class ExecuteRecurringUseCase @Inject constructor(
    private val recurringRepo: RecurringRepository,
    private val accountRepo: AccountRepository,
    private val insertTransaction: InsertTransactionUseCase,
    private val runner: TransactionRunner
) {
    suspend operator fun invoke(): List<ExecutionResult> {
        val now = System.currentTimeMillis()
        val dueTemplates = recurringRepo.getDueTemplates(now).first()
        return dueTemplates.map { template ->
            try {
                executeDueOccurrences(template, now)
                ExecutionResult(template.id, template.name, success = true)
            } catch (e: Exception) {
                ExecutionResult(template.id, template.name, false, e.message)
            }
        }
    }

    /**
     * 补齐所有到期未执行的周期。每期"插流水（经统一余额服务）+ 推进执行日"
     * 包在同一事务中：Worker 重试不会重复扣款。
     */
    private suspend fun executeDueOccurrences(t: RecurringTemplate, now: Long) {
        requireNotNull(accountRepo.getByIdOnce(t.sourceAccountId)) { "来源账户不存在" }
        requireNotNull(accountRepo.getByIdOnce(t.targetAccountId)) { "目标账户不存在" }

        var due = t.nextDueDate
        var guard = 0
        while (due <= now && guard < MAX_CATCH_UP) {
            val next = calcNextDueDate(t, due)
            val dueDate = due
            runner {
                insertTransaction(
                    Transaction(
                        type = TransactionType.TRANSFER,
                        amount = t.amount,
                        accountId = t.sourceAccountId,
                        targetAccountId = t.targetAccountId,
                        note = "定期: ${t.name}",
                        // 记在应扣日而非执行日，补执行不会把多期挤进同一个月
                        transactionDate = dueDate,
                        recurringId = t.id
                    )
                )
                recurringRepo.updateNextDueDate(t.id, next)
            }
            due = next
            guard++
        }
    }

    /** 依据模板配置的执行日（每月几号 / 周几 / 间隔天数）计算下次执行日 */
    private fun calcNextDueDate(t: RecurringTemplate, fromDueDate: Long): Long {
        val zone = ZoneId.systemDefault()
        val current = Instant.ofEpochMilli(fromDueDate).atZone(zone).toLocalDate()
        val next = when (t.frequency) {
            Frequency.MONTHLY -> {
                val base = current.plusMonths(1)
                val day = (t.dayOfMonth ?: current.dayOfMonth).coerceIn(1, base.lengthOfMonth())
                base.withDayOfMonth(day)
            }
            Frequency.WEEKLY -> {
                val targetDow = (t.dayOfWeek ?: current.dayOfWeek.value).coerceIn(1, 7)
                var d = current.plusDays(1)
                while (d.dayOfWeek.value != targetDow) d = d.plusDays(1)
                d
            }
            Frequency.CUSTOM_DAYS ->
                current.plusDays((t.intervalDays ?: 30).coerceAtLeast(1).toLong())
        }
        return next.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    companion object {
        /** 补执行上限，防止异常的 nextDueDate 造成死循环 */
        private const val MAX_CATCH_UP = 36
    }
}
