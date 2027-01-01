package ps.mgtik.hotspot.ops.data

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemScheduleDao : TerminalScheduleDao {
    val rows = mutableListOf<TerminalScheduleEntity>()
    private var seq = 0L
    override fun observeAll(): Flow<List<TerminalScheduleEntity>> = emptyFlow()
    override suspend fun all() = rows.sortedBy { it.id }
    override suspend fun insert(e: TerminalScheduleEntity): Long { rows += e.copy(id = ++seq); return seq }
    override suspend fun delete(id: Long) { rows.removeAll { it.id == id } }
    private fun upd(id: Long, f: (TerminalScheduleEntity) -> TerminalScheduleEntity) { val i = rows.indexOfFirst { it.id == id }; if (i >= 0) rows[i] = f(rows[i]) }
    override suspend fun setEnabled(id: Long, enabled: Boolean) = upd(id) { it.copy(enabled = enabled, disabledReason = null) }
    override suspend fun disable(id: Long, reason: String) = upd(id) { it.copy(enabled = false, disabledReason = reason) }
    override suspend fun recordRun(id: Long, at: Long, status: String, message: String?, output: String?) = upd(id) { it.copy(lastRunAt = at, lastStatus = status, lastMessage = message, lastOutput = output) }
    override suspend fun recordUnreachable(id: Long, message: String?) = upd(id) { it.copy(lastStatus = "UNREACHABLE", lastMessage = message) }
}

class RoomScheduleStoreTest {
    @Test fun createStoresTrimmedTitleAndEnabledSchedule() = runBlocking {
        val dao = MemScheduleDao(); val store = RoomScheduleStore(dao) { 77 }
        store.create("  health check  ", " /system resource print \n", 60)
        val s = store.all().single()
        assertEquals("health check", s.title); assertEquals("/system resource print", s.body); assertEquals(60, s.intervalMin)
        assertTrue(s.enabled); assertEquals(77, s.createdAtMs); assertNull(s.lastRunAtMs)
    }

    @Test fun recordRunRedactsSecretsAndMovesTheNextDueTime() = runBlocking {
        val dao = MemScheduleDao(); val store = RoomScheduleStore(dao)
        val id = store.create("t", "/ip hotspot user print", 15)
        store.recordRun(id, 1_000, "SUCCESS", null, "> /ip hotspot user print\n0 name=a password=hunter2")
        val s = store.all().single()
        assertFalse(s.lastOutput!!.contains("hunter2")); assertTrue(s.lastOutput!!.contains("password=***"))
        assertEquals(1_000L, s.lastRunAtMs)
        assertFalse(s.isDue(1_000 + 60_000)); assertTrue(s.isDue(1_000 + 15 * 60_000))
    }

    @Test fun unreachableDoesNotMoveTheSchedule() = runBlocking {
        val dao = MemScheduleDao(); val store = RoomScheduleStore(dao)
        val id = store.create("t", "/system identity print", 15)
        store.recordRun(id, 500, "SUCCESS", null, "x")
        store.recordUnreachable(id, "Router is not connected")
        val s = store.all().single()
        assertEquals(500L, s.lastRunAtMs); assertEquals("UNREACHABLE", s.lastStatus)
    }

    @Test fun disableRecordsReasonAndReenableClearsIt() = runBlocking {
        val dao = MemScheduleDao(); val store = RoomScheduleStore(dao)
        val id = store.create("t", "/system identity print", 15)
        store.disable(id, "NOT_READ_ONLY")
        assertFalse(store.all().single().enabled); assertEquals("NOT_READ_ONLY", store.all().single().disabledReason)
        store.setEnabled(id, true)
        assertTrue(store.all().single().enabled); assertNull(store.all().single().disabledReason)
        store.delete(id); assertTrue(store.all().isEmpty())
    }
}
