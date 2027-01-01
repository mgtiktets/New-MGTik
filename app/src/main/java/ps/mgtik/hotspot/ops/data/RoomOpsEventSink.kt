package ps.mgtik.hotspot.ops.data

import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsEventSink
import ps.mgtik.hotspot.ops.core.OpsRetentionPolicy

class RoomOpsEventSink(
    private val dao: OpsEventDao,
    private val issues: IssueRecorder? = null,
    private val tx: TxRunner = NoTx
) : OpsEventSink {

    /** الأحداث وتحديث ملخصات المشكلات في معاملة واحدة: إما الاثنان أو لا شيء. */
    override suspend fun insert(events: List<OpsEvent>) = tx.run {
        dao.insertAll(events.map { it.toEntity() })
        issues?.onEvents(events)
        Unit
    }

    /**
     * ترتيب التنظيف: العادي بعد مدته، ثم كل ما تجاوز مدة الحرج، ثم سقف الصفوف، ثم سقف الحجم.
     * عند تجاوز أي سقف تُحذف الأقدم من الفئة العادية أولاً، ولا تُمس أحداث الخطأ إلا حين لا يبقى غيرها.
     */
    override suspend fun prune(policy: OpsRetentionPolicy, nowMs: Long): Int {
        val keepFrom = policy.keepLongFrom.ordinal
        // ملخصات المشكلات أطول عمراً من أحداثها؛ فشل تنظيفها لا يوقف تنظيف الأحداث
        runCatching { issues?.prune(nowMs) }
        var deleted = dao.deleteNormalOlderThan(keepFrom, nowMs - policy.normalMaxAgeMs)
        deleted += dao.deleteAllOlderThan(nowMs - policy.criticalMaxAgeMs)

        val rows = dao.count()
        if (rows > policy.maxRows) {
            val excess = rows - policy.maxRows
            val normal = dao.deleteOldestNormal(keepFrom, excess)
            deleted += normal
            if (normal < excess) deleted += dao.deleteOldest(excess - normal)
        }
        // سقف الحجم: دفعات صغيرة وعدد محاولات محدود حتى لا تطول العملية
        repeat(MAX_SIZE_PASSES) {
            if (dao.sumSize() <= policy.maxBytes) return deleted
            val normal = dao.deleteOldestNormal(keepFrom, SIZE_BATCH)
            deleted += normal
            if (normal == 0) deleted += dao.deleteOldest(SIZE_BATCH)
        }
        return deleted
    }

    private companion object { const val SIZE_BATCH = 500; const val MAX_SIZE_PASSES = 40 }
}
