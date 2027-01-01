package ps.mgtik.hotspot.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** عملية تنظيف واحدة. status = RUNNING تبقى إن توقف التطبيق قبل الإنهاء. */
@Entity(tableName = "cleanup_run", indices = [Index(value = ["started_at"])])
data class CleanupRunEntity(
    @PrimaryKey @ColumnInfo(name = "run_id") val runId: String,
    @ColumnInfo(name = "router_key") val routerKey: String,
    val target: String,
    val source: String,
    val mode: String,
    val filter: String,
    val status: String,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "finished_at") val finishedAt: Long?,
    val selected: Int,
    val deleted: Int,
    val failed: Int,
    val skipped: Int,
    @ColumnInfo(name = "not_attempted") val notAttempted: Int,
    val note: String
)

@Entity(tableName = "cleanup_run_item", primaryKeys = ["run_id", "seq"])
data class CleanupRunItemEntity(
    @ColumnInfo(name = "run_id") val runId: String,
    val seq: Int,
    val label: String,
    val outcome: String,
    val detail: String
)

/**
 * أدلة مستخدم Hotspot، مستقلة عن الدفعات حتى لا تضيع بتنظيفها. created_at = أنشأه التطبيق (مؤكد)؛
 * أوقات النشاط = شوهد متصلاً (مرصود، «على الأقل»). null = غير متاح، لا «لم يحدث».
 */
@Entity(tableName = "hs_user_evidence", primaryKeys = ["router_key", "username"])
data class HsUserEvidenceEntity(
    @ColumnInfo(name = "router_key") val routerKey: String,
    val username: String,
    @ColumnInfo(name = "created_at") val createdAt: Long?,
    @ColumnInfo(name = "first_seen_at") val firstSeenAt: Long?,
    @ColumnInfo(name = "last_seen_at") val lastSeenAt: Long?
)
