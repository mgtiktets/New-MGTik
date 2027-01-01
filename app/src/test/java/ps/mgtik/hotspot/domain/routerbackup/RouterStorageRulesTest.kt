package ps.mgtik.hotspot.domain.routerbackup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterStorageRulesTest {
    @Test fun flash_device_marks_root_volatile_and_defaults_to_flash() {
        val units = RouterStorageRules.units(listOf("flash", "usb1"), listOf(RouterDisk(listOf("/usb1"), 5L, 9L)), 2L, 3L)
        assertTrue(units.first().volatile)
        assertNull(units.first().freeBytes)
        assertEquals("flash", RouterStorageRules.defaultPath(units))
        assertEquals(5L, units.last().freeBytes)
        assertEquals("usb1", RouterStorageRules.unitOf("usb1/a.backup", units)?.path)
    }

    @Test fun plain_device_uses_root() {
        val units = RouterStorageRules.units(emptyList(), emptyList(), 2L, 3L)
        assertEquals("", RouterStorageRules.defaultPath(units))
        assertEquals(2L, units.single().freeBytes)
        assertEquals("a", RouterStorageRules.join("", "a"))
    }
}
