package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import ps.mgtik.hotspot.data.local.entity.CleanupRunEntity
import ps.mgtik.hotspot.data.local.entity.CleanupRunItemEntity
import ps.mgtik.hotspot.data.local.entity.HsUserEvidenceEntity
import ps.mgtik.hotspot.data.local.entity.RouterLogEventEntity

@Dao
interface CleanupHistoryDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putRun(run: CleanupRunEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putItems(items: List<CleanupRunItemEntity>)

    @Query("SELECT * FROM cleanup_run ORDER BY started_at DESC LIMIT 100")
    suspend fun runs(): List<CleanupRunEntity>

    @Query("SELECT * FROM cleanup_run_item WHERE run_id = :runId AND outcome != 'DELETED' ORDER BY seq LIMIT 200")
    suspend fun problemItems(runId: String): List<CleanupRunItemEntity>

    @Query("INSERT OR IGNORE INTO hs_user_evidence (router_key, username, created_at, first_seen_at, last_seen_at) " +
        "SELECT b.router_key, i.username, MIN(b.created_at), NULL, NULL FROM batch_item i JOIN batch b ON b.batch_id = i.batch_id " +
        "WHERE b.source = 'HOTSPOT' AND i.state = 'CREATED' AND b.router_key IS NOT NULL GROUP BY b.router_key, i.username")
    suspend fun importCreated()

    @Query("INSERT OR IGNORE INTO hs_user_evidence (router_key, username, created_at, first_seen_at, last_seen_at) VALUES (:routerKey, :username, NULL, :now, :now)")
    suspend fun addSeen(routerKey: String, username: String, now: Long)

    @Query("UPDATE hs_user_evidence SET first_seen_at = COALESCE(first_seen_at, :now), last_seen_at = :now WHERE router_key = :routerKey AND username = :username")
    suspend fun touchSeen(routerKey: String, username: String, now: Long)

    @Query("SELECT * FROM hs_user_evidence WHERE router_key = :routerKey ORDER BY COALESCE(last_seen_at, created_at) DESC LIMIT 300")
    suspend fun evidence(routerKey: String): List<HsUserEvidenceEntity>

    @Query("SELECT * FROM router_log_event WHERE router_key = :routerKey AND importance != 'NORMAL' ORDER BY archived_at DESC, event_at DESC LIMIT 300")
    suspend fun importantLogs(routerKey: String): List<RouterLogEventEntity>

    @Query("SELECT * FROM router_log_event WHERE router_key = :routerKey AND topics = 'um-log' ORDER BY event_at DESC LIMIT 300")
    suspend fun umLogs(routerKey: String): List<RouterLogEventEntity>

    @Query("SELECT * FROM router_log_event WHERE router_key = :routerKey AND topics LIKE '%hotspot%' ORDER BY archived_at DESC, event_at DESC LIMIT 300")
    suspend fun hotspotLogs(routerKey: String): List<RouterLogEventEntity>
}
