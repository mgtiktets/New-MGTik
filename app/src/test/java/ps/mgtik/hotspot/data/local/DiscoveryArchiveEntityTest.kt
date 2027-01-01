package ps.mgtik.hotspot.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ps.mgtik.hotspot.data.local.entity.DiscoveryEntity
import ps.mgtik.hotspot.domain.model.DiscoveryRecord
import ps.mgtik.hotspot.domain.model.DiscoveryStatus
import ps.mgtik.hotspot.domain.model.DiscoveryType

/** كيان الاكتشاف. كيان لقطة الأرشفة في UserArchiveSnapshotEntityTest. */
class DiscoveryArchiveEntityTest {

    @Test
    fun `discovery record round trips`() {
        val r = DiscoveryRecord("missing_u1", DiscoveryType.MISSING, "u1", "card1", DiscoveryStatus.OPEN, "a", "b", null)
        assertEquals(r, DiscoveryEntity.fromDomain(r).toDomainOrNull())
    }

    @Test
    fun `unknown discovery type or status is rejected, not defaulted`() {
        val ok = DiscoveryEntity.fromDomain(DiscoveryRecord("d", DiscoveryType.NULL, "k", "n"))
        assertNull(ok.copy(type = "weird").toDomainOrNull())
        assertNull(ok.copy(status = "weird").toDomainOrNull())
    }
}
