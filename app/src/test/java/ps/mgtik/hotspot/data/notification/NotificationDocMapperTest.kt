package ps.mgtik.hotspot.data.notification

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.MgtikNotification
import ps.mgtik.hotspot.domain.model.NotificationCategory
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource

/** المرحلة 1: قراءة مستندات Firestore القديمة دون كسر، وكتابة الحقول الجديدة اختيارياً. */
class NotificationDocMapperTest {

    private val legacy: Map<String, Any?> = mapOf(
        "title" to "t", "message" to "m", "category" to "BILLING", "isRead" to true,
        "timestamp" to 5L, "adminUid" to "u1", "targetType" to "INVOICE", "targetId" to "inv-1"
    )

    @Test fun legacyDocumentReadsWithDefaults() {
        val n = NotificationDocMapper.fromMap("PAY-1", legacy, nowFallback = 99L)
        assertEquals("PAY-1", n.id)
        assertEquals(NotificationCategory.BILLING, n.category)
        assertTrue(n.isRead)
        assertEquals(5L, n.timestamp)
        assertEquals(NotificationLevel.INFO, n.level)
        assertEquals(NotificationSource.APP, n.source)
        assertEquals(1, n.repeatCount)
        assertNull(n.status); assertNull(n.targetTab); assertNull(n.refId); assertNull(n.detail); assertNull(n.dedupKey)
    }

    @Test fun numericTimestampOfAnyNumberTypeIsAccepted() {
        assertEquals(7L, NotificationDocMapper.fromMap("x", legacy + ("timestamp" to 7), 0L).timestamp)
    }

    @Test fun missingTimestampUsesFallback() {
        assertEquals(99L, NotificationDocMapper.fromMap("x", legacy - "timestamp", nowFallback = 99L).timestamp)
    }

    @Test fun newFieldsAreParsed() {
        val doc = legacy + mapOf(
            "level" to "ERROR", "source" to "BACKUP", "status" to "FAILED", "targetTab" to "LOG",
            "refId" to "r1", "detail" to "d", "dedupKey" to "K", "repeatCount" to 3L
        )
        val n = NotificationDocMapper.fromMap("x", doc, 0L)
        assertEquals(NotificationLevel.ERROR, n.level)
        assertEquals(NotificationSource.BACKUP, n.source)
        assertEquals("FAILED", n.status)
        assertEquals("LOG", n.targetTab)
        assertEquals("r1", n.refId)
        assertEquals("d", n.detail)
        assertEquals("K", n.dedupKey)
        assertEquals(3, n.repeatCount)
    }

    @Test fun unknownAndLowercaseEnumValuesDoNotBreakTheDocument() {
        val n = NotificationDocMapper.fromMap("x", legacy + mapOf("level" to "FUTURE_LEVEL", "source" to "backup", "category" to "NOPE"), 0L)
        assertEquals(NotificationLevel.INFO, n.level)
        assertEquals(NotificationSource.BACKUP, n.source)
        assertEquals(NotificationCategory.SYSTEM, n.category)
    }

    @Test fun repeatCountBelowOneIsClamped() {
        assertEquals(1, NotificationDocMapper.fromMap("x", legacy + ("repeatCount" to 0), 0L).repeatCount)
    }

    @Test fun toMapOmitsBlankOptionalFieldsAndAlwaysWritesLevelAndSource() {
        val m = NotificationDocMapper.toMap(MgtikNotification(id = "x", title = "t", message = "m", timestamp = 1L, targetType = " "), "u1")
        assertEquals("u1", m["adminUid"])
        assertEquals("INFO", m["level"])
        assertEquals("APP", m["source"])
        assertFalse(m.containsKey("targetType"))
        assertFalse(m.containsKey("targetTab"))
        assertFalse(m.containsKey("detail"))
        assertFalse(m.containsKey("dedupKey"))
    }

    @Test fun roundTripPreservesAllFields() {
        val item = MgtikNotification(
            id = "DK-1", title = "t", message = "m", category = NotificationCategory.SYSTEM, isRead = false, timestamp = 42L,
            targetType = "BACKUP", targetId = "b1", level = NotificationLevel.CRITICAL, source = NotificationSource.BACKUP,
            status = "FAILED", targetTab = "LOG", refId = "r", detail = "d", dedupKey = "K", repeatCount = 4
        )
        val back = NotificationDocMapper.fromMap("DK-1", NotificationDocMapper.toMap(item, "u1"), 0L)
        assertEquals(item.copy(adminUid = "u1"), back)
    }
}
