package com.example.fangbianjizhang.data.local.db.dao

import androidx.room.Dao
import androidx.room.Query
import com.example.fangbianjizhang.data.local.db.entity.NetAssetSnapshotEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface NetAssetSnapshotDao {
    @Query("SELECT * FROM net_asset_snapshots ORDER BY local_date")
    fun observeAll(): Flow<List<NetAssetSnapshotEntity>>
}
