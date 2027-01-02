package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Query
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.HotspotArchiveEntity

data class ArchiveStats(
    val total: Int, val bytesIn: Long?, val bytesOut: Long?, val noUsage: Int?,
    val disabled: Int?, val enabled: Int?, val pending: Int?, val restored: Int?
)

data class ProfileCount(val profile: String?, val n: Int)

private const val WHERE = " WHERE (:filter = '' OR (:filter = 'PENDING' AND delete_state = 'PENDING')" +
    " OR (:filter = 'RESTORED' AND restored_at IS NOT NULL) OR (:filter = 'DISABLED' AND disabled = 1)" +
    " OR (:filter = 'ENABLED' AND disabled = 0))" +
    " AND search_text LIKE :t1 ESCAPE '\\' AND search_text LIKE :t2 ESCAPE '\\' AND search_text LIKE :t3 ESCAPE '\\'"

/** قراءات شاشة الأرشيف: صفحات محدودة وتجميع داخل SQLite دون تحميل الأرشيف كله. */
@Dao
interface ArchiveBrowseDao {
    @Query("SELECT * FROM hotspot_archive" + WHERE + " ORDER BY archived_at DESC, archive_id LIMIT :limit")
    fun page(filter: String, t1: String, t2: String, t3: String, limit: Int): Flow<List<HotspotArchiveEntity>>

    @Query("SELECT archive_id FROM hotspot_archive" + WHERE)
    suspend fun ids(filter: String, t1: String, t2: String, t3: String): List<String>

    @Query(
        "SELECT COUNT(*) AS total, SUM(bytes_in) AS bytesIn, SUM(bytes_out) AS bytesOut," +
            " SUM(CASE WHEN bytes_in IS NULL AND bytes_out IS NULL THEN 1 ELSE 0 END) AS noUsage," +
            " SUM(CASE WHEN disabled = 1 THEN 1 ELSE 0 END) AS disabled, SUM(CASE WHEN disabled = 0 THEN 1 ELSE 0 END) AS enabled," +
            " SUM(CASE WHEN delete_state = 'PENDING' THEN 1 ELSE 0 END) AS pending," +
            " SUM(CASE WHEN restored_at IS NOT NULL THEN 1 ELSE 0 END) AS restored FROM hotspot_archive" + WHERE
    )
    fun stats(filter: String, t1: String, t2: String, t3: String): Flow<ArchiveStats>

    @Query("SELECT profile, COUNT(*) AS n FROM hotspot_archive" + WHERE + " GROUP BY profile ORDER BY n DESC")
    suspend fun profileCounts(filter: String, t1: String, t2: String, t3: String): List<ProfileCount>

    @Query("SELECT * FROM hotspot_archive WHERE archive_id IN (:ids)")
    suspend fun byIds(ids: List<String>): List<HotspotArchiveEntity>

    @Query("DELETE FROM hotspot_archive WHERE archive_id IN (:ids)")
    suspend fun delete(ids: List<String>): Int

    @Query("UPDATE hotspot_archive SET restored_at = :at WHERE archive_id = :id")
    suspend fun markRestored(id: String, at: Long)
}
