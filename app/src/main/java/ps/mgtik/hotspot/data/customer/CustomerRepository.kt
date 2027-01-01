package ps.mgtik.hotspot.data.customer

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import ps.mgtik.hotspot.data.local.dao.CustomerDao
import ps.mgtik.hotspot.data.local.entity.CustomerNoteEntity
import ps.mgtik.hotspot.data.local.entity.CustomerProfileEntity
import ps.mgtik.hotspot.data.local.entity.CustomerTagEntity
import ps.mgtik.hotspot.data.local.entity.CustomerTicketIndexEntity
import ps.mgtik.hotspot.domain.support.PhoneNormalizer
import java.util.UUID
import ps.mgtik.hotspot.data.local.prefs.AppPreferences
import ps.mgtik.hotspot.domain.model.SupportTicket
import javax.inject.Inject
import javax.inject.Singleton

/**
 * CustomerRepository - ملف عميل الدعم الفني (محلي دائم في MgtikCoreDatabase، بلا أي كتابة إلى Firestore).
 * المرحلة الحالية: فهرسة التذاكر بحسب العميل. بقية العمليات (ملف/ملاحظات/وسوم) تضاف في مهامها.
 */
@Singleton
class CustomerRepository @Inject constructor(
    private val dao: CustomerDao,
    private val prefs: AppPreferences
) {
    /** يفهرس التذاكر ذات الرقم الموثوق فقط (idempotent بمعرّف التذكرة). يعيد عدد ما فُهرس. */
    suspend fun indexTickets(tickets: List<SupportTicket>, now: Long = System.currentTimeMillis()): Int {
        if (tickets.isEmpty()) return 0
        val cc = prefs.phoneCountryCode()
        val rows = tickets.mapNotNull { it.toCustomerIndexEntity(cc, now) }
        if (rows.isNotEmpty()) dao.upsertTicketMeta(rows)
        return rows.size
    }

    /** مفتاح العميل لرقم/نص تواصل، أو null إن لم يكن رقماً موثوقاً. */
    fun keyOf(contact: String?): String? = PhoneNormalizer.normalize(contact, prefs.phoneCountryCode())

    data class Card(
        val key: String,
        val profile: CustomerProfileEntity?,
        val notes: List<CustomerNoteEntity>,
        val tags: List<String>,
        val tickets: List<CustomerTicketIndexEntity>
    ) {
        val displayName: String? get() = profile?.displayName?.takeIf { it.isNotBlank() }
    }

    /** بطاقة العميل الحية (ملف + ملاحظات + وسوم + فهرس التذاكر). الملف قد يكون null (لم يُنشأ بعد). */
    fun observeCard(key: String): Flow<Card> = combine(
        dao.observeProfile(key), dao.observeNotes(key), dao.observeTags(key), dao.observeTickets(key)
    ) { profile, notes, tags, tickets -> Card(key, profile, notes, tags.map { it.tag }, tickets) }

    private suspend fun profileOrNew(key: String, now: Long): CustomerProfileEntity =
        dao.getProfile(key) ?: CustomerProfileEntity(key, null, null, null, false, now, now)

    suspend fun setName(key: String, name: String?, now: Long = System.currentTimeMillis()) {
        val clean = name?.trim()?.take(MAX_NAME)?.takeIf { it.isNotEmpty() }
        dao.putProfile(profileOrNew(key, now).copy(displayName = clean, updatedAt = now))
    }

    /** تقييم العميل 1..5 أو null لإزالته (منفصل عن جودة الخدمة). */
    suspend fun setRating(key: String, rating: Int?, now: Long = System.currentTimeMillis()) {
        require(rating == null || rating in 1..5) { "rating must be 1..5" }
        dao.putProfile(profileOrNew(key, now).copy(rating = rating, updatedAt = now))
    }

    /** ربط مستخدم: [confirmed] = false مقترح، true أكّده الموظف. username فارغ يفك الربط. */
    suspend fun linkUser(key: String, username: String?, confirmed: Boolean, now: Long = System.currentTimeMillis()) {
        val clean = username?.trim()?.takeIf { it.isNotEmpty() }
        dao.putProfile(profileOrNew(key, now).copy(linkedUsername = clean, linkedConfirmed = clean != null && confirmed, updatedAt = now))
    }

    suspend fun saveNote(key: String, noteId: String?, text: String, now: Long = System.currentTimeMillis()) {
        val clean = text.trim().take(MAX_NOTE)
        require(clean.isNotEmpty()) { "empty note" }
        dao.putProfile(profileOrNew(key, now).copy(updatedAt = now))
        val id = noteId ?: UUID.randomUUID().toString()
        val created = if (noteId != null) dao.observeNotesOnce(key).firstOrNull { it.noteId == noteId }?.createdAt ?: now else now
        dao.putNote(CustomerNoteEntity(id, key, clean, created, now))
    }

    suspend fun deleteNote(noteId: String) = dao.deleteNote(noteId)

    suspend fun addTag(key: String, tag: String, now: Long = System.currentTimeMillis()) {
        val clean = tag.trim().take(MAX_TAG)
        require(clean.isNotEmpty()) { "empty tag" }
        dao.putProfile(profileOrNew(key, now).copy(updatedAt = now))
        dao.putTag(CustomerTagEntity(key, clean))
    }

    suspend fun removeTag(key: String, tag: String) = dao.deleteTag(key, tag)

    /** تصنيف مشكلة تذكرة يحدده الموظف (null يمسحه). */
    suspend fun setTicketTopic(ticketId: String, topicCode: String?) = dao.setTopic(ticketId, topicCode)

    /** حذف ملف العميل وملاحظاته ووسومه وفهرسه محلياً (التذاكر في السحابة لا تُمسّ). */
    suspend fun deleteCustomer(key: String) = dao.deleteCustomer(key)

    /** يزيل التذكرة المحذوفة من الفهرس المحلي كي لا تبقى في سجل العميل. */
    suspend fun forgetTicket(ticketId: String) = dao.deleteTicketIndex(ticketId)

    /** كل أسماء العملاء المحفوظة (مفتاح الهاتف → الاسم) لعرضها بدل الأرقام. */
    fun observeNames(): Flow<Map<String, String>> =
        dao.observeNames().map { rows -> rows.mapNotNull { r -> r.name?.let { r.k to it } }.toMap() }

    /** أسماء العملاء المحفوظة لمفاتيح معينة (غير المسمّين لا يظهرون في الخريطة). */
    suspend fun namesFor(keys: Collection<String>): Map<String, String> =
        keys.distinct().chunked(500).flatMap { dao.profilesByKeys(it) }
            .mapNotNull { p -> p.displayName?.takeIf { it.isNotBlank() }?.let { p.customerKey to it } }.toMap()

    companion object {
        const val MAX_NAME = 80
        const val MAX_NOTE = 1000
        const val MAX_TAG = 30
    }
}
