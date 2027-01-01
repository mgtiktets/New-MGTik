package ps.mgtik.hotspot.domain.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoggingPlannerTest {
    private val memory = act("*1", "memory", "memory", "memory-lines" to "1000", default = true)
    private val cfg = LoggingConfig(listOf(rule("*A", "info", "memory"), rule("*B", "error", "memory")), listOf(memory))

    @Test fun basic_template_adds_only_missing_rules() {
        val c = caps(cfg)
        val cs = LoggingPlanner.fromTemplate(LoggingTemplates.build(TemplateId.BASIC, c), cfg, c)
        assertEquals(listOf("warning", "critical"), cs.ops.filterIsInstance<LoggingOp.AddRule>().map { it.topics.single() })
        assertEquals(listOf("info", "error"), cs.alreadyPresent)
        assertTrue(cs.canApply)
    }

    @Test fun template_never_removes_or_replaces_existing_settings() {
        val c = caps(cfg)
        for (id in TemplateId.values()) {
            val cs = LoggingPlanner.fromTemplate(LoggingTemplates.build(id, c), cfg, c)
            assertTrue(id.name, cs.ops.none { it is LoggingOp.RemoveRule || it is LoggingOp.RemoveAction || it is LoggingOp.SetRule })
        }
    }

    @Test fun rule_to_unknown_action_is_blocking() {
        val cs = LoggingPlanner.assess(listOf(LoggingOp.AddRule(listOf("hotspot", "info"), "nope", "")), cfg)
        assertFalse(cs.canApply)
        assertEquals(RiskKey.UNKNOWN_ACTION, cs.errors.single().key)
    }

    @Test fun empty_topics_is_blocking() {
        assertFalse(LoggingPlanner.assess(listOf(LoggingOp.AddRule(emptyList(), "memory", "")), cfg).canApply)
    }

    @Test fun removing_action_used_by_rules_is_blocked_unless_rules_removed_too() {
        val blocked = LoggingPlanner.assess(listOf(LoggingOp.RemoveAction("*1", "memory")), cfg)
        assertTrue(blocked.errors.any { it.key == RiskKey.ACTION_IN_USE })
        assertTrue(blocked.errors.any { it.key == RiskKey.DEFAULT_ACTION })
        val custom = LoggingConfig(listOf(rule("*A", "info", "mine")), listOf(act("*9", "mine", "memory")))
        assertTrue(LoggingPlanner.assess(listOf(LoggingOp.RemoveAction("*9", "mine")), custom).errors.any { it.key == RiskKey.ACTION_IN_USE })
        assertTrue(LoggingPlanner.assess(listOf(LoggingOp.RemoveRule("*A"), LoggingOp.RemoveAction("*9", "mine")), custom).errors.isEmpty())
    }

    @Test fun debug_rule_raises_warning_and_high_impact() {
        val cs = LoggingPlanner.assess(listOf(LoggingOp.AddRule(listOf("hotspot", "debug"), "memory", "")), cfg)
        assertTrue(cs.warnings.any { it.key == RiskKey.DEBUG_ENABLED })
        assertEquals(Impact.HIGH, cs.storage)
        assertTrue(cs.canApply)
    }

    @Test fun disk_target_is_flagged() {
        val c = LoggingConfig(emptyList(), listOf(act("*2", "disk", "disk")))
        val cs = LoggingPlanner.assess(listOf(LoggingOp.AddRule(listOf("info"), "disk", "")), c)
        assertTrue(cs.warnings.any { it.key == RiskKey.DISK_TARGET })
        assertEquals(Impact.HIGH, cs.storage)
    }

    @Test fun overlapping_rules_on_same_action_warn_but_identical_do_not() {
        val c = LoggingConfig(listOf(rule("*A", "hotspot", "memory")), listOf(memory))
        assertTrue(LoggingPlanner.assess(listOf(LoggingOp.AddRule(listOf("hotspot", "info"), "memory", "")), c).warnings.any { it.key == RiskKey.OVERLAP })
        assertTrue(LoggingPlanner.overlapping(c, listOf("hotspot"), "memory").isEmpty())
    }

    @Test fun duplicates_are_found_by_topic_set_and_action() {
        val c = LoggingConfig(listOf(rule("*A", "info,hotspot", "memory"), rule("*B", "hotspot,info", "memory"), rule("*C", "info", "memory")), listOf(memory))
        assertEquals(setOf("*A", "*B"), LoggingPlanner.duplicates(c).single().map { it.id }.toSet())
    }

    @Test fun storage_template_lowers_memory_lines_only_when_above_target() {
        val c = caps(cfg)
        val lower = LoggingPlanner.fromTemplate(LoggingTemplates.build(TemplateId.STORAGE_OPTIMIZATION, c), cfg, c)
        val op = lower.ops.single() as LoggingOp.SetAction
        assertEquals(mapOf("memory-lines" to "500"), op.props)
        assertTrue(lower.warnings.any { it.key == RiskKey.LOWERS_HISTORY })

        val small = LoggingConfig(cfg.rules, listOf(act("*1", "memory", "memory", "memory-lines" to "300")))
        val none = LoggingPlanner.fromTemplate(LoggingTemplates.build(TemplateId.STORAGE_OPTIMIZATION, caps(small)), small, caps(small))
        assertTrue(none.isEmpty)
    }

    @Test fun remote_action_requires_address_and_target_must_be_known() {
        assertTrue(LoggingPlanner.assess(listOf(LoggingOp.AddAction("r", "remote", emptyMap())), cfg).errors.any { it.key == RiskKey.REMOTE_NEEDS_ADDRESS })
        assertTrue(LoggingPlanner.assess(listOf(LoggingOp.AddAction("x", "syslog9", emptyMap())), cfg).errors.any { it.key == RiskKey.BAD_TARGET })
        assertTrue(LoggingPlanner.assess(listOf(LoggingOp.AddAction("memory", "memory", emptyMap())), cfg).errors.any { it.key == RiskKey.DUPLICATE_ACTION })
        assertTrue(LoggingPlanner.assess(listOf(LoggingOp.AddAction("r", "remote", mapOf("remote" to "10.0.0.9"))), cfg).canApply)
    }

    @Test fun stale_reference_is_blocking() {
        assertTrue(LoggingPlanner.assess(listOf(LoggingOp.SetRule("*ZZ", mapOf("disabled" to "yes"))), cfg).errors.any { it.key == RiskKey.STALE_REFERENCE })
    }

    @Test fun values_equal_normalizes_booleans_and_topic_order() {
        assertTrue(LoggingPlanner.valuesEqual("disabled", "true", "yes"))
        assertTrue(LoggingPlanner.valuesEqual("topics", "info,hotspot", "hotspot,info"))
        assertFalse(LoggingPlanner.valuesEqual("memory-lines", "1000", "500"))
    }
}
