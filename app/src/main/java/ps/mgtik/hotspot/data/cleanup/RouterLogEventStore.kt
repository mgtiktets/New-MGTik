package ps.mgtik.hotspot.data.cleanup

import ps.mgtik.hotspot.data.local.dao.RouterLogEventDao
import ps.mgtik.hotspot.data.local.entity.RouterLogEventEntity
import ps.mgtik.hotspot.domain.cleanup.RouterLogImportance
import ps.mgtik.hotspot.domain.logs.LogEvent
import ps.mgtik.hotspot.domain.cleanup.RouterLogRow
import ps.mgtik.hotspot.domain.cleanup.RouterLogTime
import javax.inject.Inject

/** يكتب سطور السجل في الأرشيف الدائم ثم يتحقق من وجودها؛ أي فشل يرمي فيُلغى المسح. */
class RouterLogEventStore @Inject constructor(private val dao: RouterLogEventDao) {

    suspend fun archive(routerKey: String, rows: List<RouterLogRow>, routerNowSeconds: Long?, nowMillis: Long = System.currentTimeMillis()) {
        // بلا ساعة الراوتر لا يُعرف تاريخ السطور ذات الوقت فقط، فتختلط أيام مختلفة: لا أرشفة ولا مسح
        val routerNow = checkNotNull(routerNowSeconds) { "router clock unreadable" }
        val entities = toEntities(routerKey, rows, routerNow, nowMillis)
        if (entities.isEmpty()) return
        entities.chunked(CHUNK).forEach { dao.insertIgnore(it) }
        val stored = entities.map { it.timeKey }.distinct().chunked(CHUNK)
            .flatMap { dao.byTimeKeys(routerKey, it) }
            .mapTo(HashSet()) { key(it) }
        check(entities.all { key(it) in stored }) { "log archive verification failed" }
    }

    /** نسخة محلية من سجل User Manager. السجل على الراوتر لا يتغير. فشلها لا يوقف العرض. */
    suspend fun archiveUm(routerKey: String, events: List<LogEvent>, nowMillis: Long = System.currentTimeMillis()) {
        val seen = HashMap<Pair<String, String>, Int>()
        val rows = events.map { e ->
            val timeKey = e.epochSeconds?.toString() ?: e.timeRaw
            val id = timeKey to e.message
            val seq = seen.getOrDefault(id, 0)
            seen[id] = seq + 1
            RouterLogEventEntity(routerKey, timeKey, UM_TOPIC, e.message, seq, e.epochSeconds, e.timeRaw, RouterLogImportance.NORMAL.name, nowMillis)
        }
        rows.chunked(CHUNK).forEach { dao.insertIgnore(it) }
    }

    companion object {
        const val UM_TOPIC = "um-log"
        private const val CHUNK = 500

        private fun key(e: RouterLogEventEntity) = listOf(e.timeKey, e.topics, e.message, e.seq.toString())

        fun toEntities(routerKey: String, rows: List<RouterLogRow>, routerNowSeconds: Long, nowMillis: Long): List<RouterLogEventEntity> {
            val seen = HashMap<Triple<String, String, String>, Int>()
            return rows.map { r ->
                val at = RouterLogTime.resolve(r.timeRaw, routerNowSeconds)
                val timeKey = at?.toString() ?: r.timeRaw
                val id = Triple(timeKey, r.topics, r.message)
                val seq = seen.getOrDefault(id, 0)
                seen[id] = seq + 1
                RouterLogEventEntity(
                    routerKey, timeKey, r.topics, r.message, seq, at, r.timeRaw,
                    RouterLogImportance.classify(r.topics, r.message).name, nowMillis
                )
            }
        }
    }
}
