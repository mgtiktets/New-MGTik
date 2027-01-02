package ps.mgtik.hotspot.domain.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingCommandDialectTest {
    @Test fun v6PolicyPlanKeepsLegacyPathsAndAttributes() {
        val source = RoutingTemplates.build(RoutingTemplates.Template.POLICY, "10.5.50.0/24", "10.0.1.1", "op")
        val adapted = RoutingCommandDialect.adapt(source, RouterOsMajorVersion.V6, "op")
        assertEquals(source, adapted)
        assertTrue(adapted.any { it.path == "/ip/route/rule" })
        assertTrue(adapted.any { it.attrs["routing-mark"] == "op-table" })
    }

    @Test fun v7CreatesFibTableBeforeReferencingIt() {
        val source = RoutingTemplates.build(RoutingTemplates.Template.POLICY, "10.5.50.0/24", "10.0.1.1", "op")
        val adapted = RoutingCommandDialect.adapt(source, RouterOsMajorVersion.V7, "op")
        assertEquals("/routing/table", adapted.first().path)
        assertEquals("op-table", adapted.first().attrs["name"])
        assertEquals("true", adapted.first().attrs["fib"])
        assertTrue(adapted.drop(1).any { it.path == "/ip/route" && it.attrs["routing-table"] == "op-table" })
        assertTrue(adapted.filter { it.path == "/routing/rule" && it.attrs["table"] != "main" }.all { it.attrs["action"] == "lookup-only-in-table" })
        assertTrue(adapted.filter { it.path == "/routing/rule" && it.attrs["table"] == "main" }.all { it.attrs["action"] == "lookup" })
        assertFalse(adapted.any { it.path == "/ip/route/rule" || it.attrs.containsKey("routing-mark") })
    }

    @Test fun v7NonPolicyRoutesDoNotCreateCustomTable() {
        val source = RoutingTemplates.build(RoutingTemplates.Template.DEFAULT, "", "10.0.0.1", "op")
        val adapted = RoutingCommandDialect.adapt(source, RouterOsMajorVersion.V7, "op")
        assertEquals(source, adapted)
    }

    @Test fun v6RollbackScriptUsesOnlyV6RulePath() {
        val script = RoutingCommandDialect.rollbackScript(RouterOsMajorVersion.V6, "mgtik-rt123")
        assertTrue(script.contains("/ip route rule remove"))
        assertFalse(script.contains("/routing/rule"))
        assertFalse(script.contains("/routing/table"))
    }

    @Test fun v7RollbackScriptChecksReferencesBeforeRemovingOwnedTable() {
        val script = RoutingCommandDialect.rollbackScript(RouterOsMajorVersion.V7, "mgtik-rt123", "mgtik-rt123-table")
        assertTrue(script.contains("/routing/rule remove"))
        assertTrue(script.contains("routing-table=\\"mgtik-rt123-table\\""))
        assertTrue(script.contains("table=\\"mgtik-rt123-table\\""))
        assertTrue(script.contains("comment~\\"^mgtik-rt123:\\""))
        assertFalse(script.contains("/ip route rule remove"))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnsafeRollbackTag() {
        RoutingCommandDialect.rollbackScript(RouterOsMajorVersion.V7, "bad;reboot", "bad-table")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTableNameNotBoundToOperationTag() {
        val source = RoutingTemplates.build(RoutingTemplates.Template.POLICY, "10.5.50.0/24", "10.0.1.1", "op")
        RoutingCommandDialect.adapt(source, RouterOsMajorVersion.V7, "other")
    }
}
