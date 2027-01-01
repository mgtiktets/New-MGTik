package ps.mgtik.hotspot.domain.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ps.mgtik.hotspot.domain.cleanup.RouterLogRow
import ps.mgtik.hotspot.domain.cleanup.RouterLogTime
import ps.mgtik.hotspot.domain.usecase.RouterTimeAxis

class SystemLogMapperTest {
    private val now = RouterLogTime.resolve("2026-12-05 12:00:00", null)!!
    private val axis = RouterTimeAxis.of(now, now)

    @Test fun hotspot_line_extracts_user_and_ip_by_explicit_pattern() {
        val e = SystemLogMapper.map(listOf(RouterLogRow("*1", "2026-12-05 11:00:00", "hotspot,account,warning", "user1 (10.5.50.2): login failed: invalid password")), now, axis).single()
        assertEquals("user1", e.username); assertEquals("10.5.50.2", e.ip)
        assertEquals(EventLevel.WARNING, e.level); assertEquals("hotspot", e.service)
        assertEquals(now - 3600, e.epochSeconds)
        assertEquals("user1 (10.5.50.2): login failed: invalid password", e.message)
    }

    @Test fun non_hotspot_line_gets_ip_but_never_a_guessed_username() {
        val e = SystemLogMapper.map(listOf(RouterLogRow("*2", "2026-12-05 11:00:00", "system,info", "dhcp lease 192.168.1.20 assigned")), now, axis).single()
        assertNull(e.username); assertEquals("192.168.1.20", e.ip); assertEquals(EventLevel.INFO, e.level)
    }

    @Test fun unresolvable_time_keeps_raw_text_and_null_epoch() {
        val e = SystemLogMapper.map(listOf(RouterLogRow("*3", "weird", "system,info", "x")), now, axis).single()
        assertNull(e.epochSeconds); assertEquals("weird", e.timeRaw)
    }

    @Test fun without_axis_epoch_is_null_not_guessed() {
        assertNull(SystemLogMapper.map(listOf(RouterLogRow("*4", "2026-12-05 11:00:00", "system,info", "x")), now, null).single().epochSeconds)
    }

    @Test fun newest_first_orders_by_time_then_sequence_and_puts_timeless_last() {
        val a = ev("a", 100, seq = 0); val b = ev("b", 200, seq = 1); val c = ev("c", 200, seq = 2); val d = ev("d", null, seq = 3)
        assertEquals(listOf("c", "b", "a", "d"), LogOrdering.newestFirst(listOf(a, b, c, d)).map { it.id })
    }
}
