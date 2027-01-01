package ps.mgtik.hotspot.domain.switching

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortControlTest {

    private val interfaces = listOf(
        mapOf("name" to "ether2", "type" to "ether"), mapOf("name" to "ether3", "type" to "ether"),
        mapOf("name" to "bridge1", "type" to "bridge"), mapOf("name" to "vlan10", "type" to "vlan"),
        mapOf("name" to "l2tp1", "type" to "l2tp-in")
    )
    private val phone = "AA:BB:CC:00:00:01"

    private fun tables(
        arpInterface: String = "bridge1",
        hosts: List<Row> = listOf(mapOf("bridge" to "bridge1", "mac-address" to phone, "on-interface" to "ether3")),
        sessions: List<Row> = listOf(mapOf("name" to "admin", "via" to "api", "address" to "10.0.0.5")),
        vlans: List<Row> = emptyList()
    ) = PortControl.Tables(
        sessions, listOf(mapOf("address" to "10.0.0.5", "mac-address" to phone, "interface" to arpInterface)),
        interfaces, hosts, vlans
    )

    @Test fun `client behind bridge protects only its port`() {
        val path = PortControl.managementPath("admin", tables())!!
        assertTrue("ether3" in path)
        assertFalse("ether2" in path)
    }

    @Test fun `management over vlan resolves to the carrier port`() {
        val path = PortControl.managementPath(
            "admin", tables(arpInterface = "vlan10", vlans = listOf(mapOf("name" to "vlan10", "interface" to "bridge1")))
        )!!
        assertTrue("ether3" in path)
    }

    @Test fun `unknown path is null`() {
        assertNull(PortControl.managementPath("admin", tables(hosts = emptyList())))
        assertNull(PortControl.managementPath("admin", tables(arpInterface = "l2tp1")))
        assertNull(PortControl.managementPath("other", tables()))
        assertNull(
            PortControl.managementPath("admin", tables(sessions = listOf(mapOf("name" to "admin", "via" to "api", "address" to "8.8.8.8"))))
        )
    }

    @Test fun `winbox session is not the app session`() {
        assertNull(PortControl.managementPath("admin", tables(sessions = listOf(mapOf("name" to "admin", "via" to "winbox", "address" to "10.0.0.5")))))
    }

    @Test fun `revert script restores previous state and removes itself`() {
        val script = PortControl.revertScript(mapOf("name" to "uplink", "default-name" to "ether1"), false, "mgtik-revert-1")
        assertEquals(
            "/interface ethernet set [find default-name=ether1] disabled=no; /system scheduler remove [find name=\"mgtik-revert-1\"]",
            script
        )
    }

    @Test fun `unsafe names are refused`() {
        assertNull(PortControl.revertScript(mapOf("name" to "a\";/system reset"), false, "g"))
        assertNull(PortControl.revertScript(mapOf("name" to "\$x"), false, "g"))
    }

    @Test fun `guard without next run is not armed`() {
        assertFalse(PortControl.guardArmed(null))
        assertFalse(PortControl.guardArmed(mapOf("run-count" to "0")))
        assertFalse(PortControl.guardArmed(mapOf("next-run" to "x", "run-count" to "1")))
        assertTrue(PortControl.guardArmed(mapOf("next-run" to "x", "run-count" to "0")))
    }

    @Test fun `default route port is flagged as wan`() {
        val risks = PortControl.risks(
            "ether1", null,
            routes = listOf(mapOf("dst-address" to "0.0.0.0/0", "active" to "true", "gateway-status" to "10.1.1.1 reachable via  ether1")),
            addresses = emptyList(), dhcpClients = emptyList(), pppoeClients = emptyList(),
            dhcpServers = emptyList(), vlanInterfaces = emptyList()
        )
        assertEquals(listOf(PortControl.Risk.WAN), risks)
    }
}
