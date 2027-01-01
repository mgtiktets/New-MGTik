package ps.mgtik.hotspot.domain.governance

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.data.governance.ReportCodec
import ps.mgtik.hotspot.domain.governance.config.*
import ps.mgtik.hotspot.domain.governance.maintenance.*

class AttributionAndReportTest {
    private val item = ConfigItem("ether1", mapOf("name" to "ether1"), mapOf("name" to "ether1"))
    private val entry = HistoryEntry(10, 20, ItemChange(SectionId.INTERFACES, ChangeType.ADDED, "ether1", null, item, emptyList(), Confidence.CONFIRMED))
    private fun source(vararg w: WriteEvidence) = ChangeAttribution.attribute(listOf(entry), w.toList()).single().source

    @Test fun attributionNeedsMatchingWriteInsideWindow() {
        assertEquals(ChangeSource.UNKNOWN, source())
        assertEquals(ChangeSource.UNKNOWN, source(WriteEvidence(25, "api:set /interface", "name=ether1")))
        assertEquals(ChangeSource.UNKNOWN, source(WriteEvidence(15, "api:add /interface/vlan", "name=ether1")))
        assertEquals(ChangeSource.MGTIK_SECTION, source(WriteEvidence(15, "api:set /interface", "/interface ref=*2")))
        assertEquals(ChangeSource.MGTIK_ITEM, source(WriteEvidence(15, "api:set /interface", "/interface ref=*1 name=ether1")))
    }

    @Test fun unevaluatedRulesAreNotResolvedAndCodecRoundTrips() {
        val old = MaintenanceReport(1, 1, listOf(ReportItem("SEC_REMOTE_DNS", "/ip/dns *", "t", "d")), emptyList())
        val blind = MaintenanceReport(2, null, emptyList(), listOf("SNAPSHOT"))
        assertTrue(Reports.compare(old, blind).resolved.isEmpty())
        assertEquals(1, Reports.compare(old, MaintenanceReport(2, 2, emptyList(), emptyList())).resolved.size)
        assertEquals(old, ReportCodec.decode(ReportCodec.encode(old)))
    }
}
