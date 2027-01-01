package ps.mgtik.hotspot.domain.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoggingConfigAndStoreTest {
    @Test fun parser_reads_rules_actions_and_flags() {
        val rules = LoggingConfigParser.rules(listOf(mapOf(".id" to "*1", "topics" to "info,!debug", "action" to "memory", "prefix" to "", "disabled" to "false", "default" to "true")))
        assertEquals(listOf("info", "!debug"), rules.single().topics); assertTrue(rules.single().builtIn)
        val acts = LoggingConfigParser.actions(listOf(mapOf(".id" to "*2", "name" to "memory", "target" to "memory", "memory-lines" to "1000", "default" to "yes")))
        assertEquals(mapOf("memory-lines" to "1000"), acts.single().props); assertTrue(acts.single().isDefault)
    }

    @Test fun topics_helpers_separate_levels_from_functional_and_ignore_negation_in_bare() {
        val t = LoggingTopics.tokens("hotspot, info ,!debug")
        assertEquals(listOf("hotspot"), LoggingTopics.functional(t)); assertEquals(listOf("info", "!debug"), LoggingTopics.levels(t))
        assertEquals("debug", LoggingTopics.bare("!debug"))
    }

    @Test fun saved_filter_roundtrips_and_corrupt_data_degrades_to_empty() {
        val f = LogFilter(text = "x", username = "ali", source = EventSource.USER_MANAGER, levels = setOf(EventLevel.WARNING), kinds = setOf("AUTH_FAILURE"), periodSeconds = 3600)
        val back = SavedLogFilterCodec.decode(SavedLogFilterCodec.encode(listOf(SavedLogFilter.of("1", "n", f))))
        assertEquals(f, back.single().toFilter())
        assertTrue(SavedLogFilterCodec.decode("{not json").isEmpty()); assertTrue(SavedLogFilterCodec.decode(null).isEmpty())
    }

    @Test fun report_keeps_original_message_and_nearby_events() {
        val e = ev("1", 10, msg = "orig msg", user = "ali", ip = "1.2.3.4")
        val r = LogReport.build(e, "T", "System", "Info", listOf(ev("2", 9, msg = "before")))
        assertTrue("message: orig msg" in r); assertTrue("user: ali" in r); assertTrue("before" in r)
    }

    @Test fun um_capability_matrix_never_claims_unproven_control() {
        val m = UmEventCapabilities.matrix(umTopicObserved = false)
        assertTrue(m.all { it.controllable != Tri.YES })
        assertTrue(m.filter { it.key == UmEventKey.AUTH_OK }.all { it.readableInSystemLog == Tri.UNVERIFIED })
        assertTrue(UmEventCapabilities.matrix(true).first { it.key == UmEventKey.AUTH_OK }.readableInSystemLog == Tri.YES)
    }
}
