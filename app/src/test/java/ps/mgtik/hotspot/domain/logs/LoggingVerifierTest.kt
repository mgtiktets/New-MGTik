package ps.mgtik.hotspot.domain.logs

import org.junit.Assert.assertEquals
import org.junit.Test

class LoggingVerifierTest {
    private val memory = act("*1", "memory", "memory", "memory-lines" to "1000")
    private val before = LoggingConfig(listOf(rule("*A", "info", "memory")), listOf(memory))

    @Test fun add_rule_verified_only_when_count_increases() {
        val op = LoggingOp.AddRule(listOf("hotspot", "info"), "memory", "HS")
        val after = LoggingConfig(before.rules + rule("*B", "info,hotspot", "memory", "HS"), before.actions)
        assertEquals(VerifyStatus.VERIFIED, LoggingVerifier.verify(listOf(op), before, after).single().status)
        assertEquals(VerifyStatus.MISSING, LoggingVerifier.verify(listOf(op), before, before).single().status)
    }

    @Test fun add_rule_not_fooled_by_preexisting_identical_rule() {
        val op = LoggingOp.AddRule(listOf("info"), "memory", "")
        assertEquals(VerifyStatus.MISSING, LoggingVerifier.verify(listOf(op), before, before).single().status)
    }

    @Test fun set_rule_mismatch_reports_expected_and_actual() {
        val op = LoggingOp.SetRule("*A", mapOf("disabled" to "yes"))
        val r = LoggingVerifier.verify(listOf(op), before, before).single()
        assertEquals(VerifyStatus.MISMATCH, r.status)
        assertEquals("disabled: expected=yes actual=no", r.detail)
        val after = LoggingConfig(listOf(rule("*A", "info", "memory", disabled = true)), before.actions)
        assertEquals(VerifyStatus.VERIFIED, LoggingVerifier.verify(listOf(op), before, after).single().status)
    }

    @Test fun remove_and_set_action_are_checked_against_reread_state() {
        val set = LoggingOp.SetAction("*1", "memory", mapOf("memory-lines" to "500"))
        val after = LoggingConfig(before.rules, listOf(act("*1", "memory", "memory", "memory-lines" to "500")))
        assertEquals(VerifyStatus.VERIFIED, LoggingVerifier.verify(listOf(set), before, after).single().status)
        assertEquals(VerifyStatus.MISMATCH, LoggingVerifier.verify(listOf(set), before, before).single().status)
        val rm = LoggingOp.RemoveRule("*A")
        assertEquals(VerifyStatus.MISMATCH, LoggingVerifier.verify(listOf(rm), before, before).single().status)
        assertEquals(VerifyStatus.VERIFIED, LoggingVerifier.verify(listOf(rm), before, LoggingConfig(emptyList(), before.actions)).single().status)
    }

    @Test fun add_action_checks_target_and_props() {
        val op = LoggingOp.AddAction("remote1", "remote", mapOf("remote" to "10.0.0.9"))
        val good = LoggingConfig(before.rules, before.actions + act("*5", "remote1", "remote", "remote" to "10.0.0.9"))
        val wrong = LoggingConfig(before.rules, before.actions + act("*5", "remote1", "remote", "remote" to "10.0.0.1"))
        assertEquals(VerifyStatus.VERIFIED, LoggingVerifier.verify(listOf(op), before, good).single().status)
        assertEquals(VerifyStatus.MISMATCH, LoggingVerifier.verify(listOf(op), before, wrong).single().status)
        assertEquals(VerifyStatus.MISSING, LoggingVerifier.verify(listOf(op), before, before).single().status)
    }

    @Test fun overall_is_verified_only_if_everything_is() {
        val ok = OpVerification(LoggingOp.RemoveRule("x"), VerifyStatus.VERIFIED)
        val bad = OpVerification(LoggingOp.RemoveRule("y"), VerifyStatus.MISSING)
        assertEquals(ExecState.VERIFIED, LoggingVerifier.overall(listOf(ok, ok)))
        assertEquals(ExecState.NEEDS_REVIEW, LoggingVerifier.overall(listOf(ok, bad)))
        assertEquals(ExecState.NEEDS_REVIEW, LoggingVerifier.overall(emptyList()))
    }
}
