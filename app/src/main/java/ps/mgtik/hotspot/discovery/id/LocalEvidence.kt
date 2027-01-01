package ps.mgtik.hotspot.discovery.id

import ps.mgtik.hotspot.discovery.core.MacClass
import ps.mgtik.hotspot.discovery.core.MergedDevice
import ps.mgtik.hotspot.discovery.vendor.VendorLookup

/**
 * أدلة تُستخرج دون أي طلب شبكي إضافي: مما قرأه الراوتر أصلاً (Neighbor/DHCP) ومن قاعدة IEEE المحلية.
 * ما لا يتوفر يُسجَّل UNAVAILABLE صراحةً (مثل Vendor Class: RouterOS 6 لا يحتفظ بخيارات DHCP الخام للعميل).
 */
object LocalEvidence {
    fun fromDevice(d: MergedDevice, vendor: VendorLookup, now: Long = 0L): List<Fact> {
        val out = ArrayList<Fact>()
        // IP Neighbor (MNDP/CDP/LLDP): الجهاز يعلن عن نفسه
        d.neighborIdentity?.let { out += Fact(Field.HOSTNAME, it, FactStatus.DIRECT, EvSource.NEIGHBOR, observedAtMillis = now) }
        d.neighborInfo["board"]?.let { out += Fact(Field.MODEL, it, FactStatus.DIRECT, EvSource.NEIGHBOR, observedAtMillis = now, raw = "board") }
        d.neighborInfo["platform"]?.let { out += Fact(Field.VENDOR, it, FactStatus.DIRECT, EvSource.NEIGHBOR, observedAtMillis = now, raw = "platform") }
        d.neighborInfo["version"]?.let { out += Fact(Field.FIRMWARE, it, FactStatus.DIRECT, EvSource.NEIGHBOR, observedAtMillis = now) }
        d.neighborInfo["system-caps"]?.let { out += Fact(Field.SERVICES, "caps=$it", FactStatus.DIRECT, EvSource.NEIGHBOR, observedAtMillis = now) }
        // Topology metadata is preserved as explicit evidence, not guessed from IP subnet or vendor.
        d.neighborInfo["interface"]?.let { out += Fact(Field.SERVICES, it, FactStatus.DIRECT, EvSource.NEIGHBOR, observedAtMillis = now, raw = "neighbor-interface") }
        d.neighborInfo["interface-name"]?.let { out += Fact(Field.SERVICES, it, FactStatus.DIRECT, EvSource.NEIGHBOR, observedAtMillis = now, raw = "remote-interface") }
        d.neighborInfo["discovered-by"]?.let { out += Fact(Field.SERVICES, it, FactStatus.DIRECT, EvSource.NEIGHBOR, observedAtMillis = now, raw = "discovered-by") }
        d.neighborInfo["age"]?.let { out += Fact(Field.SERVICES, it, FactStatus.DIRECT, EvSource.NEIGHBOR, observedAtMillis = now, raw = "neighbor-age") }
        d.neighborInfo["address6"]?.let { out += Fact(Field.SERVICES, it, FactStatus.DIRECT, EvSource.NEIGHBOR, observedAtMillis = now, raw = "neighbor-address6") }
        d.neighborInfo["system-caps-enabled"]?.let { out += Fact(Field.SERVICES, it, FactStatus.DIRECT, EvSource.NEIGHBOR, observedAtMillis = now, raw = "system-caps-enabled") }
        // DHCP: Hostname فقط (ما يضعه العميل/المستخدم)
        d.dhcpHostname?.let { out += Fact(Field.HOSTNAME, it, FactStatus.DIRECT, EvSource.DHCP, observedAtMillis = now) }
        if (d.sources.contains(ps.mgtik.hotspot.discovery.core.SourceKind.DHCP_LEASE)) {
            out += Fact(Field.SERVICES, null, FactStatus.UNAVAILABLE, EvSource.DHCP, raw = "vendor-class: not exposed by RouterOS 6 lease")
        }
        // OUI: صاحب كتلة العناوين (حقيقة عن الكتلة، واستنتاج عن مصنّع الجهاز)
        when (vendor) {
            is VendorLookup.Found -> out += Fact(Field.VENDOR, vendor.organization, FactStatus.DIRECT, EvSource.OUI, observedAtMillis = now, raw = "${vendor.registry.label} ${vendor.prefix}")
            is VendorLookup.SubBlockNotLoaded, VendorLookup.NotAllocated, VendorLookup.DatabaseEmpty -> out += Fact(Field.VENDOR, null, FactStatus.UNAVAILABLE, EvSource.OUI)
            VendorLookup.LocalAddress, VendorLookup.NotADeviceAddress -> out += Fact(Field.VENDOR, null, FactStatus.UNAVAILABLE, EvSource.OUI, raw = if (d.macClass == MacClass.UNICAST_LOCAL) "locally administered MAC" else "not a device address")
        }
        return out
    }
}
