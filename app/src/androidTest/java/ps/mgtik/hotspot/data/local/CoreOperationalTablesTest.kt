package ps.mgtik.hotspot.data.local

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ps.mgtik.hotspot.data.local.db.MgtikCoreDatabase
import ps.mgtik.hotspot.data.local.entity.AdRecordEntity
import ps.mgtik.hotspot.data.local.entity.AuditLogEntity
import ps.mgtik.hotspot.data.local.entity.NotificationEventEntity
import ps.mgtik.hotspot.data.local.entity.OfflineCommandEntity
import ps.mgtik.hotspot.data.local.entity.UmDbOperationEntity
import ps.mgtik.hotspot.data.local.entity.UsageBucketEntity
import ps.mgtik.hotspot.data.local.entity.UsageCheckpointEntity
import ps.mgtik.hotspot.data.local.entity.UsageStateEntity

/** الجداول التشغيلية الدائمة (طابور/إشعارات/قياس/إعلانات/سجل/عمليات نسخ) بأسمائها وأعمدتها الجديدة. */
@RunWith(AndroidJUnit4::class)
class CoreOperationalTablesTest {
    private lateinit var db: MgtikCoreDatabase

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, MgtikCoreDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun tearDown() { db.close() }

    private fun tables(): Set<String> {
        val out = mutableSetOf<String>()
        db.openHelper.readableDatabase.query("SELECT name FROM sqlite_master WHERE type='table'").use { while (it.moveToNext()) out += it.getString(0) }
        return out
    }

    private fun event(id: String, uid: String = "u1", level: String = "INFO", ts: Long = 1_000L, read: Boolean = false) =
        NotificationEventEntity(id, uid, "t", "m", "GENERAL", level, "APP", null, null, null, null, null, null, null, 1, read, ts, false)

    @Test fun all_operational_tables_exist_with_new_names_and_old_ones_are_gone() {
        val t = tables()
        listOf("batch", "batch_saga", "batch_item", "offline_command", "notification_event", "usage_checkpoint", "usage_bucket",
            "usage_state", "ad_record", "um_db_operation", "audit_log").forEach { assertTrue("missing $it", it in t) }
        listOf("offline_commands", "notification_events", "usage_checkpoints", "usage_buckets", "ad_records", "um_db_operations",
            "audit_logs", "generation_runs", "staged_vouchers", "batch_log", "batch_log_items", "executions").forEach { assertFalse("old $it", it in t) }
    }

    @Test fun offline_command_queue_roundtrip_and_exhaustion() = runBlocking {
        val dao = db.offlineCommandDao()
        dao.insertCommand(OfflineCommandEntity("c1", "T", "{}", "k1", 1L, 0, null))
        dao.insertCommand(OfflineCommandEntity("c2", "T", "{}", "k2", 2L, 0, null))
        dao.incrementAttemptCount("c1", "boom")
        assertEquals(listOf("c1", "c2"), dao.getRunnableCommands(3).map { it.commandId })
        dao.markFailed("c1", 3, "dead")
        assertEquals(listOf("c2"), dao.getRunnableCommands(3).map { it.commandId })
        assertEquals(1, dao.observeExhaustedCount(3).first())
        dao.deleteCommandById("c2")
        assertEquals(listOf("c1"), dao.getAllCommandsFlow().first().map { it.commandId })
    }

    @Test fun notifications_isolation_read_sync_and_retention_keep_critical() = runBlocking {
        val dao = db.notificationEventDao()
        dao.upsert(event("a", ts = 1_000L)); dao.upsert(event("b", level = "CRITICAL", ts = 2_000L)); dao.upsert(event("x", uid = "u2"))
        assertEquals(listOf("b", "a"), dao.observe("u1", 10).first().map { it.id })
        assertEquals(2, dao.pendingSync("u1", 10).size)
        assertEquals(1, dao.markSynced("a", "u1", 1_000L))
        assertEquals(1, dao.markRead("a", "u1"))
        assertTrue(dao.get("a", "u1")!!.isRead)
        assertEquals(1, dao.pruneOlderThan("u1", 5_000L)) // a فقط: الحرج b لا يُحذف
        assertNull(dao.get("a", "u1")); assertEquals("b", dao.get("b", "u1")!!.id)
        assertEquals(1, dao.count("u2"))
    }

    @Test fun usage_tables_persist_and_reset() = runBlocking {
        val dao = db.usageDao()
        dao.upsertCheckpoints(listOf(UsageCheckpointEntity("s1", "u", 1L, 2L, 5_000L, false)))
        dao.upsertBuckets(listOf(UsageBucketEntity("DAY", 20_000L, 10L, 5L, 60_000L, 0L)))
        dao.upsertState(UsageStateEntity(1, 5_000L, 0L, 5_000L, 1))
        assertEquals(1, dao.checkpoints().size)
        assertEquals(10L, dao.bucket("DAY", 20_000L)!!.downloadBytes)
        assertEquals(1, dao.deleteCheckpointsBefore(6_000L))
        dao.resetAll()
        assertNull(dao.state()); assertNull(dao.bucket("DAY", 20_000L))
    }

    @Test fun ad_record_and_audit_log_and_um_operation_roundtrip() = runBlocking {
        val ads = db.adRecordDao()
        val ad = AdRecordEntity("r1", "ad1", "sig", "{}", true, null, null, null, "NOT_INSTALLED", 1, 1L, 1L, null, null)
        ads.upsert(ad); ads.upsert(ad.copy(revision = 2, updatedAt = 2L))
        assertEquals(2, ads.find("r1", "ad1")!!.revision)
        ads.delete("r1", "ad1"); assertNull(ads.find("r1", "ad1"))

        val audit = db.auditLogDao()
        audit.insertLog(AuditLogEntity("l1", 1_000L, "A", "detail ali", "u", "INFO"))
        audit.insertLog(AuditLogEntity("l2", 2_000L, "B", "detail", "u", "ERROR"))
        assertEquals(listOf("l2", "l1"), audit.getAllLogs().first().map { it.id })
        assertEquals(1, audit.deleteOldInfoLogs(5_000L))
        assertEquals(listOf("l2"), audit.getAllLogs().first().map { it.id })

        val ops = db.umDbOperationDao()
        val id = ops.insert(UmDbOperationEntity(type = "BACKUP", startedAt = 1L, durationMs = 0L, backupName = null, deviceHost = "h", result = "RUNNING", error = null))
        ops.failRunning()
        assertEquals("FAILED", ops.observe(10).first().single { it.id == id }.result)
    }
}
