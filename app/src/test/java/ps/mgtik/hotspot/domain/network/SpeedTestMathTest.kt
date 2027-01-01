package ps.mgtik.hotspot.domain.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedTestMathTest {
    @Test fun parsesRouterPingTimes() {
        assertEquals(32.0, SpeedTestMath.pingMillis("32ms")!!, 0.001)
        assertEquals(4.512, SpeedTestMath.pingMillis("4ms512us")!!, 0.001)
        assertEquals(1020.0, SpeedTestMath.pingMillis("1s20ms")!!, 0.001)
        assertNull(SpeedTestMath.pingMillis(null))
    }

    @Test fun summarizesLossAndAverage() {
        val r = SpeedTestMath.summarize("x", listOf(10.0, null, 20.0))
        assertEquals(15.0, r.avgMs!!, 0.001)
        assertEquals(33, r.lossPercent)
    }

    @Test fun detectsBalancingFromEnabledMangleRules() {
        val pcc = mapOf("per-connection-classifier" to "src-address:2/0")
        assertEquals(Balancing(BalanceKind.PCC, bySourceOnly = true), SpeedTestMath.balancing(listOf(pcc)))
        assertEquals(BalanceKind.NTH, SpeedTestMath.balancing(listOf(mapOf("nth" to "2,1"))).kind)
        assertEquals(BalanceKind.NONE, SpeedTestMath.balancing(listOf(pcc + ("disabled" to "true"))).kind)
    }

    @Test fun usesParallelStreamsOnlyWhenBalanced() {
        assertEquals(1, SpeedTestMath.streams(BalanceKind.NONE, 3))
        assertEquals(8, SpeedTestMath.streams(BalanceKind.PCC, 2))
        assertEquals(12, SpeedTestMath.streams(BalanceKind.NTH, 5))
    }

    @Test fun untestedIsUnknownNotDown() {
        assertNull(SpeedTestMath.summarize("x", emptyList()).lossPercent)
    }

    @Test fun privateAndCgnatAddressesAreNotPublic() {
        listOf("10.0.0.2", "172.20.1.1", "192.168.1.1", "100.64.0.1", "bad").forEach { assertFalse(it, SpeedTestMath.isPublicIpv4(it)) }
        assertTrue(SpeedTestMath.isPublicIpv4("8.8.8.8"))
    }
}
