package ps.mgtik.hotspot.domain.backuppolicy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class PolicyMathTest {
    private val zone = ZoneId.of("UTC")
    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun policy(s: PolicySchedule, anchor: Long = 0L, done: Long = 0L, enabled: Boolean = true) =
        BackupPolicy(id = "pabc12345", name = "t", schedule = s, anchorMillis = anchor, lastDoneSlot = done, enabled = enabled)

    @Test fun daily_pendingSlotIsLatestPastOccurrence() {
        val p = policy(PolicySchedule(PolicyFrequency.DAILY, hour = 3), anchor = ms(2026, 12, 1, 0, 0))
        val now = ms(2026, 12, 13, 10, 0)
        assertEquals(ms(2026, 12, 13, 3, 0), PolicyMath.pendingSlot(p, now, zone))
        assertEquals(ms(2026, 12, 14, 3, 0), PolicyMath.nextSlotAfter(p, now, zone))
    }

    @Test fun noCatchUpBeforeAnchor() {
        val p = policy(PolicySchedule(PolicyFrequency.DAILY, hour = 3), anchor = ms(2026, 12, 13, 9, 0))
        // موعد اليوم 03:00 سبق التفعيل 09:00: لا يُعوَّض
        assertNull(PolicyMath.pendingSlot(p, ms(2026, 12, 13, 10, 0), zone))
        assertEquals(ms(2026, 12, 14, 3, 0), PolicyMath.nextRun(p, ms(2026, 12, 13, 10, 0), zone))
    }

    @Test fun doneSlotIsNotPendingAgain() {
        val slot = ms(2026, 12, 13, 3, 0)
        val p = policy(PolicySchedule(PolicyFrequency.DAILY, hour = 3), anchor = ms(2026, 12, 1, 0, 0), done = slot)
        assertNull(PolicyMath.pendingSlot(p, ms(2026, 12, 13, 10, 0), zone))
    }

    @Test fun weekly_multipleDays() {
        // 2026-12-13 أحد (7). أيام: الأحد والأربعاء(3)
        val p = policy(PolicySchedule(PolicyFrequency.WEEKLY, hour = 2, weekdays = setOf(7, 3)), anchor = ms(2026, 12, 1, 0, 0))
        assertEquals(ms(2026, 12, 13, 2, 0), PolicyMath.pendingSlot(p, ms(2026, 12, 13, 5, 0), zone))
        assertEquals(ms(2026, 12, 16, 2, 0), PolicyMath.nextSlotAfter(p, ms(2026, 12, 13, 5, 0), zone))
    }

    @Test fun monthly_dayAbove28FallsToLastDayOfShortMonth() {
        val p = policy(PolicySchedule(PolicyFrequency.MONTHLY, hour = 4, dayOfMonth = 31), anchor = ms(2026, 1, 1, 0, 0))
        assertEquals(ms(2026, 2, 28, 4, 0), PolicyMath.nextSlotAfter(p, ms(2026, 2, 1, 0, 0), zone))
        assertEquals(ms(2026, 3, 31, 4, 0), PolicyMath.nextSlotAfter(p, ms(2026, 3, 1, 0, 0), zone))
    }

    @Test fun interval_anchoredToActivation() {
        val anchor = ms(2026, 12, 13, 8, 0)
        val p = policy(PolicySchedule(PolicyFrequency.INTERVAL, intervalMinutes = 360), anchor = anchor)
        assertEquals(anchor + 360 * 60_000L, PolicyMath.pendingSlot(p, anchor + 400 * 60_000L, zone))
        assertEquals(anchor + 2 * 360 * 60_000L, PolicyMath.nextSlotAfter(p, anchor + 400 * 60_000L, zone))
    }

    @Test fun manual_neverHasSlots() {
        val p = policy(PolicySchedule(PolicyFrequency.MANUAL), anchor = 1L)
        assertNull(PolicyMath.pendingSlot(p, ms(2026, 12, 13, 5, 0), zone))
        assertNull(PolicyMath.nextRun(p, ms(2026, 12, 13, 5, 0), zone))
        assertFalse(p.isScheduled)
    }

    @Test fun disabledPolicyHasNoPendingOrNext() {
        val p = policy(PolicySchedule(PolicyFrequency.DAILY), anchor = 1L, enabled = false)
        assertNull(PolicyMath.pendingSlot(p, ms(2026, 12, 13, 5, 0), zone))
        assertNull(PolicyMath.nextRun(p, ms(2026, 12, 13, 5, 0), zone))
    }

    @Test fun once_firesOnceAndExpiresAfterGrace() {
        val p = policy(PolicySchedule(PolicyFrequency.ONCE, startDate = "2026-12-13", hour = 6), anchor = ms(2026, 12, 1, 0, 0))
        val slot = ms(2026, 12, 13, 6, 0)
        assertNull(PolicyMath.pendingSlot(p, slot - 1, zone))
        assertEquals(slot, PolicyMath.pendingSlot(p, slot + 1, zone))
        assertNull(PolicyMath.nextSlotAfter(p, slot, zone))
        assertFalse(PolicyMath.onceExpired(p, slot, slot + 3_600_000))
        assertTrue(PolicyMath.onceExpired(p, slot, slot + PolicyMath.ONCE_GRACE_MS + 1))
    }

    @Test fun skippedBefore_countsMissedSlots() {
        val p = policy(PolicySchedule(PolicyFrequency.DAILY, hour = 3), anchor = ms(2026, 12, 1, 0, 0), done = ms(2026, 12, 10, 3, 0))
        assertEquals(2, PolicyMath.skippedBefore(p, ms(2026, 12, 13, 3, 0), zone))
    }

    @Test fun slotKey_isStablePerPolicyAndSlot_andDistinctAcrossPolicies() {
        val a = PolicyMath.slotKey("pabc12345", 120_000L); val b = PolicyMath.slotKey("pabc12345", 120_000L)
        assertEquals(a, b)
        assertTrue(a != PolicyMath.slotKey("pfff00000", 120_000L))
        assertEquals("bkp-abc123-", PolicyMath.filePrefix("pabc12345"))
    }

    @Test fun validation_catchesBadInputs() {
        val now = ms(2026, 12, 13, 0, 0)
        val ok = policy(PolicySchedule(PolicyFrequency.DAILY), anchor = 1L).copy(destinations = BackupDestinations())
        assertTrue(PolicyValidation.validate(ok, now, zone).isEmpty())
        assertTrue(PolicyIssue.NAME_EMPTY in PolicyValidation.validate(ok.copy(name = " "), now, zone))
        assertTrue(PolicyIssue.NO_KIND in PolicyValidation.validate(ok.copy(kinds = emptySet()), now, zone))
        val noDest = ok.copy(destinations = BackupDestinations(RouterDestination(enabled = false), LocalDestination(enabled = false)))
        assertTrue(PolicyIssue.NO_DESTINATION in PolicyValidation.validate(noDest, now, zone))
        // UM وحدها لا تحتاج وجهة صريحة (المخزن المشفّر دائماً)
        assertFalse(PolicyIssue.NO_DESTINATION in PolicyValidation.validate(noDest.copy(kinds = setOf(BackupKind.UM_DATABASE)), now, zone))
        assertTrue(PolicyIssue.LOCAL_FOLDER_MISSING in PolicyValidation.validate(ok.copy(destinations = BackupDestinations(local = LocalDestination(enabled = true))), now, zone))
        assertTrue(PolicyIssue.SUBFOLDER_INVALID in PolicyValidation.validate(ok.copy(destinations = BackupDestinations(RouterDestination(subfolder = "../x"))), now, zone))
        assertTrue(PolicyIssue.WEEKDAYS_EMPTY in PolicyValidation.validate(ok.copy(schedule = PolicySchedule(PolicyFrequency.WEEKLY)), now, zone))
        assertTrue(PolicyIssue.INTERVAL_INVALID in PolicyValidation.validate(ok.copy(schedule = PolicySchedule(PolicyFrequency.INTERVAL, intervalMinutes = 5)), now, zone))
        assertTrue(PolicyIssue.TIME_INVALID in PolicyValidation.validate(ok.copy(schedule = PolicySchedule(hour = 25)), now, zone))
        assertTrue(PolicyIssue.ONCE_IN_PAST in PolicyValidation.validate(ok.copy(schedule = PolicySchedule(PolicyFrequency.ONCE, startDate = "2026-12-01")), now, zone))
        assertTrue(PolicyIssue.START_DATE_INVALID in PolicyValidation.validate(ok.copy(schedule = PolicySchedule(PolicyFrequency.ONCE)), now, zone))
        assertTrue(PolicyIssue.RETENTION_INVALID in PolicyValidation.validate(ok.copy(retention = PolicyRetention(keepLast = 0)), now, zone))
    }

    @Test fun subfolder_rules() {
        assertTrue(PolicyValidation.isValidSubfolder(""))
        assertTrue(PolicyValidation.isValidSubfolder("backups/mgtik"))
        assertFalse(PolicyValidation.isValidSubfolder("a/../b"))
        assertFalse(PolicyValidation.isValidSubfolder("a//b"))
        assertFalse(PolicyValidation.isValidSubfolder("a\"b"))
        assertEquals("flash/backups", RouterDestination(storage = "flash", subfolder = "/backups/").directory)
        assertEquals("", RouterDestination().directory)
    }
}
