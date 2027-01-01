package ps.mgtik.hotspot.data.userman

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** سقف الاحتفاظ بسجل جلسات لم يُتحقق منه: فشل قصير لا يمسح شيئاً، وغياب طويل يمنع الادعاء بأن الجلسات قائمة. */
class LiveRegistryExpiryTest {
    private val t0 = 1_000_000L
    @Test fun short_failure_keeps_the_registry() =
        assertFalse(LiveSessionRegistry.isUnverifiableTooLong(t0, t0 + 60_000))
    @Test fun exactly_at_the_limit_is_still_kept() =
        assertFalse(LiveSessionRegistry.isUnverifiableTooLong(t0, t0 + LiveSessionRegistry.MAX_UNVERIFIED_MS))
    @Test fun beyond_the_limit_expires() =
        assertTrue(LiveSessionRegistry.isUnverifiableTooLong(t0, t0 + LiveSessionRegistry.MAX_UNVERIFIED_MS + 1))
    @Test fun no_previous_success_has_nothing_to_expire() =
        assertFalse(LiveSessionRegistry.isUnverifiableTooLong(null, t0 + 999_999_999))
}
