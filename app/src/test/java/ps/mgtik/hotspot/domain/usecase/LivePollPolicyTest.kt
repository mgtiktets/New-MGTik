package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test

class LivePollPolicyTest {
    @Test fun fast_router_keeps_the_base_interval() = assertEquals(15_000L, LivePollPolicy.nextDelayMs(800, 0))
    @Test fun slow_read_doubles_into_the_interval() = assertEquals(40_000L, LivePollPolicy.nextDelayMs(20_000, 0))
    @Test fun failures_back_off_exponentially_then_cap() {
        assertEquals(30_000L, LivePollPolicy.nextDelayMs(1_000, 1))
        assertEquals(60_000L, LivePollPolicy.nextDelayMs(1_000, 2))
        assertEquals(120_000L, LivePollPolicy.nextDelayMs(1_000, 3))
        assertEquals(120_000L, LivePollPolicy.nextDelayMs(1_000, 9))
    }
    @Test fun very_slow_read_is_capped() = assertEquals(120_000L, LivePollPolicy.nextDelayMs(90_000, 0))
    @Test fun negative_duration_is_treated_as_zero() = assertEquals(15_000L, LivePollPolicy.nextDelayMs(-5, 0))
}
