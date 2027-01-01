package ps.mgtik.hotspot.ops.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsRetentionPolicy
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueStatus
import ps.mgtik.hotspot.ops.diagnostics.Trend

internal class MemIssueDao : OpsIssueDao {
    val issues = linkedMapOf<String, IssueEntity>()
    val versions = linkedMapOf<Pair<String, String>, IssueVersionEntity>()
    val timeline = mutableListOf<IssueTimelineEntity>()
    private var seq = 0L
    var failOnPut = false

    override suspend fun get(fp: String) = issues[fp]
    override fun observe(fp: String): Flow<IssueEntity?> = emptyFlow()
    override suspend fun put(i: IssueEntity) { if (failOnPut) error("disk"); issues[i.fingerprint] = i }
    override fun observeFiltered(statuses: List<String>, categories: List<String>, minSeverity: Int, since: Long, q: String?, limit: Int): Flow<List<IssueEntity>> = emptyFlow()
    override fun observeCountByStatus(statuses: List<String>): Flow<Int> = emptyFlow()
    override suspend fun versionCount(fp: String, v: String) = versions[fp to v]?.count
    override suspend fun putVersion(v: IssueVersionEntity) { versions[v.fingerprint to v.appVersion] = v }
    override suspend fun versions(fp: String) = versions.values.filter { it.fingerprint == fp }.sortedByDescending { it.count }
    override suspend fun addTimeline(t: IssueTimelineEntity) { timeline += t.copy(id = ++seq) }
    override suspend fun timeline(fp: String) = timeline.filter { it.fingerprint == fp }
    override suspend fun setNote(fp: String, note: String?): Int { val i = issues[fp] ?: return 0; issues[fp] = i.copy(note = note); return 1 }
    override suspend fun countAll() = issues.size
    override suspend fun listSince(since: Long, limit: Int) = issues.values.filter { it.lastSeenMs >= since }.sortedByDescending { it.lastSeenMs }.take(limit)
    override suspend fun deleteAllIssues(): Int { val n = issues.size; issues.clear(); return n }
    override suspend fun deleteOlderThan(cutoff: Long): Int { val ids = issues.values.filter { it.lastSeenMs < cutoff }.map { it.fingerprint }; ids.forEach { issues.remove(it) }; return ids.size }
    override suspend fun deleteOrphanVersions(): Int { val b = versions.size; versions.keys.removeAll { it.first !in issues }; return b - versions.size }
    override suspend fun deleteOrphanTimeline(): Int { val b = timeline.size; timeline.removeAll { it.fingerprint !in issues }; return b - timeline.size }
}

class RoomIssueStoreTest {
    private val DAY = 24L * 3600 * 1000

    private fun err(fp: String?, ts: Long, ver: String? = "1.0", corr: String? = null, kind: OpsKind = OpsKind.ERROR) = OpsEvent(
        timestampMs = ts, source = OpsSource.ROUTEROS, kind = kind, severity = OpsSeverity.ERROR, status = OpsStatus.FAILED,
        correlationId = corr, operation = "terminal:print /ip", errorCode = "ERR_ROUTER_REJECTED", errorMessage = "no such item", appVersion = ver, fingerprint = fp
    )

    private class Env {
        val events = MemDao(); val issues = MemIssueDao()
        val store = RoomIssueStore(issues, events, NoTx)
        val sink = RoomOpsEventSink(events, store, SnapshotTx(events, issues))
    }

    /** معاملة تجريبية: تتراجع عن الحالة كاملة عند أي استثناء، كما تفعل SQLite. */
    private class SnapshotTx(val e: MemDao, val i: MemIssueDao) : TxRunner {
        override suspend fun <T> run(block: suspend () -> T): T {
            val rows = e.rows.toList(); val iss = LinkedHashMap(i.issues); val ver = LinkedHashMap(i.versions); val tl = i.timeline.toList()
            try { return block() } catch (t: Throwable) {
                e.rows.clear(); e.rows += rows; i.issues.clear(); i.issues.putAll(iss); i.versions.clear(); i.versions.putAll(ver); i.timeline.clear(); i.timeline += tl; throw t
            }
        }
    }

    @Test fun sinkCreatesIssueCountsAndVersions() = runBlocking {
        val env = Env()
        env.sink.insert(listOf(err("f1", 100, "1.0"), err("f1", 200, "1.0"), err("f1", 300, "1.1"), err(null, 400)))
        val i = env.issues.issues["f1"]!!
        assertEquals(3, i.occurrences); assertEquals(100, i.firstSeenMs); assertEquals(300, i.lastSeenMs); assertEquals("NEW", i.status)
        assertEquals(mapOf("1.0" to 2, "1.1" to 1), env.issues.versions.values.associate { it.appVersion to it.count })
        assertEquals(1, env.issues.timeline.size)
        assertEquals(4, env.events.rows.size) // الأحداث كلها محفوظة، ومنها بلا بصمة
        assertEquals(1, env.issues.issues.size)
    }

    @Test fun missingVersionIsGroupedUnderUnknown() = runBlocking {
        val env = Env(); env.sink.insert(listOf(err("f", 1, ver = null)))
        assertEquals(1, env.issues.versions[("f" to RoomIssueStore.UNKNOWN_VERSION)]!!.count)
    }

