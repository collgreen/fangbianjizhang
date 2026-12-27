package com.example.fangbianjizhang.data.local.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import com.example.fangbianjizhang.data.local.db.entity.RecurringEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface RecurringDao {
    @Query("SELECT * FROM recurring_templates WHERE is_deleted = 0 ORDER BY next_due_date")
    fun getAll(): Flow<List<RecurringEntity>>

    @Query("SELECT * FROM recurring_templates WHERE is_enabled = 1 AND is_deleted = 0 AND next_due_date <= :todayTimestamp")
    fun getDueTemplates(todayTimestamp: Long): Flow<List<RecurringEntity>>

    @Query("SELECT * FROM recurring_templates WHERE is_deleted = 0")
    suspend fun getAllActiveList(): List<RecurringEntity>

    @Insert
    suspend fun insert(entity: RecurringEntity): Long

    @Update
    suspend fun update(entity: RecurringEntity)

    @Query("SELECT * FROM recurring_templates WHERE id = :id AND is_deleted = 0")
    suspend fun find(id: Long): RecurringEntity?

    @Query("""UPDATE recurring_templates SET is_enabled = :enabled, updated_at = :now,
        next_due_date = COALESCE(:resumeDate, next_due_date)
        WHERE id = :id AND is_deleted = 0 AND is_enabled != :enabled""")
    suspend fun setEnabled(id: Long, enabled: Boolean, resumeDate: Long?, now: Long)

    @Query("""UPDATE recurring_templates SET next_due_date = :nextDate, last_executed_at = :now, updated_at = :now
        WHERE id = :id AND is_enabled = 1 AND is_deleted = 0 AND next_due_date = :expected""")
    suspend fun advance(id: Long, expected: Long, nextDate: Long, now: Long): Int

    @Query("SELECT protected_through FROM schedule_cutoffs WHERE template_id = :id")
    suspend fun protectedThrough(id: Long): Long?

    @Query("""UPDATE recurring_templates SET next_due_date = :nextDate, updated_at = :now
        WHERE id = :id AND is_enabled = 1 AND is_deleted = 0 AND next_due_date = :expected""")
    suspend fun skip(id: Long, expected: Long, nextDate: Long, now: Long): Int

    @Query("SELECT EXISTS(SELECT 1 FROM transactions WHERE recurring_id = :id AND transaction_date = :due)")
    suspend fun hasOccurrence(id: Long, due: Long): Boolean

    @Query("UPDATE recurring_templates SET is_deleted = 1, updated_at = :now WHERE id = :id")
    suspend fun softDelete(id: Long, now: Long)
}
