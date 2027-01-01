package ps.mgtik.hotspot.domain.governance

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.data.governance.SnapshotCodec
import ps.mgtik.hotspot.domain.governance.config.ConfigItem

class SnapshotCodecTest {
    @Test fun roundTripKeepsItemsAndArabicText() {
        val items = listOf(ConfigItem("ether1", mapOf("comment" to "مدخل \"رئيسي\""), mapOf("comment" to "a\nb"), ambiguous = true))
        assertEquals(items, SnapshotCodec.decode(SnapshotCodec.encode(items)))
        assertEquals(emptyList<ConfigItem>(), SnapshotCodec.decode(SnapshotCodec.encode(emptyList())))
    }
}
