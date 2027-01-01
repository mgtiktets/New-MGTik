package ps.mgtik.hotspot.domain.governance

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.domain.governance.maintenance.HealthReport
import ps.mgtik.hotspot.domain.routerhealth.*

class HealthReportTest {
    @Test fun unreadValuesAreNeutralAndThresholdsApply() {
        val report = HealthReport.build(
            RouterHealthSnapshot(
                readAtMs = 0, system = Reading.notTested(),
                resources = Reading.ok(ResourceInfo(96, 4, null, null, null)),
                temperatureC = Reading.unsupported(), voltageV = Reading.failed(),
                interfaces = Reading.notTested(), services = emptyMap(), hardware = Reading.notTested()
            )
        )
        assertEquals(Level.CRIT, report[0].level)
        assertEquals(List(5) { Level.NEUTRAL }, report.drop(1).map { it.level })
    }
}
