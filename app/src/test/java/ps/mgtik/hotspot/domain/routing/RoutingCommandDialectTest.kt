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
        assertTrue(adapted.filter { it.path == "/routing/rule" }.all { it.attrs["action"] == "lookup-only-in-table" })
        assertFalse(adapted.any { it.path == "/ip/route/rule" || it.attrs.containsKey("routing-mark") })
    }

    @Test fun v7NonPolicyRoutesDoNotCreateCustomTable() {
        val source = RoutingTemplates.build(RoutingTemplates.Template.DEFAULT, "", "10.0.0.1", "op")
        val adapted = RoutingCommandDialect.adapt(source, RouterOsMajorVersion.V7, "op")
        assertEquals(source, adapted)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTableNameNotBoundToOperationTag() {
        val source = RoutingTemplates.build(RoutingTemplates.Template.POLICY, "10.5.50.0/24", "10.0.1.1", "op")
        RoutingCommandDialect.adapt(source, RouterOsMajorVersion.V7, "other")
    }
}
