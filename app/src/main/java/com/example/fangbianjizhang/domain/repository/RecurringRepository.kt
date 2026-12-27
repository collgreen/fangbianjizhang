package com.example.fangbianjizhang.domain.repository

import com.example.fangbianjizhang.domain.model.RecurringTemplate
import kotlinx.coroutines.flow.Flow

interface RecurringRepository {
    fun getAll(): Flow<List<RecurringTemplate>>
    fun getDueTemplates(todayTimestamp: Long): Flow<List<RecurringTemplate>>
    suspend fun insert(template: RecurringTemplate): Long
    suspend fun update(template: RecurringTemplate)
    suspend fun find(id: Long): RecurringTemplate?
    suspend fun setEnabled(id: Long, enabled: Boolean, resumeDate: Long? = null)
    suspend fun advance(id: Long, expected: Long, nextDate: Long): Boolean
    suspend fun protectedThrough(id: Long): Long?
    suspend fun skip(id: Long, expected: Long, nextDate: Long): Boolean
    suspend fun hasOccurrence(id: Long, due: Long): Boolean
    suspend fun softDelete(id: Long)
}
