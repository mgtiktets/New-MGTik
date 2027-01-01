package ps.mgtik.hotspot.data.support

import ps.mgtik.hotspot.data.local.dao.SupportEventDao
import ps.mgtik.hotspot.data.local.entity.SupportEventEntity
import javax.inject.Inject
import javax.inject.Singleton

data class SupportStatsSnapshot(
    val replies: Int,
    val bulkSent: Int,
    val bulkFailed: Int,
    val handledTickets: Int,
    /** null = لا توجد أحداث ردّ بزمن معروف (لا نخمّن). */
    val avgResponseMs: Long?,
    val topTemplates: List<Pair<String, Int>>,
    val topTopics: List<Pair<String, Int>>
)

/** إحصائيات من الأحداث المسجلة محلياً فقط (ما أُرسل من هذا الجهاز منذ تسجيل الأحداث). */
@Singleton
class SupportStats @Inject constructor(private val events: SupportEventDao) {
    suspend fun snapshot(sinceMillis: Long, top: Int = 5): SupportStatsSnapshot {
        val counts = events.countsByType(sinceMillis).associate { it.k.orEmpty() to it.c }
        return SupportStatsSnapshot(
            replies = counts[SupportEventEntity.REPLY_SENT] ?: 0,
            bulkSent = counts[SupportEventEntity.BULK_ITEM_SENT] ?: 0,
            bulkFailed = counts[SupportEventEntity.BULK_ITEM_FAILED] ?: 0,
            handledTickets = events.handledTickets(sinceMillis),
            avgResponseMs = events.avgResponseMs(sinceMillis)?.toLong(),
            topTemplates = events.topTemplates(sinceMillis, top).mapNotNull { r -> r.k?.let { it to r.c } },
            topTopics = events.topTopics(sinceMillis, top).mapNotNull { r -> r.k?.let { it to r.c } }
        )
    }
}
