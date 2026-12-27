package com.example.fangbianjizhang.data.local.db

import androidx.room.withTransaction
import com.example.fangbianjizhang.domain.repository.SnapshotSource
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import javax.inject.Inject

class RoomTransactionRunner @Inject constructor(
    private val db: AppDatabase
) : TransactionRunner {
    private class Pending(val db: AppDatabase) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<Pending>
        var source: SnapshotSource? = null
    }

    override suspend fun <T> invoke(block: suspend () -> T): T {
        if (coroutineContext[Pending]?.db === db) return db.withTransaction(block)
        val pending = Pending(db)
        val result = db.withTransaction { withContext(pending) { block() } }
        pending.source?.let { NetAssetRecorder.capture(db, it) }
        return result
    }

    override suspend fun requestSnapshot(source: SnapshotSource) {
        val pending = coroutineContext[Pending]
        if (pending?.db === db) pending.source = source else NetAssetRecorder.capture(db, source)
    }
}
