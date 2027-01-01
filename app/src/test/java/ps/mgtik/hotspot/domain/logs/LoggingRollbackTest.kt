package ps.mgtik.hotspot.domain.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoggingRollbackTest {
    private val memory = act("*1", "memory", "memory", "memory-lines" to "1000")
    private val before = LoggingConfig(listOf(rule("*A", "info", "memory")), listOf(memory))

    private fun ok(vararg ops: LoggingOp) = ops.map { OpVerification(it, VerifyStatus.VERIFIED) }

    @Test fun add_rule_is_reversed_by_removing_the_new_rule_only() {
        val op = LoggingOp.AddRule(listOf("hotspot", "info"), "memory", "HS")
        val after = LoggingConfig(before.rules + rule("*B", "info,hotspot", "memory", "HS"), before.actions)
        assertEquals(listOf<LoggingOp>(LoggingOp.RemoveRule("*B")), LoggingRollback.inverse(listOf(op), ok(op), before, after))
    }

    @Test fun set_rule_restores_previous_values_of_the_changed_keys() {
        val op = LoggingOp.SetRule("*A", mapOf("disabled" to "yes"))
        val after = LoggingConfig(listOf(rule("*A", "info", "memory", disabled = true)), before.actions)
        assertEquals(listOf<LoggingOp>(LoggingOp.SetRule("*A", mapOf("disabled" to "no"))), LoggingRollback.inverse(listOf(op), ok(op), before, after))
    }

    @Test fun remove_rule_is_re_added_but_a_disabled_one_is_skipped_not_guessed() {
        val op = LoggingOp.RemoveRule("*A")
        val after = LoggingConfig(emptyList(), before.actions)
        assertEquals(listOf<LoggingOp>(LoggingOp.AddRule(listOf("info"), "memory", "")), LoggingRollback.inverse(listOf(op), ok(op), before, after))
        val disabledBefore = LoggingConfig(listOf(rule("*A", "info", "memory", disabled = true)), before.actions)
        assertTrue(LoggingRollback.inverse(listOf(op), ok(op), disabledBefore, after).isEmpty())
    }

    @Test fun set_action_restores_only_properties_that_existed_before() {
        val op = LoggingOp.SetAction("*1", "memory", mapOf("memory-lines" to "500", "memory-stop-on-full" to "yes"))
        val after = LoggingConfig(before.rules, listOf(act("*1", "memory", "memory", "memory-lines" to "500", "memory-stop-on-full" to "yes")))
        assertEquals(listOf<LoggingOp>(LoggingOp.SetAction("*1", "memory", mapOf("memory-lines" to "1000"))), LoggingRollback.inverse(listOf(op), ok(op), before, after))
    }

    @Test fun add_action_is_reversed_and_order_is_reversed_so_rules_go_first() {
        val addAction = LoggingOp.AddAction("remote1", "remote", mapOf("remote" to "10.0.0.1"))
        val addRule = LoggingOp.AddRule(listOf("info"), "remote1", "X")
        val after = LoggingConfig(before.rules + rule("*B", "info", "remote1", "X"), before.actions + act("*2", "remote1", "remote"))
        val inv = LoggingRollback.inverse(listOf(addAction, addRule), ok(addAction, addRule), before, after)
        assertEquals(listOf<LoggingOp>(LoggingOp.RemoveRule("*B"), LoggingOp.RemoveAction("*2", "remote1")), inv)
    }

    @Test fun operations_that_were_not_applied_are_never_reversed() {
        val op = LoggingOp.RemoveRule("*A")
        val res = listOf(OpVerification(op, VerifyStatus.MISSING))
        assertTrue(LoggingRollback.inverse(listOf(op), res, before, before).isEmpty())
    }
}
