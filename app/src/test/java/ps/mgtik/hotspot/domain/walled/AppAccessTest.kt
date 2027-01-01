package ps.mgtik.hotspot.domain.walled

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAccessTest {
    private val app = AppAccess.presets.first().copy(enabled = true)

    @Test fun presetsAreValidAndStartDisabled() {
        assertTrue(AppAccess.presets.all { AppAccess.isValid(it) && !it.enabled })
        assertTrue(AppAccess.rules(AppAccess.presets).isEmpty())
    }

    @Test fun inputIsValidated() {
        assertEquals("whatsapp.net", AppAccess.domain("https://*.WhatsApp.net/x"))
        assertNull(AppAccess.domain("com"))
        assertNull(AppAccess.domain("a.com\" ] /system reboot"))
        assertNull(AppAccess.cidr("0.0.0.0/0"))
        assertNull(AppAccess.port("icmp:1"))
    }

    @Test fun everyIpRuleIsLimitedToListAndPort() {
        AppAccess.rules(listOf(app)).filter { it.path == AppAccess.GARDEN_IP }.forEach {
            assertEquals("mgtik-apps-whatsapp", it.attrs["dst-address-list"])
            assertTrue("dst-port" in it.attrs)
        }
    }

    @Test fun domainRegexIsAnchoredForRouterOs() {
        assertTrue(AppAccess.script(listOf(app)).contains("name~\"(^|\\\\.)whatsapp\\\\.net\\\$\""))
    }

    @Test fun encodingRoundTrips() {
        assertEquals(app, AppAccess.decode(AppAccess.encode(app)))
        assertNull(AppAccess.decode("broken"))
    }

    @Test fun cidrIsWrittenAsRouterStoresIt() {
        assertEquals("10.1.1.0/24", AppAccess.canonical("10.1.1.5/24"))
        assertEquals("1.2.3.4", AppAccess.canonical("1.2.3.4/32"))
        assertEquals("200.0.0.0/8", AppAccess.canonical("200.9.9.9/8"))
    }
}
