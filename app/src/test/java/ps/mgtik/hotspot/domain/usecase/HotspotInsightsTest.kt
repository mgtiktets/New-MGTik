package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.*
import org.junit.Test

class HotspotInsightsTest {
    private fun u(n: String, p: String = "a", mac: String = "", addr: String = "", lim: Boolean = false) = InsightUser(n, p, mac, addr, lim)
    private val profs = listOf(InsightProfile("a", listOf("1M")), InsightProfile("b", listOf("2M")))

    @Test fun unknownProfile() {
        val r = HotspotInsights.compute(listOf(u("x", "zzz"), u("y")), profs)
        assertEquals(listOf("x"), r.first { it.type == InsightType.UNKNOWN_PROFILE }.subjects)
    }
    @Test fun noUnknownWhenProfilesEmpty() {
        assertTrue(HotspotInsights.compute(listOf(u("x", "zzz")), emptyList()).none { it.type == InsightType.UNKNOWN_PROFILE })
    }
    @Test fun emptyProfile() {
        val r = HotspotInsights.compute(listOf(u("x")), profs)
        assertEquals(listOf("b"), r.first { it.type == InsightType.EMPTY_PROFILE }.subjects)
    }
    @Test fun sharedMacIgnoresUnbound() {
        val r = HotspotInsights.compute(listOf(u("x", mac = "AA:BB"), u("y", mac = "aa:bb"), u("z", mac = "00:00:00:00:00:00"), u("w", mac = "00:00:00:00:00:00")), profs)
        assertEquals(listOf("x", "y"), r.single { it.type == InsightType.SHARED_MAC }.subjects)
    }
    @Test fun sharedAddress() {
        val r = HotspotInsights.compute(listOf(u("x", addr = "1.1.1.1"), u("y", addr = "1.1.1.1"), u("z", addr = "0.0.0.0")), profs)
        assertEquals(1, r.count { it.type == InsightType.SHARED_ADDRESS })
    }
    @Test fun limitReached() {
        assertEquals(listOf("y"), HotspotInsights.compute(listOf(u("x"), u("y", lim = true)), profs).first { it.type == InsightType.LIMIT_REACHED }.subjects)
    }
    @Test fun duplicateProfiles() {
        val p = listOf(InsightProfile("a", listOf("1M")), InsightProfile("c", listOf("1M")))
        assertEquals(listOf("a", "c"), HotspotInsights.compute(null, p).single().subjects)
    }
    @Test fun nullListsGiveNothing() { assertTrue(HotspotInsights.compute(null, null).isEmpty()) }
}
