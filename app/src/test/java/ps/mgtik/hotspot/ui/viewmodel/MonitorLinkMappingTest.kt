package ps.mgtik.hotspot.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource

class MonitorLinkMappingTest {
    @Test fun severityMapsToClosestTimelineFilter() {
        assertEquals(TlSeverity.CRITICAL, tlSeverityFor(OpsSeverity.CRITICAL))
        assertEquals(TlSeverity.ERROR, tlSeverityFor(OpsSeverity.ERROR))
        assertEquals(TlSeverity.WARN, tlSeverityFor(OpsSeverity.WARN))
        assertEquals(TlSeverity.ALL, tlSeverityFor(OpsSeverity.INFO))
        assertEquals(TlSeverity.ALL, tlSeverityFor(OpsSeverity.DEBUG))
    }

    @Test fun everySourceHasATimelineFilter() {
        assertEquals(TlSource.ALL, tlSourceFor(null))
        OpsSource.entries.forEach { src ->
            // الفلتر المقابل يحوي المصدر نفسه فقط: الرابط لا يوسّع ولا يضيّق خارج ما طُلب
            assertEquals(listOf(src), tlSourceFor(src).sources)
        }
    }

    @Test fun criticalFilterIsNarrowerThanError() {
        assertEquals(OpsSeverity.CRITICAL, TlSeverity.CRITICAL.min)
        assertEquals(4, TlSeverity.entries.size)
    }
}
