package ps.mgtik.hotspot.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

/** خطة ضبط ساعة الراوتر: صيغة التاريخ بلغة الراوتر (v6/v7) وحساب لحظة الإرسال بتعويض زمن الذهاب. */
class ClockSyncPlanTest {
    private fun utc(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int) = LocalDateTime.of(y, mo, d, h, mi, s).toEpochSecond(ZoneOffset.UTC)

    @Test fun styleIsDetectedFromRouterOwnOutput() {
        assertEquals(RouterDateStyle.ISO, ClockSyncPlan.detectStyle("2026-12-05"))
        assertEquals(RouterDateStyle.ROS_MONTH_NAME, ClockSyncPlan.detectStyle("dec/05/2026"))
        assertEquals(RouterDateStyle.ROS_MONTH_NAME, ClockSyncPlan.detectStyle(null))
    }

    @Test fun formatsInBothDialects() {
        val w = utc(2026, 1, 2, 9, 5, 7)
        assertEquals("jan/02/2026", ClockSyncPlan.formatDate(w, RouterDateStyle.ROS_MONTH_NAME))
        assertEquals("2026-01-02", ClockSyncPlan.formatDate(w, RouterDateStyle.ISO))
        assertEquals("09:05:07", ClockSyncPlan.formatTime(w))
    }

    @Test fun waitIsAlwaysWithinOneSecond_andLandsOnSecondBoundary() {
        for (now in listOf(1_000_000_000_000L, 1_000_000_000_001L, 1_000_000_000_999L, 1_000_000_000_500L)) {
            for (oneWay in listOf(0L, 40L, 250L, 1_500L)) {
                val wait = ClockSyncPlan.waitBeforeSendMs(now, oneWay)
                assertTrue("now=$now oneWay=$oneWay wait=$wait", wait in 1..1000)
                // لحظة وصول الأمر = الإرسال + oneWay تساوي حدّ ثانية الهدف تماماً
                assertEquals(ClockSyncPlan.targetEpochSecond(now, oneWay) * 1000, now + wait + oneWay)
            }
        }
    }

    @Test fun wallAddsRouterZoneOffset() {
        val t = utc(2026, 12, 5, 10, 0, 0)
        assertEquals(utc(2026, 12, 5, 12, 0, 0), ClockSyncPlan.wallFor(t, 7200))
        assertEquals(utc(2026, 12, 5, 4, 30, 0), ClockSyncPlan.wallFor(t, -5 * 3600 - 1800))
    }

    @Test fun midnightRollsDateAndTimeTogether() {
        val wall = ClockSyncPlan.wallFor(utc(2026, 12, 31, 22, 59, 59) + 1, 7200)
        assertEquals("jan/01/2027", ClockSyncPlan.formatDate(wall, RouterDateStyle.ROS_MONTH_NAME))
        assertEquals("01:00:00", ClockSyncPlan.formatTime(wall))
    }
}
