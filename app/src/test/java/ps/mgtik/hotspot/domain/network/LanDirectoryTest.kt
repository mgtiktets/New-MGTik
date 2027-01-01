package ps.mgtik.hotspot.domain.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class LanDirectoryTest {
    private fun device(mac: String, ip: String? = "10.0.0.2", lease: LeaseInfo? = LeaseInfo("*1", true, false), infra: Boolean = false) =
        LanDevice(mac, ip, "pc", null, true, false, lease, infra)

    @Test fun savedDevicesMissingFromRouterAreKeptOnce() {
        val list = LanDirectory.merge(
            listOf(device("AA:00:00:00:00:01")),
            listOf(SavedDevice("AA:00:00:00:00:01", null, null, 1, 2), SavedDevice("AA:00:00:00:00:02", "10.0.0.3", "tv", 1, 2)),
            mapOf("AA:00:00:00:00:02" to "Lobby TV")
        )
        assertEquals(2, list.size)
        val saved = list.single { !it.onRouter }
        assertEquals("Lobby TV", saved.title)
        assertFalse(saved.device.online)
        assertEquals(listOf(saved), LanDirectory.filter(list, "lobby", LanFilter.OFFLINE))
    }

    @Test fun blockingIsRefusedWhenUnsafe() {
        val d = device("AA:00:00:00:00:01")
        assertEquals(LeaseRefusal.MANAGEMENT_UNKNOWN, LanDirectory.check(d, LeaseOp.BLOCK, emptySet(), emptySet()))
        assertEquals(LeaseRefusal.MANAGEMENT_DEVICE, LanDirectory.check(d, LeaseOp.BLOCK, setOf("10.0.0.2"), emptySet()))
        assertEquals(LeaseRefusal.INFRASTRUCTURE, LanDirectory.check(device(d.mac, infra = true), LeaseOp.BLOCK, setOf("10.0.0.9"), emptySet()))
        assertEquals(LeaseRefusal.NO_LEASE, LanDirectory.check(device(d.mac, lease = null), LeaseOp.BLOCK, setOf("10.0.0.9"), emptySet()))
        assertNull(LanDirectory.check(d, LeaseOp.BLOCK, setOf("10.0.0.9"), emptySet()))
    }
}
