package ps.mgtik.hotspot.ops.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsRetentionPolicy
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource

/** DAO في الذاكرة يحاكي دلالات استعلامات SQL (SQL نفسه يُتحقق منه على SQLite حقيقي في فحص منفصل). */
internal class MemDao : OpsEventDao {
    val rows = mutableListOf<OpsEventEntity>()
    private var seq = 0L
    private fun oldestFirst(filter: (OpsEventEntity) -> Boolean) = rows.filter(filter).sortedWith(compareBy({ it.timestampMs }, { it.id }))
    private fun removeIf(pred: (OpsEventEntity) -> Boolean): Int { val b = rows.size; rows.removeAll(pred); return b - rows.size }

    override suspend fun insertAll(events: List<OpsEventEntity>) { events.forEach { rows += it.copy(id = ++seq) } }
    override suspend fun count() = rows.size
    override fun observeCount(): Flow<Int> = emptyFlow()
    override suspend fun sumSize() = rows.sumOf { it.sizeBytes.toLong() }
    override fun observeCountSince(minSeverity: Int, since: Long): Flow<Int> = emptyFlow()
    override fun observeLatest(): Flow<OpsEventEntity?> = emptyFlow()
    override suspend fun recent(limit: Int) = rows.sortedByDescending { it.timestampMs }.take(limit)
    override suspend fun deleteNormalOlderThan(keepLongFrom: Int, cutoff: Long) = removeIf { it.severity < keepLongFrom && it.timestampMs < cutoff }
    override suspend fun deleteAllOlderThan(cutoff: Long) = removeIf { it.timestampMs < cutoff }
    override suspend fun deleteOldestNormal(keepLongFrom: Int, n: Int): Int {
        val ids = oldestFirst { it.severity < keepLongFrom }.take(n).map { it.id }.toSet(); return removeIf { it.id in ids }
    }
    override suspend fun deleteOldest(n: Int): Int { val ids = oldestFirst { true }.take(n).map { it.id }.toSet(); return removeIf { it.id in ids } }
    override suspend fun eventsForFingerprint(fp: String, limit: Int) = rows.filter { it.fingerprint == fp }.sortedWith(compareByDescending<OpsEventEntity> { it.timestampMs }.thenByDescending { it.id }).take(limit)
    override suspend fun countForFingerprint(fp: String, from: Long, to: Long) = rows.count { it.fingerprint == fp && it.timestampMs >= from && it.timestampMs < to }
    override suspend fun byId(id: Long) = rows.firstOrNull { it.id == id }
    override fun observeRequests(since: Long, minSeverity: Int, statuses: List<String>, opPrefix: String?, minDuration: Long?, q: String?, qExact: String?, limit: Int, kind: Int): kotlinx.coroutines.flow.Flow<List<OpsEventEntity>> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeTimeline(since: Long, minSeverity: Int, sources: List<String>, q: String?, qExact: String?, qBodies: String?, limit: Int): kotlinx.coroutines.flow.Flow<List<OpsEventEntity>> = kotlinx.coroutines.flow.emptyFlow()
    override suspend fun exportEvents(since: Long, minSeverity: Int, sources: List<String>, limit: Int) =
        rows.filter { it.timestampMs >= since && it.severity >= minSeverity && it.source in sources }.sortedWith(compareByDescending<OpsEventEntity> { it.timestampMs }.thenByDescending { it.id }).take(limit)
    override suspend fun oldestTimestamp(): Long? = rows.minOfOrNull { it.timestampMs }
    override suspend fun countFrom(minSeverity: Int): Int = rows.count { it.severity >= minSeverity }
    override suspend fun deleteAllEvents(): Int = removeIf { true }
    override fun observeFailedRequestsSince(since: Long): kotlinx.coroutines.flow.Flow<Int> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeAvgLatencySince(since: Long): kotlinx.coroutines.flow.Flow<Double?> = kotlinx.coroutines.flow.emptyFlow()
    override fun observeByOperation(operation: String, limit: Int): Flow<List<OpsEventEntity>> =
        flowOf(rows.filter { it.operation == operation }.sortedWith(compareByDescending<OpsEventEntity> { it.timestampMs }.thenByDescending { it.id }).take(limit))
    override fun observeCloudCountSince(since: Long): Flow<Int> =
        flowOf(rows.count { it.operation.startsWith("cloud:") && it.timestampMs >= since })
    override fun observeCloudFailedSince(since: Long): Flow<Int> =
        flowOf(rows.count { it.operation.startsWith("cloud:") && it.status in setOf("FAILED", "TIMEOUT") && it.timestampMs >= since })
    override suspend fun byCorrelation(corr: String, limit: Int) = rows.filter { it.correlationId == corr }.sortedWith(compareBy({ it.timestampMs }, { it.id })).take(limit)
}

