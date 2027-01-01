package ps.mgtik.hotspot.domain.switching

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SwitchAnalyzerTest {

    private fun ok(vararg rows: Row) = TableRead.Ok(rows.toList())

    private fun raw(
        rate: String = "1Gbps",
        linkDowns: String = "0",
        hostPort: String = "ether2",
        root: String = "0x8000.AA",
        loop: String = "off"
    ) = SwitchRaw(
        resource = ok(mapOf("board-name" to "hEX S", "version" to "6.49.23 (stable)")),
        ethernet = ok(mapOf("name" to "ether2", "disabled" to "false", "loop-protect-status" to loop), mapOf("name" to "sfp1")),
        interfaces = ok(mapOf("name" to "ether2", "link-downs" to linkDowns, "rx-error" to "0")),
        monitor = ok(mapOf("name" to "ether2", "status" to "link-ok", "rate" to rate, "full-duplex" to "true"), mapOf("name" to "sfp1", "status" to "no-link")),
        bridges = ok(mapOf(".id" to "*1", "name" to "bridge1", "vlan-filtering" to "true", "protocol-mode" to "rstp")),
        bridgeMonitor = ok(mapOf("root-bridge" to "false", "root-bridge-id" to root)),
        bridgePorts = ok(mapOf("interface" to "ether2", "bridge" to "bridge1", "pvid" to "20")),
        hosts = ok(
            mapOf("mac-address" to "aa:00:00:00:00:01", "on-interface" to hostPort, "bridge" to "bridge1", "vid" to "20"),
            mapOf("mac-address" to "AA:00:00:00:00:01", "on-interface" to "ether2", "bridge" to "bridge1", "vid" to "30"),
            mapOf("mac-address" to "AA:00:00:00:00:FF", "on-interface" to "ether2", "local" to "true")
        ),
        vlans = ok(mapOf("bridge" to "bridge1", "vlan-ids" to "20,30-31", "tagged" to "sfp1", "current-untagged" to "ether2")),
        leases = ok(mapOf("mac-address" to "AA:00:00:00:00:01", "address" to "10.0.0.5", "host-name" to "ap-1"))
    )

    private fun snapshot(raw: SwitchRaw) = SwitchAnalyzer.analyze(raw, 1L)

    @Test
    fun parsesPortsAndKeepsMissingValuesNull() {
        val s = snapshot(raw())
        val ether2 = s.ports.first { it.name == "ether2" }
        assertEquals(1000, ether2.speedMbps)
        assertEquals(20, ether2.pvid)
        assertEquals(listOf(20, 30, 31), ether2.untaggedVlans)
        assertEquals(1, ether2.macCount)
        assertNull(ether2.rxBps)
        assertNull(ether2.txErrors)
        assertNull(ether2.hwOffload)
        val sfp = s.ports.first { it.name == "sfp1" }
        assertEquals(false, sfp.linkUp)
        assertNull(sfp.speedMbps)
    }

    @Test
    fun sameMacInTwoVlansStaysTwoEntries_andLocalIsSkipped() {
        val macs = snapshot(raw()).macs
        assertEquals(listOf(20, 30), macs.map { it.vid })
        assertEquals("10.0.0.5", macs.first().ip)
        assertEquals("ap-1", macs.first().name)
    }

    @Test
    fun vlanIdRanges() {
        assertEquals(listOf(10, 12, 13), SwitchAnalyzer.parseVlanIds("10,12-13"))
        assertEquals(emptyList<Int>(), SwitchAnalyzer.parseVlanIds("0,5000,9-3,x"))
        assertEquals(100, SwitchAnalyzer.parseSpeed("100Mbps"))
        assertEquals(2500, SwitchAnalyzer.parseSpeed("2.5Gbps"))
        assertNull(SwitchAnalyzer.parseSpeed(null))
    }

    @Test
    fun changesBetweenReadsRaiseAlerts() {
        val before = snapshot(raw())
        val after = snapshot(raw(rate = "100Mbps", linkDowns = "2", hostPort = "sfp1", root = "0x8000.BB"))
        val codes = SwitchAnalyzer.alerts(after, before).map { it.code }.toSet()
        assertTrue(codes.containsAll(setOf(AlertCode.SPEED_DROPPED, AlertCode.LINK_FLAPPING, AlertCode.MAC_MOVED, AlertCode.ROOT_CHANGED)))
    }

    @Test
    fun unchangedReadsRaiseNothing_andHealthDependsOnReads() {
        val s = snapshot(raw())
        val alerts = SwitchAnalyzer.alerts(s, s)
        assertTrue(alerts.isEmpty())
        assertEquals(SwitchHealth.HEALTHY, SwitchAnalyzer.health(s, alerts))
        val blind = snapshot(raw().copy(monitor = TableRead.NotTried))
        assertEquals(SwitchHealth.UNKNOWN, SwitchAnalyzer.health(blind, emptyList()))
    }

    @Test
    fun loopProtectDisableIsCritical() {
        val s = snapshot(raw(loop = "disable"))
        assertEquals(SwitchHealth.CRITICAL, SwitchAnalyzer.health(s, SwitchAnalyzer.alerts(s, null)))
    }

    @Test
    fun capabilitiesDistinguishDeniedUnsupportedAndNotConfigured() {
        val s = snapshot(raw().copy(hosts = TableRead.Denied, switchChip = TableRead.Unsupported, snmp = ok(mapOf("enabled" to "false"))))
        assertEquals(CapabilityStatus.PERMISSION_REQUIRED, s.capabilities[Capability.MAC_TABLE])
        assertEquals(CapabilityStatus.UNSUPPORTED, s.capabilities[Capability.SWITCH_CHIP])
        assertEquals(CapabilityStatus.NOT_CONFIGURED, s.capabilities[Capability.SNMP])
        assertEquals(CapabilityStatus.NOT_TESTED, s.capabilities[Capability.VLAN_CONFIG])
        val noBridge = snapshot(SwitchRaw(bridges = ok()))
        assertEquals(CapabilityStatus.NOT_CONFIGURED, noBridge.capabilities[Capability.STP])
    }

    @Test
    fun storedPositionsDriveMacAlerts_andEmptyStoreIsBaseline() {
        val s = snapshot(raw())
        assertTrue(SwitchAnalyzer.alerts(s, null, emptyMap()).none { it.code == AlertCode.MAC_NEW })
        val known = mapOf("bridge1|20|AA:00:00:00:00:01" to "sfp1")
        val codes = SwitchAnalyzer.alerts(s, null, known).map { it.code }
        assertTrue(AlertCode.MAC_MOVED in codes)
        assertTrue(AlertCode.MAC_NEW in codes)
    }

    @Test
    fun portDocRecordsOnlyRealChanges() {
        val old = PortDoc("ether2", label = "AP", vlan = "20")
        assertEquals("", old.changesFrom(old))
        assertEquals("VLAN: 20 → 30", old.copy(vlan = "30").changesFrom(old))
        assertEquals("LABEL: — → AP", PortDoc("ether2", label = " AP ").trimmed().changesFrom(null))
    }

    @Test
    fun neighborsKeepUnknownFieldsNull() {
        val n = snapshot(raw().copy(neighbors = ok(mapOf("interface" to "ether2,bridge1", "identity" to "sw-1", "platform" to "MikroTik")))).neighbors.single()
        assertEquals("ether2", n.port)
        assertTrue(n.isMikroTik)
        assertNull(n.discoveredBy)
        assertNull(n.address)
    }

    @Test
    fun diagnosisGroupsRepeats_dropsOldAndNewMac_andQuotesNames() {
        val now = 100L * SwitchDiagnostics.WINDOW_MS
        fun signal(code: AlertCode, subject: String, detail: String, at: Long) = Signal(code, Confidence.CONFIRMED, subject, detail, at)
        val result = SwitchDiagnostics.diagnose(
            listOf(
                signal(AlertCode.LINK_FLAPPING, "ether 2", "3", now - 10),
                signal(AlertCode.LINK_FLAPPING, "ether 2", "5", now - 1),
                signal(AlertCode.LINK_FLAPPING, "ether3", "1", now - SwitchDiagnostics.WINDOW_MS - 1),
                signal(AlertCode.MAC_NEW, "x", "ether1", now),
                signal(AlertCode.MAC_MOVED, "ap-1", "ether1 → ether4", now - 5)
            ),
            setOf("ether 2", "ether3", "ether4"), now
        )
        assertEquals(2, result.size)
        val flap = result.first { it.code == AlertCode.LINK_FLAPPING }
        assertEquals(2, flap.occurrences)
        assertEquals(listOf("5", "3"), flap.evidence)
        assertTrue(flap.commands.first().contains("\"ether 2\""))
        assertEquals("ether4", result.first { it.code == AlertCode.MAC_MOVED }.port)
    }
}
