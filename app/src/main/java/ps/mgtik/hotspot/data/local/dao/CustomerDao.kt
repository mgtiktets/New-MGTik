package ps.mgtik.hotspot.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.data.local.entity.CustomerNoteEntity
import ps.mgtik.hotspot.data.local.entity.CustomerProfileEntity
import ps.mgtik.hotspot.data.local.entity.CustomerTagEntity
import ps.mgtik.hotspot.data.local.entity.CustomerTicketIndexEntity

/** اسم عميل محفوظ لمفتاح هاتف (لعرض الاسم بدل الرقم في القوائم). */
data class NameRow(val k: String, val name: String?)

@Dao
interface CustomerDao {
    // ---- الملف ----
    @Query("SELECT * FROM customer WHERE customer_key = :key")
    fun observeProfile(key: String): Flow<CustomerProfileEntity?>

    @Query("SELECT * FROM customer WHERE customer_key = :key")
    suspend fun getProfile(key: String): CustomerProfileEntity?

    @Upsert
    suspend fun putProfile(item: CustomerProfileEntity)

    @Query("SELECT customer_key AS k, display_name AS name FROM customer WHERE display_name IS NOT NULL AND display_name != ''")
    fun observeNames(): Flow<List<NameRow>>

    @Query("SELECT * FROM customer WHERE customer_key IN (:keys)")
    suspend fun profilesByKeys(keys: List<String>): List<CustomerProfileEntity>

    // ---- الملاحظات ----
    @Query("SELECT * FROM customer_note WHERE customer_key = :key ORDER BY created_at DESC")
    fun observeNotes(key: String): Flow<List<CustomerNoteEntity>>

    @Query("SELECT * FROM customer_note WHERE customer_key = :key")
    suspend fun observeNotesOnce(key: String): List<CustomerNoteEntity>

    @Upsert
    suspend fun putNote(item: CustomerNoteEntity)

    @Query("DELETE FROM customer_note WHERE note_id = :noteId")
    suspend fun deleteNote(noteId: String)

    // ---- الوسوم ----
    @Query("SELECT * FROM customer_tag WHERE customer_key = :key ORDER BY tag")
    fun observeTags(key: String): Flow<List<CustomerTagEntity>>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun putTag(item: CustomerTagEntity)

    @Query("DELETE FROM customer_tag WHERE customer_key = :key AND tag = :tag")
    suspend fun deleteTag(key: String, tag: String)

    // ---- فهرس التذاكر ----
    @Query("SELECT * FROM customer_ticket WHERE customer_key = :key ORDER BY last_message_at DESC")
    fun observeTickets(key: String): Flow<List<CustomerTicketIndexEntity>>

    @Query("DELETE FROM customer_ticket WHERE ticket_id = :ticketId")
    suspend fun deleteTicketIndex(ticketId: String)

    @Query("SELECT customer_key FROM customer_ticket WHERE ticket_id = :ticketId")
    suspend fun customerKeyOfTicket(ticketId: String): String?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertTicketsIfAbsent(items: List<CustomerTicketIndexEntity>)

    @Query(
        "UPDATE customer_ticket SET customer_key = :customerKey, username = :username, type = :type, status = :status," +
            " created_at = :createdAt, last_message_at = :lastMessageAt, message_count = :messageCount, indexed_at = :indexedAt" +
            " WHERE ticket_id = :ticketId"
    )
    suspend fun updateTicketMeta(
        ticketId: String, customerKey: String, username: String, type: String, status: String,
        createdAt: String, lastMessageAt: String, messageCount: Int, indexedAt: Long
    )

    /** إدراج/تحديث الفهرس بمعرّف التذكرة (لا تكرار) مع الحفاظ على [CustomerTicketIndexEntity.topic] الذي حدّده الموظف. */
    @Transaction
    suspend fun upsertTicketMeta(items: List<CustomerTicketIndexEntity>) {
        insertTicketsIfAbsent(items)
        items.forEach {
            updateTicketMeta(it.ticketId, it.customerKey, it.username, it.type, it.status, it.createdAt, it.lastMessageAt, it.messageCount, it.indexedAt)
        }
    }

    /** يحدّث تصنيف المشكلة فقط دون المساس ببقية الفهرس. */
    @Query("UPDATE customer_ticket SET topic = :topic WHERE ticket_id = :ticketId")
    suspend fun setTopic(ticketId: String, topic: String?)

    /** يمسح موضوعاً محذوفاً من كل التذاكر المفهرسة فلا يبقى رمز يتيم. */
    @Query("UPDATE customer_ticket SET topic = NULL WHERE topic = :code")
    suspend fun clearTopic(code: String)

    // ---- نسخ احتياطي/استعادة ----
    @Query("SELECT * FROM customer") suspend fun allProfiles(): List<CustomerProfileEntity>
    @Query("SELECT * FROM customer_note") suspend fun allNotes(): List<CustomerNoteEntity>
    @Query("SELECT * FROM customer_tag") suspend fun allTags(): List<CustomerTagEntity>
    @Query("SELECT * FROM customer_ticket") suspend fun allTicketIndex(): List<CustomerTicketIndexEntity>
    @Upsert suspend fun restoreProfiles(items: List<CustomerProfileEntity>)
    @Upsert suspend fun restoreNotes(items: List<CustomerNoteEntity>)
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun restoreTags(items: List<CustomerTagEntity>)
    @Upsert suspend fun restoreTicketIndex(items: List<CustomerTicketIndexEntity>)

    // ---- حذف عميل كاملاً (بيانات محلية فقط؛ التذاكر في السحابة لا تُمسّ) ----
    @Query("DELETE FROM customer WHERE customer_key = :key")
    suspend fun deleteProfile(key: String)

    @Query("DELETE FROM customer_note WHERE customer_key = :key")
    suspend fun deleteNotesOf(key: String)

    @Query("DELETE FROM customer_tag WHERE customer_key = :key")
    suspend fun deleteTagsOf(key: String)

    @Query("DELETE FROM customer_ticket WHERE customer_key = :key")
    suspend fun deleteTicketsOf(key: String)

    @Transaction
    suspend fun deleteCustomer(key: String) {
        deleteNotesOf(key)
        deleteTagsOf(key)
        deleteTicketsOf(key)
        deleteProfile(key)
    }
}
