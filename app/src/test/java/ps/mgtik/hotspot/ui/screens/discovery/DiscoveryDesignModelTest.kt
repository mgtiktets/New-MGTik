package ps.mgtik.hotspot.ui.screens.discovery

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** حواجز المرحلة 1: منطق التصفية/البحث وثوابت البيانات التجريبية (لا محرك هنا). */
class DiscoveryDesignModelTest {
    private val all = DiscoverySampleData.devices
    private val noLabels: (DeviceUi) -> List<String> = { emptyList() }

    @Test fun `sample data covers every identity state and connection state`() {
        assertEquals(IdentState.entries.toSet(), all.map { it.ident }.toSet())
        assertEquals(ConnState.entries.toSet(), all.map { it.conn }.toSet())
    }

    @Test fun `sample ids are unique and parents exist`() {
        assertEquals(all.size, all.map { it.id }.toSet().size)
        all.mapNotNull { it.parentId }.forEach { p -> assertTrue(all.any { it.id == p }) }
    }

    @Test fun `vendor confidence is independent of model confidence`() {
        val netis = all.first { it.vendorRegistered == "Netis Systems" }
        assertEquals(Conf.HIGH, netis.vendorConf)
        assertEquals(Conf.NONE, netis.modelConf)
        assertEquals(null, netis.model)
    }

    @Test fun `vendor alone never yields confirmed kind`() {
        all.filter { it.model == null && it.ident != IdentState.IDENTIFIED }.forEach {
            assertTrue("${it.id} kind must not be CONFIRMED from vendor only", it.kindConf != Conf.CONFIRMED)
        }
    }

    @Test fun `random mac devices never claim a vendor`() {
        all.filter { it.macKind == MacKind.LOCAL_RANDOM }.forEach {
            assertEquals(null, it.vendorRegistered); assertEquals(Conf.NONE, it.vendorConf)
        }
    }

    @Test fun `quick filters select expected devices`() {
        assertTrue(applyQuickFilter(all, QuickFilter.UNKNOWN).all { it.ident == IdentState.UNKNOWN || it.ident == IdentState.FAILED })
        assertTrue(applyQuickFilter(all, QuickFilter.NEW).all { it.isNew })
        assertTrue(applyQuickFilter(all, QuickFilter.ACCESS_POINTS).all { it.kind == Kind.ACCESS_POINT })
        assertTrue(applyQuickFilter(all, QuickFilter.VENDOR_NO_MODEL).all { it.model == null && it.vendorConf.level >= Conf.HIGH.level })
        assertEquals(all.size, applyQuickFilter(all, QuickFilter.ALL).size)
    }

    @Test fun `search matches ip mac vendor and model case-insensitively`() {
        assertTrue(all.any { matchesQuery(it, "192.168.88.10", noLabels) })
        assertTrue(all.any { matchesQuery(it, "08:10:76", noLabels) })
        assertTrue(all.any { matchesQuery(it, "netis", noLabels) })
        assertTrue(all.any { matchesQuery(it, "hex s", noLabels) })
        assertTrue(all.all { matchesQuery(it, "  ", noLabels) })
        assertFalse(all.any { matchesQuery(it, "zzz-no-such", noLabels) })
    }

    @Test fun `topology lines require real evidence`() {
        // خط مؤكد = parentId + linkSource؛ الأب غير المثبت يبقى بلا مصدر
        val linked = all.filter { it.parentId != null }
        assertTrue(linked.any { it.linkSource != null })
        assertTrue(linked.any { it.linkSource == null })
        assertNotNull(all.firstOrNull { it.kind == Kind.ROUTER })
    }

    @Test fun `registered vs actual vendor difference is detected`() {
        val v = DiscoverySampleData.vendors
        assertTrue(v.first { it.oui == "C4:AD:34" }.differs)
        assertFalse(v.first { it.oui == "08:10:76" }.differs)
        assertFalse(v.first { it.macKind == MacKind.LOCAL_RANDOM }.differs)
    }
}
