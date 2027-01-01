package ps.mgtik.hotspot.data.local

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import ps.mgtik.hotspot.data.local.db.MgtikCoreDatabase
import ps.mgtik.hotspot.data.local.entity.BulkBatchEntity
import ps.mgtik.hotspot.data.local.entity.BulkItemEntity
import ps.mgtik.hotspot.data.local.entity.CustomerNoteEntity
import ps.mgtik.hotspot.data.local.entity.CustomerProfileEntity
import ps.mgtik.hotspot.data.local.entity.CustomerTagEntity
import ps.mgtik.hotspot.data.local.entity.ReplyCategoryEntity
import ps.mgtik.hotspot.data.local.entity.ReplyTemplateEntity
import ps.mgtik.hotspot.data.local.entity.ReplyTemplateVariantEntity

/** إنشاء القاعدة الدائمة من تثبيت نظيف + سلامة العلاقات (FK/CASCADE/RESTRICT) وسلوك Upsert. */
@RunWith(AndroidJUnit4::class)
class MgtikCoreDatabaseTest {
    private lateinit var db: MgtikCoreDatabase

    @Before fun setUp() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(ctx, MgtikCoreDatabase::class.java).allowMainThreadQueries().build()
    }

    @After fun tearDown() { db.close() }

    private fun tables(): Set<String> {
        val out = mutableSetOf<String>()
        db.openHelper.readableDatabase.query("SELECT name FROM sqlite_master WHERE type='table'").use { c ->
            while (c.moveToNext()) out += c.getString(0)
        }
        return out
    }

    private fun profile(key: String) = CustomerProfileEntity(key, null, null, null, false, 1L, 1L)

    @Test fun clean_install_creates_new_table_names_only() {
        val t = tables()
        listOf("customer", "customer_note", "customer_tag", "customer_ticket", "reply_category", "reply_template",
            "reply_template_variant", "bulk_batch", "bulk_item", "support_event").forEach { assertTrue("missing $it", it in t) }
        listOf("customer_profile", "customer_notes", "customer_tags", "customer_ticket_index").forEach { assertFalse("old table $it", it in t) }
    }

    @Test fun foreign_keys_are_enforced() {
        db.openHelper.readableDatabase.query("PRAGMA foreign_keys").use { c -> c.moveToFirst(); assertEquals(1, c.getInt(0)) }
    }

    @Test fun note_without_customer_is_rejected() = runBlocking {
        try {
            db.customerDao().putNote(CustomerNoteEntity("n1", "+970000", "x", 1L, 1L))
            fail("expected FK violation")
        } catch (_: SQLiteConstraintException) { }
    }

    @Test fun deleting_customer_row_cascades_notes_and_tags() = runBlocking {
        val dao = db.customerDao()
        dao.putProfile(profile("k"))
        dao.putNote(CustomerNoteEntity("n1", "k", "t", 1L, 1L))
        dao.putTag(CustomerTagEntity("k", "vip"))
        dao.deleteProfile("k")
        assertTrue(dao.observeNotesOnce("k").isEmpty())
        assertTrue(dao.observeTags("k").first().isEmpty())
    }

    @Test fun upserting_customer_keeps_children() = runBlocking {
        val dao = db.customerDao()
        dao.putProfile(profile("k"))
        dao.putNote(CustomerNoteEntity("n1", "k", "t", 1L, 1L))
        dao.putProfile(profile("k").copy(displayName = "Ali", updatedAt = 2L)) // كان REPLACE سيحذف الملاحظة بالـ CASCADE
        assertEquals(1, dao.observeNotesOnce("k").size)
        assertEquals("Ali", dao.getProfile("k")!!.displayName)
    }

    @Test fun template_upsert_keeps_variants_and_category_delete_is_restricted() = runBlocking {
        val dao = db.replyTemplateDao()
        dao.putCategory(ReplyCategoryEntity("c", "cat", 0))
        val t = ReplyTemplateEntity("t", "c", "title", "", false, 0, 1L, 1L)
        dao.saveTemplate(t, listOf(ReplyTemplateVariantEntity("t", "STANDARD", "body")))
        dao.putTemplate(t.copy(title = "new", updatedAt = 2L))
        assertEquals(1, dao.variants().size)
        try {
            dao.deleteCategoryRow("c")
            fail("expected RESTRICT")
        } catch (_: SQLiteConstraintException) { }
        dao.deleteTemplate("t")
        assertTrue(dao.variants().isEmpty())
    }

    @Test fun bulk_batch_replace_via_upsert_keeps_items_and_delete_cascades() = runBlocking {
        val dao = db.bulkDao()
        val b = BulkBatchEntity("b", 1L, null, "tpl", "body", 1)
        dao.create(b, listOf(BulkItemEntity("b", "T1", "PENDING", null, null, 1L)))
        dao.putBatch(b.copy(total = 2))
        assertEquals(1, dao.items("b").size)
        db.openHelper.writableDatabase.execSQL("DELETE FROM bulk_batch WHERE batch_id = 'b'")
        assertTrue(dao.items("b").isEmpty())
    }
}
