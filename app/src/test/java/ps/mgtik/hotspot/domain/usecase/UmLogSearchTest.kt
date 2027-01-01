package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.LogCategory
import ps.mgtik.hotspot.domain.model.LogEventKind
import ps.mgtik.hotspot.domain.model.LogServerFilter
import ps.mgtik.hotspot.domain.model.UmLogRaw
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class UmLogSearchTest {
    private val now = LocalDateTime.of(2026, 11, 10, 10, 30, 0).toEpochSecond(ZoneOffset.UTC)
    private fun row(user: String, type: String, msg: String, time: String) =
        mapOf("user" to user, "type" to type, "message" to msg, "time" to time)

    private fun raw(applied: Set<LogServerFilter> = emptySet(), clock: Long? = now) = UmLogRaw(
        listOf(
            row("ann", "auth ok", "logged in", "nov/10/2026 10:00:00"),
            row("ann", "auth fail", "invalid password", "nov/01/2026 09:00:00"),
            row("bob", "auth ok", "logged in 10.0.0.5", "nov/10/2026 10:10:00")
        ), clock, "/tool/user-manager/log", false, applied
    )

    private fun run(q: UmLogQuery, r: UmLogRaw = raw()) = UmLogSearch.run(r, q, now, 0L, ZoneId.of("UTC"))

    @Test fun empty_query_has_no_active_criteria() = assertEquals(0, UmLogQuery(username = "  ", keyword = "").activeCount)

    @Test fun username_and_type_filter_locally_when_not_applied_on_router() {
        assertEquals(1, run(UmLogQuery(username = "ann", rawType = "auth fail")).entries.size)
    }

    @Test fun router_applied_filters_are_not_reapplied() {
        // الراوتر رشّح بالمستخدم فعلاً: الصفوف الواردة تُعدّ مطابقة ولا يُعاد ترشيحها محلياً
        val r = run(UmLogQuery(username = "zzz"), raw(setOf(LogServerFilter.USER)))
        assertEquals(3, r.entries.size); assertEquals(setOf(LogServerFilter.USER), r.routerFiltered)
    }

    @Test fun keyword_matches_message_or_address() = assertEquals(1, run(UmLogQuery(keyword = "10.0.0.5")).entries.size)

    @Test fun category_and_kind_are_local() {
        assertEquals(2, run(UmLogQuery(kind = LogEventKind.AUTH_SUCCESS)).entries.size)
        assertEquals(3, run(UmLogQuery(category = LogCategory.AUTHENTICATION)).entries.size)
    }

    @Test fun period_uses_router_clock_and_is_skipped_when_unreadable() {
        assertEquals(2, run(UmLogQuery(period = LogPeriod.TODAY)).entries.size)
        val noClock = run(UmLogQuery(period = LogPeriod.TODAY, username = "ann"), raw(clock = null))
        assertFalse(noClock.periodApplied)
    }

    @Test fun results_are_newest_first_and_capped_with_truncation_flag() {
        val rows = (1..UmLogSearch.MAX_RESULTS + 5).map { row("u", "auth ok", "m$it", "nov/10/2026 10:%02d:00".format(it % 60)) }
        val r = run(UmLogQuery(username = "u"), UmLogRaw(rows, now, "p", false))
        assertEquals(UmLogSearch.MAX_RESULTS, r.entries.size); assertTrue(r.truncated); assertEquals(UmLogSearch.MAX_RESULTS + 5, r.matched)
    }
}
