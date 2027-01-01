package ps.mgtik.hotspot.ops.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputToolsTest {

    @Test fun smartQuotesAndNbspAreNormalized() {
        val pasted = "/ip hotspot user add name=“u 1” password=x​"
        assertEquals("/ip hotspot user add name=\"u 1\" password=x", InputNormalizer.normalize(pasted))
    }

    @Test fun windowsLineEndingsAndWinboxPromptAreStripped() {
        val pasted = "[admin@MikroTik] > /ip hotspot user print\r\n[admin@MikroTik] > /system identity print\r\n"
        assertEquals("/ip hotspot user print\n/system identity print\n", InputNormalizer.normalize(pasted))
    }

    @Test fun findBracketIsNotMistakenForPrompt() {
        val line = "[find name=x]"
        assertEquals(line, InputNormalizer.normalize(line))
    }

    @Test fun normalizationIsIdempotent() {
        val once = InputNormalizer.normalize("“x”\r\ny")
        assertEquals(once, InputNormalizer.normalize(once))
    }

    @Test fun commentWithDashesIsLeftUntouched() {
        val line = "/ip hotspot user set a comment=\"a – b\""
        assertEquals(line, InputNormalizer.normalize(line))
    }

    @Test fun appendSeparatesWithNewlineAndKeepsExisting() {
        assertEquals("a\nb", InputNormalizer.append("a", "b"))
        assertEquals("a\nb", InputNormalizer.append("a\n", "\nb\n"))
        assertEquals("b", InputNormalizer.append("  ", "b"))
        assertEquals("a", InputNormalizer.append("a", "   "))
    }

    @Test fun pastingManyCommandsIsAnalyzedLineByLine() {
        val text = InputNormalizer.normalize("/ip hotspot user print\r\n\r\n# note\r\n/ip hotspot user remove u1\r\n/ip hotspot user set 3 comment=x\r\n")
        val a = InputAnalysis.of(text)
        assertEquals(3, a.commandCount)
        assertTrue(a.hasErrors)
        assertEquals(3, a.firstError!!.number)
        assertEquals(ParseError.NUMBERS_NOT_SUPPORTED, a.firstError!!.error)
        assertTrue(a.needsConfirmation) // remove في السطر 2
        assertFalse(a.runnable)
    }

    @Test fun cleanBatchIsRunnable() {
        val a = InputAnalysis.of("/system resource print\n/ip address print")
        assertTrue(a.runnable)
        assertFalse(a.needsConfirmation)
        assertNull(a.firstError)
    }

    @Test fun emptyInputIsEmptyAnalysis() {
        assertTrue(InputAnalysis.of("  \n# only a comment\n").isEmpty)
    }

    @Test fun transcriptShowsRedactedCommandStatusAndRows() {
        val e = TerminalEntry(
            id = 1, raw = "/ip hotspot user add name=a password=secret", display = CommandRedactor.redact("/ip hotspot user add name=a password=secret"),
            startedAtMs = 0, phase = EntryPhase.DONE,
            outcome = TerminalOutcome(TerminalStatus.COMMAND_REJECTED, message = "already have such user", errorCode = "ROUTER_REJECTED", durationMs = 12)
        )
        val t = entryTranscript(e)
        assertTrue(t.startsWith("> /ip hotspot user add name=a password=***"))
        assertTrue(t.contains("COMMAND_REJECTED"))
        assertTrue(t.contains("already have such user"))
        assertFalse(t.contains("secret"))
        val ok = e.copy(display = "/system identity print", outcome = TerminalOutcome(TerminalStatus.SUCCESS, rows = listOf(mapOf("name" to "R 1")), durationMs = 5))
        assertTrue(entryTranscript(ok).contains("name=\"R 1\""))
        assertEquals(2, sessionTranscript(listOf(e, ok)).split("\n\n").size)
    }
}
