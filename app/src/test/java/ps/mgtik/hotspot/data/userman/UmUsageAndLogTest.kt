package ps.mgtik.hotspot.data.userman

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.LogEventKind
import ps.mgtik.hotspot.domain.model.UmLogRaw
import ps.mgtik.hotspot.domain.model.UserUsageSnapshot
import ps.mgtik.hotspot.domain.model.UserUsageState
import ps.mgtik.hotspot.domain.model.UserUsageStatsCalculator
import ps.mgtik.hotspot.domain.usecase.RouterTimeAxis
import ps.mgtik.hotspot.domain.usecase.UmLogClassifier
import ps.mgtik.hotspot.domain.usecase.UmLogParser
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class UmUsageAndLogTest {
    private fun user(n: String, disabled: Boolean = false) = UmUser(n, n, disabled, null, null, null)
    private fun session(u: String, start: String?, live: Boolean = false, ended: String? = null, up: Long = 0, down: Long = 0, uptime: Long? = 60) =
        UmSession("$u-$start", u, live, if (live) "start" else "stop", "", "", start, uptime, up, down, endedRaw = ended)
    private val pkg = UmPackage("p", 0, 0, 1, 3600L, null, null)
    private val now = LocalDateTime.of(2026, 11, 24, 12, 0, 0).toEpochSecond(ZoneOffset.UTC)

    private fun state(u: UmUser, p: UmPeriodInfo?, s: List<UmSession>) =
        UmUserStatus.stateOf(u, p, mapOf("p" to pkg), s, now)

    @Test fun unused_without_sessions() =
        assertEquals(UserUsageState.UNUSED, state(user("a"), UmPeriodInfo(UmPeriod.RUNNING, "p"), emptyList()))

    @Test fun waiting_is_unused_even_with_old_sessions() =
        assertEquals(UserUsageState.UNUSED, state(user("a"), UmPeriodInfo(UmPeriod.WAITING, "p"), listOf(session("a", "nov/01/2026 10:00:00"))))

    @Test fun active_when_started_and_within_limits() =
        assertEquals(UserUsageState.ACTIVE, state(user("a"), UmPeriodInfo(UmPeriod.RUNNING, "p"), listOf(session("a", "nov/23/2026 10:00:00", uptime = 100))))

    @Test fun expired_when_uptime_limit_exhausted() =
        assertEquals(UserUsageState.EXPIRED, state(user("a"), UmPeriodInfo(UmPeriod.RUNNING, "p"), listOf(session("a", "nov/23/2026 10:00:00", uptime = 3600))))

    @Test fun expired_when_period_ended_or_no_package_after_use() {
        val s = listOf(session("a", "nov/23/2026 10:00:00"))
        assertEquals(UserUsageState.EXPIRED, state(user("a"), UmPeriodInfo(UmPeriod.ENDED, "p"), s))
        assertEquals(UserUsageState.EXPIRED, state(user("a"), UmPeriodInfo(UmPeriod.NONE), s))
    }

    @Test fun expired_when_end_time_passed() =
        assertEquals(UserUsageState.EXPIRED, state(user("a"), UmPeriodInfo(UmPeriod.RUNNING, "p", "nov/24/2026 11:00:00"), listOf(session("a", "nov/23/2026 10:00:00"))))

    @Test fun disabled_is_separate() =
        assertEquals(UserUsageState.DISABLED, state(user("a", true), UmPeriodInfo(UmPeriod.RUNNING, "p"), listOf(session("a", "nov/23/2026 10:00:00"))))

    @Test fun stats_dedupe_and_unclassified() {
        val snap = UserUsageSnapshot(mapOf("a" to UserUsageState.ACTIVE, "b" to UserUsageState.EXPIRED, "c" to UserUsageState.UNUSED), setOf("a", "zz"), 0)
        val st = UserUsageStatsCalculator.compute(listOf("A", "a", "b", "c", "gone"), snap)
        assertEquals(4, st.total); assertEquals(1, st.active); assertEquals(1, st.expired); assertEquals(1, st.unused); assertEquals(1, st.unclassified)
        assertEquals(1, st.activeToday); assertEquals(25, st.percentOf(1))
    }

    @Test fun active_today_unique_in_app_zone_and_null_without_clock() {
        // الراوتر UTC+2 والتطبيق UTC+2: الساعة المحلية 12:00 على محور الراوتر، والجهاز 10:00 UTC
        val nowEpoch = LocalDateTime.of(2026, 11, 24, 10, 0, 0).toEpochSecond(ZoneOffset.UTC)
        val axis = RouterTimeAxis.of(nowEpoch + 7200, nowEpoch)
        val zone = ZoneId.of("Asia/Jerusalem")
        val sessions = listOf(
            session("a", "nov/24/2026 08:00:00", ended = "nov/24/2026 08:30:00"),
            session("A", "nov/24/2026 09:00:00", ended = "nov/24/2026 09:10:00"),   // نفسه: مرة واحدة
            session("b", "nov/23/2026 22:00:00", ended = "nov/23/2026 23:00:00"),   // أمس
            session("c", "nov/23/2026 23:00:00", ended = "nov/24/2026 00:30:00"),   // يعبر منتصف الليل
            session("d", "nov/20/2026 01:00:00", live = true)                         // حيّة الآن
        )
        assertEquals(setOf("a", "c", "d"), UmUserStatus.activeTodayUsers(sessions, axis, nowEpoch, zone))
        assertNull(UmUserStatus.activeTodayUsers(sessions, null, nowEpoch, zone))
    }

    @Test fun classifier_rules() {
        assertEquals(LogEventKind.AUTH_SUCCESS, UmLogClassifier.classify("auth ok", "x"))
        assertEquals(LogEventKind.AUTH_FAILURE, UmLogClassifier.classify("auth fail", "invalid password"))
        assertEquals(LogEventKind.AUTH_REJECTED, UmLogClassifier.classify(null, "Access-Reject sent"))
        assertEquals(LogEventKind.SESSION_START, UmLogClassifier.classify("acct ok", "Accounting-Start"))
        assertEquals(LogEventKind.SESSION_END, UmLogClassifier.classify(null, "session closed"))
        assertEquals(LogEventKind.TIME_EXHAUSTED, UmLogClassifier.classify(null, "uptime limit reached"))
        assertEquals(LogEventKind.DATA_EXHAUSTED, UmLogClassifier.classify(null, "transfer limit exceeded"))
        assertEquals(LogEventKind.PACKAGE_EXPIRED, UmLogClassifier.classify(null, "profile expired"))
        assertEquals(LogEventKind.UM_ERROR, UmLogClassifier.classify(null, "database error"))
        assertEquals(LogEventKind.UNCLASSIFIED, UmLogClassifier.classify(null, "hello"))
    }

    @Test fun parser_times_fields_and_order() {
        val nowEpoch = LocalDateTime.of(2026, 11, 24, 10, 0, 0).toEpochSecond(ZoneOffset.UTC)
        val raw = UmLogRaw(
            rows = listOf(
                mapOf(".id" to "*1", "time" to "10:00:00", "topics" to "user-manager,info", "message" to "user=ali Access-Accept aa:bb:cc:dd:ee:ff"),
                mapOf(".id" to "*2", "time" to "nov/24 11:30:00", "topics" to "user-manager,error", "message" to "database error"),
                mapOf(".id" to "*3", "time" to "bad", "message" to "x")
            ),
            routerNowSeconds = nowEpoch + 7200, source = "/log", systemLog = true
        )
        val b = UmLogParser.parse(raw, nowEpoch, 0L)
        assertTrue(b.timesResolved)
        val byId = b.entries.associateBy { it.id }
        assertEquals("ali", byId["*1"]!!.username)
        assertEquals("aa:bb:cc:dd:ee:ff", byId["*1"]!!.callingStationId)
        assertNull(byId["*1"]!!.userAddress)
        assertEquals(nowEpoch - 7200, byId["*1"]!!.epochSeconds)
        assertNull(byId["*3"]!!.epochSeconds)
        assertEquals("*2", b.entries.first().id)
    }
}
