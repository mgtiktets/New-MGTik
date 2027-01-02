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
