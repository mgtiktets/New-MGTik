package ps.mgtik.hotspot.domain.notification

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.NotificationLevel
import ps.mgtik.hotspot.domain.model.NotificationSource

class NotificationPolicyTest {
    private val allOff = NotificationPolicy.Settings(false, false, false, false, false)

    @Test fun criticalIsNeverSuppressed() {
        NotificationSource.values().forEach { assertTrue(NotificationPolicy.showInTray(NotificationLevel.CRITICAL, it, allOff)) }
    }

    @Test fun defaultsShowEverything() {
        NotificationLevel.values().forEach { l ->
            NotificationSource.values().forEach { s -> assertTrue(NotificationPolicy.showInTray(l, s, NotificationPolicy.Settings())) }
        }
    }

    @Test fun levelTogglesGateTheirLevelsOnly() {
        val s = NotificationPolicy.Settings(errors = false)
        assertFalse(NotificationPolicy.showInTray(NotificationLevel.ERROR, NotificationSource.APP, s))
        assertTrue(NotificationPolicy.showInTray(NotificationLevel.WARNING, NotificationSource.APP, s))
        val s2 = NotificationPolicy.Settings(successInfo = false)
        assertFalse(NotificationPolicy.showInTray(NotificationLevel.SUCCESS, NotificationSource.APP, s2))
        assertFalse(NotificationPolicy.showInTray(NotificationLevel.INFO, NotificationSource.APP, s2))
    }

    @Test fun sourceTogglesGateTheirSourceOnly() {
        val s = NotificationPolicy.Settings(backup = false)
        assertFalse(NotificationPolicy.showInTray(NotificationLevel.ERROR, NotificationSource.BACKUP, s))
        assertTrue(NotificationPolicy.showInTray(NotificationLevel.ERROR, NotificationSource.CLEANUP, s))
        assertTrue(NotificationPolicy.showInTray(NotificationLevel.CRITICAL, NotificationSource.BACKUP, s))
    }
}
