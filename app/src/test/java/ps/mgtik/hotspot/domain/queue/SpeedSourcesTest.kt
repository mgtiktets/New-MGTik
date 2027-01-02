package ps.mgtik.hotspot.domain.queue

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedSourcesTest {
    @Test fun recognizesHostTargetsAndZeroPrefixNetworks() {
        val active = listOf(
            mapOf("user" to "host", "address" to "10.0.0.8"),
            mapOf("user" to "any", "address" to "192.0.2.10")
        )
        val queues = listOf(
            mapOf("name" to "host-limit", "target" to "10.0.0.8"),
            mapOf("name" to "all-network", "target" to "0.0.0.0/0")
        )
        val result = SpeedSources.analyze(active, emptyList(), queues)
        assertEquals(SpeedSources.Policy.STATIC, result[0].policy)
        assertEquals(SpeedSources.Policy.GROUP, result[1].policy)
    }

    @Test fun matchesCommaSeparatedTargetsAndHostAddresses() {
        val active = listOf(
            mapOf("user" to "host", "address" to "10.0.0.8"),
            mapOf("user" to "network", "address" to "10.0.1.9")
        )
        val queues = listOf(
            mapOf("name" to "hosts", "target" to "192.0.2.1/32, 10.0.0.8"),
            mapOf("name" to "subnet", "target" to "10.0.1.0/24")
        )
        val result = SpeedSources.analyze(active, emptyList(), queues)
        assertEquals(listOf(SpeedSources.Policy.STATIC, SpeedSources.Policy.GROUP), result.map { it.policy })
        assertEquals(listOf("hosts"), result[0].matchedQueues)
        assertEquals(listOf("subnet"), result[1].groupQueues)
    }

    @Test fun ignoresDisabledQueuesUsingRouterOsBooleanForms() {
        val active = listOf(mapOf("user" to "a", "address" to "10.0.0.2"))
        val queues = listOf(
            mapOf("name" to "disabled", "target" to "10.0.0.2", "disabled" to "yes"),
            mapOf("name" to "also-disabled", "target" to "10.0.0.0/24", "disabled" to "true")
        )
        val result = SpeedSources.analyze(active, emptyList(), queues).single()
        assertEquals(SpeedSources.Policy.NONE, result.policy)
        assertEquals(emptyList<String>(), result.matchedQueues)
        assertEquals(emptyList<String>(), result.groupQueues)
    }

    @Test fun onlyPppoeSessionsAreIncludedAndRadiusFlagIsNormalized() {
        val ppp = listOf(
            mapOf("name" to "ppp-user", "service" to "PPPoE", "address" to "10.0.0.3", "radius" to "TRUE"),
            mapOf("name" to "pptp-user", "service" to "pptp", "address" to "10.0.0.4")
        )
        val result = SpeedSources.analyze(emptyList(), ppp, emptyList())
        assertEquals(1, result.size)
        assertEquals(true, result.single().pppoe)
        assertEquals(true, result.single().radius)
    }

    @Test fun detectsDoubleLimitAndGroup() {
        val active = listOf(mapOf("user" to "a", "address" to "10.0.0.2", "radius" to "true"),
            mapOf("user" to "b", "address" to "10.0.0.3"))
        val queues = listOf(mapOf("name" to "<hotspot-a>", "dynamic" to "true", "target" to "10.0.0.2/32"),
            mapOf("name" to "a-static", "target" to "10.0.0.2/32"),
            mapOf("name" to "all", "target" to "10.0.0.0/24"))
        val result = SpeedSources.analyze(active, emptyList(), queues)
        assertEquals(listOf(SpeedSources.Policy.DOUBLE, SpeedSources.Policy.GROUP), result.map { it.policy })
    }
}
