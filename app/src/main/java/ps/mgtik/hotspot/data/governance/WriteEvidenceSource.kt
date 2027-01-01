package ps.mgtik.hotspot.data.governance

import androidx.room.Dao
import androidx.room.Query
import ps.mgtik.hotspot.ops.data.OpsEventEntity

/** قراءة فقط من سجل العمليات القائم؛ لا سجل ثانٍ ولا تغيير مخطط. */
@Dao
interface WriteEvidenceDao {
    @Query(
        "SELECT * FROM ops_events WHERE operation LIKE 'api:%' AND status = 'SUCCESS' " +
            "AND operation NOT LIKE 'api:print%' AND target LIKE :hostPrefix " +
            "AND timestamp_ms > :fromMs AND timestamp_ms <= :toMs ORDER BY timestamp_ms DESC LIMIT 2000"
    )
    suspend fun writes(hostPrefix: String, fromMs: Long, toMs: Long): List<OpsEventEntity>
}
