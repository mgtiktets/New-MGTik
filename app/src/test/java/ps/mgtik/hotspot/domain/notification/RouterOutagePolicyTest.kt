package ps.mgtik.hotspot.domain.notification

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.model.RouterStatus

class RouterOutagePolicyTest {
    private fun st(state: RouterConnectionState, offline: Boolean = false, loggedOut: Boolean = false) =
        RouterStatus(state = state, offlineMode = offline, loggedOut = loggedOut)

    @Test fun notifiesOnceAfterGraceOfContinuousOutage() {
        val p = RouterOutagePolicy(graceMs = 60_000)
        assertFalse(p.evaluate(st(RouterConnectionState.CONNECTED), 0))
        assertFalse(p.evaluate(st(RouterConnectionState.DISCONNECTED), 1_000))
        assertFalse(p.evaluate(st(RouterConnectionState.DISCONNECTED), 30_000))
        assertTrue(p.evaluate(st(RouterConnectionState.DISCONNECTED), 61_000))
        assertFalse(p.evaluate(st(RouterConnectionState.DISCONNECTED), 120_000))
    }

    @Test fun reconnectAttemptsDoNotResetTheOutageClock() {
        val p = RouterOutagePolicy(graceMs = 60_000)
        p.evaluate(st(RouterConnectionState.CONNECTED), 0)
        p.evaluate(st(RouterConnectionState.CONNECTION_FAILED), 1_000)
        assertFalse(p.evaluate(st(RouterConnectionState.RECONNECTING), 30_000))
        assertTrue(p.evaluate(st(RouterConnectionState.CONNECTION_FAILED), 62_000))
    }

    @Test fun shortBlipDoesNotNotifyAndNextOutageNotifiesAgain() {
        val p = RouterOutagePolicy(graceMs = 60_000)
        p.evaluate(st(RouterConnectionState.CONNECTED), 0)
        p.evaluate(st(RouterConnectionState.DISCONNECTED), 1_000)
        assertFalse(p.evaluate(st(RouterConnectionState.CONNECTED), 10_000))
        p.evaluate(st(RouterConnectionState.DISCONNECTED), 20_000)
        assertTrue(p.evaluate(st(RouterConnectionState.DISCONNECTED), 81_000))
    }

    @Test fun neverConnectedIsNotAnOutage() {
        val p = RouterOutagePolicy(graceMs = 1_000)
        assertFalse(p.evaluate(st(RouterConnectionState.DISCONNECTED), 0))
        assertFalse(p.evaluate(st(RouterConnectionState.DISCONNECTED), 100_000))
    }

    @Test fun offlineModeLogoutAndNotConfiguredResetAndSuppress() {
        val p = RouterOutagePolicy(graceMs = 1_000)
        p.evaluate(st(RouterConnectionState.CONNECTED), 0)
        assertFalse(p.evaluate(st(RouterConnectionState.DISCONNECTED, loggedOut = true), 5_000))
        assertFalse(p.evaluate(st(RouterConnectionState.DISCONNECTED), 10_000)) // wasConnected أُعيد ضبطه
        p.evaluate(st(RouterConnectionState.CONNECTED), 11_000)
        assertFalse(p.evaluate(st(RouterConnectionState.DISCONNECTED, offline = true), 20_000))
        assertFalse(p.evaluate(st(RouterConnectionState.NOT_CONFIGURED), 30_000))
    }
}
