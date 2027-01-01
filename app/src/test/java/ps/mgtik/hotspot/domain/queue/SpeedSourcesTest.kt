package ps.mgtik.hotspot.domain.queue

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedSourcesTest {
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
