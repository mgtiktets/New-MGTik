package ps.mgtik.hotspot.domain.support

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ps.mgtik.hotspot.domain.support.SupportUserSource.HOTSPOT
import ps.mgtik.hotspot.domain.support.SupportUserSource.USER_MANAGER

class SupportBehaviorTest {
    private val both = setOf(USER_MANAGER, HOTSPOT)

    @Test fun unset_values_parse_to_legacy_behavior() {
        assertEquals(UsernameTapMode.ASK, UsernameTapMode.parse(null))
        assertEquals(UsernameTapMode.ASK, UsernameTapMode.parse("garbage"))
        assertEquals(VariableSourceMode.ASK, VariableSourceMode.parse(null))
    }

    @Test fun ask_mode_shows_both_options_without_default() {
        assertEquals(TapDecision.Chooser(null), SupportBehavior.resolveTap(UsernameTapMode.ASK, HOTSPOT))
    }

    @Test fun ask_with_default_highlights_default_but_still_shows_chooser() {
        assertEquals(TapDecision.Chooser(HOTSPOT), SupportBehavior.resolveTap(UsernameTapMode.ASK_WITH_DEFAULT, HOTSPOT))
    }

    @Test fun direct_mode_runs_default_without_dialog() {
        assertEquals(TapDecision.Direct(USER_MANAGER), SupportBehavior.resolveTap(UsernameTapMode.DIRECT, USER_MANAGER))
        assertEquals(TapDecision.Direct(HOTSPOT), SupportBehavior.resolveTap(UsernameTapMode.DIRECT, HOTSPOT))
    }

    @Test fun variable_source_is_never_forced_to_um_when_unset() {
        assertEquals(VariableSourceDecision.Ask(listOf(USER_MANAGER, HOTSPOT)), SupportBehavior.resolveVariableSource(VariableSourceMode.ASK, both))
    }

    @Test fun configured_source_is_used_when_available() {
        assertEquals(VariableSourceDecision.Use(HOTSPOT), SupportBehavior.resolveVariableSource(VariableSourceMode.HOTSPOT, both))
        assertEquals(VariableSourceDecision.Use(USER_MANAGER), SupportBehavior.resolveVariableSource(VariableSourceMode.USER_MANAGER, both))
    }

    @Test fun configured_source_unavailable_falls_back_to_asking_or_the_only_option() {
        assertEquals(VariableSourceDecision.Use(HOTSPOT), SupportBehavior.resolveVariableSource(VariableSourceMode.USER_MANAGER, setOf(HOTSPOT)))
        assertEquals(VariableSourceDecision.NoneAvailable, SupportBehavior.resolveVariableSource(VariableSourceMode.HOTSPOT, emptySet()))
    }

    @Test fun hotspot_mapper_has_no_fake_values() {
        val d = SupportSourceMapper.fromHotspot("", "", 0, 10, 20, null)
        assertNull(d.password); assertNull(d.profile); assertNull(d.limitBytes); assertNull(d.periodEndEpochSeconds); assertNull(d.usedUptimeSeconds)
        assertEquals(30L, d.usedBytes)
        assertEquals(500L, SupportSourceMapper.fromHotspot("pw", "p", 500, 0, 0, 60).limitBytes)
    }
}
