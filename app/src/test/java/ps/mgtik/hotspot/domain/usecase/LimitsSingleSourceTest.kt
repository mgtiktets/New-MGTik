package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.generation.UserLimits
import ps.mgtik.hotspot.domain.model.Profile

/** مصدر واحد للحدود: ما يُدفع للباقة على الراوتر هو نفسه ما يتوقعه الحاسم عند التحقق (الباقة وحدها، بلا وراثة). */
class LimitsSingleSourceTest {

    private fun resolved(p: Profile) =
        (OperationalSettingsResolver.resolve(p) as OperationalSettingsResolver.Outcome.Ok).settings.limits

    /** ما يدفعه toPackageSpec: limitUptimeSeconds ثم ownTransferBytes. */
    private fun pushed(p: Profile) = UserLimits(p.limitUptimeSeconds, p.ownTransferBytes)

    private fun assertConsistent(p: Profile) = assertEquals(resolved(p), pushed(p))

    @Test fun direct_limits() = assertConsistent(Profile(id = "p", limitUptimeSeconds = 3_600L, limitTransferBytes = 1_048_576L))

    @Test fun legacy_quota_mb_is_seen_by_both_sides() {
        val p = Profile(id = "p", quotaMb = 500)
        assertEquals(500L * 1_048_576L, resolved(p).transferBytes)
        assertConsistent(p)
    }

    @Test fun classification_link_does_not_change_limits() {
        val p = Profile(id = "p", classificationKey = "c", limitUptimeSeconds = 7_200L, limitTransferBytes = 2_097_152L)
        assertEquals(UserLimits(7_200L, 2_097_152L), resolved(p))
        assertEquals(resolved(p), resolved(p.copy(classificationKey = null)))
        assertConsistent(p)
    }

    @Test fun mismatch_between_router_and_package_limits_is_detected() {
        val expected = UserLimits(3_600L, null)
        assertTrue(OperationalSettingsResolver.limitsMatch(expected, 3_600L, null))
        assertTrue(!OperationalSettingsResolver.limitsMatch(expected, 3_600L, 1L))
        assertTrue(!OperationalSettingsResolver.limitsMatch(expected, null, null))
    }
}
