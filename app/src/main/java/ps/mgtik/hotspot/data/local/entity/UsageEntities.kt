package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import ps.mgtik.hotspot.domain.usage.BucketKind
import ps.mgtik.hotspot.domain.usage.Checkpoint
import ps.mgtik.hotspot.domain.usage.UsageBucketRow
import ps.mgtik.hotspot.domain.usage.UsageState

/** آخر قراءة معروفة لجلسة (نقطة أساس للفرق). لا نخزّن الجلسات نفسها: المفتاح والعدّادان وآخر ظهور فقط. */
@Entity(tableName = "usage_checkpoint", indices = [Index(value = ["last_seen_at"])])
data class UsageCheckpointEntity(
    @PrimaryKey @ColumnInfo(name = "session_key") val sessionKey: String,
    val username: String,
    @ColumnInfo(name = "upload_bytes") val uploadBytes: Long,
    @ColumnInfo(name = "download_bytes") val downloadBytes: Long,
    @ColumnInfo(name = "last_seen_at") val lastSeenMs: Long,
    val settled: Boolean
) {
    fun toDomain() = Checkpoint(sessionKey, username, uploadBytes, downloadBytes, lastSeenMs, settled)

    companion object {
        fun from(c: Checkpoint) = UsageCheckpointEntity(c.key, c.username, c.uploadBytes, c.downloadBytes, c.lastSeenMs, c.settled)
    }
}

/** خانة استهلاك مجمَّعة: kind = HOUR (bucket = بداية الساعة المحلية بثواني epoch UTC) أو DAY (bucket = رقم اليوم المحلي). */
@Entity(tableName = "usage_bucket", primaryKeys = ["kind", "bucket"])
data class UsageBucketEntity(
    val kind: String,
    val bucket: Long,
    @ColumnInfo(name = "download_bytes") val downloadBytes: Long,
    @ColumnInfo(name = "upload_bytes") val uploadBytes: Long,
    @ColumnInfo(name = "observed_ms") val observedMs: Long,
    @ColumnInfo(name = "unobserved_ms") val unobservedMs: Long
) {
    fun toRow() = UsageBucketRow(
        kind = if (kind == BucketKind.DAY.name) BucketKind.DAY else BucketKind.HOUR,
        bucket = bucket, downloadBytes = downloadBytes, uploadBytes = uploadBytes,
        observedMs = observedMs, unobservedMs = unobservedMs
    )
}

/** صف حالة وحيد (id = 1): علامة آخر جمع مُطبَّق وإزاحة الراوتر وتكلفة آخر قراءة. */
@Entity(tableName = "usage_state")
data class UsageStateEntity(
    @PrimaryKey val id: Int = 1,
    @ColumnInfo(name = "last_collection_at") val lastCollectionMs: Long,
    @ColumnInfo(name = "offset_seconds") val offsetSeconds: Long,
    @ColumnInfo(name = "last_read_at") val lastReadMs: Long,
    @ColumnInfo(name = "last_session_rows") val lastSessionRows: Int
) {
    fun toDomain() = UsageState(lastCollectionMs, offsetSeconds, lastReadMs, lastSessionRows)

    companion object {
        fun from(s: UsageState) = UsageStateEntity(1, s.lastCollectionMs, s.offsetSeconds, s.lastReadMs, s.lastSessionRows)
    }
}
