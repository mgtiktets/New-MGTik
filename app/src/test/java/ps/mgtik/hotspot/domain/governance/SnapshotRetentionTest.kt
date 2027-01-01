package ps.mgtik.hotspot.domain.governance

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.domain.governance.config.SnapshotRetention
import ps.mgtik.hotspot.domain.governance.config.SnapshotRetention.Candidate

class SnapshotRetentionTest {
    @Test fun keepsManualAndNamedSnapshots() {
        val all = listOf(
            Candidate("manual", 1, "MANUAL", null),
            Candidate("named", 2, "SCHEDULED", "قبل الصيانة"),
            Candidate("old", 3, "SCHEDULED", null),
            Candidate("mid", 4, "SCHEDULED", null),
            Candidate("new", 5, "SCHEDULED", null)
        )
        assertEquals(listOf("old"), SnapshotRetention.expired(all, keep = 2))
    }
}
