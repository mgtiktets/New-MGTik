package ps.mgtik.hotspot.data.userman

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.core.result.ApiError

class UserManAvailabilityTest {
    @Test fun missingPackageIsNotAnError() =
        assertEquals(UmAvailability.NOT_INSTALLED, umAvailabilityOf(packageInstalled = false, ready = false))

    @Test fun installedButNotReady() =
        assertEquals(UmAvailability.UNAVAILABLE, umAvailabilityOf(packageInstalled = true, ready = false))

    @Test fun ready() =
        assertEquals(UmAvailability.AVAILABLE, umAvailabilityOf(packageInstalled = true, ready = true))

    @Test fun errorsStayDistinct() {
        assertEquals(UmAvailability.PERMISSION_DENIED, umAvailabilityOfError(ApiError.CODE_ROUTER_PERMISSION_DENIED))
        assertEquals(UmAvailability.ROUTER_OFFLINE, umAvailabilityOfError(ApiError.CODE_TIMEOUT))
        assertEquals(UmAvailability.UNSUPPORTED, umAvailabilityOfError(UserManSource.ERR_ROUTER_VERSION_UNKNOWN))
        assertEquals(UmAvailability.CHECK_FAILED, umAvailabilityOfError(ApiError.CODE_ROUTER_REJECTED))
    }
}
