package com.example.fangbianjizhang.ui.navigation

import androidx.lifecycle.ViewModel
import com.example.fangbianjizhang.domain.model.Transaction
import com.example.fangbianjizhang.domain.repository.TransactionRepository
import com.example.fangbianjizhang.domain.usecase.transaction.DeleteTransactionUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import javax.inject.Inject

@HiltViewModel
class UndoViewModel @Inject constructor(
    private val repo: TransactionRepository,
    private val delete: DeleteTransactionUseCase
) : ViewModel() {
    suspend fun load(id: Long) = repo.getByIdOnce(id)

    suspend fun reverse(record: Transaction): String = try {
        delete(record.id, record)
        "已撤销记账"
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        e.message ?: "撤销失败，请核对流水"
    }
}
