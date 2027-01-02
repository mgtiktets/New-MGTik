package ps.mgtik.hotspot.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test

class HotspotArchivePagingTest {
    @Test fun next_page_increases_by_one_page() {
        assertEquals(100, nextArchiveLimit(50))
    }

    @Test fun next_page_saturates_at_integer_maximum() {
        assertEquals(Int.MAX_VALUE, nextArchiveLimit(Int.MAX_VALUE - 10))
        assertEquals(Int.MAX_VALUE, nextArchiveLimit(Int.MAX_VALUE))
    }

    @Test fun invalid_negative_limit_is_recovered_safely() {
        assertEquals(Int.MAX_VALUE, nextArchiveLimit(-1))
    }
}
