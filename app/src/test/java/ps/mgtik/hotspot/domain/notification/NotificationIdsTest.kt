package ps.mgtik.hotspot.domain.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** المرحلة 2: معرّفات حتمية بلا تكرار عند إعادة المحاولة، وصالحة كمعرّف مستند Firestore. */
class NotificationIdsTest {

    private fun ev(eventId: String? = null, dedupKey: String? = null) =
        AppEvent(title = "t", message = "m", eventId = eventId, dedupKey = dedupKey)

    @Test fun explicitSafeIdIsKeptAsIs() {
        assertEquals("PAY-123", NotificationIds.resolve(ev(eventId = "PAY-123")))
        assertEquals("QCF-abc_9", NotificationIds.resolve(ev(eventId = "QCF-abc_9")))
    }

    @Test fun unsafeExplicitIdIsSanitizedDeterministically() {
        val a = NotificationIds.resolve(ev(eventId = "GEN/1 x"))
        assertFalse(a.contains("/"))
        assertFalse(a.contains(" "))
        assertEquals(a, NotificationIds.resolve(ev(eventId = "GEN/1 x")))
    }

    @Test fun dedupKeyDerivesStableId() {
        assertEquals("DK-BKP-FAIL-slot1", NotificationIds.resolve(ev(dedupKey = "BKP-FAIL-slot1")))
        assertEquals(NotificationIds.resolve(ev(dedupKey = "BKP-FAIL-slot1")), NotificationIds.resolve(ev(dedupKey = "BKP-FAIL-slot1")))
    }

    @Test fun dedupKeysDifferingOnlyByUnsafeCharsDoNotCollide() {
        assertNotEquals(NotificationIds.fromDedupKey("a/b"), NotificationIds.fromDedupKey("a_b"))
    }

    @Test fun explicitIdWinsOverDedupKey() {
        assertEquals("PAY-1", NotificationIds.resolve(ev(eventId = "PAY-1", dedupKey = "K")))
    }

    @Test fun blankExplicitIdFallsBackToDedupKey() {
        assertEquals("DK-K", NotificationIds.resolve(ev(eventId = "  ", dedupKey = "K")))
    }

    @Test fun randomFallbackUsesInjectedSuffix() {
        assertEquals("EVT-abc", NotificationIds.resolve(ev(), random = { "abc" }))
    }

    @Test fun veryLongKeysStayWithinFirestoreFriendlyLength() {
        val id = NotificationIds.fromDedupKey("k".repeat(300))
        assertTrue(id.length <= 140)
        assertFalse(id.contains("/"))
    }
}
