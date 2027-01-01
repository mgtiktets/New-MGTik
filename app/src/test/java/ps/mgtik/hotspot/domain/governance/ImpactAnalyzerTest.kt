package ps.mgtik.hotspot.domain.governance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.governance.change.*
import ps.mgtik.hotspot.domain.governance.config.*

class ImpactAnalyzerTest {
    private val normalizer = ConfigNormalizer { "x" }
    private val path = ManagementPath("192.168.88.1", setOf("8728"), setOf("api"))

    private fun snapshot(vararg data: Pair<SectionId, List<Map<String, String>>>): ConfigSnapshot {
        val given = data.toMap()
        val sections = SectionId.entries.associateWith { ConfigSection(it, SectionStatus.CAPTURED, normalizer.normalize(it, given[it].orEmpty())) }
        return ConfigSnapshot("SN", "6.49.23", 0, CaptureReason.MANUAL, sections.keys, sections)
    }

    private fun disable(s: ConfigSnapshot, id: SectionId) =
        ImpactAnalyzer.analyze(s, id, s.sections.getValue(id).items.first(), ChangeKind.DISABLE, path)

    @Test fun disablingManagementInterfaceIsCritical() {
        val report = disable(snapshot(
            SectionId.INTERFACES to listOf(mapOf("name" to "ether2")),
            SectionId.IP_ADDRESS to listOf(mapOf("address" to "192.168.88.1/24", "interface" to "ether2"))
        ), SectionId.INTERFACES)
        assertEquals(Risk.CRITICAL, report.risk)
        assertTrue(report.affected.any { it.section == SectionId.IP_ADDRESS })
    }

    @Test fun apiServiceUsedByAppIsCritical() {
        assertEquals(Risk.CRITICAL, disable(snapshot(SectionId.SERVICES to listOf(mapOf("name" to "api", "port" to "8728"))), SectionId.SERVICES).risk)
    }

    @Test fun missingSectionIsUnknownNotLow() {
        val full = snapshot(SectionId.INTERFACES to listOf(mapOf("name" to "ether3")))
        assertEquals(Risk.LOW, disable(full, SectionId.INTERFACES).risk)
        val partial = full.copy(sections = full.sections - SectionId.DHCP_SERVER)
        assertEquals(Risk.UNKNOWN, disable(partial, SectionId.INTERFACES).risk)
    }
}
