package ps.mgtik.hotspot.domain.routing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoutingTemplatesTest {
    @Test fun failoverUsesTwoDistances() {
        val items = RoutingTemplates.build(RoutingTemplates.Template.FAILOVER, "10.0.0.1", "10.0.1.1", "t")
        assertEquals(listOf("1", "2"), items.map { it.attrs["distance"] })
    }

    @Test fun defaultRouteTemplateCreatesOneDefaultRoute() {
        val route = RoutingTemplates.build(RoutingTemplates.Template.DEFAULT, "", "10.0.0.1", "default1").single()
        assertEquals("0.0.0.0/0", route.attrs["dst-address"])
        assertEquals("10.0.0.1", route.attrs["gateway"])
    }

    @Test fun devicePolicyUsesHostPrefixAndPreservesLocalNetworks() {
        val items = RoutingTemplates.build(RoutingTemplates.Template.POLICY_DEVICE, "10.5.50.10", "10.0.1.1", "device1")
        val rules = items.filter { it.path == "/ip/route/rule" }
        assertEquals(listOf("10.5.50.10/32", "10.5.50.10/32", "10.5.50.10/32", "10.5.50.10/32"), rules.map { it.attrs["src-address"] })
        assertEquals("main", rules.first().attrs["table"])
        assertEquals("device1-table", rules.last().attrs["table"])
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsInvalidDeviceAddress() {
        RoutingTemplates.build(RoutingTemplates.Template.POLICY_DEVICE, "10.5.50.999", "10.0.1.1", "device1")
    }

    @Test fun privateNetworksStayInMainTable() {
        val rules = RoutingTemplates.build(RoutingTemplates.Template.POLICY, "10.5.50.0/24", "10.0.1.1", "t")
            .filter { it.path == "/ip/route/rule" }
        assertEquals(listOf("main", "main", "main", "t-table"), rules.map { it.attrs["table"] })
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsSameGateways() {
        RoutingTemplates.build(RoutingTemplates.Template.FAILOVER, "10.0.0.1", "10.0.0.1", "t")
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsOutOfRangeIpv4Octet() {
        RoutingTemplates.build(RoutingTemplates.Template.STATIC, "10.20.0.0/24", "300.0.0.1", "t")
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsLeadingZeroIpv4Octet() {
        RoutingTemplates.build(RoutingTemplates.Template.STATIC, "10.20.0.0/24", "010.0.0.1", "t")
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsInvalidDefaultGateway() {
        RoutingTemplates.build(RoutingTemplates.Template.DEFAULT, "", "300.0.0.1", "default1")
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsInvalidStaticGateway() {
        RoutingTemplates.build(RoutingTemplates.Template.STATIC, "10.20.0.0/24", "300.0.0.1", "t")
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsInvalidPolicyGateway() {
        RoutingTemplates.build(RoutingTemplates.Template.POLICY, "10.5.50.0/24", "010.0.0.1", "t")
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsInvalidPrefix() {
        RoutingTemplates.build(RoutingTemplates.Template.POLICY, "10.5.50.0/33", "10.0.1.1", "t")
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsUnsafeOperationTag() {
        RoutingTemplates.build(RoutingTemplates.Template.FAILOVER, "10.0.0.1", "10.0.1.1", "x; /system reboot")
    }

    @Test fun acceptsRouterInterfaceAsGatewayWithoutPingCheck() {
        val route = RoutingTemplates.build(RoutingTemplates.Template.STATIC, "10.20.0.0/24", "ether2", "safe")
            .single()
        assertEquals("ether2", route.attrs["gateway"])
        assertFalse(route.attrs.containsKey("check-gateway"))
    }

    @Test fun addsPingCheckOnlyForIpv4NextHop() {
        val route = RoutingTemplates.build(RoutingTemplates.Template.STATIC, "10.20.0.0/24", "10.0.0.1", "safe")
            .single()
        assertTrue(route.attrs["check-gateway"] == "ping")
    }
}
