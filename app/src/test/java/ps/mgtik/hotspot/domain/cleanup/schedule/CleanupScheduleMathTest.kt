package ps.mgtik.hotspot.domain.cleanup.schedule

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.cleanup.*
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class CleanupScheduleMathTest {
    private val z: ZoneId = ZoneOffset.UTC
    private fun ms(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0) = LocalDateTime.of(y, mo, d, h, mi).atZone(z).toInstant().toEpochMilli()
    private val filter = FilterGroup(FilterLogic.AND, listOf(FilterCondition(CleanupField.USER_STATE, CleanupOp.EQ, "EXPIRED")))

    private fun s(kind: ScheduleKind, start: String = "2026-01-01", h: Int = 3, mi: Int = 0, anchor: Long = 0L, extra: (CleanupSchedule) -> CleanupSchedule = { it }) =
        extra(CleanupSchedule("id", CleanupScope.UM, "n", CleanupTarget.USERS, filter, kind = kind, startDate = start, hour = h, minute = mi, anchorMillis = anchor))

    @Test fun daily_latestAndNext() {
        val sc = s(ScheduleKind.DAILY)
        assertEquals(ms(2026, 3, 10, 3), CleanupScheduleMath.latestSlotAtOrBefore(sc, ms(2026, 3, 10, 12), z))
        assertEquals(ms(2026, 3, 9, 3), CleanupScheduleMath.latestSlotAtOrBefore(sc, ms(2026, 3, 10, 2), z))
        assertEquals(ms(2026, 3, 11, 3), CleanupScheduleMath.nextSlotAfter(sc, ms(2026, 3, 10, 3), z))
    }

    @Test fun anchor_preventsRetroactiveSlots() {
        val sc = s(ScheduleKind.DAILY, anchor = ms(2026, 3, 10, 12))
        assertNull(CleanupScheduleMath.latestSlotAtOrBefore(sc, ms(2026, 3, 10, 13), z))
        assertEquals(ms(2026, 3, 11, 3), CleanupScheduleMath.nextRun(sc, ms(2026, 3, 10, 13), z))
    }

    @Test fun beforeStartDate_noSlots() {
        val sc = s(ScheduleKind.DAILY, start = "2026-06-01")
        assertNull(CleanupScheduleMath.latestSlotAtOrBefore(sc, ms(2026, 5, 20), z))
        assertEquals(ms(2026, 6, 1, 3), CleanupScheduleMath.nextSlotAfter(sc, ms(2026, 5, 20), z))
    }

    @Test fun weekly_onlySelectedDays() {
        val sc = s(ScheduleKind.WEEKLY) { it.copy(weekdays = setOf(1, 5)) }   // Mon, Fri
        // 2026-03-10 is Tuesday → latest = Monday 2026-03-09
        assertEquals(ms(2026, 3, 9, 3), CleanupScheduleMath.latestSlotAtOrBefore(sc, ms(2026, 3, 10, 12), z))
        assertEquals(ms(2026, 3, 13, 3), CleanupScheduleMath.nextSlotAfter(sc, ms(2026, 3, 10, 12), z))
    }

    @Test fun monthly_clampsToLastDayOfShortMonth() {
        val sc = s(ScheduleKind.MONTHLY) { it.copy(dayOfMonth = 31) }
        assertEquals(ms(2026, 2, 28, 3), CleanupScheduleMath.nextSlotAfter(sc, ms(2026, 2, 1), z))
        assertEquals(ms(2026, 3, 31, 3), CleanupScheduleMath.nextSlotAfter(sc, ms(2026, 2, 28, 3), z))
    }

    @Test fun interval_slotsFromStart() {
        val sc = s(ScheduleKind.INTERVAL, start = "2026-03-10", h = 0) { it.copy(intervalMinutes = 360) }
        assertEquals(ms(2026, 3, 10, 12), CleanupScheduleMath.latestSlotAtOrBefore(sc, ms(2026, 3, 10, 13), z))
        assertEquals(ms(2026, 3, 10, 18), CleanupScheduleMath.nextSlotAfter(sc, ms(2026, 3, 10, 12), z))
    }

    @Test fun once_singleSlot_andExpiry() {
        val sc = s(ScheduleKind.ONCE, start = "2026-03-10", h = 5)
        assertNull(CleanupScheduleMath.latestSlotAtOrBefore(sc, ms(2026, 3, 10, 4), z))
        assertEquals(ms(2026, 3, 10, 5), CleanupScheduleMath.latestSlotAtOrBefore(sc, ms(2026, 3, 12), z))
        assertNull(CleanupScheduleMath.nextSlotAfter(sc, ms(2026, 3, 10, 5), z))
        assertTrue(CleanupScheduleMath.onceExpired(sc, ms(2026, 3, 10, 5), ms(2026, 3, 12)))
    }

    @Test fun pending_respectsLastDoneAndEnabled() {
        val sc = s(ScheduleKind.DAILY)
        val slot = ms(2026, 3, 10, 3)
        assertEquals(slot, CleanupScheduleMath.pendingSlot(sc, ms(2026, 3, 10, 9), z))
        assertNull(CleanupScheduleMath.pendingSlot(sc.copy(lastDoneSlot = slot), ms(2026, 3, 10, 9), z))
        assertNull(CleanupScheduleMath.pendingSlot(sc.copy(enabled = false), ms(2026, 3, 10, 9), z))
    }

    @Test fun skippedBefore_countsMissedSlotsOnly() {
        val sc = s(ScheduleKind.DAILY, anchor = ms(2026, 3, 1)).copy(lastDoneSlot = ms(2026, 3, 7, 3))
        // latest = Mar 10 03:00; missed = Mar 8, Mar 9
        assertEquals(2, CleanupScheduleMath.skippedBefore(sc, ms(2026, 3, 10, 3), z))
    }

    @Test fun validate_flagsBadInput() {
        val now = ms(2026, 3, 10)
        assertTrue(CleanupScheduleMath.validate(s(ScheduleKind.DAILY), now, z).isEmpty())
        assertTrue(ScheduleIssue.NAME_EMPTY in CleanupScheduleMath.validate(s(ScheduleKind.DAILY).copy(name = " "), now, z))
        assertTrue(ScheduleIssue.WEEKDAYS_EMPTY in CleanupScheduleMath.validate(s(ScheduleKind.WEEKLY), now, z))
        assertTrue(ScheduleIssue.INTERVAL_INVALID in CleanupScheduleMath.validate(s(ScheduleKind.INTERVAL).copy(intervalMinutes = 5), now, z))
        assertTrue(ScheduleIssue.ONCE_IN_PAST in CleanupScheduleMath.validate(s(ScheduleKind.ONCE, start = "2026-03-01"), now, z))
        assertTrue(ScheduleIssue.FILTER_INVALID in CleanupScheduleMath.validate(s(ScheduleKind.DAILY).copy(filter = FilterGroup()), now, z))
        assertTrue(ScheduleIssue.TARGET_NOT_FOR_SCOPE in CleanupScheduleMath.validate(s(ScheduleKind.DAILY).copy(target = CleanupTarget.LOGS), now, z))
        assertTrue(ScheduleIssue.TARGET_NOT_FOR_SCOPE in CleanupScheduleMath.validate(s(ScheduleKind.DAILY).copy(scope = CleanupScope.ROUTER), now, z))
    }

    @Test fun routerLogsSchedule_needsNoFilter() {
        val sc = CleanupSchedule("l", CleanupScope.ROUTER, "logs", CleanupTarget.ROUTER_LOGS, kind = ScheduleKind.DAILY, startDate = "2026-01-01")
        assertFalse(ScheduleIssue.FILTER_INVALID in CleanupScheduleMath.validate(sc, ms(2026, 3, 10), z))
        assertTrue(ScheduleIssue.LOG_SCHEDULE_DISABLED in CleanupScheduleMath.validate(sc, ms(2026, 3, 10), z))
    }

    @Test fun scopes_separateTargets() {
        assertEquals(listOf(CleanupTarget.USERS, CleanupTarget.SESSIONS), CleanupScope.UM.schedulableTargets)
        assertEquals(listOf(CleanupTarget.HOTSPOT_USERS, CleanupTarget.ROUTER_LOGS), CleanupScope.ROUTER.schedulableTargets)
    }
}
