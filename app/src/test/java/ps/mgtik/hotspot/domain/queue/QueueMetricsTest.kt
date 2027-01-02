package ps.mgtik.hotspot.domain.queue

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QueueMetricsTest {
    @Test fun parsesRawAndSuffixedPairs() {
        assertEquals(QueueMetrics.Pair2(2_000_000, 10_000_000), QueueMetrics.pair("2M/10M"))
        assertEquals(QueueMetrics.Pair2(1500, 0), QueueMetrics.pair("1500/0bps"))
        assertNull(QueueMetrics.pair(null))
        assertNull(QueueMetrics.pair("abc/1"))
    }

    @Test fun usageTakesBusiestDirectionAndIgnoresUnlimited() {
        assertEquals(0.9f, QueueMetrics.usage(mapOf("rate" to "1000/9000", "max-limit" to "10000/10000"))!!, 0.001f)
        assertNull(QueueMetrics.usage(mapOf("rate" to "10/10", "max-limit" to "0/0")))
        assertEquals(0.5f, QueueMetrics.usage(mapOf("rate" to "500", "max-limit" to "1000"))!!, 0.001f)
        assertEquals(QueueMetrics.Load.HIGH, QueueMetrics.load(0.75f))
        assertEquals(QueueMetrics.Load.SATURATED, QueueMetrics.load(0.9f))
    }

    @Test fun totalIgnoresDisabledAndInvalidRouterOsRows() {
        val rows = listOf(
            mapOf("name" to "active", "rate" to "100/200"),
            mapOf("name" to "disabled", "disabled" to "yes", "rate" to "300/400"),
            mapOf("name" to "invalid", "invalid" to "TRUE", "rate" to "500/600")
        )
        assertEquals(QueueMetrics.Pair2(100, 200), QueueMetrics.total(rows))
        assertEquals(listOf("active"), QueueMetrics.top(rows, 10).map { it["name"] })
    }

    @Test fun totalSkipsChildrenAndDisabled() {
        val rows = listOf(
            mapOf("name" to "a", "rate" to "10/20"),
            mapOf("name" to "child", "parent" to "a", "rate" to "5/5"),
            mapOf("name" to "off", "disabled" to "true", "rate" to "7/7")
        )
        assertEquals(QueueMetrics.Pair2(10, 20), QueueMetrics.total(rows))
        assertNull(QueueMetrics.total(emptyList()))
        assertEquals(listOf("a", "child"), QueueMetrics.top(rows, 5).map { it["name"] })
    }
}
