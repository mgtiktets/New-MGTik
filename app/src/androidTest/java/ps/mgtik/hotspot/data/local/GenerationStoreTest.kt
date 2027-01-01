package ps.mgtik.hotspot.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ps.mgtik.hotspot.data.generation.RoomRunStore
import ps.mgtik.hotspot.data.hotspot.BatchLogRecorder
import ps.mgtik.hotspot.data.hotspot.HotspotGenAttrs
import ps.mgtik.hotspot.data.local.db.MgtikCoreDatabase
import ps.mgtik.hotspot.data.local.entity.BatchItemEntity
import ps.mgtik.hotspot.domain.generation.GeneratedCredential
import ps.mgtik.hotspot.domain.generation.GenerationSpec
import ps.mgtik.hotspot.domain.generation.RunState
import ps.mgtik.hotspot.domain.generation.RunStatus
import ps.mgtik.hotspot.domain.generation.StagedVoucher
import ps.mgtik.hotspot.domain.generation.VoucherState

/** ساغا التوليد وسجل الدفعات على القاعدة الدائمة: صف واحد للدفعة، علاقات، استئناف، عدم ضياع علم الإلغاء. */
@RunWith(AndroidJUnit4::class)
class GenerationStoreTest {
    private lateinit var db: MgtikCoreDatabase
    private lateinit var store: RoomRunStore

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, MgtikCoreDatabase::class.java).allowMainThreadQueries().build()
        store = RoomRunStore(db, db.generationDao())
    }

    @After fun tearDown() { db.close() }

    private fun run(key: String, status: RunStatus = RunStatus.QUEUED) = RunState(
        executionId = "EXEC-$key", idempotencyKey = key, orderId = "ORD-$key", batchId = "BATCH-$key",
        spec = GenerationSpec("P1", "gold", "O1", 3, "numeric", "", 8), status = status, progressTotal = 3,
        createdAtMillis = 1_000L
    )

    @Test fun save_then_load_roundtrips_and_keeps_creation_time() = runBlocking {
        val s = run("k1")
        store.save(s)
        store.save(s.copy(status = RunStatus.RUNNING, progressDone = 1))
        val back = store.load("EXEC-k1")!!
        assertEquals(RunStatus.RUNNING, back.status)
        assertEquals(1_000L, back.createdAtMillis)
        assertEquals(s.spec, back.spec)
        assertEquals(1, db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM batch").use { it.moveToFirst(); it.getInt(0) })
    }

    @Test fun staging_requires_saved_run_and_survives_run_updates() = runBlocking {
        try {
            store.insertStaged(listOf(StagedVoucher("EXEC-none", 1, "u", "p")))
            fail("expected FK violation")
        } catch (_: SQLiteConstraintException) { }
        store.save(run("k2"))
        store.insertStaged((1..3).map { StagedVoucher("EXEC-k2", it, "u$it", "p$it") })
        store.save(run("k2", RunStatus.RUNNING)) // كان REPLACE سيحذف الكروت بالـ CASCADE
        assertEquals(3, store.staged("EXEC-k2", null).size)
        store.setVoucherStates("EXEC-k2", listOf(1, 2), VoucherState.ROUTER_OK, null)
        store.setVoucherStates("EXEC-k2", listOf(3), VoucherState.ROUTER_FAILED, "ERR")
        assertEquals(mapOf(VoucherState.ROUTER_OK to 2, VoucherState.ROUTER_FAILED to 1), store.counts("EXEC-k2"))
        assertEquals(2, db.generationDao().getDeliverable("EXEC-k2").size)
    }

    @Test fun cancel_flag_is_not_overwritten_by_progress_saves() = runBlocking {
        store.save(run("k3"))
        store.setCancelRequested("EXEC-k3", true)
        store.save(run("k3", RunStatus.RUNNING).copy(cancelRequested = false))
        assertTrue(store.isCancelRequested("EXEC-k3"))
    }

    @Test fun resumable_runs_are_active_ones_only() = runBlocking {
        store.save(run("a", RunStatus.RUNNING)); store.save(run("b", RunStatus.COMPLETED)); store.save(run("c", RunStatus.FAILED))
        assertEquals(listOf("EXEC-a"), db.generationDao().getResumableRunIds())
    }

    @Test fun deleting_batch_row_cascades_saga_and_items() = runBlocking {
        store.save(run("k4"))
        store.insertStaged(listOf(StagedVoucher("EXEC-k4", 1, "u", "p")))
        db.openHelper.writableDatabase.execSQL("DELETE FROM batch WHERE batch_id = 'EXEC-k4'")
        assertEquals(null, db.generationDao().getRun("EXEC-k4"))
        assertTrue(db.generationDao().getStaged("EXEC-k4").isEmpty())
    }

    @Test fun hotspot_and_saga_batches_share_one_log_with_same_state_vocabulary() = runBlocking {
        val recorder = BatchLogRecorder(db.batchLogDao())
        store.save(run("k5", RunStatus.COMPLETED))
        store.insertStaged(listOf(StagedVoucher("EXEC-k5", 1, "u1", "p1", VoucherState.ROUTER_OK)))
        recorder.startHotspot("H1", BatchLogRecorder.KIND_GENERATION, "r:1",
            listOf(GeneratedCredential("h1", "x"), GeneratedCredential("h2", "y")), HotspotGenAttrs("gold", "c", "all", "", null), 2_000L)
        recorder.item("H1", 0, true, null); recorder.item("H1", 1, false, "ERR")
        val items = db.batchLogDao().items(listOf("H1", "EXEC-k5"))
        assertEquals(setOf(BatchItemEntity.CREATED, BatchItemEntity.FAILED), items.filter { it.batchId == "H1" }.map { it.state }.toSet())
        assertFalse(items.any { it.state == "CREATED" || it.state == "FAILED" })
    }

    @Test fun maintenance_closes_stale_hotspot_runs_and_deletes_old_terminal_batches_only() = runBlocking {
        val dao = db.batchLogDao()
        val day = 24L * 60 * 60 * 1000
        val now = 400 * day
        val attrs = HotspotGenAttrs("gold", "c", "all", "", null)
        val rec = BatchLogRecorder(dao)
        rec.startHotspot("H-stale", BatchLogRecorder.KIND_GENERATION, "r:1", listOf(GeneratedCredential("a", "1")), attrs, now - 2 * day)
        rec.startHotspot("H-fresh", BatchLogRecorder.KIND_GENERATION, "r:1", listOf(GeneratedCredential("b", "2")), attrs, now - 1_000L)
        rec.startHotspot("H-old", BatchLogRecorder.KIND_GENERATION, "r:1", listOf(GeneratedCredential("c", "3")), attrs, now - 300 * day)
        dao.setStatus("H-old", RunStatus.COMPLETED.name, null, now - 300 * day)
        store.save(run("run-old", RunStatus.RUNNING).copy(createdAtMillis = 1L))
        val maintenance = ps.mgtik.hotspot.data.local.maintenance.DbMaintenance(dao)
        val r = maintenance.run(now)
        assertEquals(1, r.staleRunsClosed)   // H-stale فقط
        assertEquals(1, r.oldBatchesDeleted) // H-old فقط (الساغا الجارية لا تُحذف مهما قدمت)
        assertEquals(listOf("H-fresh"), dao.items(listOf("H-stale", "H-fresh", "H-old")).filter { it.batchId == "H-fresh" }.map { it.batchId })
        assertTrue(dao.items(listOf("H-old")).isEmpty())
    }
}
