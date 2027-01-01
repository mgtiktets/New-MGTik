package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.UmLogRaw
import ps.mgtik.hotspot.domain.model.UserActivityAnalysis
import ps.mgtik.hotspot.domain.model.UserEventGroup
import ps.mgtik.hotspot.domain.model.UserSessionRaw
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class UserActivityTest {
    private val zone = ZoneId.of("UTC")
    private val now = LocalDateTime.of(2026, 11, 24, 12, 0, 0).toEpochSecond(ZoneOffset.UTC)

    private fun row(time: String, user: String?, type: String, msg: String, sid: String? = null): Map<String, String> =
        buildMap {
            put("time", time); put("type", type); put("message", msg)
            if (user != null) put("user", user)
            if (sid != null) put("acct-session-id", sid)
        }

    private fun analyze(rows: List<Map<String, String>>, user: String, sessions: List<UserSessionRaw> = emptyList()): UserActivityAnalysis {
        val raw = UmLogRaw(rows, now, "/log", false)
        val batch = UmLogParser.parse(raw, now, now * 1000)
        return UserActivityAnalyzer.analyze(user, batch, sessions, now, now, zone)
    }

    private fun sess(start: String, end: String?, uptime: Long?, id: String = "") =
        UserSessionRaw(id, start, end, null, uptime, 10, 20, false)

    private fun epoch(y: Int, mo: Int, d: Int, h: Int) = LocalDateTime.of(y, mo, d, h, 0).toEpochSecond(ZoneOffset.UTC)

    @Test fun strict_matching_no_substring() {
        val rows = listOf(
            row("2026-11-24 10:00:00", "ali", "auth ok", "ok"),
            row("2026-11-24 10:01:00", "ali2", "auth ok", "ok"),
            row("2026-11-24 10:02:00", "khalid.ali", "auth ok", "ok"),
            row("2026-11-24 10:03:00", "ali@x", "auth ok", "ok"),
            row("2026-11-24 10:04:00", "ALI", "auth fail", "bad password"),
            row("2026-11-24 10:05:00", null, "info", "something about ali here")
        )
        val a = analyze(rows, "Ali")
        assertEquals(2, a.totalEvents)
        assertEquals(1, a.authSuccess)
        assertEquals(1, a.authFailure)
    }

    @Test fun nameless_entry_linked_only_by_session_id() {
        val rows = listOf(
            row("2026-11-24 10:00:00", null, "acct ok", "Accounting stop", sid = "S1"),
            row("2026-11-24 10:01:00", null, "acct ok", "Accounting stop", sid = "OTHER")
        )
        val a = analyze(rows, "ali", listOf(sess("2026-11-24 09:00:00", "2026-11-24 10:00:00", 3600, id = "S1")))
        assertEquals(1, a.totalEvents)
    }

    @Test fun groups_reconcile_with_total() {
        val rows = listOf(
            row("2026-11-24 10:00:00", "u", "auth ok", "login ok"),
            row("2026-11-24 10:01:00", "u", "acct ok", "Accounting start"),
            row("2026-11-24 10:02:00", "u", "info", "user disconnected, lost carrier"),
            row("2026-11-24 10:03:00", "u", "error", "critical error"),
            row("2026-11-24 10:04:00", "u", "info", "hello world")
        )
        val a = analyze(rows, "u")
        assertEquals(a.totalEvents, a.byGroup.values.sum() + a.otherEvents)
        assertEquals(1, a.byGroup[UserEventGroup.LOGIN_AUTH])
        assertEquals(1, a.disconnects)
        assertTrue((a.byGroup[UserEventGroup.ERRORS] ?: 0) >= 1)
    }

    @Test fun session_metrics_and_active_days() {
        val s = listOf(
            sess("2026-11-22 23:00:00", "2026-11-23 01:00:00", 7200, id = "a"),
            sess("2026-11-24 08:00:00", "2026-11-24 09:00:00", 3600, id = "b"),
            sess("2026-11-24 08:00:00", "2026-11-24 09:00:00", 3600, id = "b")
        )
        val a = analyze(emptyList(), "u", s)
        assertEquals(2, a.sessionCount)
        assertEquals(10_800L, a.totalConnectionSeconds)
        assertFalse(a.connectionTimeIncomplete)
        assertEquals(3, a.activeDays)
        assertEquals(epoch(2026, 11, 22, 23), a.firstUseEpoch)
        assertEquals(epoch(2026, 11, 24, 8), a.lastLoginEpoch)
    }

    @Test fun missing_data_is_null_not_zero() {
        val a = analyze(emptyList(), "u", listOf(sess("2026-11-24 08:00:00", null, null, id = "x")))
        assertNull(a.totalConnectionSeconds)
        assertTrue(a.connectionTimeIncomplete)
        val b = analyze(emptyList(), "u")
        assertNull(b.totalConnectionSeconds); assertNull(b.lastLoginEpoch); assertNull(b.firstUseEpoch)
    }

    @Test fun unreadable_clock_gives_no_times() {
        val raw = UmLogRaw(listOf(row("2026-11-24 10:00:00", "u", "auth ok", "ok")), null, "/log", false)
        val batch = UmLogParser.parse(raw, now, now * 1000)
        val a = UserActivityAnalyzer.analyze("u", batch, emptyList(), null, now, zone)
        assertEquals(1, a.totalEvents)
        assertNull(a.activeDays)
        assertFalse(a.timesResolved)
        assertEquals(1, a.eventsWithoutTime)
    }

    @Test fun matches_logs_module_exact_username_filter() {
        val rows = (0 until 40).map { i ->
            row("2026-11-24 10:%02d:00".format(i % 60), if (i % 4 == 0) "ali" else "ali$i", if (i % 3 == 0) "auth ok" else "auth fail", "m$i")
        }
        val raw = UmLogRaw(rows, now, "/log", false)
        val batch = UmLogParser.parse(raw, now, now * 1000)
        val expected = batch.entries.count { UserLogMatcher.normalize(it.username) == "ali" }
        assertEquals(expected, UserActivityAnalyzer.analyze("ali", batch, emptyList(), now, now, zone).totalEvents)
    }

    @Test fun large_volume_is_limited_and_fast() {
        val rows = (0 until 6000).map { i -> row("2026-11-24 10:00:%02d".format(i % 60), if (i % 2 == 0) "u" else "v", "auth ok", "m$i") }
        val raw = UmLogRaw(rows, now, "/log", false)
        val t0 = System.nanoTime()
        val batch = UmLogParser.parse(raw, now, now * 1000)
        val a = UserActivityAnalyzer.analyze("u", batch, emptyList(), now, now, zone)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue(batch.truncated)
        assertEquals(6000, batch.totalRead)
        assertEquals(1000, a.totalEvents) // نصف الـ 2000 الأحدث
        assertTrue(ms < 3000)
    }
}
