package ps.mgtik.hotspot.data.local.maintenance

import ps.mgtik.hotspot.data.local.dao.BatchLogDao
import javax.inject.Inject
import javax.inject.Singleton

/**
 * صيانة القاعدة الدائمة (احتفاظ واستعادة العمليات المنقطعة). تعمل عند الإقلاع بعد تأخير قصير من [ps.mgtik.hotspot.MgtikApplication].
 * سياسات الاحتفاظ الأخرى قائمة في أماكنها: audit_log (AuditRepository.pruneInfoLogs)، notification_event (NotificationRetention)،
 * usage_* (UsageDao.applyCollection)، um_db_operation (trim)، لقطات الراوتر (LocalCacheManager).
 * استئناف ساغات التوليد غير المكتملة يتم عبر GenerationRepository.resumePendingRuns (من batch_saga/batch).
 */
@Singleton
class DbMaintenance @Inject constructor(private val batchLog: BatchLogDao) {

    data class Result(val staleRunsClosed: Int, val oldBatchesDeleted: Int)

    suspend fun run(now: Long = System.currentTimeMillis()): Result {
        val closed = batchLog.failStaleHotspotRuns(olderThan = now - STALE_HOTSPOT_RUN_MS, now = now)
        val deleted = batchLog.deleteTerminalBefore(now - BATCH_RETENTION_MS)
        return Result(closed, deleted)
    }

    companion object {
        const val BATCH_RETENTION_MS = 180L * 24 * 60 * 60 * 1000
        const val STALE_HOTSPOT_RUN_MS = 24L * 60 * 60 * 1000
    }
}
