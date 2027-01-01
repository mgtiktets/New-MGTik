package ps.mgtik.hotspot.data.router

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import ps.mgtik.hotspot.core.network.RouterApiException
import ps.mgtik.hotspot.domain.model.RouterClockHealth
import java.time.LocalDateTime
import java.time.ZoneOffset

/** قراءة `/system/clock`: صيغتا RouterOS 6 و7، فرق التوقيت، وحكم الضبط. */
class RouterClockSourceTest {
    private fun row(vararg kv: Pair<String, String>) = JsonObject(kv.associate { it.first to JsonPrimitive(it.second) })
    private fun utc(y: Int, mo: Int, d: Int, h: Int, mi: Int, s: Int) = LocalDateTime.of(y, mo, d, h, mi, s).toEpochSecond(ZoneOffset.UTC)

    @Test fun v7_isoDate_withZone_isOk() {
        // وقت الجدار 12:00 بتوقيت +02:00 = 10:00 UTC؛ الهاتف عند 10:00:30 UTC (فرق 30 ث)
        val phone = utc(2026, 12, 5, 10, 0, 30)
        val r = RouterClockSource.parse(row("date" to "2026-12-05", "time" to "12:00:00", "time-zone-name" to "Asia/Jerusalem", "gmt-offset" to "+02:00"), phone)
        assertEquals(utc(2026, 12, 5, 12, 0, 0), r.wallSeconds)
        assertEquals("Asia/Jerusalem", r.timeZoneName)
        assertEquals(7200, r.gmtOffsetSeconds)
        assertEquals(-30L, r.driftSeconds)
        assertEquals(RouterClockHealth.OK, r.health)
    }

    @Test fun v6_monthNameDate_isParsed() {
        val r = RouterClockSource.parse(row("date" to "dec/05/2026", "time" to "09:15:07", "time-zone-name" to "manual"), utc(2026, 12, 5, 9, 15, 7))
        assertEquals(utc(2026, 12, 5, 9, 15, 7), r.wallSeconds)
        assertNull(r.gmtOffsetSeconds)
        assertNull(r.driftSeconds)
        assertEquals(RouterClockHealth.OK, r.health)
    }

    @Test fun drift_beyondFiveMinutes_isFlagged() {
        val phone = utc(2026, 12, 5, 10, 0, 0)
        val r = RouterClockSource.parse(row("date" to "2026-12-05", "time" to "12:20:00", "gmt-offset" to "+02:00"), phone)
        assertEquals(RouterClockHealth.DRIFT, r.health)
        assertEquals(1200L, r.driftSeconds)
    }

    @Test fun oldYear_isNotSet_evenWithoutOffset() {
        val r = RouterClockSource.parse(row("date" to "jan/02/1970", "time" to "00:00:12"), utc(2026, 12, 5, 10, 0, 0))
        assertEquals(RouterClockHealth.NOT_SET, r.health)
    }

    @Test fun unknownFormat_throws() {
        try {
            RouterClockSource.parse(row("date" to "garbage", "time" to "??"), 0L)
            fail("expected RouterApiException")
        } catch (e: RouterApiException) {
            assertTrue(true)
        }
    }

    @Test fun offsetParsing() {
        assertEquals(7200, RouterClockSource.parseOffsetSeconds("+02:00"))
        assertEquals(-19800, RouterClockSource.parseOffsetSeconds("-05:30"))
        assertEquals(3600, RouterClockSource.parseOffsetSeconds("+0100"))
        assertEquals(0, RouterClockSource.parseOffsetSeconds("+00:00:00"))
        assertNull(RouterClockSource.parseOffsetSeconds(""))
        assertNull(RouterClockSource.parseOffsetSeconds("abc"))
        assertNull(RouterClockSource.parseOffsetSeconds(null))
    }

    @Test fun v6_manualZone_usesPhoneZoneAssumption_andFlagsDrift() {
        // v6 manual بلا gmt-offset: الوقت الجداري 12:20 مقابل هاتف 10:00 UTC بمنطقة +02:00 ← فرق 20 دقيقة معلَن كافتراض
        val phone = utc(2026, 12, 5, 10, 0, 0)
        val r = RouterClockSource.parse(row("date" to "dec/05/2026", "time" to "12:20:00", "time-zone-name" to "manual"), phone, assumedOffsetSeconds = 7200)
        assertEquals(1200L, r.driftSeconds)
        assertEquals(RouterClockHealth.DRIFT, r.health)
        assertTrue(r.offsetAssumed)
    }

    @Test fun realOffset_winsOverAssumption() {
        val phone = utc(2026, 12, 5, 10, 0, 0)
        val r = RouterClockSource.parse(row("date" to "2026-12-05", "time" to "12:00:00", "gmt-offset" to "+02:00"), phone, assumedOffsetSeconds = 0)
        assertEquals(0L, r.driftSeconds)
        assertTrue(!r.offsetAssumed)
    }
}
