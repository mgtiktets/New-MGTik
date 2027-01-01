package ps.mgtik.hotspot.data.local

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.data.local.entity.BatchItemEntity
import ps.mgtik.hotspot.domain.generation.StagedVoucher
import ps.mgtik.hotspot.domain.generation.VoucherState

class BatchItemEntityTest {
    private fun item(state: String) = BatchItemEntity("b", 1, "u", "p", state, null)

    @Test fun export_words_are_stable_across_both_paths() {
        assertEquals("CREATED", item(VoucherState.ROUTER_OK.name).exportState)
        assertEquals("CREATED", item(VoucherState.CLOUD_OK.name).exportState)
        assertEquals("FAILED", item(VoucherState.ROUTER_FAILED.name).exportState)
        assertEquals("PENDING", item(VoucherState.PENDING.name).exportState)
        assertEquals("PENDING", item("garbage").exportState)
    }

    @Test fun staged_roundtrip_keeps_state_and_error() {
        val v = StagedVoucher("E1", 7, "u7", "p7", VoucherState.ROUTER_FAILED, "ERR")
        assertEquals(v, BatchItemEntity.fromStaged(v).toStaged())
    }

    @Test fun unknown_state_reads_as_pending() {
        assertEquals(VoucherState.PENDING, item("garbage").toStaged().state)
    }
}
