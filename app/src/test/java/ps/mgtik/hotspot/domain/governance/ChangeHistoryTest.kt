package ps.mgtik.hotspot.domain.governance

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.domain.governance.config.*

class ChangeHistoryTest {
    private val normalizer = ConfigNormalizer { "x" }
    private fun snapshot(at: Long, status: SectionStatus, vararg names: String): ConfigSnapshot {
        val id = SectionId.INTERFACES
        val items = normalizer.normalize(id, names.map { mapOf("name" to it) })
        return ConfigSnapshot("SN", "6.49.23", at, CaptureReason.MANUAL, setOf(id), mapOf(id to ConfigSection(id, status, items)))
    }

    @Test fun failedReadDoesNotHideOrInventChanges() {
        val history = ChangeHistory.build(listOf(
            snapshot(3, SectionStatus.CAPTURED, "a", "b"),
            snapshot(1, SectionStatus.CAPTURED, "a"),
            snapshot(2, SectionStatus.FAILED)
        ))
        val entry = history.single()
        assertEquals(ChangeType.ADDED, entry.change.type)
        assertEquals(1L to 3L, entry.afterMs to entry.detectedMs)
    }
}
