package ps.mgtik.hotspot.domain.generation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.domain.generation.HotspotGenerationPlanner.Options

class GenerationTemplatesTest {
    private val base = Options(
        count = 25, prefix = "wf", profile = "1GB", server = "hs1", comment = "دفعة", limitUptime = "1d", limitBytesTotal = "500M",
        passwordMode = HotspotGenerationPlanner.PasswordMode.FIXED, fixedPassword = "x"
    )

    @Test fun templates_change_only_the_pattern_and_keep_operation_decisions() {
        for (t in GenerationTemplate.values()) {
            val o = t.applyTo(base)
            assertEquals(t.name, base.count, o.count); assertEquals(base.profile, o.profile); assertEquals(base.server, o.server)
            assertEquals(base.comment, o.comment); assertEquals(base.limitUptime, o.limitUptime); assertEquals(base.limitBytesTotal, o.limitBytesTotal)
            assertEquals(base.prefix, o.prefix)
        }
        assertEquals("user", GenerationTemplate.SERIAL_SIMPLE.applyTo(base.copy(prefix = "")).prefix)
    }

    @Test fun every_template_yields_a_valid_plan_with_unique_names() {
        for (t in GenerationTemplate.values()) {
            val plan = HotspotGenerationPlanner.plan(t.applyTo(base), emptySet())
            assertTrue("${t.name}: ${plan.errors}", plan.valid)
            assertEquals(t.name, base.count, plan.credentials.map { it.username }.toSet().size)
        }
    }

    @Test fun recents_never_store_fixed_password_dedupe_ignoring_count_and_cap() {
        var l = GenerationRecents.push(emptyList(), base, 1L, newId = { "a" })
        assertEquals("", l.single().options.fixedPassword)
        l = GenerationRecents.push(l, base.copy(count = 99), 2L, newId = { "b" })
        assertEquals(1, l.size); assertEquals(99, l[0].options.count)
        for (i in 1..15) l = GenerationRecents.push(l, base.copy(prefix = "p$i"), 10L + i, newId = { "id$i" })
        assertEquals(GenerationRecents.MAX, l.size); assertEquals("p15", l.first().options.prefix)
    }

    @Test fun recents_round_trip_through_the_favorites_codec() {
        val l = GenerationRecents.push(emptyList(), base, 5L, newId = { "a" })
        assertEquals(l, GenerationFavoriteCodec.decode(GenerationFavoriteCodec.encode(l)))
    }
}
