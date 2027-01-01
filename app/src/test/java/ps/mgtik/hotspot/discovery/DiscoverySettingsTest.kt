package ps.mgtik.hotspot.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.discovery.id.HttpProbe
import ps.mgtik.hotspot.discovery.id.PortProbe
import ps.mgtik.hotspot.discovery.settings.DiscoverySettings

class DiscoverySettingsTest {
    @Test fun `defaults are safe and round trip through the key value store`() {
        val d = DiscoverySettings(); assertEquals(d, DiscoverySettings.from(d.toMap()::get))
        assertFalse(d.externalLookup); assertEquals(60, d.monitorIntervalSec)
        val custom = d.copy(monitorIntervalSec = 120, snmp = false, externalLookup = true, retentionDays = 365); assertEquals(custom, DiscoverySettings.from(custom.toMap()::get))
    }

    @Test fun `extreme or corrupt values are clamped so the router and alert guards cannot be defeated`() {
        val s = DiscoverySettings(monitorIntervalSec = 1, missesToOffline = 0, graceMinutes = 0, alertCooldownMin = 0, timeoutSec = 99, retentionDays = 1).clamped()
        assertEquals(30, s.monitorIntervalSec); assertEquals(2, s.missesToOffline); assertEquals(1, s.graceMinutes); assertEquals(1, s.alertCooldownMin); assertEquals(10, s.timeoutSec); assertEquals(30, s.retentionDays)
        val c = DiscoverySettings.from { mapOf("interval" to "abc", "misses" to "-5", "snmp" to "maybe")[it] }
        assertEquals(60, c.monitorIntervalSec); assertEquals(2, c.missesToOffline); assertTrue(c.snmp)
    }

    @Test fun `monitor policy follows settings and critical devices are never slower`() {
        val s = DiscoverySettings(missesToOffline = 6, graceMinutes = 10, alertCooldownMin = 30)
        val p = s.monitorPolicy(); assertEquals(6, p.missesToOffline); assertEquals(10 * 60_000L, p.graceMs); assertEquals(30 * 60_000L, p.alertCooldownMs)
        val c = s.monitorPolicy(critical = true); assertEquals(2, c.missesToOffline); assertEquals(2 * 60_000L, c.graceMs)
        val fast = DiscoverySettings(missesToOffline = 2, graceMinutes = 1).monitorPolicy(critical = true); assertEquals(2, fast.missesToOffline); assertEquals(60_000L, fast.graceMs)
    }

    @Test fun `disabling a protocol removes only that probe`() {
        assertEquals(5, DiscoverySettings().enabledProbes().size)
        val p = DiscoverySettings(snmp = false, mdns = false).enabledProbes().map { it.protocol }
        assertEquals(listOf("SSDP", "HTTP", "PORTS"), p)
        assertTrue(DiscoverySettings().enabledProbes().any { it is HttpProbe } && DiscoverySettings().enabledProbes().any { it is PortProbe })
        assertTrue(DiscoverySettings(snmp = false, ssdp = false, mdns = false, http = false, ports = false).enabledProbes().isEmpty())
    }
}
