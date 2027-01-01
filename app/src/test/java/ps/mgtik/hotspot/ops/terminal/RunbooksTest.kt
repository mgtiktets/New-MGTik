package ps.mgtik.hotspot.ops.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunbooksTest {
    // ── Expect ──
    @Test fun expectIsCaseInsensitiveAndNotVariantInverts() {
        assertTrue(Expect(ExpectKind.CONTAINS, "Uptime").check("cpu=1 uptime=3d"))
        assertFalse(Expect(ExpectKind.CONTAINS, "api").check("name=www"))
        assertTrue(Expect(ExpectKind.NOT_CONTAINS, "error").check("all fine"))
        assertFalse(Expect(ExpectKind.NOT_CONTAINS, "ERROR").check("an error here"))
        assertEquals("@expect-not x", Expect(ExpectKind.NOT_CONTAINS, "x").directive())
    }

    // ── ScriptPlan ──
    @Test fun checksAttachToTheCommandBeforeThem() {
        val plan = ScriptPlan.parse("/system resource print\n@expect uptime\n@expect-not error\n/ip address print")
        assertEquals(listOf("/system resource print", "/ip address print"), plan.commands.map { it.text })
        assertEquals(listOf(Expect(ExpectKind.CONTAINS, "uptime"), Expect(ExpectKind.NOT_CONTAINS, "error")), plan.commands[0].expects)
        assertTrue(plan.commands[1].expects.isEmpty()); assertTrue(plan.directiveErrors.isEmpty())
    }

    @Test fun quotedCheckTextIsUnquotedAndCommentsAndBlankLinesAreIgnored() {
        val plan = ScriptPlan.parse("# note\n\n/ip service print\n@expect \"name=api\"\n")
        assertEquals(1, plan.commands.size)
        assertEquals("name=api", plan.commands[0].expects.single().text)
    }

    @Test fun badDirectivesAreReportedNotRunAsCommands() {
        val plan = ScriptPlan.parse("@expect first\n/ip address print\n@expect\n@bogus x")
        assertEquals(listOf("/ip address print"), plan.commands.map { it.text })
        assertEquals(
            listOf(DirectiveProblem.ORPHAN, DirectiveProblem.EMPTY, DirectiveProblem.UNKNOWN),
            plan.directiveErrors.map { it.problem }
        )
    }

    @Test fun toTextRoundTripsAndDropsBadDirectives() {
        val text = "/system resource print\n@expect uptime\n/ip address print"
        assertEquals(text, ScriptPlan.parse(text).toText())
        assertEquals("/ip address print", ScriptPlan.parse("@expect x\n/ip address print").toText())
    }

    // ── InputAnalysis integration ──
    @Test fun analysisCountsOnlyCommandsAndFlagsBadDirectivesAsErrors() {
        val ok = InputAnalysis.of("/system resource print\n@expect uptime")
        assertEquals(1, ok.commandCount); assertTrue(ok.runnable)
        assertEquals(listOf(Expect(ExpectKind.CONTAINS, "uptime")), ok.lines.single().expects)
        val bad = InputAnalysis.of("@expect orphan\n/system resource print")
        assertEquals(1, bad.commandCount); assertTrue(bad.hasErrors); assertFalse(bad.runnable)
        assertEquals(ParseError.BAD_DIRECTIVE, bad.firstError!!.error)
        assertEquals(2, bad.lines.last().number)   // أرقام فريدة: الأوامر أولاً ثم التعليمات الخاطئة
    }

    // ── RunbookVars ──
    @Test fun extractFindsUniqueVariablesWithDefaults() {
        val vars = RunbookVars.extract("/a name={user}\n/b user={user} profile={profile=default} x={x=}")
        assertEquals(listOf(RunbookVar("user", null), RunbookVar("profile", "default"), RunbookVar("x", "")), vars)
        assertFalse(RunbookVars.hasVars("/ip address print"))
        assertTrue(RunbookVars.isRunbook("/a\n@expect y")); assertTrue(RunbookVars.isRunbook("/a name={n}")); assertFalse(RunbookVars.isRunbook("/a name=n"))
    }

    @Test fun renderFillsValuesUsesDefaultsAndReportsMissing() {
        val body = "/a name={user} profile={profile=default}"
        val r = RunbookVars.render(body, mapOf("user" to "alice"))
        assertEquals("/a name=alice profile=default", r.text); assertTrue(r.missing.isEmpty())
        val missing = RunbookVars.render(body, emptyMap())
        assertEquals(listOf("user"), missing.missing); assertTrue(missing.text.contains("{user}"))
        assertEquals(listOf("user"), RunbookVars.render(body, mapOf("user" to "   ")).missing)
    }

    @Test fun renderQuotesValuesThatNeedItAndNeverDoublesExistingQuotes() {
        assertEquals("/a name=\"a b\"", RunbookVars.render("/a name={n}", mapOf("n" to "a b")).text)
        assertEquals("/a name=\"x\\\"y\"", RunbookVars.render("/a name={n}", mapOf("n" to "x\"y")).text)
        // داخل علامات اقتباس أصلاً: تهريب فقط
        assertEquals("/a name=\"a b\"", RunbookVars.render("/a name=\"{n}\"", mapOf("n" to "a b")).text)
        assertEquals("/a name=\"x\\\"y\"", RunbookVars.render("/a name=\"{n}\"", mapOf("n" to "x\"y")).text)
    }

    @Test fun renderCannotInjectAnExtraCommandThroughANewline() {
        val r = RunbookVars.render("/ip hotspot user print where name={u}", mapOf("u" to "a\n/system reboot"))
        assertFalse(r.text.contains("\n"))
        assertEquals(1, ScriptPlan.parse(r.text).commands.size)
        assertTrue(r.text.contains("\"a /system reboot\""))
    }

    // ── built-in runbooks ──
    @Test fun builtInRunbooksAreCleanAndStrictlyReadOnly() {
        BuiltInRunbooks.all.forEach { rb ->
            val values = RunbookVars.extract(rb.body).associate { it.name to (it.default ?: "sample") }
            val rendered = RunbookVars.render(rb.body, values)
            assertTrue(rb.id, rendered.missing.isEmpty())
            val plan = ScriptPlan.parse(rendered.text)
            assertTrue(rb.id, plan.directiveErrors.isEmpty()); assertTrue(rb.id, plan.commands.isNotEmpty())
            plan.commands.forEach { c ->
                val parsed = RouterOsCommandParser.parse(c.text)
                assertTrue("${rb.id}: ${c.text}", parsed is ParseResult.Ok)
                assertEquals("${rb.id}: ${c.text}", SafetyLevel.READ, CommandSafety.classify((parsed as ParseResult.Ok).command).level)
            }
        }
        assertEquals(BuiltInRunbooks.all.size, BuiltInRunbooks.all.map { it.id }.toSet().size)
        assertNull(BuiltInRunbooks.byId("nope"))
    }
}
