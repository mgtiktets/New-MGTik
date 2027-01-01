package ps.mgtik.hotspot.domain.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LogFilterAndAnalyticsTest {
    @Test fun username_filter_is_exact_not_substring() {
        val e = ev("1", 10, user = "ali")
        assertTrue(LogFilter(username = "ALI").matches(e, null))
        assertFalse(LogFilter(username = "al").matches(e, null))
    }

    @Test fun period_filter_requires_a_time_and_a_reference() {
        val f = LogFilter(periodSeconds = 3600)
        assertTrue(f.matches(ev("1", 9_000), 10_000))
        assertFalse(f.matches(ev("2", 1_000), 10_000))
        assertFalse(f.matches(ev("3", null), 10_000))
        assertFalse(f.matches(ev("4", 9_000), null))
    }

    @Test fun presets_select_the_intended_events() {
        val fw = ev("1", 1, topics = "firewall,info"); val err = ev("2", 1, level = EventLevel.ERROR, topics = "system,error")
        assertTrue(LogPreset.FIREWALL.filter().matches(fw, null)); assertFalse(LogPreset.FIREWALL.filter().matches(err, null))
        assertTrue(LogPreset.CRITICAL_ERRORS.filter().matches(err, null)); assertFalse(LogPreset.CRITICAL_ERRORS.filter().matches(fw, null))
        val cfg = ev("3", 1, topics = "system,info", msg = "simple rule added by winbox")
        assertTrue(LogPreset.CONFIG_CHANGES.filter().matches(cfg, null))
        val fail = ev("4", 1, source = EventSource.USER_MANAGER, kind = "AUTH_FAILURE")
        assertTrue(LogPreset.UM_AUTH_FAIL.filter().matches(fail, null)); assertFalse(LogPreset.UM_AUTH_OK.filter().matches(fail, null))
    }

    @Test fun active_count_and_text_search_cover_message_topics_user_and_ip() {
        assertEquals(0, LogFilter().activeCount)
        assertEquals(2, LogFilter(text = "x", source = EventSource.SYSTEM).activeCount)
        assertTrue(LogFilter(text = "10.0.0.9").matches(ev("1", 1, ip = "10.0.0.9"), null))
        assertTrue(LogFilter(text = "hotspot").matches(ev("2", 1, topics = "hotspot,info"), null))
    }

    @Test fun normalize_message_masks_ips_macs_and_numbers() {
        assertEquals("user # (<ip>) mac <mac> failed", LogAnalytics.normalizeMessage("User 42 (10.0.0.5) MAC AA:BB:CC:DD:EE:FF failed"))
    }

    @Test fun repeated_groups_similar_messages_with_first_and_last_seen() {
        val evs = listOf(
            ev("1", 100, msg = "login failed 10.0.0.1", seq = 1), ev("2", 200, msg = "login failed 10.0.0.2", seq = 2),
            ev("3", 300, msg = "login failed 10.0.0.3", seq = 3), ev("4", 50, msg = "other", seq = 0)
        )
        val g = LogAnalytics.repeated(evs, minCount = 3).single()
        assertEquals(3, g.count); assertEquals(100L, g.firstSeen); assertEquals(300L, g.lastSeen)
    }

    @Test fun auth_failure_spike_detected_against_quiet_baseline() {
        val um = EventSource.USER_MANAGER
        val evs = listOf(ev("0", 0, um, "AUTH_SUCCESS")) + (0 until 6).map { ev("f$it", 3_050L + it * 10, um, "AUTH_FAILURE", EventLevel.WARNING) }
        val s = LogAnalytics.authFailureSpike(evs)
        assertNotNull(s); assertEquals(6, s!!.current)
    }

    @Test fun no_spike_when_failures_are_steady_or_data_is_too_short() {
        val um = EventSource.USER_MANAGER
        val steady = (0 until 40).map { ev("f$it", it * 100L, um, "AUTH_FAILURE", EventLevel.WARNING) }
        assertNull(LogAnalytics.authFailureSpike(steady))
        assertNull(LogAnalytics.authFailureSpike(listOf(ev("1", 10, um, "AUTH_FAILURE"))))
    }

    @Test fun overview_counts_by_source_level_and_kind() {
        val um = EventSource.USER_MANAGER
        val o = LogAnalytics.overview(listOf(
            ev("1", 0, level = EventLevel.ERROR), ev("2", 3_600, level = EventLevel.WARNING),
            ev("3", 1_800, um, "AUTH_SUCCESS"), ev("4", 1_900, um, "AUTH_FAILURE"), ev("5", 2_000, um, "SESSION_START")
        ))
        assertEquals(5, o.total); assertEquals(2, o.system); assertEquals(3, o.userManager)
        assertEquals(1, o.errors); assertEquals(1, o.warnings); assertEquals(1, o.authOk); assertEquals(1, o.authFail); assertEquals(1, o.sessionEvents)
        assertEquals(3_600L, o.lastEpoch); assertEquals(5.0, o.perHour!!, 0.001)
    }

    @Test fun compare_periods_counts_two_adjacent_windows() {
        val c = LogAnalytics.comparePeriods(listOf(ev("1", 95), ev("2", 90), ev("3", 40), ev("4", 30)), nowEpoch = 100, periodSeconds = 50)
        assertEquals(PeriodComparison(2, 2), c); assertEquals(0, c.delta)
    }

    @Test fun time_is_flagged_unavailable_only_when_a_source_has_events_but_none_with_time() {
        val sysNoTime = ev("1", null)
        assertTrue(LogAnalytics.timeUnavailable(listOf(sysNoTime), EventSource.SYSTEM))
        assertFalse(LogAnalytics.timeUnavailable(listOf(ev("2", 50)), EventSource.SYSTEM))
        assertFalse(LogAnalytics.timeUnavailable(emptyList(), EventSource.SYSTEM))
        assertFalse(LogAnalytics.timeUnavailable(listOf(sysNoTime), EventSource.USER_MANAGER))
    }
}
