package ps.mgtik.hotspot.ops.tasks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.backuppolicy.BackupPolicy
import ps.mgtik.hotspot.domain.backuppolicy.PolicyFrequency
import ps.mgtik.hotspot.domain.backuppolicy.PolicyRun
import ps.mgtik.hotspot.domain.backuppolicy.PolicyRunStatus
import ps.mgtik.hotspot.domain.backuppolicy.PolicySchedule
import ps.mgtik.hotspot.domain.backuppolicy.PolicyTrigger
import ps.mgtik.hotspot.domain.dbbackup.BackupSettings
import ps.mgtik.hotspot.ops.terminal.ScheduleItem
import java.time.ZoneId
import java.time.ZonedDateTime

class TasksCenterTest {
    private val zone = ZoneId.of("UTC")
    private fun at(d: Int, h: Int) = ZonedDateTime.of(2026, 12, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()
    private val policy = BackupPolicy(id = "p1", name = "يومي", schedule = PolicySchedule(PolicyFrequency.DAILY, hour = 3), anchorMillis = at(20, 0), lastDoneSlot = at(23, 3))
    private fun run(status: PolicyRunStatus, t: Long) = PolicyRun("p1", "يومي", t, t, 0, PolicyTrigger.SCHEDULED, status)

    @Test fun enabledButNeverRunIsNotSuccess() {
        val t = TaskMappers.backupPolicy(policy.copy(anchorMillis = at(23, 9), lastDoneSlot = 0), emptyList(), false, at(23, 10), zone)!!
        assertEquals(TaskState.NEVER_RAN, t.state)
        assertNull(t.lastRun)
        assertEquals(NextRun.At(at(24, 3)), t.nextRun)
    }

    @Test fun manualPolicyIsNotAScheduledTask() {
        assertNull(TaskMappers.backupPolicy(policy.copy(schedule = PolicySchedule(PolicyFrequency.MANUAL)), emptyList(), false, at(23, 10), zone))
    }

    @Test fun dueSlotWhileOfflineIsPendingAndKeepsLastRealResult() {
        val runs = listOf(run(PolicyRunStatus.SUCCESS, at(22, 3)), run(PolicyRunStatus.SKIPPED_OFFLINE, at(23, 3)))
        val t = TaskMappers.backupPolicy(policy.copy(lastDoneSlot = at(22, 3)), runs, false, at(23, 10), zone)!!
        assertEquals(TaskState.WAITING, t.state)
        assertEquals(TaskOutcome.SUCCESS, t.lastRun!!.outcome)
        assertEquals(TaskOutcome.SKIPPED, t.history.first().outcome)
        assertTrue(t.nextRun is NextRun.Overdue)
    }

    @Test fun runningAndDisabled() {
        assertEquals(TaskState.RUNNING, TaskMappers.backupPolicy(policy, emptyList(), true, at(23, 10), zone)!!.state)
        val off = TaskMappers.backupPolicy(policy.copy(enabled = false), listOf(run(PolicyRunStatus.FAILED, at(22, 3))), false, at(23, 10), zone)!!
        assertEquals(NextRun.None, off.nextRun)
        assertEquals(TaskState.FAILED, off.state)
    }

    @Test fun terminalUnreachableDoesNotInventAResult() {
        val s = ScheduleItem(1, "فحص", "/system resource print", 60, true, 0, lastRunAtMs = at(23, 1), lastStatus = "UNREACHABLE")
        val t = TaskMappers.terminal(s, false, at(23, 10))
        assertNull(t.lastRun)
        assertEquals(at(23, 1), t.lastRunUnknownResultMs)
        assertEquals(TaskState.WAITING, t.state)
    }

    @Test fun umAutoBackupHiddenWhenNeverConfigured() {
        assertNull(TaskMappers.umAutoBackup(BackupSettings(), null, emptyList(), emptyList(), at(23, 10), zone))
    }

    @Test fun localDbDueComesFromCenterTimes() {
        val t = TaskMappers.localDbBackup(true, 1, listOf("a"), listOf(at(24, 3)), emptyList(), at(23, 10))!!
        assertEquals(NextRun.At(at(24, 3)), t.nextRun)
        assertEquals(TaskState.WAITING, TaskMappers.localDbBackup(true, 1, listOf("a"), listOf(null), emptyList(), at(23, 10))!!.state)
    }

    @Test fun appManagedSchedulerAppearsOnceAsModuleTask() {
        val t = RouterTasks.toTask(RouterSchedulerEntry("*1", "mgtik-run-clean", onEvent = "clean"), live = true)
        assertEquals(TaskOwner.ROUTER_SCRIPT, t.owner)
        assertEquals("clean", t.title)
        assertEquals(TaskLink.Scripts, t.link)
    }

    @Test fun externallyRetargetedOrForeignSchedulerIsRouterTask() {
        val retargeted = RouterTasks.toTask(RouterSchedulerEntry("*1", "mgtik-run-clean", onEvent = "/system reboot"), true)
        val foreign = RouterTasks.toTask(RouterSchedulerEntry("*2", "nightly", onEvent = "clean", nextRun = "dec/24/2026 03:00:00"), true)
        assertEquals(TaskOwner.ROUTER_EXTERNAL, retargeted.owner)
        assertEquals(TaskOwner.ROUTER_EXTERNAL, foreign.owner)
        assertEquals(NextRun.RouterClock("dec/24/2026 03:00:00"), foreign.nextRun)
    }

    @Test fun routerResultUnavailableIsNotFailureAndCachedIsNeverRunning() {
        val e = RouterSchedulerEntry("*1", "x", running = true)
        assertEquals(TaskState.RUNNING, RouterTasks.toTask(e, true).state)
        val cached = RouterTasks.toTask(e, false)
        assertEquals(TaskState.UNAVAILABLE, cached.state)
        assertFalse(cached.needsAttention)
        assertNull(cached.lastRun)
    }

    @Test fun secretsAreMaskedAndPrintCommandEscaped() {
        assertFalse(RouterTasks.sanitize("/tool fetch user=a password=s3cret url=http://x").contains("s3cret"))
        assertEquals("/system scheduler print detail where name=\"a\\\"b\\$\"", RouterTasks.printCommand("a\"b$"))
    }

    @Test fun attentionSortsFirstAndDisabledLast() {
        fun task(k: String, enabled: Boolean, state: TaskState) = UnifiedTask(k, TaskOwner.TERMINAL, k, enabled = enabled, nextRun = NextRun.None, state = state, link = TaskLink.TerminalSchedules)
        val sorted = TaskOrdering.sort(listOf(task("off", false, TaskState.NEVER_RAN), task("ok", true, TaskState.SUCCEEDED), task("bad", true, TaskState.FAILED)))
        assertEquals(listOf("bad", "ok", "off"), sorted.map { it.key })
    }
}
