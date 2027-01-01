package ps.mgtik.hotspot.domain.hotspot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotAllowedAppsTest {
    private val app = HotspotAllowedApps.presets.first().copy(enabled = true)
    private val filter = listOf(
        mapOf(".id" to "*1", "chain" to "forward", "action" to "accept", "connection-state" to "established,related"),
        mapOf(".id" to "*2", "chain" to "forward", "action" to "fasttrack-connection")
    )

    @Test fun acceptsOnlyCompleteDomainNamesWithoutWildcards() {
        assertEquals("api.example.com", HotspotAllowedApps.domain("API.Example.com"))
        assertNull(HotspotAllowedApps.domain("*.example.com"))
        assertNull(HotspotAllowedApps.domain("https://example.com/path"))
        assertNull(HotspotAllowedApps.domain("example.com; /system reboot"))
        assertNull(HotspotAllowedApps.domain("localhost"))
    }

    @Test fun routerOs6UsesFullFqdnsInAddressListWithoutWildcard() {
        val plan = plan("6.49.23")
        assertTrue(plan.isValid)
        assertTrue(plan.addressEntries.size > 3)
        assertTrue(plan.dnsEntries.isEmpty())
        assertTrue(plan.addressEntries.all { it.attrs["address"]?.contains('*') == false })
        assertTrue(plan.addressEntries.any { it.attrs["address"] == "whatsapp.net" })
        assertTrue(plan.addressEntries.any { it.attrs["list"] == plan.localList && it.attrs["address"] == "172.16.0.0/12" })
        assertEquals("*1", plan.anchorId)
    }

    @Test fun routerOs7UsesDnsStaticMatchSubdomain() {
        val plan = plan("7.16.2")
        assertTrue(plan.isValid)
        assertTrue(plan.addressEntries.isNotEmpty())
        assertTrue(plan.addressEntries.all { it.attrs["list"] == plan.localList })
        assertEquals(3, plan.dnsEntries.size)
        assertTrue(plan.dnsEntries.all { it.attrs["match-subdomain"] == "yes" })
        assertTrue(plan.dnsEntries.all { it.attrs["disabled"] == "no" })
    }

    @Test fun duplicateDomainsAcrossAppsCreateOnlyOneRouterDestination() {
        val both = listOf(
            app,
            HotspotAllowedApps.presets[1].copy(enabled = true, domains = listOf("whatsapp.net", "telegram.org"))
        )
        val v6 = HotspotAllowedApps.buildPlan(
            "6.49.23", "Gold", "*9", "", both, filter,
            emptyList(), emptyList(), true, false
        )
        assertEquals(4, v6.addressEntries.count { it.attrs["list"] == HotspotAllowedApps.destinationList("Gold") })
        assertEquals(1, v6.filterRules.count { it.attrs["action"] == "accept" })

        val v7 = HotspotAllowedApps.buildPlan(
            "7.16.2", "Gold", "*9", "", both, filter,
            emptyList(), emptyList(), true, false
        )
        assertEquals(4, v7.dnsEntries.size)
        assertTrue(v7.dnsEntries.all { it.attrs["address-list"] == HotspotAllowedApps.destinationList("Gold") })
    }

    @Test fun filterRulesAllowAppsBeforeFinalDenyAndBeforeFasttrack() {
        val plan = plan("6.49.23")
        assertEquals(2, plan.filterRules.size)
        assertEquals("accept", plan.filterRules.first().attrs["action"])
        assertEquals("drop", plan.filterRules.last().attrs["action"])
        assertEquals("*1", plan.anchorId)
        assertTrue(plan.filterRules.all { it.attrs["comment"].orEmpty().startsWith(plan.tagPrefix) })
        assertEquals(plan.sourceList, plan.filterRules.first().attrs["src-address-list"])
        assertEquals(plan.sourceList, plan.filterRules.last().attrs["src-address-list"])
        assertEquals("!${plan.localList}", plan.filterRules.last().attrs["dst-address-list"])
    }

    @Test fun genericForwardJumpBeforePolicyBlocksApplication() {
        val rules = listOf(
            mapOf(".id" to "*jump", "chain" to "forward", "action" to "jump", "jump-target" to "custom-chain"),
            filter.first()
        )
        val plan = HotspotAllowedApps.buildPlan(
            "6.49.23", "Gold", "*9", "", listOf(app), rules,
            emptyList(), emptyList(), true, false
        )
        assertFalse(plan.isValid)
        assertTrue(plan.blockingReason.orEmpty().contains("Jump"))
        assertTrue(plan.commands.isEmpty())
    }

    @Test fun existingProfileAddressListIsNeverOverwritten() {
        val plan = HotspotAllowedApps.buildPlan(
            "6.49.23", "Gold", "*9", "operator-list", listOf(app),
            filter, emptyList(), emptyList(), true, false
        )
        assertFalse(plan.isValid)
        assertTrue(plan.blockingReason.orEmpty().contains("Address List"))
        assertTrue(plan.commands.none { it.contains("user/profile set") })
    }

    @Test fun ipv6DefaultRouteBlocksIpv4OnlyPolicy() {
        val plan = plan("6.49.23", ipv6 = true)
        assertFalse(plan.isValid)
        assertTrue(plan.blockingReason.orEmpty().contains("IPv6"))
    }

    @Test fun noSafeForwardAnchorBlocksApplication() {
        val plan = HotspotAllowedApps.buildPlan(
            "6.49.23", "Gold", "*9", "", listOf(app),
            listOf(mapOf(".id" to "*1", "chain" to "forward", "action" to "drop")),
            emptyList(), emptyList(), true, false
        )
        assertFalse(plan.isValid)
        assertTrue(plan.blockingReason.orEmpty().contains("نقطة إدراج آمنة"))
    }

    @Test fun profileMembershipIsConfiguredOnlyInThePreview() {
        val plan = plan("6.49.23")
        assertTrue(plan.commands.any { it.contains("/ip/hotspot/user/profile set") && it.contains("address-list") })
        assertTrue(plan.commands.any { it.contains("list=${plan.localList}") && it.contains("10.0.0.0/8") })
        assertNotNull(plan.commands.firstOrNull { it.contains("/ip/firewall/filter add") })
    }

    @Test fun previewIsIdempotentWhenTheOwnedPolicyAlreadyMatches() {
        val first = plan("6.49.23")
        val currentAddress = first.addressEntries.map { it.attrs }
        val currentFilter = first.filterRules.mapIndexed { index, rule ->
            rule.attrs + (".id" to "*owned$index")
        } + filter
        val second = HotspotAllowedApps.buildPlan(
            "6.49.23", "Gold", "*9", first.sourceList, listOf(app),
            currentFilter, currentAddress, emptyList(), true, false
        )
        assertTrue(second.isValid)
        assertTrue(second.commands.isEmpty())
    }

    @Test fun activeFirewallPolicyMustBeRolledBackBeforeChangingApps() {
        val first = plan("6.49.23")
        val legacy = mapOf(
            ".id" to "*legacy", "chain" to "forward", "action" to "accept",
            "src-address-list" to first.sourceList, "comment" to "${first.tagPrefix}legacy:allow"
        )
        val oldFilter = listOf(legacy) + filter
        val next = HotspotAllowedApps.buildPlan(
            "6.49.23", "Gold", "*9", first.sourceList, listOf(app),
            oldFilter, first.addressEntries.map { it.attrs }, emptyList(), true, false
        )
        assertFalse(next.isValid)
        assertTrue(next.blockingReason.orEmpty().contains("تراجع"))
        assertTrue(next.commands.isEmpty())
    }

    @Test fun routerOs7BooleanReadbackIsIdempotentForTrueFalseSerialization() {
        val first = plan("7.16.2")
        val dnsRows = first.dnsEntries.mapIndexed { index, entry ->
            entry.attrs + mapOf("match-subdomain" to "true", "disabled" to "false", ".id" to "*dns$index")
        }
        val currentFilter = first.filterRules.mapIndexed { index, rule ->
            rule.attrs + (".id" to "*rule$index")
        } + filter
        val second = HotspotAllowedApps.buildPlan(
            "7.16.2", "Gold", "*9", first.sourceList, listOf(app),
            currentFilter, first.addressEntries.map { it.attrs }, dnsRows, true, false
        )
        assertTrue(second.isValid)
        assertTrue(second.commands.isEmpty())
    }

    @Test fun staleV7LocalEntriesPreviewRemovalFromAddressListNotDnsStatic() {
        val first = plan("7.16.2")
        val stale = mapOf(
            ".id" to "*old",
            "list" to first.localList,
            "address" to "203.0.113.0/24",
            "comment" to "${first.tagPrefix}local:stale"
        )
        val second = HotspotAllowedApps.buildPlan(
            "7.16.2", "Gold", "*9", first.sourceList, listOf(app),
            filter, listOf(stale), emptyList(), true, false
        )
        assertTrue(second.commands.any { it.startsWith("/ip/firewall/address-list remove") })
        assertTrue(second.commands.none { it.startsWith("/ip/dns/static remove") })
    }

    @Test fun allGeneratedObjectsHaveStableMgtikCommentsAndRepeatableNames() {
        val first = plan("6.49.23")
        val second = plan("6.49.23")
        assertEquals(first.sourceList, second.sourceList)
        assertEquals(first.tagPrefix, second.tagPrefix)
        assertTrue(first.addressEntries.all { it.attrs["comment"].orEmpty().startsWith(first.tagPrefix) })
        assertTrue(first.filterRules.all { it.attrs["comment"].orEmpty().startsWith(first.tagPrefix) })
    }

    private fun plan(version: String, ipv6: Boolean = false) = HotspotAllowedApps.buildPlan(
        version, "Gold", "*9", "", listOf(app), filter,
        emptyList(), emptyList(), dnsRemoteAllowed = true, ipv6DefaultRoute = ipv6
    )
}
