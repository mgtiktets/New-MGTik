package ps.mgtik.hotspot.domain.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class RouterLogTimeTest {
    private fun t(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0, s: Int = 0) = LocalDateTime.of(y, mo, d, h, mi, s).toEpochSecond(ZoneOffset.UTC)
    private val now = t(2026, 12, 5, 12, 0, 0)

    @Test fun fullDates() {
        assertEquals(t(2026, 12, 1, 10, 30, 15), RouterLogTime.resolve("2026-12-01 10:30:15", now))
        assertEquals(t(2026, 11, 20, 1, 2, 3), RouterLogTime.resolve("nov/20/2026 01:02:03", null))
    }

    @Test fun noYear_usesRouterYear_orPreviousWhenInFuture() {
        assertEquals(t(2026, 12, 1, 10, 0, 0), RouterLogTime.resolve("dec/01 10:00:00", now))
        assertEquals(t(2025, 12, 20, 10, 0, 0), RouterLogTime.resolve("dec/20 10:00:00", now))
    }

    @Test fun timeOnly_todayOrYesterday() {
        assertEquals(t(2026, 12, 5, 8, 0, 0), RouterLogTime.resolve("08:00:00", now))
        assertEquals(t(2026, 12, 4, 18, 0, 0), RouterLogTime.resolve("18:00:00", now))
    }

    @Test fun unknownOrUnresolvable_isNull_neverGuessed() {
        assertNull(RouterLogTime.resolve("garbage", now))
        assertNull(RouterLogTime.resolve("dec/01 10:00:00", null))
        assertNull(RouterLogTime.resolve("", now))
    }

    @Test fun level_isHighestSeverityTopic() {
        assertEquals("ERROR", RouterLogTime.levelOf("system,error,critical".replace("critical", "")))
        assertEquals("CRITICAL", RouterLogTime.levelOf("system,critical,info"))
        assertEquals("INFO", RouterLogTime.levelOf("hotspot,info,debug"))
        assertNull(RouterLogTime.levelOf("system"))
    }
}
