package ps.mgtik.hotspot.domain.firewall

import org.junit.Assert.assertTrue
import org.junit.Test

class FirewallTemplatesTest {
    @Test fun managementAcceptedBeforeAnyBlock() {
        val rules = FirewallTemplates.build(FirewallTemplates.Template.entries.toSet(), "ether1", "192.168.88.0/24", "t", "bridge-hs")
        val accept = rules.indexOfFirst { it["src-address"] == "192.168.88.0/24" && it["action"] == "accept" }
        val block = rules.indexOfFirst { it["in-interface"] == "ether1" || "src-address-list" in it }
        assertTrue(accept >= 0 && accept < block)
    }

    @Test fun existingRulesAreNotDuplicated() {
        val rules = FirewallTemplates.build(setOf(FirewallTemplates.Template.BASE), "ether1", "192.168.88.0/24", "t")
        assertTrue(FirewallAnalyzer.missing(rules, rules.map { it + ("comment" to "manual") }).isEmpty())
    }

    @Test fun newRulesGoBeforeBroadDrop() {
        val existing = listOf(mapOf(".id" to "*1", "chain" to "input", "action" to "drop", "in-interface" to "ether1"))
        assertTrue(FirewallAnalyzer.insertBefore("input", existing) == "*1")
    }

    @Test(expected = IllegalArgumentException::class) fun rejectsOpenManagementNetwork() {
        FirewallTemplates.build(setOf(FirewallTemplates.Template.WAN), "ether1", "0.0.0.0/0", "t")
    }
}


class FirewallAnalyzerPostureTest {
    @org.junit.Test fun reportsMissingInputProtectionAndUnrestrictedAdminServices() {
        val alerts = FirewallAnalyzer.alerts(
            filter = emptyList(),
            services = listOf(mapOf("name" to "winbox", "disabled" to "false")),
            lists = emptyList()
        )
        org.junit.Assert.assertTrue(alerts.any { it.text.contains("input") })
        org.junit.Assert.assertTrue(alerts.any { it.text.contains("winbox") })
    }

    @org.junit.Test fun reportsPccAndFasttrackWithoutSuggestingAutomaticChanges() {
        val alerts = FirewallAnalyzer.alerts(
            filter = listOf(mapOf("chain" to "forward", "action" to "fasttrack-connection", "disabled" to "false")),
            services = emptyList(),
            lists = emptyList(),
            mangle = listOf(mapOf("per-connection-classifier" to "both-addresses-and-ports:2/0", "disabled" to "false"))
        )
        org.junit.Assert.assertTrue(alerts.any { it.text.contains("FastTrack") })
        org.junit.Assert.assertTrue(alerts.any { it.text.contains("PCC") })
    }

    @org.junit.Test fun doesNotReportMissingInputDropWhenAnActiveDropExists() {
        val alerts = FirewallAnalyzer.alerts(
            filter = listOf(mapOf("chain" to "input", "action" to "drop", "disabled" to "false")),
            services = emptyList(),
            lists = emptyList()
        )
        org.junit.Assert.assertFalse(alerts.any { it.text.contains("لا توجد قاعدة إسقاط أو رفض") })
    }
}
