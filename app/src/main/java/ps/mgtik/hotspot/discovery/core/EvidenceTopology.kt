package ps.mgtik.hotspot.discovery.core

enum class TopologyLayer { L2_LEARNED, L3_RESOLUTION, DISCOVERY_ADJACENCY }

data class TopologyRelation(
    val fromDeviceKey: String,
    val toDeviceKey: String,
    val layer: TopologyLayer,
    val source: SourceKind,
    val confidence: Double,
    val observedAtMillis: Long?,
    val localInterface: String?,
    val remoteInterface: String?,
    val evidence: String
) {
    init { require(confidence in 0.0..1.0) }
}

/** Router-to-device observations only; never invents a physical cable or device-to-device edge. */
object EvidenceTopologyBuilder {
    fun relations(routerId: String, devices: List<MergedDevice>, observedAt: Map<SourceKind, Long?>): List<TopologyRelation> =
        devices.flatMap { device ->
            buildList {
                if (SourceKind.BRIDGE_HOST in device.sources && !device.port.isNullOrBlank()) {
                    add(TopologyRelation(routerId, device.key, TopologyLayer.L2_LEARNED, SourceKind.BRIDGE_HOST,
                        0.90, observedAt[SourceKind.BRIDGE_HOST], device.port, null,
                        "MAC ${device.mac} learned on bridge port ${device.port}; downstream devices may exist"))
                }
                if (SourceKind.ARP in device.sources && !device.primaryIp.isNullOrBlank()) {
                    add(TopologyRelation(routerId, device.key, TopologyLayer.L3_RESOLUTION, SourceKind.ARP,
                        if (device.arpComplete == true) 0.85 else 0.55, observedAt[SourceKind.ARP],
                        device.l3Interface, null, "ARP resolution for ${device.primaryIp}; not a physical adjacency"))
                }
                if (SourceKind.NEIGHBOR in device.sources) {
                    add(TopologyRelation(routerId, device.key, TopologyLayer.DISCOVERY_ADJACENCY, SourceKind.NEIGHBOR,
                        0.90, observedAt[SourceKind.NEIGHBOR], device.neighborInfo["interface"],
                        device.neighborInfo["interface-name"],
                        "Neighbor Discovery announcement; protocol adjacency, not proof of a direct cable"))
                }
            }
        }
}
