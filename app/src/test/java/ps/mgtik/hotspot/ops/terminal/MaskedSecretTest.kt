package ps.mgtik.hotspot.ops.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MaskedSecretTest {
    @Test fun maskedSecretFromHistoryCannotRun() {
        val r = RouterOsCommandParser.parse(CommandRedactor.redact("/ip hotspot user add name=a password=topsecret"))
        assertEquals(ParseError.MASKED_SECRET, (r as ParseResult.Err).error)
    }

    @Test fun ordinaryAsterisksAreAllowed() {
        assertTrue(RouterOsCommandParser.parse("/ip hotspot user add name=a comment=***") is ParseResult.Ok)
    }
}
