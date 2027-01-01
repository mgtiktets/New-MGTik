package ps.mgtik.hotspot.domain.switching

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeVlanTemplatesTest {
    private fun request(
        access: List<String> = listOf("ether3"),
        trunk: List<String> = listOf("ether4")
    ) = BridgeVlanTemplates.Request("br-subscribers", 120, access, trunk, "mgtik-vlan-12345678")

    private fun state(
        interfaces: List<Row> = listOf(
            mapOf("name" to "bridgeLocal", "type" to "bridge"),
            mapOf("name" to "ether1", "type" to "ether"),
            mapOf("name" to "ether2", "type" to "ether"),
            mapOf("name" to "ether3", "type" to "ether"),
            mapOf("name" to "ether4", "type" to "ether")
        ),
        bridgePorts: List<Row> = emptyList(),
        addresses: List<Row> = emptyList(),
        routes: List<Row> = emptyList(),
        dhcpClients: List<Row> = emptyList(),
        pppoeClients: List<Row> = emptyList(),
        dhcpServers: List<Row> = emptyList(),
        vlanInterfaces: List<Row> = emptyList(),
        sessions: List<Row> = listOf(mapOf("name" to "admin", "via" to "api", "address" to "172.16.1.10")),
        arp: List<Row> = listOf(mapOf("address" to "172.16.1.10", "mac-address" to "AA:BB:CC:DD:EE:FF", "interface" to "bridgeLocal")),
        bridgeHosts: List<Row> = listOf(mapOf("bridge" to "bridgeLocal", "mac-address" to "AA:BB:CC:DD:EE:FF", "on-interface" to "ether1", "local" to "false"))
    ) = BridgeVlanTemplates.RouterState(
        managementUsername = "admin",
        interfaces = interfaces,
        bridges = emptyList(),
        bridgePorts = bridgePorts,
        addresses = addresses,
        routes = routes,
        dhcpClients = dhcpClients,
        pppoeClients = pppoeClients,
        dhcpServers = dhcpServers,
        dhcpRelays = emptyList(),
        hotspotServers = emptyList(),
        pppoeServers = emptyList(),
        vlanInterfaces = vlanInterfaces,
        sessions = sessions,
        arp = arp,
        bridgeHosts = bridgeHosts,
        bonds = emptyList(),
        neighbors = emptyList(),
        firewallRules = emptyList(),
        interfaceListMembers = emptyList(),
        queueTrees = emptyList()
    )

    @Test fun createsBridgeWithFilteringEnabledOnlyAsLastOperation() {
        val plan = BridgeVlanTemplates.build(request())
        assertEquals("/interface/bridge", plan.first().path)
        assertEquals("no", plan.first().attrs["vlan-filtering"])
        assertEquals("yes", plan.last().attrs["vlan-filtering"])
        assertEquals("/interface/bridge", plan.last().path)
    }

    @Test fun accessPortPvidAndTrunkMembershipAreExplicit() {
        val plan = BridgeVlanTemplates.build(request())
        val access = plan.first { it.path == "/interface/bridge/port" && it.attrs["interface"] == "ether3" }
        val trunk = plan.first { it.path == "/interface/bridge/port" && it.attrs["interface"] == "ether4" }
        val vlan = plan.first { it.path == "/interface/bridge/vlan" }
        assertEquals("120", access.attrs["pvid"])
        assertEquals("admit-only-untagged-and-priority-tagged", access.attrs["frame-types"])
        assertEquals("1", trunk.attrs["pvid"])
        assertEquals("admit-only-vlan-tagged", trunk.attrs["frame-types"])
        assertEquals("br-subscribers,ether4", vlan.attrs["tagged"])
        assertEquals("ether3", vlan.attrs["untagged"])
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsVlanZero() {
        BridgeVlanTemplates.build(request().copy(vlanId = 0))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsSamePortAsAccessAndTrunk() {
        BridgeVlanTemplates.build(request(access = listOf("ether3"), trunk = listOf("ether3")))
    }

    @Test fun allowsOnlyUnusedPortsOutsideManagementPath() {
        val plan = BridgeVlanTemplates.validate(request(), state())
        assertTrue(plan.isNotEmpty())
    }

    @Test(expected = IllegalStateException::class)
    fun blocksManagementPort() {
        BridgeVlanTemplates.validate(request(access = listOf("ether1"), trunk = emptyList()), state())
    }

    @Test(expected = IllegalStateException::class)
    fun blocksPortAlreadyInBridge() {
        BridgeVlanTemplates.validate(
            request(),
            state(bridgePorts = listOf(mapOf("interface" to "ether3", "bridge" to "bridgeLocal")))
        )
    }

    @Test(expected = IllegalStateException::class)
    fun blocksPortWithAddress() {
        BridgeVlanTemplates.validate(
            request(),
            state(addresses = listOf(mapOf("interface" to "ether3", "address" to "10.1.1.1/24")))
        )
    }

    @Test(expected = IllegalStateException::class)
    fun failsClosedWhenManagementPathCannotBeResolved() {
        BridgeVlanTemplates.validate(request(), state(arp = emptyList()))
    }

    @Test(expected = IllegalStateException::class)
    fun blocksPortWithArpEvidence() {
        BridgeVlanTemplates.validate(
            request(),
            state(arp = listOf(
                mapOf("address" to "172.16.1.10", "mac-address" to "AA:BB:CC:DD:EE:FF", "interface" to "bridgeLocal"),
                mapOf("address" to "10.10.10.5", "mac-address" to "11:22:33:44:55:66", "interface" to "ether3")
            ))
        )
    }

    @Test(expected = IllegalStateException::class)
    fun blocksSwitchChipSlavePort() {
        val ports = state().interfaces.map { row ->
            if (row["name"] == "ether3") row + ("master-port" to "ether1") else row
        }
        BridgeVlanTemplates.validate(request(), state(interfaces = ports))
    }

    @Test(expected = IllegalStateException::class)
    fun blocksInterfaceListMember() {
        BridgeVlanTemplates.validate(
            request(),
            state().copy(interfaceListMembers = listOf(mapOf("list" to "LAN", "interface" to "ether3")))
        )
    }

    @Test(expected = IllegalStateException::class)
    fun blocksExistingInterfaceNameForNewBridge() {
        val ports = state().interfaces + mapOf("name" to "br-subscribers", "type" to "bridge")
        BridgeVlanTemplates.validate(request(), state(interfaces = ports))
    }

    @Test(expected = IllegalStateException::class)
    fun blocksPortWithHotspotServer() {
        BridgeVlanTemplates.validate(
            request(),
            state().copy(hotspotServers = listOf(mapOf("interface" to "ether3", "name" to "hotspot1")))
        )
    }

    @Test(expected = IllegalStateException::class)
    fun blocksPortReferencedByFirewallRule() {
        BridgeVlanTemplates.validate(
            request(),
            state().copy(firewallRules = listOf(mapOf("in-interface" to "ether3", "action" to "accept")))
        )
    }

    @Test(expected = IllegalStateException::class)
    fun blocksPortUsedAsQueueTreeParent() {
        BridgeVlanTemplates.validate(
            request(),
            state().copy(queueTrees = listOf(mapOf("parent" to "ether3")))
        )
    }

    @Test(expected = IllegalStateException::class)
    fun blocksDefaultRouteInterface() {
        BridgeVlanTemplates.validate(
            request(),
            state(routes = listOf(mapOf("dst-address" to "0.0.0.0/0", "gateway" to "ether3", "disabled" to "false")))
        )
    }
}
