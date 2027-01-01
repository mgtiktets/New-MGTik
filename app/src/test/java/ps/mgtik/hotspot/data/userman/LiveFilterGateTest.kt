package ps.mgtik.hotspot.data.userman

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.data.userman.LiveFilterGate.Mode

class LiveFilterGateTest {
    @Test fun starts_unverified() = assertEquals(Mode.VERIFY, LiveFilterGate().mode)

    @Test fun matching_non_empty_result_earns_trust() {
        val g = LiveFilterGate()
        assertTrue(g.judge(setOf("*1", "*2"), setOf("*2", "*1"))); assertEquals(Mode.TRUSTED, g.mode)
    }

    @Test fun empty_agreement_proves_nothing() {
        val g = LiveFilterGate()
        assertTrue(g.judge(emptySet(), emptySet())); assertEquals(Mode.VERIFY, g.mode)
    }

    @Test fun filter_that_hides_live_sessions_is_never_used_and_is_switched_off() {
        val g = LiveFilterGate()
        repeat(2) { assertFalse(g.judge(setOf("*1"), emptySet())); assertEquals(Mode.VERIFY, g.mode) }
        assertFalse(g.judge(setOf("*1"), emptySet())); assertEquals(Mode.OFF, g.mode)
    }

    @Test fun filter_returning_live_when_truth_is_empty_is_rejected() {
        assertFalse(LiveFilterGate().judge(emptySet(), setOf("*9")))
    }

    @Test fun a_single_race_does_not_switch_it_off_and_a_later_match_still_trusts() {
        val g = LiveFilterGate()
        assertFalse(g.judge(setOf("*1", "*2"), setOf("*1"))); assertEquals(Mode.VERIFY, g.mode)
        assertTrue(g.judge(setOf("*1"), setOf("*1"))); assertEquals(Mode.TRUSTED, g.mode)
    }

    @Test fun query_failure_switches_off() {
        val g = LiveFilterGate(); g.failed(); assertEquals(Mode.OFF, g.mode)
    }
}
