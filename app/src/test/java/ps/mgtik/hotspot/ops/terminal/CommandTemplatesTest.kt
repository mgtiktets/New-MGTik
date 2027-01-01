package ps.mgtik.hotspot.ops.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CommandTemplatesTest {

    private val sample = mapOf("name" to "user 1", "password" to "p\"w\\d", "profile" to "gold", "comment" to "hello world")

    @Test fun templateIdsAreUnique() {
        assertEquals(CommandTemplates.all.size, CommandTemplates.all.map { it.id }.toSet().size)
    }

    @Test fun placeholdersMatchDeclaredParams() {
        for (t in CommandTemplates.all) {
            assertEquals("params of ${t.id}", t.params.map { it.key }.toSet(), CommandTemplates.placeholders(t.body))
        }
    }

    @Test fun everyTemplateRendersToCommandsTheParserAccepts() {
        for (t in CommandTemplates.all) {
            val rendered = CommandTemplates.render(t, sample)
            val lines = RouterOsCommandParser.splitLines(rendered)
            assertTrue("${t.id} produced no commands", lines.isNotEmpty())
            for (line in lines) {
                val r = RouterOsCommandParser.parse(line)
                assertTrue("${t.id}: '$line' -> $r", r is ParseResult.Ok)
            }
        }
    }

    @Test fun specialCharactersSurviveAsOneAttributeValue() {
        val t = CommandTemplates.byId("hs-user-add")!!
        val cmd = (RouterOsCommandParser.parse(CommandTemplates.render(t, sample)) as ParseResult.Ok).command as TerminalCommand.Add
        assertEquals("user 1", cmd.attrs["name"])
        assertEquals("p\"w\\d", cmd.attrs["password"])
        assertEquals("gold", cmd.attrs["profile"])
    }

    @Test fun valueCannotInjectAnExtraCommand() {
        val t = CommandTemplates.byId("hs-user-find")!!
        val rendered = CommandTemplates.render(t, mapOf("name" to "x\n/system reboot"))
        assertEquals(1, RouterOsCommandParser.splitLines(rendered).size)
        val q = ((RouterOsCommandParser.parse(rendered) as ParseResult.Ok).command as TerminalCommand.Print).query
        assertEquals("x /system reboot", q["name"])
    }

    @Test fun defaultsApplyAndMissingRequiredIsReported() {
        val t = CommandTemplates.byId("hs-user-add")!!
        assertEquals(listOf("name", "password"), CommandTemplates.missing(t, emptyMap()).map { it.key })
        assertTrue(CommandTemplates.render(t, mapOf("name" to "a", "password" to "b")).contains("profile=\"default\""))
        assertTrue(CommandTemplates.missing(t, mapOf("name" to "a", "password" to "b")).isEmpty())
    }

    @Test fun dangerousTemplatesAreClassifiedSoTheyRequireConfirmation() {
        fun safety(id: String): Safety {
            val t = CommandTemplates.byId(id)!!
            val line = RouterOsCommandParser.splitLines(CommandTemplates.render(t, sample)).first()
            return CommandSafety.classify((RouterOsCommandParser.parse(line) as ParseResult.Ok).command)
        }
        assertTrue(safety("sys-reboot").needsConfirmation)
        assertTrue(safety("hs-user-remove").needsConfirmation)
        assertTrue(safety("hs-kick").needsConfirmation)
        assertTrue(safety("mt-reset-all").needsConfirmation)
        assertFalse(safety("hs-users").needsConfirmation)
        assertFalse(safety("hs-user-add").needsConfirmation)
    }

    @Test fun searchWorksInBothLanguagesAndCommandText() {
        assertTrue(CommandTemplates.search("جلسات").any { it.id == "hs-active" })
        assertTrue(CommandTemplates.search("reboot").any { it.id == "sys-reboot" })
        assertTrue(CommandTemplates.search("ip-binding").any { it.id == "hs-bindings" })
        assertEquals(CommandTemplates.all.size, CommandTemplates.search("  ").size)
    }

    @Test fun suggestionsFollowTheLastLinePrefix() {
        assertTrue(CommandTemplates.suggest("/ip hotspot user pr").any { it.id == "hs-users" })
        assertTrue(CommandTemplates.suggest("/system resource print\n/system id").any { it.id == "sys-identity" })
        assertTrue(CommandTemplates.suggest("/").isEmpty())
        assertTrue(CommandTemplates.suggest("/ip hotspot user print").none { it.id == "hs-users" })
    }
}
