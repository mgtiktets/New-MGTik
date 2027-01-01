package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.BatchEntity
import ps.mgtik.hotspot.data.local.entity.BatchItemEntity

data class BatchRow(@Embedded val batch: BatchEntity, val created: Int, val failed: Int, val pending: Int)

data class BatchStats(val batches: Int, val requested: Int?, val created: Int?, val failed: Int?, val valueMinor: Long?, val priced: Int?)

private const val FILTER = " WHERE (:source = '' OR b.source = :source) AND (:kind = '' OR b.kind = :kind)" +
    " AND (:profile = '' OR b.profile = :profile) AND b.created_at >= :since" +
    " AND (:q = '%%' OR b.profile LIKE :q OR b.comment LIKE :q OR IFNULL(b.owner_name, '') LIKE :q" +
    " OR EXISTS(SELECT 1 FROM batch_item i WHERE i.batch_id = b.batch_id AND i.username LIKE :q))"

@Dao
interface BatchLogDao {
    @Upsert
    suspend fun putBatch(batch: BatchEntity)

    @Upsert
    suspend fun putItems(items: List<BatchItemEntity>)

    @Transaction
    suspend fun create(batch: BatchEntity, items: List<BatchItemEntity>) {
        putBatch(batch)
        putItems(items)
    }

    @Query("UPDATE batch_item SET state = :state, error = :error WHERE batch_id = :id AND seq IN (:seqs)")
    suspend fun setItemStates(id: String, seqs: List<Int>, state: String, error: String?)

    @Query("UPDATE batch SET run_status = :status, error = :error, updated_at = :at WHERE batch_id = :id")
    suspend fun setStatus(id: String, status: String, error: String?, at: Long)

    @Query(
        "SELECT b.*," +
            " (SELECT COUNT(*) FROM batch_item i WHERE i.batch_id = b.batch_id AND i.state IN ('ROUTER_OK', 'CLOUD_OK')) AS created," +
            " (SELECT COUNT(*) FROM batch_item i WHERE i.batch_id = b.batch_id AND i.state = 'ROUTER_FAILED') AS failed," +
            " (SELECT COUNT(*) FROM batch_item i WHERE i.batch_id = b.batch_id AND i.state = 'PENDING') AS pending" +
            " FROM batch b" + FILTER + " ORDER BY b.created_at DESC LIMIT :limit"
    )
    fun page(source: String, kind: String, profile: String, since: Long, q: String, limit: Int): Flow<List<BatchRow>>

    @Query(
        "SELECT COUNT(*) AS batches, SUM(b.requested) AS requested," +
            " SUM((SELECT COUNT(*) FROM batch_item i WHERE i.batch_id = b.batch_id AND i.state IN ('ROUTER_OK', 'CLOUD_OK'))) AS created," +
            " SUM((SELECT COUNT(*) FROM batch_item i WHERE i.batch_id = b.batch_id AND i.state = 'ROUTER_FAILED')) AS failed," +
            " SUM(b.unit_price_minor * (SELECT COUNT(*) FROM batch_item i WHERE i.batch_id = b.batch_id AND i.state IN ('ROUTER_OK', 'CLOUD_OK'))) AS valueMinor," +
            " SUM(CASE WHEN b.unit_price_minor IS NOT NULL THEN 1 ELSE 0 END) AS priced" +
            " FROM batch b" + FILTER
    )
    fun stats(source: String, kind: String, profile: String, since: Long, q: String): Flow<BatchStats>

    /** سياسة الاحتفاظ: تُحذف الدفعات النهائية الأقدم من [cutoff] (وتتبعها batch_saga وbatch_item بالـ CASCADE). الجارية لا تُمس. */
    @Query("DELETE FROM batch WHERE run_status IN ('COMPLETED', 'FAILED', 'CANCELLED') AND updated_at < :cutoff")
    suspend fun deleteTerminalBefore(cutoff: Long): Int

    /** دفعات Hotspot بقيت RUNNING لأن العملية انقطعت (انتهت العملية قبل finish): تُحسم FAILED كي لا تبدو جارية للأبد. */
    @Query("UPDATE batch SET run_status = 'FAILED', error = 'interrupted (process ended)', updated_at = :now WHERE source = 'HOTSPOT' AND run_status = 'RUNNING' AND updated_at < :olderThan")
    suspend fun failStaleHotspotRuns(olderThan: Long, now: Long): Int

    @Query("SELECT DISTINCT profile FROM batch ORDER BY profile")
    fun profiles(): Flow<List<String>>

    @Query("SELECT * FROM batch_item WHERE batch_id IN (:ids) ORDER BY batch_id, seq")
    suspend fun items(ids: List<String>): List<BatchItemEntity>
}
