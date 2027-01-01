package ps.mgtik.hotspot.domain.overview

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.RouterClockHealth
import ps.mgtik.hotspot.domain.model.RouterLinkState

class OverviewDiagnosticsTest {

    private val ok = DiagnosticsInput(link = RouterLinkState.CONNECTED)
    private fun kinds(i: DiagnosticsInput) = OverviewDiagnostics.evaluate(i).map { it.kind }

    @Test fun healthy_input_has_no_findings_and_healthy_verdict() {
        val f = OverviewDiagnostics.evaluate(ok)
        assertTrue(f.isEmpty())
        assertEquals(OverviewVerdict.HEALTHY, OverviewDiagnostics.verdict(ok.link, f, hasLiveReading = true))
    }

    @Test fun never_healthy_before_first_live_reading() {
        assertEquals(OverviewVerdict.CHECKING, OverviewDiagnostics.verdict(RouterLinkState.CONNECTED, emptyList(), hasLiveReading = false))
        assertEquals(OverviewVerdict.CHECKING, OverviewDiagnostics.verdict(RouterLinkState.CONNECTING, emptyList(), hasLiveReading = true))
    }

    @Test fun disconnected_is_confirmed_and_offline() {
        val i = ok.copy(link = RouterLinkState.DISCONNECTED)
        val f = OverviewDiagnostics.evaluate(i)
        assertEquals(FindingKind.ROUTER_DISCONNECTED, f.first().kind)
        assertEquals(FindingSeverity.CONFIRMED, f.first().severity)
        assertEquals(OverviewVerdict.OFFLINE, OverviewDiagnostics.verdict(i.link, f, true))
    }

    @Test fun not_configured_verdict() {
        val i = ok.copy(link = RouterLinkState.NOT_CONFIGURED)
        assertEquals(OverviewVerdict.NOT_CONFIGURED, OverviewDiagnostics.verdict(i.link, OverviewDiagnostics.evaluate(i), false))
    }

    @Test fun router_measurements_are_ignored_while_disconnected() {
        val i = ok.copy(
            link = RouterLinkState.DISCONNECTED, cpuHighStreak = 99, memLowStreak = 99, freeMemPercent = 1,
            clockHealth = RouterClockHealth.NOT_SET, hotspotPartial = true, logsReadFailed = true, liveDropFromBaseline = 40
        )
        assertEquals(listOf(FindingKind.ROUTER_DISCONNECTED), kinds(i))
    }

    @Test fun local_failures_still_reported_while_disconnected() {
        val i = ok.copy(link = RouterLinkState.DISCONNECTED, failedGenerations = 2, exhaustedQueueCommands = 1)
        assertTrue(kinds(i).containsAll(listOf(FindingKind.GENERATION_FAILED, FindingKind.QUEUE_FAILED)))
    }

    @Test fun cpu_is_suspected_only_after_streak() {
        assertFalse(FindingKind.HIGH_CPU in kinds(ok.copy(cpuHighStreak = DiagnosticsThresholds.CPU_HIGH_STREAK - 1)))
        val f = OverviewDiagnostics.evaluate(ok.copy(cpuHighStreak = DiagnosticsThresholds.CPU_HIGH_STREAK))
        assertEquals(FindingSeverity.SUSPECTED, f.single().severity)
        assertEquals(OverviewVerdict.ATTENTION, OverviewDiagnostics.verdict(RouterLinkState.CONNECTED, f, true))
    }

    @Test fun confirmed_outranks_suspected_in_order_and_verdict() {
        val i = ok.copy(cpuHighStreak = 10, clockHealth = RouterClockHealth.NOT_SET)
        val f = OverviewDiagnostics.evaluate(i)
        assertEquals(FindingKind.CLOCK_NOT_SET, f.first().kind)
        assertEquals(OverviewVerdict.PROBLEM, OverviewDiagnostics.verdict(i.link, f, true))
    }

    @Test fun info_never_changes_verdict() {
        val i = ok.copy(hotspotPartial = true, logsReadFailed = true)
        val f = OverviewDiagnostics.evaluate(i)
        assertTrue(f.all { it.severity == FindingSeverity.INFO })
        assertEquals(OverviewVerdict.HEALTHY, OverviewDiagnostics.verdict(i.link, f, true))
    }

    @Test fun small_drift_is_not_reported_and_large_is() {
        assertTrue(kinds(ok.copy(clockHealth = RouterClockHealth.DRIFT, driftSeconds = 10)).isEmpty())
        assertEquals(listOf(FindingKind.CLOCK_DRIFT), kinds(ok.copy(clockHealth = RouterClockHealth.DRIFT, driftSeconds = -300)))
    }

    @Test fun unknown_values_are_not_treated_as_problems() {
        // null = لم يُقرأ: لا اتهام
        val i = ok.copy(failedGenerations = null, exhaustedQueueCommands = null, clockHealth = null, freeMemPercent = null, memLowStreak = 50)
        assertTrue(kinds(i).isEmpty())
    }

    @Test fun backup_failed_vs_stale() {
        val now = 100L * 86_400_000L
        assertEquals(listOf(FindingKind.BACKUP_FAILED), kinds(ok.copy(backupsLoaded = true, backupFailedAfterLastSuccess = true, lastBackupSuccessMillis = now - 1000, nowMillis = now)))
        val stale = OverviewDiagnostics.evaluate(ok.copy(backupsLoaded = true, lastBackupSuccessMillis = now - 8 * 86_400_000L, nowMillis = now))
        assertEquals(FindingSeverity.INFO, stale.single().severity)
        assertTrue(kinds(ok.copy(backupsLoaded = false, lastBackupSuccessMillis = null, nowMillis = now)).isEmpty())
    }

    @Test fun streak_counter_resets() {
        val c = StreakCounter { it >= 85 }
        c.feed(90); c.feed(95)
        assertEquals(2, c.streak)
        c.feed(10)
        assertEquals(0, c.streak)
    }

    @Test fun live_drop_needs_two_confirming_reads_and_clears_on_recovery() {
        val t = LiveDropTracker()
        listOf(40, 42, 42).forEach { t.onLiveCount(it) }
        t.onLiveCount(10)
        assertNull(t.dropFrom)
        t.onLiveCount(9)
        assertEquals(42, t.dropFrom)
        t.onLiveCount(38)
        assertNull(t.dropFrom)
    }

    @Test fun live_drop_ignored_for_small_networks() {
        val t = LiveDropTracker()
        listOf(6, 6, 1, 1, 0).forEach { t.onLiveCount(it) }
        assertNull(t.dropFrom)
    }

    @Test fun contextual_actions_follow_findings_then_routine_and_are_capped() {
        val f = OverviewDiagnostics.evaluate(ok.copy(link = RouterLinkState.DISCONNECTED, failedGenerations = 1))
        val picked = ContextualActions.pick(f)
        assertEquals(ContextualActions.MAX, picked.size)
        assertEquals(QuickAction.DIAGNOSE_CONNECTION, picked.first())
        assertTrue(QuickAction.RESUME_GENERATION in picked)
        assertEquals(picked.size, picked.distinct().size)
        assertEquals(listOf(QuickAction.CREATE_USER, QuickAction.GENERATE_CARDS, QuickAction.ACTIVE_SESSIONS, QuickAction.SYNC_USERS), ContextualActions.pick(emptyList()))
    }
}