    @Test fun issueUpdateFailureRollsBackEventInsert() = runBlocking {
        val env = Env(); env.issues.failOnPut = true
        try { env.sink.insert(listOf(err("f", 1))); fail("expected") } catch (_: IllegalStateException) { }
        assertEquals(0, env.events.rows.size); assertEquals(0, env.issues.issues.size)
    }

    @Test fun resolvedThenRecurringWritesTimeline() = runBlocking {
        val env = Env(); env.sink.insert(listOf(err("f", 100)))
        assertTrue(env.store.changeStatus("f", IssueStatus.RESOLVED, 200))
        env.sink.insert(listOf(err("f", 300)))
        assertEquals("RECURRING", env.issues.issues["f"]!!.status)
        assertEquals(listOf("NEW", "RESOLVED", "RECURRING"), env.issues.timeline.map { it.toStatus })
        assertEquals(listOf("created", "manual", "regression"), env.issues.timeline.map { it.reason })
    }

    @Test fun noAutoResolveByQuietTime() = runBlocking {
        val env = Env(); env.sink.insert(listOf(err("f", 100)))
        env.sink.prune(OpsRetentionPolicy(), 100 + 60 * DAY)
        assertEquals("NEW", env.issues.issues["f"]?.status) // لا تزال موجودة وغير محلولة
    }

    @Test fun invalidAndUnknownTransitions() = runBlocking {
        val env = Env(); env.sink.insert(listOf(err("f", 1)))
        assertFalse(env.store.changeStatus("f", IssueStatus.RECURRING, 2))
        assertFalse(env.store.changeStatus("nope", IssueStatus.RESOLVED, 2))
        assertEquals("NEW", env.issues.issues["f"]!!.status)
    }

    @Test fun oldIssuesPrunedWithOrphans() = runBlocking {
        val env = Env(); val now = 200 * DAY
        env.sink.insert(listOf(err("old", now - 100 * DAY), err("new", now - DAY)))
        env.sink.prune(OpsRetentionPolicy(), now)
        assertEquals(setOf("new"), env.issues.issues.keys)
        assertTrue(env.issues.versions.keys.all { it.first == "new" }); assertTrue(env.issues.timeline.all { it.fingerprint == "new" })
    }

    @Test fun issuePruneFailureDoesNotStopEventPrune() = runBlocking {
        val events = MemDao()
        val sink = RoomOpsEventSink(events, object : IssueRecorder { override suspend fun onEvents(events: List<OpsEvent>) {}; override suspend fun prune(nowMs: Long): Int = error("x") })
        sink.insert(listOf(err(null, 1)))
        assertEquals(1, sink.prune(OpsRetentionPolicy(), 100 * DAY))
    }

    @Test fun detailHasTrendRelatedAndLatest() = runBlocking {
        val env = Env(); val now = 10 * DAY
        env.sink.insert(listOf(
            err("f", now - 30 * 3600_000L), err("f", now - 2 * 3600_000L, corr = "c1"), err("f", now - 1 * 3600_000L, corr = "c1"), err("f", now - 3_600_000L / 2, corr = "c1"),
            err(null, now - 3_000_000L, corr = "c1", kind = OpsKind.REQUEST)
        ))
        val d = env.store.detail("f", now)!!
        assertEquals(3, d.recentCount); assertEquals(1, d.previousCount); assertEquals(Trend.RISING, d.trend)
        assertEquals(now - 3_600_000L / 2, d.latest!!.timestampMs)
        assertEquals(4, d.related.size) // نفس correlationId: 3 أخطاء + الطلب
        assertEquals(listOf("1.0" to 4), d.versions)
        assertNull(env.store.detail("missing", now))
    }

    @Test fun noteIsTrimmedAndOnlyForExistingIssue() = runBlocking {
        val env = Env(); env.sink.insert(listOf(err("f", 1)))
        assertTrue(env.store.setNote("f", "  سبب محتمل  ")); assertEquals("سبب محتمل", env.issues.issues["f"]!!.note)
        assertTrue(env.store.setNote("f", "   ")); assertNull(env.issues.issues["f"]!!.note)
        assertFalse(env.store.setNote("zz", "x"))
    }

    @Test fun likeEscaping() {
        assertEquals("a\\%b\\_c\\\\d", RoomIssueStore.escapeLike(" a%b_c\\d "))
        assertNull(RoomIssueStore.escapeLike("   ")); assertNull(RoomIssueStore.escapeLike(null))
    }

    @Test fun entityMappersTolerateUnknownValues() {
        val m = IssueEntity("f", "t", "WEIRD", 99, "ALIEN", 1, 2, 3, "???", null, 2, null).toModel()
        assertEquals(IssueStatus.NEW, m.status); assertEquals(OpsSeverity.ERROR, m.severity)
        assertNotNull(m.category)
        assertEquals("f", OpsEvent(timestampMs = 1, source = OpsSource.APP, kind = OpsKind.ERROR, severity = OpsSeverity.ERROR, operation = "o", fingerprint = "f").toEntity().toModel().fingerprint)
    }
}
