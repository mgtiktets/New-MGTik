package ps.mgtik.hotspot.ops.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class OpsJobsTest {
    private val sinkEvents = mutableListOf<OpsEvent>()
    private var clock = 1_000L
    private fun tick() = clock.also { clock += 50 }

    private fun <T> track(job: OpsJob = OpsJob.OFFLINE_SYNC, attempt: Int = 0, classify: (T) -> JobOutcome, body: suspend JobRun.() -> T): T =
        runBlocking { OpsJobs.track(job, attempt, classify, now = ::tick, sink = { sinkEvents += it }, body = body) }

    private fun ev(outcome: JobOutcome, at: Long, job: OpsJob = OpsJob.OFFLINE_SYNC, run: JobRun = JobRun(), attempt: Int = 0) =
        OpsJobs.toEvent(job, outcome, run, 10, attempt, "c", at)

    // ── track ──
    @Test fun successRecordsOneInfoEventWithDurationAndAttempt() {
        val r = track(attempt = 2, classify = { _: String -> JobOutcome.SUCCESS }) { note("done"); "ok" }
        assertEquals("ok", r)
        val e = sinkEvents.single()
        assertEquals("job:offline_sync", e.operation); assertEquals("offline_sync", e.module)
        assertEquals(OpsKind.EVENT, e.kind); assertEquals(OpsSeverity.INFO, e.severity); assertEquals(OpsStatus.SUCCESS, e.status)
        assertEquals(3, e.attempts); assertEquals("done", e.responseBody); assertNotNull(e.correlationId); assertTrue((e.durationMs ?: -1) >= 0)
        assertEquals(OpsSource.APP, e.source)
    }

    @Test fun skipRecordsDebugEventNotAnIssue() {
        track(classify = { _: Unit -> JobOutcome.SUCCESS }) { skip("no cloud session") }
        val e = sinkEvents.single()
        assertEquals(JobOutcome.SKIPPED, OpsJobs.outcomeOf(e))
        assertEquals(OpsSeverity.DEBUG, e.severity); assertEquals("no cloud session", e.errorMessage)
        assertEquals(OpsKind.EVENT, e.kind)
    }

    @Test fun workManagerRetryBecomesWarnEventNotIssueButCarriesTheCause() {
        track(classify = { _: String -> JobOutcome.RETRY }) { fail(IllegalStateException("db locked")); "retry" }
        val e = sinkEvents.single()
        assertEquals(JobOutcome.RETRY, OpsJobs.outcomeOf(e))
        assertEquals(OpsKind.EVENT, e.kind); assertEquals(OpsSeverity.WARN, e.severity)
        assertEquals("db locked", e.errorMessage); assertNotNull(e.stackTrace)
    }

    @Test fun failedResultIsAnErrorEventSoItBecomesAnIssue() {
        track(classify = { _: String -> JobOutcome.FAILED }) { fail(RuntimeException("boom")); "failure" }
        val e = sinkEvents.single()
        assertEquals(OpsKind.ERROR, e.kind); assertEquals(OpsSeverity.ERROR, e.severity); assertEquals("RuntimeException", e.errorCode)
        assertEquals(JobOutcome.FAILED, OpsJobs.outcomeOf(e))
    }

    @Test fun failWithForcesFailureEvenWhenWorkerReturnsSuccess() {
        track(classify = { _: String -> JobOutcome.SUCCESS }) { failWith("BUSY_X", "gave up"); "success" }
        val e = sinkEvents.single()
        assertEquals(OpsKind.ERROR, e.kind); assertEquals("BUSY_X", e.errorCode); assertEquals("gave up", e.errorMessage); assertNull(e.stackTrace)
    }

    @Test fun exceptionIsRecordedThenRethrown() {
        try {
            track(classify = { _: Unit -> JobOutcome.SUCCESS }) { throw IllegalArgumentException("bad") }
            fail("should rethrow")
        } catch (e: IllegalArgumentException) { assertEquals("bad", e.message) }
        val e = sinkEvents.single()
        assertEquals(OpsKind.ERROR, e.kind); assertEquals("IllegalArgumentException", e.errorCode)
    }

    @Test fun cancellationIsRecordedAsCancelledAndRethrown() {
        try {
            track(classify = { _: Unit -> JobOutcome.SUCCESS }) { throw CancellationException("stopped") }
            fail("should rethrow")
        } catch (e: CancellationException) { }
        assertEquals(JobOutcome.CANCELLED, OpsJobs.outcomeOf(sinkEvents.single()))
    }

    @Test fun bodyRunsUnderACorrelationIdMatchingTheEvent() {
        var seen: String? = null
        track(classify = { _: Unit -> JobOutcome.SUCCESS }) { seen = kotlin.coroutines.coroutineContext[OpsCorrelation]?.id }
        assertEquals(sinkEvents.single().correlationId, seen)
    }

    // ── board ──
    @Test fun neverRan() {
        val s = JobBoard.summarize(OpsJob.DB_BACKUP, emptyList(), 5_000)
        assertEquals(JobHealth.NEVER_RAN, s.health); assertFalse(s.needsAttention)
    }

    @Test fun healthyThenFailureThenRecovery() {
        val failing = JobBoard.summarize(OpsJob.DB_BACKUP, listOf(ev(JobOutcome.FAILED, 300, OpsJob.DB_BACKUP, JobRun().apply { failWith("X", "why") }), ev(JobOutcome.SUCCESS, 100, OpsJob.DB_BACKUP)), 400)
        assertEquals(JobHealth.FAILING, failing.health); assertEquals(1, failing.consecutiveFailures); assertEquals("why", failing.lastError); assertEquals(100L, failing.lastSuccessMs)
        assertTrue(failing.needsAttention)
        val recovered = JobBoard.summarize(OpsJob.DB_BACKUP, listOf(ev(JobOutcome.SUCCESS, 500, OpsJob.DB_BACKUP)) + listOf(ev(JobOutcome.FAILED, 300, OpsJob.DB_BACKUP)), 600)
        assertEquals(JobHealth.OK, recovered.health); assertEquals(0, recovered.consecutiveFailures); assertNull(recovered.lastError)
    }

    @Test fun retryNeedsAttentionOnlyAfterRepeatedRetries() {
        fun retries(n: Int) = (n downTo 1).map { ev(JobOutcome.RETRY, it * 100L) }
        assertFalse(JobBoard.summarize(OpsJob.OFFLINE_SYNC, retries(2), 300).needsAttention)
        val s = JobBoard.summarize(OpsJob.OFFLINE_SYNC, retries(3), 400)
        assertEquals(JobHealth.RETRYING, s.health); assertEquals(3, s.consecutiveFailures); assertTrue(s.needsAttention)
    }

    @Test fun skippedAndCancelledNeitherBreakNorCountAsFailureStreaks() {
        val s = JobBoard.summarize(OpsJob.OFFLINE_SYNC, listOf(ev(JobOutcome.SKIPPED, 400), ev(JobOutcome.CANCELLED, 300), ev(JobOutcome.RETRY, 200), ev(JobOutcome.SUCCESS, 100)), 500)
        assertEquals(JobHealth.RETRYING, s.health); assertEquals(1, s.consecutiveFailures)
        assertEquals(JobHealth.OK, JobBoard.summarize(OpsJob.OFFLINE_SYNC, listOf(ev(JobOutcome.SKIPPED, 100)), 200).health)
    }

    @Test fun periodicJobIsStaleOnlyAfterThreeMissedCyclesAndSkipCountsAsAlive() {
        val interval = OpsJob.OFFLINE_SYNC.expectedIntervalMs!!
        val last = listOf(ev(JobOutcome.SUCCESS, 0))
        assertEquals(JobHealth.OK, JobBoard.summarize(OpsJob.OFFLINE_SYNC, last, interval * 3).health)
        assertEquals(JobHealth.STALE, JobBoard.summarize(OpsJob.OFFLINE_SYNC, last, interval * 3 + 1).health)
        assertEquals(JobHealth.OK, JobBoard.summarize(OpsJob.OFFLINE_SYNC, listOf(ev(JobOutcome.SKIPPED, interval * 3)), interval * 3 + 1).health)
        // مهمة غير دورية لا تُعدّ متوقفة مهما طال غيابها
        assertEquals(JobHealth.OK, JobBoard.summarize(OpsJob.DB_BACKUP, listOf(ev(JobOutcome.SUCCESS, 0, OpsJob.DB_BACKUP)), Long.MAX_VALUE / 2).health)
    }

    @Test fun failingStaysFailingEvenIfAlsoStale() {
        val s = JobBoard.summarize(OpsJob.OFFLINE_SYNC, listOf(ev(JobOutcome.FAILED, 0)), OpsJob.OFFLINE_SYNC.expectedIntervalMs!! * 10)
        assertEquals(JobHealth.FAILING, s.health)
    }
}
