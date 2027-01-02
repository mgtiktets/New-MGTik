package ps.mgtik.hotspot.domain.governance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import ps.mgtik.hotspot.domain.governance.config.RscSnapshotImporter
import ps.mgtik.hotspot.domain.governance.config.SecretFingerprinter
import ps.mgtik.hotspot.domain.governance.config.SectionId

class RscSnapshotImporterTest {
    private val importer = RscSnapshotImporter(SecretFingerprinter { value -> "fp-$value" })

    @Test
    fun parsesRouterOsCliPathsAndQuotedValues() {
        val snapshot = importer.parse(
            """
            # exported by RouterOS
            /system identity
            set name="Main Router"
            /ip address
            add address=192.0.2.1/24 interface=bridge comment="WAN uplink"
            /ip firewall filter
            add chain=input action=accept comment="allow management"
            """.trimIndent(),
            routerId = "router-serial",
            rosVersion = "7.16",
            now = 123L
        )

        assertEquals(123L, snapshot.takenAtMs)
        assertEquals("Main Router", snapshot.sections.getValue(SectionId.IDENTITY).items.single().original["name"])
        assertEquals("WAN uplink", snapshot.sections.getValue(SectionId.IP_ADDRESS).items.single().original["comment"])
        assertEquals(1, snapshot.sections.getValue(SectionId.FIREWALL_FILTER).items.size)
    }

    @Test
    fun rejectsEmptyOrUnsupportedBinaryContent() {
        assertThrows(IllegalArgumentException::class.java) {
            importer.parse("   ", "router-serial", "7.16")
        }
        assertThrows(IllegalArgumentException::class.java) {
            importer.parse("\u001f\u008b\u0000", "router-serial", "7.16")
        }
    }

    @Test
    fun preservesExplicitlyEmptySections() {
        val snapshot = importer.parse(
            "/ip firewall filter",
            "router-serial",
            "7.16"
        )
        assertEquals(emptyList<Any>(), snapshot.sections.getValue(SectionId.FIREWALL_FILTER).items)
    }

    @Test
    fun unsupportedSectionsAreNotInvented() {
        val snapshot = importer.parse(
            "/ip address\nadd address=192.0.2.1/24 interface=bridge",
            "router-serial",
            "7.16"
        )
        assertFalse(SectionId.DNS in snapshot.sections)
    }
}
