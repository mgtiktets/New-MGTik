package ps.mgtik.hotspot.ops.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.model.RouterStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueCategory
import ps.mgtik.hotspot.ops.diagnostics.IssueStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueSummary

class OpsAttentionTest {
    private val healthy = OpsRecorderStats(written = 10)

    private fun issue(fp: String, sev: OpsSeverity, lastSeen: Long) = IssueSummary(
        fingerprint = fp, title = "t-$fp", category = IssueCategory.APP_ERROR, severity = sev, source = OpsSource.APP,
        firstSeenMs = 0, lastSeenMs = lastSeen, occurrences = 1, status = IssueStatus.NEW, lastMessage = null, statusChangedMs = 0
    )

    @Test fun healthySystemHasNothingNeedingAttention() {
        assertTrue(OpsAttention.build(false, 0, healthy, emptyList()).isEmpty())
    }

    @Test fun routerProblemOnlyForFailedOrDroppedConnection() {
        fun s(state: RouterConnectionState, offline: Boolean = false, out: Boolean = false) = RouterStatus(state = state, offlineMode = offline, loggedOut = out)
        assertTrue(OpsAttention.routerNeedsAttention(s(RouterConnectionState.CONNECTION_FAILED)))
        assertTrue(OpsAttention.routerNeedsAttention(s(RouterConnectionState.DISCONNECTED)))
        assertFalse(OpsAttention.routerNeedsAttention(s(RouterConnectionState.CONNECTED)))
        assertFalse(OpsAttention.routerNeedsAttention(s(RouterConnectionState.NOT_CONFIGURED)))
        assertFalse(OpsAttention.routerNeedsAttention(s(RouterConnectionState.CONNECTING)))
        // وضع عدم الاتصال وتسجيل الخروج الصريح اختياران من المستخدم لا عطل
        assertFalse(OpsAttention.routerNeedsAttention(s(RouterConnectionState.DISCONNECTED, offline = true)))
        assertFalse(OpsAttention.routerNeedsAttention(s(RouterConnectionState.DISCONNECTED, out = true)))
    }

    @Test fun loggingDegradedWhenDroppedOrFailed() {
        assertEquals(AttentionKind.LOGGING_DEGRADED, OpsAttention.build(false, 0, OpsRecorderStats(dropped = 1), emptyList()).single().kind)
        assertEquals(AttentionKind.LOGGING_DEGRADED, OpsAttention.build(false, 0, OpsRecorderStats(failures = 1), emptyList()).single().kind)
    }

    @Test fun stalledCarriesCount() {
        val a = OpsAttention.build(false, 3, healthy, emptyList()).single()
        assertEquals(AttentionKind.STALLED, a.kind)
        assertEquals(3, a.count)
    }

    @Test fun ordersBySeverityThenRouterThenNewestIssue() {
        val items = OpsAttention.build(
            routerProblem = true, stalled = 2, recorder = OpsRecorderStats(dropped = 5),
            issues = listOf(issue("old-err", OpsSeverity.ERROR, 100), issue("crit", OpsSeverity.CRITICAL, 50), issue("new-err", OpsSeverity.ERROR, 200))
        )
        assertEquals(
            listOf("crit", "ROUTER_DOWN", "new-err", "old-err", "STALLED", "LOGGING_DEGRADED"),
            items.map { it.key }
        )
    }

    @Test fun limitIsApplied() {
        val many = (1..10).map { issue("i$it", OpsSeverity.ERROR, it.toLong()) }
        assertEquals(3, OpsAttention.build(false, 0, healthy, many, limit = 3).size)
    }

    private fun job(h: JobHealth, fails: Int = 0, j: OpsJob = OpsJob.OFFLINE_SYNC) = JobStatus(j, h, 100, 10, null, fails, "err")

    @Test fun staleAndRepeatedlyRetryingJobsAreShownButFailingOnesAreNotDuplicated() {
        val items = OpsAttention.build(
            false, 0, healthy, emptyList(),
            jobs = listOf(job(JobHealth.STALE), job(JobHealth.RETRYING, 3, OpsJob.USAGE_COLLECT), job(JobHealth.FAILING, 1, OpsJob.DB_BACKUP), job(JobHealth.OK, 0, OpsJob.CLEANUP), job(JobHealth.RETRYING, 1, OpsJob.GENERATION))
        )
        assertEquals(listOf("JOB_offline_sync", "JOB_usage_collect"), items.map { it.key })
        assertTrue(items.all { it.kind == AttentionKind.JOB_PROBLEM })
    }
}
