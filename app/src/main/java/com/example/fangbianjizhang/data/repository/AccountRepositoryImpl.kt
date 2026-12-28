package com.example.fangbianjizhang.data.repository

import com.example.fangbianjizhang.data.local.db.AppDatabase
import com.example.fangbianjizhang.data.local.db.RoomTransactionRunner
import com.example.fangbianjizhang.data.local.db.dao.AccountDao
import com.example.fangbianjizhang.data.local.db.entity.CalibrationEntity
import com.example.fangbianjizhang.domain.repository.SnapshotSource
import com.example.fangbianjizhang.domain.repository.TransactionRunner
import com.example.fangbianjizhang.data.mapper.toDomain
import com.example.fangbianjizhang.data.mapper.toEntity
import com.example.fangbianjizhang.domain.model.Account
import com.example.fangbianjizhang.domain.model.AccountType
import com.example.fangbianjizhang.domain.model.AccountCalibration
import com.example.fangbianjizhang.domain.model.Calibration
import com.example.fangbianjizhang.domain.repository.AccountRepository
import com.example.fangbianjizhang.domain.repository.NetAsset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class AccountRepositoryImpl @Inject constructor(
    private val dao: AccountDao,
    private val runner: TransactionRunner
) : AccountRepository {
    internal constructor(db: AppDatabase) : this(db.accountDao(), RoomTransactionRunner(db))

    override fun getAllActive(): Flow<List<Account>> =
        dao.getAllActive().map { list -> list.map { it.toDomain() } }

    override fun getByType(type: AccountType): Flow<List<Account>> =
        dao.getByType(type.name).map { list -> list.map { it.toDomain() } }

    override fun getById(id: Long): Flow<Account?> =
        dao.getById(id).map { it?.toDomain() }

    override suspend fun getByIdOnce(id: Long): Account? =
        dao.getByIdOnce(id)?.toDomain()

    override suspend fun getActiveByIdOnce(id: Long): Account? =
        dao.getByIdOnce(id)?.takeUnless { it.isDeleted }?.toDomain()

    override suspend fun insert(account: Account): Long =
        dao.insert(account.toEntity()).also { runner.requestSnapshot(SnapshotSource.ACCOUNT_CREATED) }

    override suspend fun update(expected: Account, account: Account, reason: String?) {
        if (dao.edit(expected, account, reason)) runner.requestSnapshot(SnapshotSource.CALIBRATION)
    }

    override fun allCalibrations(): Flow<List<AccountCalibration>> = dao.allCalibrations().map { rows ->
        rows.map { row -> AccountCalibration(row.name, row.deleted, row.entry.toCalibration()) }
    }

    override fun calibrations(id: Long): Flow<List<Calibration>> = dao.calibrations(id).map { rows ->
        rows.map { it.toCalibration() }
    }

    override suspend fun softDelete(id: Long) {
        if (dao.softDelete(id, System.currentTimeMillis())) runner.requestSnapshot(SnapshotSource.ACCOUNT_DELETED)
    }

    override suspend fun updateBalance(id: Long, delta: Long) =
        dao.updateBalance(id, delta, System.currentTimeMillis())

    override suspend fun updateUsedAmount(id: Long, delta: Long) =
        dao.updateUsedAmount(id, delta, System.currentTimeMillis())

    override suspend fun updateInstallmentAmount(id: Long, delta: Long) =
        dao.updateInstallmentAmount(id, delta, System.currentTimeMillis())

    override suspend fun updateAlreadyPaid(id: Long, delta: Long) =
        dao.updateAlreadyPaid(id, delta, System.currentTimeMillis())

    override fun getNetAsset(): Flow<NetAsset> = dao.getNetAsset()
}

private fun CalibrationEntity.toCalibration() = Calibration(field, before, after, changedAt, reason)
