package com.example.fangbianjizhang.domain.repository

enum class SnapshotSource { OPEN, POST, EDIT, UNDO, RECURRING, CALIBRATION, ACCOUNT_CREATED, ACCOUNT_DELETED, RESTORE }

/**
 * 数据库事务边界抽象：block 内的所有写操作要么全部成功、要么全部回滚。
 * 所有"流水 + 余额"成对写入必须通过它执行，保证账实一致。
 */
interface TransactionRunner {
    suspend operator fun <T> invoke(block: suspend () -> T): T

    /** 只登记意图；若有嵌套事务，等最外层成功提交后再独立读取现账。 */
    suspend fun requestSnapshot(source: SnapshotSource) {}
}
