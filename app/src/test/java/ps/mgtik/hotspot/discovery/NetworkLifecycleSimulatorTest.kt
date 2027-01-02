package ps.mgtik.hotspot.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.simulation.LifecycleEventType
import ps.mgtik.hotspot.discovery.simulation.NetworkLifecycleSimulator

class NetworkLifecycleSimulatorTest {
    @Test fun `duplicate and stale evidence are rejected`() {
        val report = NetworkLifecycleSimulator.run()
        assertEquals(1, report.duplicateEvidenceRejected)
        assertEquals(1, report.staleEvidenceRejected)
        assertTrue(report.events.any { it.type == LifecycleEventType.DUPLICATE_IGNORED })
        assertTrue(report.events.any { it.type == LifecycleEventType.STALE_EVIDENCE_IGNORED })
    }

    @Test fun `source outage is not interpreted as device offline`() {
        val report = NetworkLifecycleSimulator.run()
        val sourceDownIndex = report.events.indexOfFirst { it.type == LifecycleEventType.SOURCE_DOWN }
        val sourceRecoveredIndex = report.events.indexOfFirst { it.type == LifecycleEventType.SOURCE_RECOVERED }
        assertTrue(sourceDownIndex >= 0 && sourceRecoveredIndex > sourceDownIndex)
        assertFalse(report.events.subList(sourceDownIndex, sourceRecoveredIndex)
            .any { it.type == LifecycleEventType.DEVICE_OFFLINE })
    }

    @Test fun `ip change retains identity but mac change requires review`() {
        val report = NetworkLifecycleSimulator.run()
        assertTrue(report.events.any { it.type == LifecycleEventType.IP_CHANGED })
        assertTrue(report.events.any { it.type == LifecycleEventType.MAC_CHANGED_REVIEW })
        assertEquals(1, report.identityChangesAwaitingReview)
    }

    @Test fun `offline requires consecutive valid misses and later evidence restores presence`() {
        val report = NetworkLifecycleSimulator.run()
        val offline = report.events.indexOfFirst { it.type == LifecycleEventType.DEVICE_OFFLINE }
        val recovered = report.events.indexOfFirst { it.type == LifecycleEventType.DEVICE_RECOVERED }
        assertTrue(offline >= 0)
        assertTrue(recovered > offline)
        assertTrue(report.devices.first { it.id == "client-1" }.online)
    }
}
