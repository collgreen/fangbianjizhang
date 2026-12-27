package com.example.fangbianjizhang.data.local.db.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** 采样现场的自然日，不随设备以后更改时区重新分组。所有金额单位均为分。 */
@Entity(tableName = "net_asset_snapshots")
data class NetAssetSnapshotEntity(
    @PrimaryKey @ColumnInfo(name = "local_date") val localDate: String,
    @ColumnInfo(name = "captured_at") val capturedAt: Long,
    @ColumnInfo(name = "zone_id") val zoneId: String,
    @ColumnInfo(name = "offset_minutes") val offsetMinutes: Int,
    val source: String,
    @ColumnInfo(name = "fund_total") val fundTotal: Long,
    @ColumnInfo(name = "investment_total") val investmentTotal: Long,
    @ColumnInfo(name = "credit_used_total") val creditUsedTotal: Long,
    @ColumnInfo(name = "loan_remaining_total") val loanRemainingTotal: Long,
    val net: Long
) {
    companion object {
        const val MIGRATION_SQL = """CREATE TABLE net_asset_snapshots (
            local_date TEXT NOT NULL PRIMARY KEY, captured_at INTEGER NOT NULL, zone_id TEXT NOT NULL,
            offset_minutes INTEGER NOT NULL, source TEXT NOT NULL,
            fund_total INTEGER NOT NULL, investment_total INTEGER NOT NULL, credit_used_total INTEGER NOT NULL,
            loan_remaining_total INTEGER NOT NULL, net INTEGER NOT NULL)"""
    }
}
