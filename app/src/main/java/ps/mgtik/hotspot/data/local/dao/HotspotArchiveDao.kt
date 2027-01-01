package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import ps.mgtik.hotspot.data.local.entity.HotspotArchiveEntity

@Dao
interface HotspotArchiveDao {
    @Query("SELECT archive_id FROM hotspot_archive WHERE router_key = :routerKey AND router_row_id = :rowId AND username = :username AND delete_state = 'PENDING' LIMIT 1")
    suspend fun findPendingId(routerKey: String, rowId: String, username: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(item: HotspotArchiveEntity)

    /** إعادة المحاولة تحدّث النسخة المعلّقة نفسها بدل إنشاء ثانية. */
    @Transaction
    suspend fun putPending(item: HotspotArchiveEntity): String {
        val id = findPendingId(item.routerKey, item.routerRowId, item.username) ?: item.archiveId
        put(item.copy(archiveId = id))
        return id
    }

    @Query("UPDATE hotspot_archive SET delete_state = :state WHERE archive_id = :id")
    suspend fun setState(id: String, state: String)

    @Query("DELETE FROM hotspot_archive WHERE archive_id = :id AND delete_state = 'PENDING'")
    suspend fun deletePending(id: String)
}
