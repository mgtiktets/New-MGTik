package ps.mgtik.hotspot.ops.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.ops.terminal.CommandSafety
import ps.mgtik.hotspot.ops.terminal.CommandTemplates
import ps.mgtik.hotspot.ops.terminal.ParseResult
import ps.mgtik.hotspot.ops.terminal.RouterOsCommandParser
import ps.mgtik.hotspot.ops.terminal.SafetyLevel

class RemediesTest {
    private val mapped = listOf(
        "check_service_enabled", "check_port", "check_firewall", "check_router_load", "check_routeros_version",
        "check_router_permissions", "check_router_connection_state", "check_route_to_host", "check_router_power"
    )

    @Test fun mappedStepsHaveActions() { mapped.forEach { assertNotNull(it, Remedies.forStep(it)) } }

    @Test fun stepsWithoutASuitableActionStayPlainText() {
        listOf("check_device_clock", "copy_report", "check_internet", "check_storage", "unknown_code").forEach { assertNull(it, Remedies.forStep(it)) }
    }

    @Test fun everyTemplateRemedyIsARealReadOnlyTemplateWithNoParameters() {
        mapped.mapNotNull { Remedies.forStep(it) as? RemedyAction.InsertTemplate }.forEach { a ->
            val t = CommandTemplates.byId(a.templateId)
            assertNotNull(a.templateId, t)
            assertTrue(a.templateId, t!!.params.isEmpty())
            val line = CommandTemplates.render(t, emptyMap())
            val parsed = RouterOsCommandParser.parse(line) as ParseResult.Ok
            assertEquals(a.templateId, SafetyLevel.READ, CommandSafety.classify(parsed.command).level)
        }
    }

    @Test fun connectionRemediesOpenDiagnostics() {
        assertEquals(RemedyAction.OpenConnectionDiagnostics, Remedies.forStep("check_router_power"))
    }
}
