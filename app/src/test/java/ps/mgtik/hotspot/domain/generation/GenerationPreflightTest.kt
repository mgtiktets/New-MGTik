package ps.mgtik.hotspot.domain.generation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.generation.GenerationPreflight.Code
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner.Options
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner.PasswordMode

class GenerationPreflightTest {
    private fun run(o: Options, profiles: Set<String>? = setOf("gold"), servers: Set<String>? = setOf("hs1"), names: Collection<String>? = emptyList()): List<GenerationPreflight.Advisory> {
        val plan = HotspotGenerationPlanner.plan(o, emptySet())
        return GenerationPreflight.check(o, plan, profiles, servers, names)
    }

    private val base = Options(count = 5, prefix = "u", profile = "gold")

    @Test fun clean_options_give_no_advisories() = assertTrue(run(base).isEmpty())

    @Test fun unknown_profile_or_server_blocks_only_when_lists_are_loaded() {
        val a = run(base.copy(profile = "nope", server = "x"))
        assertEquals(setOf(Code.PROFILE_UNKNOWN, Code.SERVER_UNKNOWN), a.map { it.code }.toSet())
        assertTrue(GenerationPreflight.blocked(a))
        assertTrue(run(base.copy(profile = "nope"), profiles = null).isEmpty())
        assertTrue(run(base.copy(profile = "nope"), profiles = emptySet()).isEmpty())
        assertTrue(run(base.copy(server = "x"), servers = null).isEmpty())
        assertTrue(run(base.copy(server = ""), servers = setOf("hs1")).isEmpty())
    }

    @Test fun prefix_in_use_counts_existing_names_case_insensitively_and_warns() {
        val a = run(base, names = listOf("U0001", "u0002", "other")).single()
        assertEquals(Code.PREFIX_IN_USE, a.code); assertEquals(2, a.number); assertFalse(GenerationPreflight.blocked(listOf(a)))
        assertTrue(run(base, names = null).isEmpty())
    }

    @Test fun weak_password_modes_warn_with_facts() {
        assertEquals(Code.PASSWORD_SAME_AS_USERNAME, run(base.copy(passwordMode = PasswordMode.SAME_AS_USERNAME)).single().code)
        assertTrue(run(base.copy(count = 19, passwordMode = PasswordMode.FIXED, fixedPassword = "abc123")).isEmpty())
        assertEquals(Code.FIXED_PASSWORD_MANY, run(base.copy(count = 20, passwordMode = PasswordMode.FIXED, fixedPassword = "abc123")).single().code)
    }

    @Test fun invalid_plan_yields_nothing() {
        val o = base.copy(count = 0)
        assertTrue(GenerationPreflight.check(o, HotspotGenerationPlanner.plan(o, emptySet()), setOf("x"), null, null).isEmpty())
        assertTrue(GenerationPreflight.check(o, null, null, null, null).isEmpty())
    }
}
