package ps.mgtik.hotspot.data.userman

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import ps.mgtik.hotspot.domain.model.LimitationConflictSource
import ps.mgtik.hotspot.domain.model.Profile

class UmLimitationConflictsTest {
    private val profile = Profile(id = "p1", linkedProfileName = "gold", displayNameAr = "ذهبية", rateLimitRxKbps = 1024, rateLimitTxKbps = 2048)
    private val router = UmLimitation(name = "lim-gold", rxKbps = 1024, txKbps = 2048, uptimeSeconds = null, transferBytes = null)

    @Test fun `equal values are not a conflict`() {
        assertNull(UmLimitationConflicts.detect(profile, router, recordedFingerprint = null))
    }

    @Test fun `manual router edit after the app's last write is a conflict`() {
        val recorded = UmFingerprint.of(router)
        val edited = router.copy(rxKbps = 4096)
        val c = UmLimitationConflicts.detect(profile, edited, recorded)
        assertNotNull(c)
        assertEquals(LimitationConflictSource.ROUTER_CHANGED, c!!.source)
        assertEquals(listOf(UmLimitationConflicts.F_RX), c.diffs.map { it.field })
        assertEquals("1024k", c.diffs.single().app)
        assertEquals("4096k", c.diffs.single().router)
    }

    @Test fun `difference without external change is not a conflict (router equals last app write)`() {
        val written = router.copy(rxKbps = 4096)
        assertNull(UmLimitationConflicts.detect(profile, written, UmFingerprint.of(written)))
    }

    @Test fun `untracked limitation with a difference is reported for the user to decide`() {
        val c = UmLimitationConflicts.detect(profile, router.copy(txKbps = 512), recordedFingerprint = null)
        assertEquals(LimitationConflictSource.NOT_TRACKED, c!!.source)
    }

    @Test fun `only the touched fields are compared`() {
        val edited = router.copy(rxKbps = 4096, uptimeSeconds = 7_200L)
        val c = UmLimitationConflicts.detect(profile, edited, UmFingerprint.of(router), only = setOf(UmLimitationConflicts.F_UPTIME))
        assertEquals(listOf(UmLimitationConflicts.F_UPTIME), c!!.diffs.map { it.field })
        assertNull(UmLimitationConflicts.detect(profile, edited, UmFingerprint.of(router), only = setOf(UmLimitationConflicts.F_TX)))
    }
}
