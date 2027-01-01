package ps.mgtik.hotspot.data.userman

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoggingAuditTest {
    private fun row(topics: String) = JsonObject(mapOf("topics" to JsonPrimitive(topics)))

    @Test fun topic_counts_are_sorted_by_frequency_then_name() {
        val c = LoggingAudit.topicCounts(listOf(row("system,info"), row("hotspot,info"), row("system,info"), row("account,info")))
        assertEquals(listOf("system,info" to 2, "account,info" to 1, "hotspot,info" to 1), c)
    }

    @Test fun missing_topics_counts_as_empty_set() {
        val c = LoggingAudit.topicCounts(listOf(JsonObject(emptyMap()), row("")))
        assertEquals(listOf("" to 2), c)
    }

    @Test fun related_topics_match_um_radius_hotspot_accounting_only() {
        val rel = LoggingAudit.relatedTopics(listOf("system,info" to 5, "radius,debug" to 2, "hotspot,account,info" to 1, "firewall,info" to 9))
        assertEquals(listOf("radius,debug" to 2, "hotspot,account,info" to 1), rel)
        assertTrue(LoggingAudit.relatedTopics(listOf("system,info" to 1)).isEmpty())
    }
}
