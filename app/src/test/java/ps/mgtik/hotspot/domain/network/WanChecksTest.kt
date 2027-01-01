package ps.mgtik.hotspot.domain.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WanChecksTest {
    @Test fun dnsQueryAndResponse() {
        val q = DnsPacket.query(0x1234, "a.bc")
        assertEquals(12 + 6 + 4, q.size)
        val reply = q.copyOf().also { it[2] = 0x81.toByte(); it[3] = 0x83.toByte() }
        assertEquals(3, DnsPacket.responseCode(0x1234, reply, reply.size))
        assertNull(DnsPacket.responseCode(0x1111, reply, reply.size))
        assertNull(DnsPacket.responseCode(0x1234, q, q.size))
    }

    @Test fun speedIsAttributedOnlyWhenOneWanCarriedIt() {
        val before = mapOf("w1" to 0L, "w2" to 0L)
        assertEquals("w1", SpeedMath.carrier(before, mapOf("w1" to 900L, "w2" to 10L), 1000))
        assertNull(SpeedMath.carrier(before, mapOf("w1" to 500L, "w2" to 500L), 1000))
        assertEquals(8.0, SpeedMath.mbps(1_000_000, 1000), 0.001)
    }
}
