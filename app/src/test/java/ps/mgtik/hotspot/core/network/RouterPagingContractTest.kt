package ps.mgtik.hotspot.core.network

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** عقد الترقيم في [RouterApi]: الافتراضي نافذة محلية بقراءة كاملة واحدة، وهو معلَن صراحةً في النتيجة. */
class RouterPagingContractTest {
    private class FakeApi(private val rows: List<JsonObject>) : RouterApi {
        var prints = 0
        override val kind = RouterConnectionType.API
        override val port = 8728
        override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> { prints++; return rows }
        override suspend fun add(path: String, attrs: Map<String, Any?>) = Unit
        override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) = Unit
        override suspend fun remove(path: String, ref: String) = true
        override suspend fun action(path: String, action: String, ref: String?) = Unit
        override fun close() = Unit
    }
    private fun rows(n: Int) = (1..n).map { JsonObject(mapOf("name" to JsonPrimitive("u$it"))) }

    @Test fun transports_declare_no_server_paging() {
        assertEquals(PagingSupport.NONE, FakeApi(emptyList()).pagingSupport)
    }

    @Test fun default_page_is_an_honest_local_window_over_one_full_read() = runBlocking {
        val api = FakeApi(rows(130))
        val p = api.printPage("/x", request = PageRequest(pageSize = 50))
        assertEquals(50, p.rows.size); assertTrue(p.hasMore); assertEquals(50, p.nextOffset)
        assertEquals(PageMode.LOCAL_WINDOW, p.mode)
        assertEquals(130, p.transferredRows)                 // يكشف أن الجدول كله نُقل، فلا يُدَّعى ترقيم حقيقي
        assertEquals(1, api.prints)
    }

    @Test fun end_of_data_limit_and_offset() = runBlocking {
        val api = FakeApi(rows(130))
        val last = api.printPage("/x", request = PageRequest(pageSize = 50, offset = 100))
        assertEquals(30, last.rows.size); assertFalse(last.hasMore)
        val limited = api.printPage("/x", request = PageRequest(pageSize = 50, maxRows = 20))
        assertEquals(20, limited.rows.size); assertFalse(limited.hasMore)
        assertTrue(FakeApi(emptyList()).printPage("/x").rows.isEmpty())
    }
}
