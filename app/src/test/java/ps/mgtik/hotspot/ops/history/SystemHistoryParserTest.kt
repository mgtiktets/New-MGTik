package ps.mgtik.hotspot.ops.history

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class SystemHistoryParserTest {
    private fun row(vararg kv: Pair<String, String>) = JsonObject(kv.associate { it.first to JsonPrimitive(it.second) })

    @Test fun readsFlagsAndMasksSecrets() {
        val c = SystemHistoryParser.parse(listOf(
            row("action" to "user added", "by" to "admin", "redo" to "/user add name=a password=topsecret", "undoable" to "true")
        )).single()
        assertEquals(ChangeState.UNDOABLE, c.state)
        assertFalse(c.redo.contains("topsecret"))
        assertFalse(SystemHistoryParser.report(listOf(c)).contains("topsecret"))
    }

    @Test fun missingFlagsStayUnknownAndEmptyRowsAreSkipped() {
        val items = SystemHistoryParser.parse(listOf(row(".id" to "*1"), row("action" to "route added", "by" to "noc")))
        assertEquals(ChangeState.UNKNOWN, items.single().state)
    }

    @Test fun filtersByUserAndText() {
        val items = SystemHistoryParser.parse(listOf(row("action" to "route added", "by" to "noc"), row("action" to "filter rule added", "by" to "admin")))
        assertEquals(listOf("filter rule added"), SystemHistoryParser.filter(items, ChangeFilter(user = "admin")).map { it.action })
        assertEquals(listOf("route added"), SystemHistoryParser.filter(items, ChangeFilter(query = "ROUTE")).map { it.action })
    }
}
