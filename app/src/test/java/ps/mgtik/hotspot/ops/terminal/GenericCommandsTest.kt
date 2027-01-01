package ps.mgtik.hotspot.ops.terminal

import org.junit.Assert.assertEquals
import org.junit.Test

class GenericCommandsTest {
    @Test fun pingIsReadOnlyAndBounded() {
        val cmd = (RouterOsCommandParser.parse("/ping address=8.8.8.8") as ParseResult.Ok).command
        assertEquals(SafetyLevel.READ, CommandSafety.classify(cmd).level)
        assertEquals("4", GenericCommands.bounded(cmd.path, mapOf("address" to "8.8.8.8"))["count"])
        assertEquals("2", GenericCommands.bounded(cmd.path, mapOf("count" to "2"))["count"])
    }
}
