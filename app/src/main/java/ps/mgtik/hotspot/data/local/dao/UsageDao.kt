package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.UsageBucketEntity
import ps.mgtik.hotspot.data.local.entity.UsageCheckpointEntity
import ps.mgtik.hotspot.data.local.entity.UsageStateEntity
import ps.mgtik.hotspot.domain.usage.BucketIncrement

/** DAO محرك الاستهلاك. الإضافة التراكمية بقراءة ثم كتابة داخل معاملة (لا UPSERT: SQLite الأقدم على أجهزة قديمة لا يدعمه). */
@Dao
abstract class UsageDao {

    @Query("SELECT * FROM usage_checkpoint")
    abstract suspend fun checkpoints(): List<UsageCheckpointEntity>

    @Query("SELECT * FROM usage_state WHERE id = 1")
    abstract suspend fun state(): UsageStateEntity?

    @Query("SELECT * FROM usage_state WHERE id = 1")
    abstract fun observeState(): Flow<UsageStateEntity?>

    @Query("SELECT * FROM usage_bucket WHERE kind = :kind AND bucket >= :from ORDER BY bucket ASC")
    abstract fun observeBuckets(kind: String, from: Long): Flow<List<UsageBucketEntity>>

    @Query("SELECT * FROM usage_bucket WHERE kind = :kind AND bucket = :bucket LIMIT 1")
    abstract suspend fun bucket(kind: String, bucket: Long): UsageBucketEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertCheckpoints(list: List<UsageCheckpointEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertBuckets(list: List<UsageBucketEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsertState(state: UsageStateEntity)

    @Query("DELETE FROM usage_checkpoint WHERE last_seen_at < :cutoffMs")
    abstract suspend fun deleteCheckpointsBefore(cutoffMs: Long): Int

    @Query("DELETE FROM usage_bucket WHERE kind = 'HOUR' AND bucket < :cutoffEpochSec")
    abstract suspend fun deleteHoursBefore(cutoffEpochSec: Long): Int

    @Query("DELETE FROM usage_bucket WHERE kind = 'DAY' AND bucket < :cutoffDay")
    abstract suspend fun deleteDaysBefore(cutoffDay: Long): Int

    @Query("DELETE FROM usage_bucket")
    abstract suspend fun clearBuckets(): Int

    @Query("DELETE FROM usage_checkpoint")
    abstract suspend fun clearCheckpoints(): Int

    @Query("DELETE FROM usage_state")
    abstract suspend fun clearState(): Int

    /** كتابة دورة جمع واحدة ذرّياً: النقاط + زيادات الخانات (تجميعاً على الموجود) + الحالة + الاحتفاظ. */
    @Transaction
    open suspend fun applyCollection(
        checkpoints: List<UsageCheckpointEntity>,
        increments: List<BucketIncrement>,
        state: UsageStateEntity,
        hourCutoffEpochSec: Long,
        dayCutoff: Long,
        checkpointCutoffMs: Long
    ) {
        if (checkpoints.isNotEmpty()) upsertCheckpoints(checkpoints)
        if (increments.isNotEmpty()) {
            val merged = increments.map { inc ->
                val old = bucket(inc.kind.name, inc.bucket)
                UsageBucketEntity(
                    kind = inc.kind.name, bucket = inc.bucket,
                    downloadBytes = (old?.downloadBytes ?: 0L) + inc.downloadBytes,
                    uploadBytes = (old?.uploadBytes ?: 0L) + inc.uploadBytes,
                    observedMs = (old?.observedMs ?: 0L) + inc.observedMs,
                    unobservedMs = (old?.unobservedMs ?: 0L) + inc.unobservedMs
                )
            }
            upsertBuckets(merged)
        }
        upsertState(state)
        deleteHoursBefore(hourCutoffEpochSec)
        deleteDaysBefore(dayCutoff)
        deleteCheckpointsBefore(checkpointCutoffMs)
    }

    /** يمسح كل بيانات القياس (إعادة بدء). */
    @Transaction
    open suspend fun resetAll() {
        clearBuckets(); clearCheckpoints(); clearState()
    }
}
