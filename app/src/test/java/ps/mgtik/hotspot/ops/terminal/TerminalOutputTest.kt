package ps.mgtik.hotspot.ops.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class TerminalOutputTest {
    // ── OutputText ──
    @Test fun clipKeepsShortTextAndCutsLongTextAtALineBoundary() {
        assertEquals("abc" to false, OutputText.clip("abc", 10))
        val (cut, truncated) = OutputText.clip("aaaa\nbbbb\ncccc\ndddd", 12)
        assertTrue(truncated); assertEquals("aaaa\nbbbb", cut)
        // سطر واحد أطول من الحد: يُقتطع في منتصفه بدل إسقاطه كله
        val (hard, t2) = OutputText.clip("x".repeat(50), 10)
        assertTrue(t2); assertEquals(10, hard.length)
    }

    @Test fun linesAreNumberedFromOneAndTrailingNewlineAndCrlfAreHandled() {
        assertEquals(listOf(IndexedLine(1, "a"), IndexedLine(2, "b")), OutputText.lines("a\r\nb\n"))
        assertTrue(OutputText.lines("").isEmpty())
    }

    @Test fun filterIsCaseInsensitiveAndKeepsOriginalLineNumbers() {
        val lines = OutputText.lines("alpha\nBeta\ngamma\nBETA two")
        assertEquals(listOf(2, 4), OutputText.filter(lines, "beta").map { it.number })
        assertEquals(4, OutputText.filter(lines, "  ").size)
    }

    @Test fun joinKeepsOriginalOrderRegardlessOfSelectionOrder() {
        val lines = OutputText.lines("l1\nl2\nl3\nl4")
        assertEquals("l1\nl3", OutputText.join(lines, setOf(3, 1)))
        assertEquals("", OutputText.join(lines, emptySet()))
    }

    @Test fun previewReturnsHeadAndTotalCount() {
        val (head, total) = OutputText.preview((1..30).joinToString("\n") { "r$it" }, 12)
        assertEquals(30, total); assertEquals(12, head.lines().size); assertTrue(head.endsWith("r12"))
    }

    // ── ResultView ──
    private fun view(status: String = "SUCCESS", message: String? = null, failures: List<ItemFailure> = emptyList(), output: String = "0 name=a") =
        ResultView("/ip hotspot user set [find] comment=x", status, 1000, 40, message, null, "API", 2, 3, failures, output, false, "c", true)

    @Test fun copyModesProduceTheRightText() {
        val v = view("PARTIAL", "2/3: bad", listOf(ItemFailure("*2", "invalid value")))
        assertEquals("/ip hotspot user set [find] comment=x", v.copyText(CopyMode.COMMAND))
        assertEquals("0 name=a", v.copyText(CopyMode.OUTPUT))
        assertEquals("*2", v.copyText(CopyMode.FAILED_ITEMS))
        val errors = v.copyText(CopyMode.ERRORS)
        assertTrue(errors.contains("2/3: bad")); assertTrue(errors.contains("*2: invalid value"))
        val both = v.copyText(CopyMode.COMMAND_AND_OUTPUT)
        assertTrue(both.startsWith("> /ip hotspot user set")); assertTrue(both.contains("# PARTIAL")); assertTrue(both.contains("# failed *2: invalid value")); assertTrue(both.endsWith("0 name=a"))
    }

    @Test fun emptyModesCanNotBeCopied() {
        val ok = view()
        assertTrue(ok.canCopy(CopyMode.COMMAND)); assertTrue(ok.canCopy(CopyMode.OUTPUT))
        assertFalse(ok.canCopy(CopyMode.ERRORS)); assertFalse(ok.canCopy(CopyMode.FAILED_ITEMS))
        assertFalse(view(output = "").canCopy(CopyMode.OUTPUT))
    }

    @Test fun liveEntryAndPersistedItemProduceTheSameView() {
        val rows = listOf(mapOf("name" to "a", "disabled" to "false"))
        val entry = TerminalEntry(1, "/ip hotspot user print", "/ip hotspot user print", 500, SafetyLevel.READ, EntryPhase.DONE,
            TerminalOutcome(TerminalStatus.SUCCESS, rows, durationMs = 12), correlationId = "c1")
        val live = ResultView.of(entry)
        assertEquals("0 name=a disabled=false", live.output); assertEquals("SUCCESS", live.status); assertFalse(live.changedRouter)
        val saved = ResultView.of(HistoryItem(1, "/ip hotspot user print", 500, "SUCCESS", 12, "c1", output = live.output, hasOutput = true))
        assertEquals(live.output, saved.output); assertEquals(live.copyText(CopyMode.COMMAND_AND_OUTPUT), saved.copyText(CopyMode.COMMAND_AND_OUTPUT))
        assertFalse(saved.changedRouter)
    }

    @Test fun changedRouterIsTrueForWritesAndForUnparseableCommands() {
        fun changed(cmd: String) = ResultView.of(HistoryItem(1, cmd, 0, "SUCCESS", 1)).changedRouter
        assertTrue(changed("/ip hotspot user set name=a comment=x"))
        assertTrue(changed("/ip hotspot user remove a"))
        assertTrue(changed("garbage ???"))
        assertFalse(changed("/system resource print"))
    }

    @Test fun parseErrorEntryShowsTheErrorAsItsMessage() {
        val e = TerminalEntry(1, "remove 3", "remove 3", 0, phase = EntryPhase.PARSE_ERROR, parseError = ParseError.NUMBERS_NOT_SUPPORTED, parseDetail = "3")
        assertEquals("NUMBERS_NOT_SUPPORTED (3)", ResultView.of(e).message)
    }

    @Test fun failedCheckEntryShowsItsDetailAsMessageAndStatus() {
        val e = TerminalEntry(2, "@expect api", "@expect api", 0, phase = EntryPhase.CHECK_FAILED, parseDetail = "expected output to contain \"api\"")
        val v = ResultView.of(e)
        assertEquals("CHECK_FAILED", v.status); assertEquals("expected output to contain \"api\"", v.message)
    }

    // ── grouping / codec ──
    @Test fun historyIsGroupedByLocalDayNewestFirst() {
        val utc = TimeZone.getTimeZone("UTC")
        val day = 24 * 3600 * 1000L
        fun h(id: Long, at: Long) = HistoryItem(id, "c$id", at, "SUCCESS", 1)
        val groups = HistoryGrouping.byDay(listOf(h(4, 3 * day + 5), h(3, 3 * day), h(2, 2 * day + 10), h(1, day)), utc)
        assertEquals(listOf("1970-01-04", "1970-01-03", "1970-01-02"), groups.map { it.first })
        assertEquals(listOf(listOf(4L, 3L), listOf(2L), listOf(1L)), groups.map { g -> g.second.map { it.id } })
    }

    @Test fun failuresCodecRoundTripsAndNeutralisesSeparators() {
        val f = listOf(ItemFailure("*1", "bad value"), ItemFailure("*2", "multi\nline\tmsg"))
        val back = FailuresCodec.decode(FailuresCodec.encode(f))
        assertEquals(listOf(ItemFailure("*1", "bad value"), ItemFailure("*2", "multi line msg")), back)
        assertNull(FailuresCodec.encode(emptyList())); assertTrue(FailuresCodec.decode(null).isEmpty()); assertTrue(FailuresCodec.decode("garbage-without-tab").isEmpty())
    }
}
