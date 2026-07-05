package com.example.fangbianjizhang.data.local.db

import androidx.room.withTransaction
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import javax.inject.Inject

class RoomTransactionRunner @Inject constructor(
    private val db: AppDatabase
) : TransactionRunner {
    override suspend fun <T> invoke(block: suspend () -> T): T = db.withTransaction(block)
}
