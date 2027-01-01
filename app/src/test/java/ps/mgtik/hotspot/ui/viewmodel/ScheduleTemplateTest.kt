package ps.mgtik.hotspot.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.cleanup.*
import ps.mgtik.hotspot.domain.cleanup.schedule.*
import java.time.ZoneOffset

class ScheduleTemplateTest {
    @Test fun everyTemplateProducesAValidSchedule() {
        for (scope in CleanupScope.entries) for (t in ScheduleTemplate.forScope(scope)) {
            assertTrue("${t.key} target must be schedulable in $scope", t.target in scope.schedulableTargets)
            val s = CleanupSchedule(
                "x", scope, t.key, t.target, FilterGroup(FilterLogic.AND, t.conditions), kind = t.kind, startDate = "2030-01-01",
                hour = t.hour, weekdays = t.weekdays, dayOfMonth = t.dayOfMonth, minEntries = t.minEntries
            )
            assertEquals(t.key, emptyList<ScheduleIssue>(), CleanupScheduleMath.validate(s, 0L, ZoneOffset.UTC))
        }
    }
}
