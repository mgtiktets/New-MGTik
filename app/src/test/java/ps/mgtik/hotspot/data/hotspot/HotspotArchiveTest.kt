package ps.mgtik.hotspot.data.hotspot

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConnectionType
import ps.mgtik.hotspot.data.local.dao.HotspotArchiveDao
import ps.mgtik.hotspot.data.local.entity.HotspotArchiveEntity
import java.io.IOException

internal class FakeArchiveDao(var failWrites: Boolean = false) : HotspotArchiveDao {
    val rows = LinkedHashMap<String, HotspotArchiveEntity>()
    override suspend fun findPendingId(routerKey: String, rowId: String, username: String): String? = rows.values.firstOrNull {
        it.routerKey == routerKey && it.routerRowId == rowId && it.username == username && it.deleteState == HotspotArchiveEntity.PENDING
    }?.archiveId
    override suspend fun put(item: HotspotArchiveEntity) {
        if (failWrites) throw IllegalStateException("disk full")
        rows[item.archiveId] = item
    }
    override suspend fun setState(id: String, state: String) { rows[id]?.let { rows[id] = it.copy(deleteState = state) } }
    override suspend fun deletePending(id: String) { if (rows[id]?.deleteState == HotspotArchiveEntity.PENDING) rows.remove(id) }
}

private class RemoveApi(var failure: Exception? = null) : RouterApi {
    override val kind = RouterConnectionType.API
    override val port = 8728
    var removes = 0
    override suspend fun print(path: String, query: Map<String, String>, props: List<String>): List<JsonObject> = emptyList()
    override suspend fun add(path: String, attrs: Map<String, Any?>) = Unit
    override suspend fun set(path: String, ref: String, attrs: Map<String, Any?>) = Unit
    override suspend fun remove(path: String, ref: String): Boolean { failure?.let { throw it }; removes++; return true }
    override suspend fun action(path: String, action: String, ref: String?) = Unit
    override fun close() = Unit
}

class HotspotArchiveTest {
    private val user = JsonObject(mapOf(".id" to "*1", "name" to "ali", "password" to "p1", "bytes-in" to "10").mapValues { JsonPrimitive(it.value) })
    private val dao = FakeArchiveDao()
    private val archiver = HotspotArchiver(dao) { 5L }

    private fun delete(api: RouterApi) = runCatching { runBlocking { archiver.archiveAndRemove(api, "r:1", user, null, ArchiveReason.SINGLE) } }

    @Test fun success_keeps_snapshot_and_missing_fields_stay_null() {
        assertTrue(delete(RemoveApi()).isSuccess)
        val row = dao.rows.values.single()
        assertEquals(HotspotArchiveEntity.DELETED, row.deleteState)
        assertEquals("p1", row.password)
        assertEquals(10L, row.bytesIn)
        assertNull(row.bytesOut)
        assertNull(row.disabled)
    }

    @Test fun storage_failure_prevents_removal() {
        dao.failWrites = true
        val api = RemoveApi()
        assertTrue(delete(api).exceptionOrNull() is ArchiveFailedException)
        assertEquals(0, api.removes)
    }

    @Test fun router_rejection_discards_snapshot() {
        delete(RemoveApi(RouterCommandRejected("no")))
        assertTrue(dao.rows.isEmpty())
    }

    @Test fun connection_loss_keeps_pending_and_retry_does_not_duplicate() {
        delete(RemoveApi(IOException("lost")))
        assertEquals(HotspotArchiveEntity.PENDING, dao.rows.values.single().deleteState)
        delete(RemoveApi())
        assertEquals(HotspotArchiveEntity.DELETED, dao.rows.values.single().deleteState)
    }

    @Test fun vanished_user_confirms_pending_snapshot() {
        delete(RemoveApi(IOException("lost")))
        runBlocking { archiver.confirmGone("r:1", "*1", "ali") }
        assertEquals(HotspotArchiveEntity.DELETED, dao.rows.values.single().deleteState)
    }
}
