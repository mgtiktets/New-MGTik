package ps.mgtik.hotspot.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.alerts.AlertPolicy
import ps.mgtik.hotspot.discovery.alerts.DeviceAlertType
import ps.mgtik.hotspot.discovery.alerts.DiscoveryOpsEvents
import ps.mgtik.hotspot.discovery.settings.DiscoverySettings
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsStatus

class AlertsAndLogsTest {
    private val mac = "08:10:76:A1:44:9C"

    @Test fun `baseline run never raises new or unknown alerts but identity and conflict still can`() {
        val s = DiscoverySettings(alertNewDevice = true, alertUnknownDevice = true)
        assertFalse(AlertPolicy.allowed(DeviceAlertType.NEW_DEVICE, mac, s, baseline = true)); assertFalse(AlertPolicy.allowed(DeviceAlertType.UNKNOWN_DEVICE, mac, s, baseline = true))
        assertTrue(AlertPolicy.allowed(DeviceAlertType.NEW_DEVICE, mac, s, baseline = false)); assertTrue(AlertPolicy.allowed(DeviceAlertType.UNKNOWN_DEVICE, mac, s, baseline = false))
        assertTrue(AlertPolicy.allowed(DeviceAlertType.IDENTITY_CHANGED, mac, s, baseline = true))
    }

    @Test fun `each type follows its setting and defaults keep unknown device quiet`() {
        val d = DiscoverySettings()
        assertTrue(AlertPolicy.allowed(DeviceAlertType.NEW_DEVICE, mac, d, false)); assertFalse(AlertPolicy.allowed(DeviceAlertType.UNKNOWN_DEVICE, mac, d, false))
        val off = DiscoverySettings(alertNewDevice = false, alertIdentityChange = false, alertConflict = false)
        for (t in listOf(DeviceAlertType.NEW_DEVICE, DeviceAlertType.IDENTITY_CHANGED, DeviceAlertType.CONFLICT)) assertFalse(AlertPolicy.allowed(t, mac, off, false))
    }

    @Test fun `excluded devices never alert in any mode and exclusions are normalised and persisted`() {
        val s = DiscoverySettings(alertUnknownDevice = true, excludedMacs = setOf("08-10-76-a1-44-9c", "junk"))
        assertEquals(setOf(mac), s.clamped().excludedMacs)
        for (t in DeviceAlertType.entries) assertFalse(AlertPolicy.allowed(t, "08:10:76:a1:44:9c", s.clamped(), false))
        val back = DiscoverySettings.from(s.clamped().toMap()::get); assertTrue(back.isExcluded(mac)); assertFalse(back.isExcluded("00:00:00:00:00:01"))
    }

    @Test fun `scheduled discovery interval is zero or within safe bounds`() {
        assertEquals(0, DiscoverySettings(discoveryEveryMin = 0).clamped().discoveryEveryMin); assertEquals(0, DiscoverySettings(discoveryEveryMin = -3).clamped().discoveryEveryMin)
        assertEquals(15, DiscoverySettings(discoveryEveryMin = 1).clamped().discoveryEveryMin); assertEquals(1440, DiscoverySettings(discoveryEveryMin = 99999).clamped().discoveryEveryMin)
        assertEquals(60, DiscoverySettings().discoveryEveryMin)
    }

    @Test fun `ops events carry shared reference ids and sensible severities`() {
        val key = "r|$mac"
        val a = DiscoveryOpsEvents.runStarted(10, 7, "r"); val b = DiscoveryOpsEvents.deviceNew(11, 7, key, "10.0.0.5"); val c = DiscoveryOpsEvents.runFinished(12, 7, "r", "PARTIAL", 5, listOf("NEIGHBOR"))
        assertEquals("nd-run-7", a.correlationId); assertEquals("nd-run-7", b.correlationId); assertEquals("nd-run-7", c.correlationId); assertEquals(key, b.target)
        assertEquals(OpsSeverity.WARN, c.severity); assertEquals(OpsStatus.FAILED, c.status); assertTrue(c.errorMessage!!.contains("NEIGHBOR"))
        assertEquals(OpsSeverity.INFO, DiscoveryOpsEvents.runFinished(1, 1, "r", "COMPLETED", 3, emptyList()).severity)
        val off = DiscoveryOpsEvents.offline(100, key, 40, "10.0.0.5"); val back = DiscoveryOpsEvents.back(160, key, 40, "10.0.0.5")
        assertEquals(off.correlationId, back.correlationId); assertEquals(OpsSeverity.ERROR, off.severity); assertTrue(back.errorMessage!!.contains("outageMs=120"))
        assertTrue(listOf(a, b, c, off, back).all { it.module == DiscoveryOpsEvents.MODULE })
    }
}
