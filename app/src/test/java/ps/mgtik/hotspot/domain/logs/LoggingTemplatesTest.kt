package ps.mgtik.hotspot.domain.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LoggingTemplatesTest {
    private val memory = act("*1", "memory", "memory")

    @Test fun without_a_memory_action_every_rule_is_dropped() {
        val cfg = LoggingConfig(emptyList(), listOf(act("*2", "echo", "echo")))
        val p = LoggingTemplates.build(TemplateId.BASIC, caps(cfg))
        assertTrue(p.rules.isEmpty()); assertEquals(4, p.dropped.size); assertNull(p.action)
    }

    @Test fun documented_but_unobserved_topics_are_flagged_unverified() {
        val cfg = LoggingConfig(listOf(rule("*A", "hotspot,info", "memory")), listOf(memory))
        val p = LoggingTemplates.build(TemplateId.HOTSPOT_MONITORING, caps(cfg))
        assertTrue(p.unverified.isEmpty())   // hotspot رُصد في قاعدة قائمة
        val um = LoggingTemplates.build(TemplateId.UM_MONITORING, caps(cfg))
        assertEquals(listOf("account", "radius"), um.unverified)
    }

    @Test fun advanced_template_is_high_impact_and_carries_warnings() {
        val p = LoggingTemplates.build(TemplateId.ADVANCED_DIAGNOSTICS, caps(LoggingConfig(emptyList(), listOf(memory))))
        assertEquals(Impact.HIGH, p.storage); assertEquals(Impact.HIGH, p.perf)
        assertTrue("warn_no_disk_debug" in p.warningKeys)
    }

    @Test fun support_distinguishes_observed_documented_and_unknown() {
        val c = caps(LoggingConfig(listOf(rule("*A", "wireless,info", "memory")), listOf(memory)), observed = setOf("hotspot,info"))
        assertEquals(TopicSupport.OBSERVED, c.support("wireless")); assertEquals(TopicSupport.OBSERVED, c.support("hotspot"))
        assertEquals(TopicSupport.DOCUMENTED, c.support("radius")); assertNull(c.support("made-up-topic"))
    }
}
