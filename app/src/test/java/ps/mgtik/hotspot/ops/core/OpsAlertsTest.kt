package ps.mgtik.hotspot.ops.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.ops.diagnostics.IssueCategory
import ps.mgtik.hotspot.ops.diagnostics.IssueStatus
import ps.mgtik.hotspot.ops.diagnostics.IssueSummary

class OpsAlertsTest {
    private val now = 10_000_000_000L
    private val min = 60_000L

    private fun issue(fp: String, sev: OpsSeverity, ageMs: Long, status: IssueStatus = IssueStatus.NEW) = IssueSummary(
        fingerprint = fp, title = "t-$fp", category = IssueCategory.APP_ERROR, severity = sev, source = OpsSource.APP,
        firstSeenMs = 0, lastSeenMs = now - ageMs, occurrences = 2, status = status, lastMessage = null, statusChangedMs = 0
    )
    private fun job(h: JobHealth, fails: Int = 0, j: OpsJob = OpsJob.OFFLINE_SYNC) = JobStatus(j, h, 1, 1, null, fails, null)

    // ── candidates ──
    @Test fun nothingWhenHealthy() {
        assertTrue(OpsAlertRules.candidates(false, listOf(job(JobHealth.OK)), emptyList(), now).isEmpty())
    }

    @Test fun routerAlertCarriesMinimumAge() {
        val a = OpsAlertRules.candidates(true, emptyList(), emptyList(), now).single()
        assertEquals("router_down", a.key); assertEquals(OpsAlertRules.ROUTER_DOWN_MIN_AGE_MS, a.minAgeMs)
    }

    @Test fun jobAlertsOnlyForStaleOrRepeatedRetriesNotFailing() {
        val keys = OpsAlertRules.candidates(
            false, listOf(job(JobHealth.STALE), job(JobHealth.RETRYING, 3, OpsJob.USAGE_COLLECT), job(JobHealth.FAILING, 2, OpsJob.DB_BACKUP), job(JobHealth.RETRYING, 1, OpsJob.CLEANUP)), emptyList(), now
        ).map { it.key }
        assertEquals(listOf("job:offline_sync", "job:usage_collect"), keys)
    }

    @Test fun issueAlertsOnlyRecentOpenErrorsMostSevereFirstAndCapped() {
        val issues = listOf(
            issue("warn", OpsSeverity.WARN, min),
            issue("old", OpsSeverity.ERROR, OpsAlertRules.ISSUE_ACTIVE_WINDOW_MS + 1),
            issue("resolved", OpsSeverity.ERROR, min, IssueStatus.RESOLVED),
            issue("e1", OpsSeverity.ERROR, 5 * min), issue("e2", OpsSeverity.ERROR, 1 * min), issue("e3", OpsSeverity.ERROR, 3 * min),
            issue("crit", OpsSeverity.CRITICAL, 9 * min)
        )
        val keys = OpsAlertRules.candidates(false, emptyList(), issues, now).map { it.key }
        assertEquals(listOf("issue:crit", "issue:e2", "issue:e3"), keys)
    }

    // ── decide ──
    private fun alert(key: String, minAge: Long = 0) = OpsAlert(key, AlertKind.JOB, OpsSeverity.WARN, minAgeMs = minAge)

    @Test fun firstSightingNotifiesWhenNoMinimumAge() {
        val d = OpsAlertRules.decide(listOf(alert("a")), emptyMap(), now)
        assertEquals(listOf("a"), d.toNotify.map { it.key })
        assertEquals(AlertState(now, now), d.newState["a"])
    }

    @Test fun minimumAgeDelaysTheFirstNotificationUntilTheConditionPersists() {
        val a = alert("router_down", 10 * min)
        val first = OpsAlertRules.decide(listOf(a), emptyMap(), now)
        assertTrue(first.toNotify.isEmpty()); assertEquals(AlertState(now, null), first.newState["router_down"])
        val tooSoon = OpsAlertRules.decide(listOf(a), first.newState, now + 9 * min)
        assertTrue(tooSoon.toNotify.isEmpty())
        val later = OpsAlertRules.decide(listOf(a), first.newState, now + 15 * min)
        assertEquals(1, later.toNotify.size)
    }

    @Test fun cooldownSuppressesRepeatsThenAllowsAgain() {
        val st = mapOf("a" to AlertState(now, now))
        assertTrue(OpsAlertRules.decide(listOf(alert("a")), st, now + OpsAlertRules.COOLDOWN_MS - 1).toNotify.isEmpty())
        assertEquals(1, OpsAlertRules.decide(listOf(alert("a")), st, now + OpsAlertRules.COOLDOWN_MS).toNotify.size)
    }

    @Test fun resolvedConditionIsForgottenSoRecurrenceAlertsAgain() {
        val st = mapOf("a" to AlertState(now, now))
        val gone = OpsAlertRules.decide(emptyList(), st, now + min)
        assertTrue(gone.newState.isEmpty())
        assertEquals(1, OpsAlertRules.decide(listOf(alert("a")), gone.newState, now + 2 * min).toNotify.size)
    }

    @Test fun oneRoundGroupsSeveralAlerts() {
        val d = OpsAlertRules.decide(listOf(alert("a"), alert("b"), alert("c")), emptyMap(), now)
        assertEquals(3, d.toNotify.size)
    }

    // ── codec ──
    @Test fun stateCodecRoundTripsAndSkipsCorruptLines() {
        val st = mapOf("router_down" to AlertState(5, null), "issue:ab12" to AlertState(7, 9))
        assertEquals(st, AlertStateCodec.decode(AlertStateCodec.encode(st)))
        assertEquals(mapOf("ok" to AlertState(1, 2)), AlertStateCodec.decode("garbage\nok\t1\t2\nbad\tx\t3\n\t1\t1"))
        assertTrue(AlertStateCodec.decode(null).isEmpty()); assertTrue(AlertStateCodec.decode("").isEmpty())
    }
}
