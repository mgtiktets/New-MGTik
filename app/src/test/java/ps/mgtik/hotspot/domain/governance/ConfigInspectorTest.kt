package ps.mgtik.hotspot.domain.governance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.governance.config.*

class ConfigInspectorTest {
    private val normalizer = ConfigNormalizer { "x" }
    private fun section(id: SectionId, vararg rows: Map<String, String>) =
        id to ConfigSection(id, SectionStatus.CAPTURED, normalizer.normalize(id, rows.toList()))

    private fun inspect(vararg sections: Pair<SectionId, ConfigSection>) = ConfigInspector.inspect(
        ConfigSnapshot("SN", "6.49.23", 0, CaptureReason.MANUAL, sections.map { it.first }.toSet(), sections.toMap())
    )

    @Test fun flagsPlainServiceAndIgnoresDisabledOne() {
        val report = inspect(section(SectionId.SERVICES,
            mapOf("name" to "telnet", "disabled" to "false", "address" to "10.0.0.0/24"),
            mapOf("name" to "ftp", "disabled" to "true")))
        assertEquals(listOf("telnet"), report.findings.map { it.key })
    }

    @Test fun missingInterfaceIsConfirmedOnlyWhenInterfacesWereRead() {
        val address = section(SectionId.IP_ADDRESS, mapOf("address" to "10.0.0.1/24", "interface" to "gone"))
        assertEquals(Certainty.CONFIRMED, inspect(address, section(SectionId.INTERFACES)).findings.single().certainty)
        val partial = inspect(address)
        assertTrue(partial.findings.isEmpty())
        assertTrue("CFG_ADDRESS_INTERFACE" in partial.skipped)
    }
}
