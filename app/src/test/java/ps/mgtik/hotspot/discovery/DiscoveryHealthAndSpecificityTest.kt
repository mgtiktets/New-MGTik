package ps.mgtik.hotspot.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.core.*
import ps.mgtik.hotspot.discovery.id.*

class DiscoveryHealthAndSpecificityTest {
    @Test fun `source failures are isolated and cache is degraded not healthy`() {
        val first = SourceHealthTracker.record(null, SourceKind.ARP, true, false, 4, 12, null, 100)
        val bridge = SourceHealthTracker.record(null, SourceKind.BRIDGE_HOST, false, false, null, 40, "timeout", 100)
        assertEquals(SourceHealthState.HEALTHY, first.state)
        assertEquals(SourceHealthState.UNAVAILABLE, bridge.state)
        val cached = SourceHealthTracker.record(first, SourceKind.ARP, true, true, 4, 2, null, 200)
        assertEquals(SourceHealthState.DEGRADED, cached.state)
        assertEquals(100L, cached.lastLiveSuccessAtMillis)
        assertEquals(1, cached.consecutiveFailures)
    }

    @Test fun `protocol skipped attempts do not alter protocol health`() {
        val success = ProbeResult("SNMPv3", EvSource.SNMP, Outcome.SUCCESS, durationMs = 25)
        val healthy = ProtocolHealthTracker.record(null, success, 100)
        val skipped = ProtocolHealthTracker.record(healthy, ProbeResult("SNMPv3", EvSource.SNMP, Outcome.SKIPPED), 200)
        assertEquals(ProtocolHealthState.HEALTHY, skipped.state)
        assertEquals(1L, skipped.attempts)
        val failed = ProtocolHealthTracker.record(skipped, ProbeResult("SNMPv3", EvSource.SNMP, Outcome.AUTH_REJECTED), 300)
        assertEquals(ProtocolHealthState.DEGRADED, failed.state)
        assertEquals(1, failed.consecutiveFailures)
    }

    @Test fun `camera and laptop categories require device-specific evidence`() {
        fun classify(vararg facts: Fact) = Classifier().classify(facts.toList())
        val onvif = classify(Fact(Field.SERVICES, "_onvif._tcp.local", FactStatus.DIRECT, EvSource.MDNS))
        assertEquals(DeviceKind.CAMERA, onvif.top?.kind)

        val hostnameOnly = classify(Fact(Field.HOSTNAME, "laptop-office", FactStatus.DIRECT, EvSource.DHCP))
        assertTrue(hostnameOnly.candidates.none { it.kind == DeviceKind.LAPTOP })

        val corroborated = classify(
            Fact(Field.HOSTNAME, "laptop-office", FactStatus.DIRECT, EvSource.DHCP),
            Fact(Field.SERVICES, "_workstation._tcp,_smb._tcp", FactStatus.DIRECT, EvSource.MDNS)
        )
        assertEquals(DeviceKind.LAPTOP, corroborated.top?.kind)
    }
}
