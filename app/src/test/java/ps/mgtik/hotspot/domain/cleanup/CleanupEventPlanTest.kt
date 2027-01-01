package ps.mgtik.hotspot.domain.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ps.mgtik.hotspot.domain.cleanup.schedule.*
import ps.mgtik.hotspot.domain.model.NotificationLevel

class CleanupEventPlanTest {
    private fun run(status: RunStatus, trigger: RunTrigger = RunTrigger.SCHEDULED) =
        ScheduleRun("s", 0, 0, 1, trigger, status)

    @Test fun scheduledOutcomesMapToLevels() {
        assertEquals(NotificationLevel.SUCCESS, CleanupEventPlan.levelFor(run(RunStatus.SUCCESS)))
        assertEquals(NotificationLevel.ERROR, CleanupEventPlan.levelFor(run(RunStatus.FAILED)))
        assertEquals(NotificationLevel.WARNING, CleanupEventPlan.levelFor(run(RunStatus.PARTIAL)))
        assertEquals(NotificationLevel.WARNING, CleanupEventPlan.levelFor(run(RunStatus.MISSED)))
        assertEquals(NotificationLevel.WARNING, CleanupEventPlan.levelFor(run(RunStatus.SKIPPED_LIMIT)))
    }

    @Test fun routineAndTransientOutcomesAreSilent() {
        listOf(RunStatus.NOTHING_TO_DO, RunStatus.SKIPPED_OFFLINE, RunStatus.SKIPPED_BUSY).forEach {
            assertNull(it.name, CleanupEventPlan.levelFor(run(it)))
        }
    }

    @Test fun manualRunsNeverNotify() {
        RunStatus.values().forEach { assertNull(it.name, CleanupEventPlan.levelFor(run(it, RunTrigger.MANUAL))) }
    }
}
