package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.AdRecordEntity

@Dao
abstract class AdRecordDao {
    @Query("SELECT * FROM ad_record WHERE router_key = :routerKey ORDER BY created_at ASC")
    abstract fun observe(routerKey: String): Flow<List<AdRecordEntity>>

    @Query("SELECT * FROM ad_record WHERE router_key = :routerKey AND ad_id = :adId LIMIT 1")
    abstract suspend fun find(routerKey: String, adId: String): AdRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(e: AdRecordEntity)

    @Query("DELETE FROM ad_record WHERE router_key = :routerKey AND ad_id = :adId")
    abstract suspend fun delete(routerKey: String, adId: String)
}