class RoomOpsEventSinkTest {
    private val DAY = 24L * 3600 * 1000
    private val now = 100 * DAY

    private fun ev(ts: Long, sev: OpsSeverity, body: String? = null) = OpsEvent(
        timestampMs = ts, source = OpsSource.APP, kind = OpsKind.EVENT, severity = sev, operation = "op", requestBody = body
    )

    private fun setup(vararg events: OpsEvent): Pair<RoomOpsEventSink, MemDao> {
        val dao = MemDao(); val sink = RoomOpsEventSink(dao)
        runBlocking { sink.insert(events.toList()) }
        return sink to dao
    }

    @Test fun normalEventsExpireAfterSevenDaysButErrorsSurviveUntilThirty() = runBlocking {
        val (sink, dao) = setup(
            ev(now - 8 * DAY, OpsSeverity.INFO), ev(now - 8 * DAY, OpsSeverity.ERROR), ev(now - 31 * DAY, OpsSeverity.CRITICAL), ev(now - 1 * DAY, OpsSeverity.INFO)
        )
        sink.prune(OpsRetentionPolicy(), now)
        assertEquals(listOf(OpsSeverity.ERROR.ordinal, OpsSeverity.INFO.ordinal).sorted(), dao.rows.map { it.severity }.sorted())
    }

    @Test fun rowCapDropsOldestNormalFirstAndKeepsErrors() = runBlocking {
        val events = (1..10).map { ev(now - it * 1000L, OpsSeverity.INFO) } + (1..3).map { ev(now - 20_000L - it, OpsSeverity.ERROR) }
        val (sink, dao) = setup(*events.toTypedArray())
        sink.prune(OpsRetentionPolicy(maxRows = 8), now)
        assertEquals(8, dao.rows.size)
        assertEquals(3, dao.rows.count { it.severity == OpsSeverity.ERROR.ordinal })
    }

    @Test fun rowCapEatsErrorsOnlyWhenNothingElseIsLeft() = runBlocking {
        val (sink, dao) = setup(*(1..6).map { ev(now - it * 1000L, OpsSeverity.ERROR) }.toTypedArray())
        sink.prune(OpsRetentionPolicy(maxRows = 4), now)
        assertEquals(4, dao.rows.size)
        // الأقدم هو الذي حُذف
        assertTrue(dao.rows.all { it.timestampMs >= now - 4000L })
    }

    @Test fun sizeCapTrimsUntilUnderLimitPreferringNormalEvents() = runBlocking {
        val big = "x".repeat(10_000)
        val events = (1..20).map { ev(now - it * 1000L, OpsSeverity.INFO, big) } + ev(now - 99_000L, OpsSeverity.ERROR, big)
        val (sink, dao) = setup(*events.toTypedArray())
        sink.prune(OpsRetentionPolicy(maxBytes = 60_000), now)
        assertTrue(dao.sumSize() <= 60_000)
        assertEquals(1, dao.rows.count { it.severity == OpsSeverity.ERROR.ordinal })
    }

    @Test fun pruneOnEmptyOrWithinLimitsDeletesNothing() = runBlocking {
        val (sink, dao) = setup(ev(now - 1000, OpsSeverity.INFO))
        assertEquals(0, sink.prune(OpsRetentionPolicy(), now))
        assertEquals(1, dao.rows.size)
    }

    @Test fun entityMappingRoundTripsAndToleratesUnknownEnumValues() {
        val e = ev(5, OpsSeverity.WARN, "b").copy(correlationId = "c1", errorCode = "E")
        val back = e.toEntity().toModel()
        assertEquals(e.copy(id = 0), back)
        assertEquals(OpsSource.APP, e.toEntity().copy(source = "FUTURE_SOURCE").toModel().source)
        assertEquals(OpsSeverity.INFO, e.toEntity().copy(severity = 99).toModel().severity)
    }
}
