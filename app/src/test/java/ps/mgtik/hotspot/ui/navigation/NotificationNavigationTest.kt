package ps.mgtik.hotspot.ui.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.NotificationTarget

class NotificationNavigationTest {
    @Test fun targetsNeedingAnIdRequireIt() {
        listOf(NotificationTarget.INVOICE, NotificationTarget.ORDER, NotificationTarget.USER_DETAIL, NotificationTarget.GENERATION, NotificationTarget.NETWORK_DEVICE).forEach {
            assertFalse(it, isNotificationTargetOpenable(it, null))
            assertFalse(it, isNotificationTargetOpenable(it, " "))
            assertTrue(it, isNotificationTargetOpenable(it, "x1"))
        }
    }

    @Test fun singleScreenTargetsOpenWithoutId() {
        listOf(NotificationTarget.SUPPORT, NotificationTarget.OFFLINE_QUEUE, NotificationTarget.ROUTER_CONNECTION,
            NotificationTarget.BACKUP, NotificationTarget.CLEANUP, NotificationTarget.OPS).forEach { assertTrue(it, isNotificationTargetOpenable(it, null)) }
    }

    @Test fun unknownOrMissingTypeIsNotOpenable() {
        assertFalse(isNotificationTargetOpenable(null, "x"))
        assertFalse(isNotificationTargetOpenable("", "x"))
        assertFalse(isNotificationTargetOpenable("FUTURE_TYPE", "x"))
        assertFalse(isNotificationTargetOpenable(NotificationTarget.UM_SYNC, "x"))
    }

    @Test fun backupTabHintIsConsumedOnce() {
        NotificationTabHint.setBackupTab(NotificationTabs.BACKUP_ROUTER)
        assertEquals(1, NotificationTabHint.consumeBackupTab())
        assertNull(NotificationTabHint.consumeBackupTab())
        NotificationTabHint.setBackupTab(NotificationTabs.BACKUP_UM)
        assertEquals(0, NotificationTabHint.consumeBackupTab())
        NotificationTabHint.setBackupTab("junk")
        assertNull(NotificationTabHint.consumeBackupTab())
        // إشعارات السياسات والصحة تفتح الرئيسية (2)
        NotificationTabHint.setBackupTab(NotificationTabs.BACKUP_HOME)
        assertEquals(2, NotificationTabHint.consumeBackupTab())
    }
}
