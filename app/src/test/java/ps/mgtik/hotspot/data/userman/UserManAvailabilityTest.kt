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

    @Test fun radiusEvidenceDoesNotClaimAuthenticationSuccess() {
        val evidence = UmRadiusDiagnostics.from(
            radiusTableReadable = true,
            radiusEntryFound = true,
            nasSecretKnown = true,
            radiusSecretMatches = true,
            hotspotProfilesReadable = true,
            hotspotProfileCount = 2,
            profilesAllUseRadius = true
        )
        assertEquals(UmEvidenceState.VERIFIED, evidence.routerRadiusEntry)
        assertEquals(UmEvidenceState.VERIFIED, evidence.sharedSecret)
        assertEquals(UmEvidenceState.VERIFIED, evidence.hotspotProfiles)
        assertEquals(UmAuthenticationEvidence.NOT_TESTED, evidence.authentication)
        assertEquals(true, evidence.configurationReady)
    }

    @Test fun unreadableRadiusIsNotReportedAsMissingOrHealthy() {
        val evidence = UmRadiusDiagnostics.from(
            radiusTableReadable = false,
            radiusEntryFound = false,
            nasSecretKnown = false,
            radiusSecretMatches = false,
            hotspotProfilesReadable = false,
            hotspotProfileCount = 0,
            profilesAllUseRadius = false
        )
        assertEquals(UmEvidenceState.NOT_READABLE, evidence.routerRadiusEntry)
        assertEquals(UmEvidenceState.NOT_READABLE, evidence.hotspotProfiles)
        assertEquals(UmEvidenceState.UNKNOWN, evidence.sharedSecret)
        assertEquals(false, evidence.configurationReady)
    }

    @Test fun missingRadiusAndUnconfiguredHotspotProfilesAreDistinct() {
        val evidence = UmRadiusDiagnostics.from(
            radiusTableReadable = true,
            radiusEntryFound = false,
            nasSecretKnown = false,
            radiusSecretMatches = false,
            hotspotProfilesReadable = true,
            hotspotProfileCount = 0,
            profilesAllUseRadius = false
        )
        assertEquals(UmEvidenceState.MISSING, evidence.routerRadiusEntry)
        assertEquals(UmEvidenceState.NOT_CONFIGURED, evidence.hotspotProfiles)
        assertEquals(UmAuthenticationEvidence.NOT_TESTED, evidence.authentication)
    }

    @Test fun errorsStayDistinct() {
        assertEquals(UmAvailability.PERMISSION_DENIED, umAvailabilityOfError(ApiError.CODE_ROUTER_PERMISSION_DENIED))
        assertEquals(UmAvailability.ROUTER_OFFLINE, umAvailabilityOfError(ApiError.CODE_TIMEOUT))
        assertEquals(UmAvailability.UNSUPPORTED, umAvailabilityOfError(UserManSource.ERR_ROUTER_VERSION_UNKNOWN))
        assertEquals(UmAvailability.CHECK_FAILED, umAvailabilityOfError(ApiError.CODE_ROUTER_REJECTED))
    }
}
