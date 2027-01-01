package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import ps.mgtik.hotspot.data.local.entity.RouterLogEventEntity

@Dao
interface RouterLogEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(rows: List<RouterLogEventEntity>)

    @Query("SELECT * FROM router_log_event WHERE router_key = :routerKey AND time_key IN (:timeKeys)")
    suspend fun byTimeKeys(routerKey: String, timeKeys: List<String>): List<RouterLogEventEntity>
}
