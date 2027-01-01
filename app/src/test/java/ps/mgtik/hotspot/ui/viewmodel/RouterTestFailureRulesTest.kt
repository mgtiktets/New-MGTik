package ps.mgtik.hotspot.ui.viewmodel

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.core.result.ApiError

/** المهمة 6 (S2): أي خطوة اختبار تفشل لكل سبب. */
class RouterTestFailureRulesTest {
    private val S = TestStepStatus.SUCCESS
    private val E = TestStepStatus.ERROR
    private val I = TestStepStatus.IDLE

    @Test fun unreachablePortClosedTimeoutAndConnectionFailedFailAtReachWithAuthNotRun() {
        listOf(ApiError.CODE_ROUTER_HOST_UNREACHABLE, ApiError.CODE_ROUTER_PORT_CLOSED, ApiError.CODE_TIMEOUT, ApiError.CODE_NETWORK_UNAVAILABLE, null)
            .forEach { assertEquals(it.toString(), listOf(E, I, I), RouterTestFailureRules.statuses(it)) }
    }

    @Test fun restUnavailableTlsAndAuthFailAtAuthenticationWithReachSucceeded() {
        listOf(ApiError.CODE_ROUTER_REST_UNAVAILABLE, ApiError.CODE_ROUTER_AUTH_FAILED, ApiError.CODE_ROUTER_SSL_UNTRUSTED)
            .forEach { assertEquals(it, listOf(S, E, I), RouterTestFailureRules.statuses(it)) }
    }

    @Test fun serverErrorAfterConnectionKeepsReachSucceeded() =
        assertEquals(listOf(S, I, E), RouterTestFailureRules.statuses("ERR_HTTP_FAILED (503)"))

    @Test fun insufficientPermissionsFailAtRead() =
        assertEquals(listOf(S, S, E), RouterTestFailureRules.statuses(ApiError.CODE_ROUTER_PERMISSION_DENIED))
}
