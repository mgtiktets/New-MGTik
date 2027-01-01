package ps.mgtik.hotspot.ops.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouterOsCommandParserTest {

    private fun ok(line: String): TerminalCommand = (RouterOsCommandParser.parse(line) as? ParseResult.Ok)?.command
        ?: error("expected Ok for: $line -> ${RouterOsCommandParser.parse(line)}")

    private fun err(line: String): ParseError = (RouterOsCommandParser.parse(line) as? ParseResult.Err)?.error
        ?: error("expected Err for: $line")

    @Test fun printWithSpacedPathAndWhere() {
        val c = ok("/ip hotspot user print where name=test") as TerminalCommand.Print
        assertEquals("/ip/hotspot/user", c.path)
        assertEquals(mapOf("name" to "test"), c.query)
    }

    @Test fun printWithSlashPathAndFlags() {
        val c = ok("/ip/hotspot/user/print detail without-paging") as TerminalCommand.Print
        assertEquals("/ip/hotspot/user", c.path)
        assertTrue(c.query.isEmpty())
    }

    @Test fun printProplistAndCountOnly() {
        val c = ok("/interface print proplist=name,type count-only") as TerminalCommand.Print
        assertEquals(listOf("name", "type"), c.props)
        assertTrue(c.countOnly)
    }

    @Test fun addWithQuotedValue() {
        val c = ok("/ip hotspot user add name=u1 password=\"p w\" comment=\"hello world\"") as TerminalCommand.Add
        assertEquals(mapOf("name" to "u1", "password" to "p w", "comment" to "hello world"), c.attrs)
    }

    @Test fun setByNameAndById() {
        val a = ok("/ip hotspot user set u1 comment=x") as TerminalCommand.Update
        assertEquals(Target.Refs(listOf("u1")), a.target)
        val b = ok("/ip hotspot user set *1D disabled=yes") as TerminalCommand.Update
        assertEquals(Target.Refs(listOf("*1D")), b.target)
        val c = ok("/ip hotspot user set numbers=u1 comment=x") as TerminalCommand.Update
        assertEquals(Target.Refs(listOf("u1")), c.target)
    }

    @Test fun setWithFind() {
        val c = ok("/ip hotspot user set [find name=u1] comment=x") as TerminalCommand.Update
        assertEquals(Target.Find(mapOf("name" to "u1")), c.target)
        assertEquals(mapOf("comment" to "x"), c.attrs)
    }

    @Test fun singletonSetHasNoTarget() {
        val c = ok("/system identity set name=R1") as TerminalCommand.Update
        assertEquals("/system/identity", c.path)
        assertEquals(null, c.target)
    }

    @Test fun removeEnableDisableResetCounters() {
        assertTrue(ok("/ip hotspot user remove u1") is TerminalCommand.Remove)
        assertEquals(true, (ok("/ip hotspot user disable u1") as TerminalCommand.Toggle).disabled)
        assertEquals(false, (ok("/ip hotspot user enable [find name=u1]") as TerminalCommand.Toggle).disabled)
        val a = ok("/ip hotspot user reset-counters u1") as TerminalCommand.Action
        assertEquals("reset-counters", a.action)
    }

    @Test fun genericPathCommand() {
        val c = ok("/system reboot") as TerminalCommand.Generic
        assertEquals("/system/reboot", c.path)
    }

    @Test fun relativeNumbersRejected() {
        assertEquals(ParseError.NUMBERS_NOT_SUPPORTED, err("/ip hotspot user remove 3"))
        assertEquals(ParseError.NUMBERS_NOT_SUPPORTED, err("/ip hotspot user set 0,1 comment=x"))
        assertEquals(ParseError.NUMBERS_NOT_SUPPORTED, err("/ip hotspot user print 2"))
    }

    @Test fun scriptingRejected() {
        assertEquals(ParseError.UNSUPPORTED_SCRIPTING, err(":foreach i in=[/ip hotspot user find] do={}"))
        assertEquals(ParseError.UNSUPPORTED_SCRIPTING, err("/ip hotspot user print; /system reboot"))
        assertEquals(ParseError.UNSUPPORTED_SCRIPTING, err("/ip hotspot user print | x"))
        assertEquals(ParseError.UNSUPPORTED_SCRIPTING, err("/ip hotspot user set [find name=\$x] comment=y"))
        assertEquals(ParseError.UNSUPPORTED_SCRIPTING, err("/ip hotspot user set [find [x]] comment=y"))
    }

    @Test fun whereOperatorsRejected() {
        assertEquals(ParseError.UNSUPPORTED_WHERE_OPERATOR, err("/ip hotspot user print where name~\"a\""))
        assertEquals(ParseError.UNSUPPORTED_WHERE_OPERATOR, err("/ip hotspot user print where name!=a"))
        assertEquals(ParseError.UNSUPPORTED_WHERE_OPERATOR, err("/ip hotspot user print where a=1 and b=2"))
        assertEquals(ParseError.UNSUPPORTED_WHERE_OPERATOR, err("/ip hotspot user print where disabled"))
    }

    @Test fun malformedInputs() {
        assertEquals(ParseError.EMPTY, err("   "))
        assertEquals(ParseError.UNBALANCED_QUOTE, err("/ip hotspot user add name=\"x"))
        assertEquals(ParseError.UNBALANCED_BRACKET, err("/ip hotspot user set [find name=x comment=y"))
        assertEquals(ParseError.MISSING_TARGET, err("/ip hotspot user remove"))
        assertEquals(ParseError.MISSING_ATTRS, err("/ip hotspot user add"))
        assertEquals(ParseError.MISSING_ATTRS, err("/ip hotspot user set u1"))
        assertEquals(ParseError.MISSING_PATH, err("print"))
    }

    @Test fun macAddressValueIsNotScripting() {
        val c = ok("/ip hotspot ip-binding add mac-address=AA:BB:CC:DD:EE:FF type=bypassed") as TerminalCommand.Add
        assertEquals("AA:BB:CC:DD:EE:FF", c.attrs["mac-address"])
    }

    @Test fun splitLinesHandlesContinuationAndComments() {
        val text = "# comment\n/ip hotspot user print\n\n/ip hotspot user add \\\n  name=a password=b\n"
        val lines = RouterOsCommandParser.splitLines(text)
        assertEquals(2, lines.size)
        assertEquals("/ip hotspot user print", lines[0])
        assertEquals("/ip hotspot user add name=a password=b", lines[1].replace(Regex("\\s+"), " "))
    }
}
