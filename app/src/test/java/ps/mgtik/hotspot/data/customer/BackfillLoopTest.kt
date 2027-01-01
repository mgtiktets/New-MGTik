package ps.mgtik.hotspot.data.customer

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.*

class BackfillLoopTest {
    private fun t(i: Int, at: String = "2026-12-%02dT00:00:00.000Z".format(31 - i)) = SupportTicket(
        id = "t$i", type = TicketType.PROBLEM, username = "u", contact = "0597123456", description = "", status = TicketStatus.NEW,
        createdAt = at, updatedAt = at, lastMessageAt = at, lastMessagePreview = "", lastMessageSender = MessageSender.CUSTOMER,
        unreadByAdmin = 0, unreadByCustomer = 0, messageCount = 1
    )

    private val all = (1..5).map { t(it) } // 5 تذاكر مرتبة تنازلياً

    /** خادم وهمي: يطبّق startAt الشامل على القائمة. */
    private fun server(cursor: String?, size: Int) =
        AppResult.Success(all.filter { cursor == null || it.lastMessageAt <= cursor }.take(size))

    @Test fun `walks all pages inclusively and finishes`() = runBlocking {
        val seen = mutableListOf<String>(); val saved = mutableListOf<Pair<String?, Boolean>>()
        val o = BackfillLoop.run(null, 2, 10, { c, s -> server(c, s) }, { p -> p.forEach { seen += it.id }; p.size }, { c, d -> saved += c to d })
        assertTrue(o.done); assertFalse(o.failed)
        assertEquals(setOf("t1", "t2", "t3", "t4", "t5"), seen.toSet())
        assertTrue(saved.last().second)
    }

    @Test fun `stops at maxPages and can resume from saved cursor`() = runBlocking {
        var cur: String? = null; var done = false
        val first = BackfillLoop.run(cur, 2, 1, { c, s -> server(c, s) }, { it.size }, { c, d -> cur = c; done = d })
        assertFalse(first.done); assertNotNull(cur)
        val second = BackfillLoop.run(cur, 2, 10, { c, s -> server(c, s) }, { it.size }, { c, d -> cur = c; done = d })
        assertTrue(second.done); assertTrue(done)
    }

    @Test fun `fetch failure aborts without marking done`() = runBlocking {
        var doneCalled = false
        val o = BackfillLoop.run(null, 2, 5, { _, _ -> AppResult.Error(ApiError(ApiError.CODE_UNKNOWN, "x")) }, { 0 }, { _, d -> if (d) doneCalled = true })
        assertTrue(o.failed); assertFalse(o.done); assertFalse(doneCalled)
    }

    @Test fun `full page that does not advance the cursor stalls instead of looping`() = runBlocking {
        val same = listOf(t(1, "2026-12-01T00:00:00.000Z"), t(2, "2026-12-01T00:00:00.000Z"))
        val o = BackfillLoop.run("2026-12-01T00:00:00.000Z", 2, 5, { _, _ -> AppResult.Success(same) }, { it.size }, { _, _ -> })
        assertTrue(o.stalled); assertFalse(o.done); assertEquals(1, o.pages)
    }
}
