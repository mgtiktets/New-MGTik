package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.NetOutageEntity
import ps.mgtik.hotspot.data.local.entity.NetPresenceEntity
import ps.mgtik.hotspot.data.local.entity.NetRegistryEntity

@Dao
interface NetRegistryDao {
    @Query("SELECT * FROM nd_registry WHERE router_id = :routerId")
    suspend fun registeredOf(routerId: String): List<NetRegistryEntity>

    @Query("SELECT * FROM nd_registry WHERE router_id = :routerId")
    fun observeRegisteredOf(routerId: String): Flow<List<NetRegistryEntity>>

    @Query("SELECT * FROM nd_registry WHERE device_key = :key")
    suspend fun registry(key: String): NetRegistryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(e: NetRegistryEntity)

    /** إلغاء التسجيل: تُحذف إعدادات المراقبة لكن يبقى تاريخ الانقطاعات والأحداث. */
    @Query("DELETE FROM nd_registry WHERE device_key = :key")
    suspend fun unregister(key: String)

    @Query("DELETE FROM nd_presence WHERE device_key = :key")
    suspend fun clearPresence(key: String)

    @Query("SELECT * FROM nd_presence WHERE device_key IN (SELECT device_key FROM nd_registry WHERE router_id = :routerId)")
    suspend fun presenceOf(routerId: String): List<NetPresenceEntity>

    @Query("SELECT * FROM nd_presence WHERE device_key IN (SELECT device_key FROM nd_registry WHERE router_id = :routerId)")
    fun observePresenceOf(routerId: String): Flow<List<NetPresenceEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPresence(items: List<NetPresenceEntity>)

    @Insert
    suspend fun insertOutage(o: NetOutageEntity): Long

    @Query("SELECT * FROM nd_outage WHERE device_key = :key AND ended_at IS NULL ORDER BY started_at DESC LIMIT 1")
    suspend fun openOutage(key: String): NetOutageEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun updateOutage(o: NetOutageEntity)

    @Query("SELECT * FROM nd_outage WHERE device_key = :key ORDER BY started_at DESC LIMIT :limit")
    suspend fun outagesOf(key: String, limit: Int): List<NetOutageEntity>

    @Query("SELECT * FROM nd_outage WHERE device_key = :key ORDER BY started_at DESC LIMIT :limit")
    fun observeOutagesOf(key: String, limit: Int): Flow<List<NetOutageEntity>>

    @Query("DELETE FROM nd_outage WHERE started_at < :olderThan AND ended_at IS NOT NULL")
    suspend fun pruneOutages(olderThan: Long): Int
}
