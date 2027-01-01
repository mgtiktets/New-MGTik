package ps.mgtik.hotspot.ops.terminal

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.ops.core.OpsKind
import ps.mgtik.hotspot.ops.core.OpsSeverity

class SchedulesTest {
    // ── rules ──
    @Test fun readOnlyCommandsAndChecksAreSchedulable() {
        assertNull(ScheduleRules.validate("/system resource print\n@expect uptime\n/ip service print where disabled=no"))
    }

    @Test fun anythingThatChangesTheRouterIsRejected() {
        assertEquals(ScheduleRules.Problem.NOT_READ_ONLY, ScheduleRules.validate("/ip hotspot user set [find] comment=x"))
        assertEquals(ScheduleRules.Problem.NOT_READ_ONLY, ScheduleRules.validate("/system resource print\n/system reboot"))
        assertEquals(ScheduleRules.Problem.NOT_READ_ONLY, ScheduleRules.validate("/ip hotspot user remove a"))
    }

    @Test fun otherInvalidInputsAreRejectedWithSpecificReasons() {
        assertEquals(ScheduleRules.Problem.EMPTY, ScheduleRules.validate("# only a comment"))
        assertEquals(ScheduleRules.Problem.HAS_VARIABLES, ScheduleRules.validate("/ip hotspot user print where name={user}"))
        assertEquals(ScheduleRules.Problem.BAD_DIRECTIVE, ScheduleRules.validate("@expect orphan\n/system resource print"))
        assertEquals(ScheduleRules.Problem.PARSE_ERROR, ScheduleRules.validate("print"))
        assertEquals(ScheduleRules.Problem.TOO_MANY_COMMANDS, ScheduleRules.validate((1..11).joinToString("\n") { "/system identity print" }))
        assertEquals(ScheduleRules.Problem.CONTAINS_SECRET, ScheduleRules.validate("/ip hotspot user print where password=abc"))
    }

    // ── due ──
    private fun item(last: Long?, interval: Int = 60, enabled: Boolean = true) = ScheduleItem(1, "t", "/system identity print", interval, enabled, 0, last)

    @Test fun firstRunIsImmediateAndLaterRunsFollowTheIntervalWithSlack() {
        assertTrue(item(null).isDue(0))
        val hour = 60 * 60_000L
        assertFalse(item(0).isDue(hour - ScheduleRules.DUE_SLACK_MS - 1))
        assertTrue(item(0).isDue(hour - ScheduleRules.DUE_SLACK_MS))
        assertFalse(item(null, enabled = false).isDue(Long.MAX_VALUE / 2))
    }

    // ── execution ──
    private fun run(s: ScheduleItem, exec: suspend (TerminalCommand, String) -> TerminalOutcome): ScheduleRunResult {
        var t = 1_000L; var n = 0
        return runBlocking { ScheduleExecution.run(s, "10.0.0.1:8728", { t += 10; t }, { "corr-${++n}" }, exec) }
    }
    private fun ok() = TerminalOutcome(TerminalStatus.SUCCESS, listOf(mapOf("uptime" to "1d")), durationMs = 5)

    @Test fun successKeepsLastOutputButWritesNoHistory() {
        val s = ScheduleItem(1, "health", "/system resource print\n@expect uptime", 15, true, 0)
        val r = run(s) { _, _ -> ok() }
        assertEquals(ScheduleStatus.SUCCESS, r.status)
        assertTrue(r.history.isEmpty())
        assertTrue(r.output.startsWith("> /system resource print")); assertTrue(r.output.contains("uptime=1d"))
        assertEquals(1, r.events.size); assertEquals(null, r.events[0].responseBody)
    }

    @Test fun commandFailureWritesHistoryAndStopsTheSchedule() {
        val s = ScheduleItem(1, "two", "/system identity print\n/system resource print", 15, true, 0)
        var calls = 0
        val r = run(s) { _, _ -> calls++; TerminalOutcome(TerminalStatus.COMMAND_REJECTED, message = "no such command", errorCode = "REJECTED") }
        assertEquals(ScheduleStatus.FAILED, r.status); assertEquals("no such command", r.message)
        assertEquals(1, calls)
        assertEquals("COMMAND_REJECTED", r.history.single().status); assertTrue(r.history.single().batchId!!.startsWith("schedule:1:"))
    }

    @Test fun failedCheckStopsWithHistoryAndAWarnEventNotAnIssue() {
        val s = ScheduleItem(1, "gate", "/system resource print\n@expect api", 15, true, 0)
        val r = run(s) { _, _ -> ok() }
        assertEquals(ScheduleStatus.CHECK_FAILED, r.status)
        assertEquals("CHECK_FAILED", r.history.single().status)
        val ev = r.events.last()
        assertEquals(OpsKind.EVENT, ev.kind); assertEquals(OpsSeverity.WARN, ev.severity); assertEquals("CHECK_FAILED", ev.errorCode)
    }

    @Test fun unreachableRouterIsNotAFailureAndRecordsNothing() {
        val s = ScheduleItem(1, "x", "/system identity print", 15, true, 0)
        for (st in listOf(TerminalStatus.CONNECTION_FAILED, TerminalStatus.TIMEOUT, TerminalStatus.OPERATION_TIMEOUT, TerminalStatus.NOT_SENT)) {
            val r = run(s) { _, _ -> TerminalOutcome(st, message = "down") }
            assertEquals(st.name, ScheduleStatus.UNREACHABLE, r.status)
            assertTrue(r.events.isEmpty()); assertTrue(r.history.isEmpty())
        }
    }

    @Test fun aScheduleThatNoLongerValidatesIsMarkedInvalidAndNeverExecuted() {
        val s = ScheduleItem(1, "bad", "/ip hotspot user remove a", 15, true, 0)
        var called = false
        val r = run(s) { _, _ -> called = true; ok() }
        assertEquals(ScheduleStatus.INVALID, r.status); assertEquals("NOT_READ_ONLY", r.message); assertFalse(called)
    }

    @Test fun savedOutputIsCappedAndViewableAsAResult() {
        val s = ScheduleItem(1, "big", "/system identity print", 15, true, 0)
        val r = run(s) { _, _ -> TerminalOutcome(TerminalStatus.SUCCESS, List(5000) { mapOf("name" to "x".repeat(50)) }) }
        assertTrue(r.output.length <= 64_000)
        val v = ResultView.of(ScheduleItem(1, "big", "b", 15, true, 0, 5, "SUCCESS", null, "> c\n0 name=a"))
        assertEquals("big", v.command); assertEquals("SUCCESS", v.status); assertEquals("> c\n0 name=a", v.output); assertFalse(v.changedRouter)
    }
}
