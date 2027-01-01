package ps.mgtik.hotspot.data.cleanup

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import ps.mgtik.hotspot.data.local.dao.RouterLogEventDao
import ps.mgtik.hotspot.data.local.entity.RouterLogEventEntity
import ps.mgtik.hotspot.domain.cleanup.RouterLogImportance
import ps.mgtik.hotspot.domain.cleanup.RouterLogRow

class RouterLogEventStoreTest {
    private class FakeDao(private val drop: Boolean = false) : RouterLogEventDao {
        val rows = LinkedHashMap<List<Any>, RouterLogEventEntity>()
        override suspend fun insertIgnore(rows: List<RouterLogEventEntity>) {
            if (!drop) rows.forEach { this.rows.putIfAbsent(listOf(it.routerKey, it.timeKey, it.topics, it.message, it.seq), it) }
        }
        override suspend fun byTimeKeys(routerKey: String, timeKeys: List<String>) =
            rows.values.filter { it.routerKey == routerKey && it.timeKey in timeKeys }
    }

    private val now = 1_800_000_000L
    private fun row(msg: String, topics: String = "system,info", time: String = "dec/05/2026 10:00:00") = RouterLogRow("*1", time, topics, msg)

    @Test fun repeatedReadsDoNotDuplicate_identicalLinesAreKept() = runBlocking {
        val dao = FakeDao()
        val store = RouterLogEventStore(dao)
        val rows = listOf(row("a"), row("a"), row("b"))
        store.archive("r", rows, now)
        store.archive("r", rows, now)
        assertEquals(3, dao.rows.size)
    }

    @Test fun unverifiedWriteOrUnknownClock_throws() {
        assertThrows(IllegalStateException::class.java) { runBlocking { RouterLogEventStore(FakeDao(drop = true)).archive("r", listOf(row("a")), now) } }
        assertThrows(IllegalStateException::class.java) { runBlocking { RouterLogEventStore(FakeDao()).archive("r", listOf(row("a")), null) } }
    }

    @Test fun importantEventsAreClassified() {
        fun c(t: String, m: String) = RouterLogImportance.classify(t, m)
        assertEquals(RouterLogImportance.UNCLEAN_REBOOT, c("system,error,critical", "router was rebooted without proper shutdown"))
        assertEquals(RouterLogImportance.LINK_CHANGE, c("interface,info", "ether1 link down"))
        assertEquals(RouterLogImportance.LINK_CHANGE, c("pppoe,info", "pppoe-wan: disconnected"))
        assertEquals(RouterLogImportance.CONFIG_CHANGE, c("system,info", "filter rule changed by admin"))
        assertEquals(RouterLogImportance.NORMAL, c("hotspot,info,debug", "user (10.0.0.2): logged in"))
    }
}
