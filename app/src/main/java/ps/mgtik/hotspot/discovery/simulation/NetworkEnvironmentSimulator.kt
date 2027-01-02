package ps.mgtik.hotspot.discovery.simulation

import ps.mgtik.hotspot.discovery.core.DeviceMerger
import ps.mgtik.hotspot.discovery.core.MergedDevice
import ps.mgtik.hotspot.discovery.core.RawRecord
import ps.mgtik.hotspot.discovery.core.SourceKind

/**
 * Deterministic, offline network-lab fixture generator.
 *
 * It feeds the same RawRecord -> DeviceMerger pipeline used by live RouterOS discovery.
 * Generated data is synthetic and must never be persisted as live inventory or used for alerts.
 */
enum class EnvironmentScale(val clientCount: Int, val infrastructureCount: Int) {
    SMALL(20, 4),
    MEDIUM(120, 18),
    LARGE(600, 60)
}

enum class EnvironmentFault {
    NONE,
    ARP_UNAVAILABLE,
    DHCP_UNAVAILABLE,
    BRIDGE_UNAVAILABLE,
    NEIGHBOR_UNAVAILABLE,
    IP_CONFLICT,
    PARTIAL_OBSERVABILITY
}

data class SimulatedEnvironment(
    val routerId: String,
    val scale: EnvironmentScale,
    val fault: EnvironmentFault,
    val records: List<RawRecord>,
    val unavailableSources: Set<SourceKind>,
    val expectedDeviceCount: Int
) {
    /** Production identity-resolution code is intentionally reused here. */
    fun resolve(): List<MergedDevice> = DeviceMerger.merge(routerId, records).devices
}

/**
 * Creates multi-segment-like evidence with VLAN IDs, infrastructure neighbors, wired bridge
 * observations and DHCP/ARP client observations. It deliberately does not invent physical edges:
 * Bridge Host records only identify the learned switch port, while Neighbor records are
 * self-announced adjacency evidence.
 */
object NetworkEnvironmentSimulator {
    fun create(
        scale: EnvironmentScale,
        fault: EnvironmentFault = EnvironmentFault.NONE,
        seed: Int = 1
    ): SimulatedEnvironment {
        val routerId = "sim-router-$seed"
        val records = ArrayList<RawRecord>()
        val unavailable = when (fault) {
            EnvironmentFault.ARP_UNAVAILABLE -> setOf(SourceKind.ARP)
            EnvironmentFault.DHCP_UNAVAILABLE -> setOf(SourceKind.DHCP_LEASE)
            EnvironmentFault.BRIDGE_UNAVAILABLE -> setOf(SourceKind.BRIDGE_HOST)
            EnvironmentFault.NEIGHBOR_UNAVAILABLE -> setOf(SourceKind.NEIGHBOR)
            EnvironmentFault.PARTIAL_OBSERVABILITY -> setOf(SourceKind.DHCP_LEASE, SourceKind.NEIGHBOR)
            else -> emptySet()
        }

        fun add(record: RawRecord) {
            if (record.source !in unavailable) records += record
        }

        val infrastructure = scale.infrastructureCount
        val clients = scale.clientCount
        val deviceTotal = infrastructure + clients
        val subnetThird = when (scale) {
            EnvironmentScale.SMALL -> 88
            EnvironmentScale.MEDIUM -> 90
            EnvironmentScale.LARGE -> 92
        }

        fun address(index: Int): String {
            val zeroBased = (index - 1).coerceAtLeast(0)
            val segment = zeroBased / 200
            val host = zeroBased % 200 + 2
            return "10.$subnetThird.$segment.$host"
        }

        for (index in 1..infrastructure) {
            val mac = mac(index, infrastructure = true, seed = seed)
            val ip = address(index)
            val kind = when (index % 3) {
                0 -> "switch"
                1 -> "access-point"
                else -> "router"
            }
            val uplink = "ether${((index - 1) % 8) + 1}"
            add(RawRecord(SourceKind.NEIGHBOR, mac, ip, "bridge-core", hostname = "infra-$index",
                extra = mapOf("platform" to "simulated", "board" to kind, "interface-name" to "uplink-$index",
                    "discovered-by" to if (index % 2 == 0) "lldp" else "mndp", "system-caps" to kind)))
            add(RawRecord(SourceKind.BRIDGE_HOST, mac, null, uplink,
                extra = mapOf("bridge" to "bridge-core", "vid" to vlan(index).toString(), "dynamic" to "true")))
            add(RawRecord(SourceKind.ARP, mac, ip, "vlan${vlan(index)}", active = true,
                extra = mapOf("dynamic" to "true")))
        }

        for (index in 1..clients) {
            val mac = mac(index + infrastructure, infrastructure = false, seed = seed)
            val ipIndex = index + infrastructure + 1
            val ip = address(ipIndex)
            val vlan = vlan(index + infrastructure)
            val iface = if (index % 4 == 0) "wlan$vlan" else "ether${((index - 1) % 8) + 1}"
            val host = when (index % 5) {
                0 -> "phone-$index"
                1 -> "laptop-$index"
                2 -> "camera-$index"
                3 -> "iot-$index"
                else -> "client-$index"
            }
            add(RawRecord(SourceKind.DHCP_LEASE, mac, ip, "dhcp-vlan$vlan", hostname = host,
                active = true, extra = mapOf("status" to "bound", "dynamic" to "true")))
            add(RawRecord(SourceKind.ARP, mac, ip, "vlan$vlan", active = true,
                extra = mapOf("dynamic" to "true")))
            add(RawRecord(SourceKind.BRIDGE_HOST, mac, null, iface,
                extra = mapOf("bridge" to "bridge-core", "vid" to vlan.toString(), "dynamic" to "true")))
        }

        if (fault == EnvironmentFault.IP_CONFLICT && clients >= 2) {
            val first = mac(infrastructure + 1, false, seed)
            val second = mac(infrastructure + 2, false, seed)
            val conflictedIp = address(infrastructure + 2)
            add(RawRecord(SourceKind.ARP, first, conflictedIp, "vlan10", active = true))
            add(RawRecord(SourceKind.ARP, second, conflictedIp, "vlan10", active = true))
        }

        return SimulatedEnvironment(routerId, scale, fault, records, unavailable, deviceTotal)
    }

    private fun vlan(index: Int): Int = when (index % 4) {
        0 -> 10
        1 -> 20
        2 -> 30
        else -> 40
    }

    private fun mac(index: Int, infrastructure: Boolean, seed: Int): String {
        val prefix = if (infrastructure) intArrayOf(0x18, 0xFD, 0x74) else intArrayOf(0x02, 0xA0, 0xB0)
        val value = index + seed * 997
        return (prefix + intArrayOf((value ushr 16) and 0xff, (value ushr 8) and 0xff, value and 0xff))
            .joinToString(":") { "%02X".format(it) }
    }
}
