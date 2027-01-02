package ps.mgtik.hotspot.domain.network

import org.junit.Assert.assertEquals
import org.junit.Test

class LanAnalyzerTest {
    @Test fun unavailableRouterTablesRemainVisibleInSnapshot() {
        val unavailable = setOf("/ip/arp", "/interface/bridge/host")
        val snapshot = LanAnalyzer.analyze(LanRaw(unavailableSources = unavailable))

        assertEquals(unavailable, snapshot.unavailableSources)
        assertEquals(emptyList<LanDevice>(), snapshot.devices)
    }

    @Test fun unsupportedOrDeniedTablesDoNotInventDevicePresence() {
        val snapshot = LanAnalyzer.analyze(
            LanRaw(
                leases = listOf(
                    mapOf("mac-address" to "AA:BB:CC:DD:EE:01", "status" to "bound", "address" to "192.0.2.10")
                ),
                unavailableSources = setOf("/ip/arp")
            )
        )

        assertEquals(1, snapshot.devices.size)
        assertEquals(false, snapshot.devices.single().online)
        assertEquals(setOf("/ip/arp"), snapshot.unavailableSources)
    }
}
