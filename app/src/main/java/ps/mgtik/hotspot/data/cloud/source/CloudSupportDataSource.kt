package ps.mgtik.hotspot.data.cloud.source

import com.google.firebase.firestore.AggregateSource
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.core.result.safeApiCall
import ps.mgtik.hotspot.domain.model.*
import ps.mgtik.hotspot.domain.support.SupportTime
import ps.mgtik.hotspot.domain.support.TicketLifecycle
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * CloudSupportDataSource - تذاكر الدعم الفني (support_tickets) القادمة من صفحة الهوتسبوت.
 *
 * المستمعات (snapshots) باردة: تبدأ عند التجميع وتلغى بإلغائه، والمالك الوحيد لدورة حياتها ViewModel الشاشة
 * (flatMapLatest) فلا تتكرر عند التنقل. تحميل الصفحات بزيادة limit (يعاد إنشاء المستمع الواحد، لا مستمع إضافي).
 * كل تغيير مركّب (رسالة + حالة + عدّادات + سجل) في WriteBatch واحد فيبقى متسقاً.
 */
@Singleton
class CloudSupportDataSource @Inject constructor(
    private val firestore: FirebaseFirestore,
    private val authDataSource: CloudAuthDataSource
) {
    private val tickets = firestore.collection(COLLECTION)

    private fun requireAdminUid(): String =
        authDataSource.getCurrentUser()?.uid?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("No authenticated admin session")

    // ───────────── القراءة اللحظية ─────────────

    /** التصفية بالحالة/النوع على الخادم (تحتاج فهارس support_tickets في firestore.indexes.json)، والباقي في [SupportTicketRules]. */
    fun observeTickets(status: TicketStatus?, type: TicketType?, limit: Int): Flow<List<SupportTicket>> {
        var q: Query = tickets
        if (status != null) q = q.whereEqualTo("status", status.name)
        if (type != null) q = q.whereEqualTo("type", type.name)
        return q.orderBy("lastMessageAt", Query.Direction.DESCENDING)
            .limit(limit.toLong())
            .snapshots()
            .map { snap -> snap.documents.mapNotNull { it.toTicket() } }
    }

    /** تذاكر فيها رسائل غير مقروءة للإدارة (للإشعار المحلي). بلا ترتيب فلا يحتاج فهرساً. */
    fun observeUnreadTickets(): Flow<List<SupportTicket>> =
        tickets.whereGreaterThan("unreadByAdmin", 0).snapshots()
            .map { snap -> snap.documents.mapNotNull { it.toTicket() } }

    fun observeTicket(ticketId: String): Flow<SupportTicket?> =
        tickets.document(ticketId).snapshots().map { it.toTicket() }

    /** آخر [limit] رسالة مرتبةً تصاعدياً؛ زيادة limit تحمّل الأقدم. */
    fun observeMessages(ticketId: String, limit: Int): Flow<List<SupportMessage>> =
        tickets.document(ticketId).collection("messages")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(limit.toLong())
            .snapshots()
            .map { snap -> snap.documents.mapNotNull { it.toMessage() }.reversed() }

    /**
     * صفحة تذاكر مرتبة بآخر نشاط تنازلياً لمسح الفهرس المحلي (قراءة واحدة، لا مستمع). [cursor] = lastMessageAt لآخر تذكرة
     * في الصفحة السابقة: الصفحة التالية تبدأ منه **شاملاً** (startAt) فلا تُفقد تذاكر بنفس الطابع الزمني، والتكرار تمتصه الفهرسة (idempotent).
     * ترتيب بحقل واحد فلا يحتاج فهرساً مركباً.
     */
    suspend fun loadTicketsPage(cursor: String?, pageSize: Int): AppResult<List<SupportTicket>> = safeApiCall {
        var q: Query = tickets.orderBy("lastMessageAt", Query.Direction.DESCENDING)
        if (cursor != null) q = q.startAt(cursor)
        q.limit(pageSize.toLong()).get().await().documents.mapNotNull { it.toTicket() }
    }

    suspend fun loadCounts(): AppResult<SupportCounts> = safeApiCall {
        coroutineScope {
            val n = async { count(tickets.whereEqualTo("status", TicketStatus.NEW.name)) }
            val r = async { count(tickets.whereEqualTo("status", TicketStatus.REVIEWING.name)) }
            val wa = async { count(tickets.whereGreaterThan("unreadByAdmin", 0)) }
            val wc = async { count(tickets.whereEqualTo("status", TicketStatus.WAITING_CUSTOMER.name)) }
            val rs = async { count(tickets.whereEqualTo("status", TicketStatus.RESOLVED.name)) }
            val rp = async { count(tickets.whereEqualTo("status", TicketStatus.REPLIED.name)) }
            val cl = async { count(tickets.whereEqualTo("status", TicketStatus.CLOSED.name)) }
            SupportCounts(
                new = n.await(), reviewing = r.await(), waitingAdmin = wa.await(),
                waitingCustomer = wc.await(), resolved = rs.await(), replied = rp.await(), closed = cl.await()
            )
        }
    }

    private suspend fun count(q: Query): Int = q.count().get(AggregateSource.SERVER).await().count.toInt()

    suspend fun loadHistory(ticketId: String): AppResult<List<TicketHistoryEvent>> = safeApiCall {
        tickets.document(ticketId).collection("history")
            .orderBy("createdAt", Query.Direction.DESCENDING).limit(HISTORY_LIMIT).get().await()
            .documents.map { d ->
                TicketHistoryEvent(
                    id = d.id,
                    action = d.getString("action").orEmpty(),
                    fromStatus = d.getString("fromStatus"),
                    toStatus = d.getString("toStatus"),
                    adminUid = d.getString("adminUid").orEmpty(),
                    createdAt = d.getString("createdAt").orEmpty()
                )
            }
    }

    // ───────────── الكتابة ─────────────

    /**
     * رد الإدارة: رسالة + تحديث التذكرة (آخر رسالة، حالة، عدّادات القراءة) + حدث سجل، في عملية واحدة.
     * [messageId] يولَّده المستدعي مرة لكل مسودة: إعادة المحاولة تكتب المستند نفسه بدل رسالة ثانية.
     * [previewOverride] نص بديل لـlastMessagePreview (يُخزَّن في مستند التذكرة المقروء لحامل الرمز): يُستعمل للرسائل الحاوية على كلمة مرور فلا تظهر في المعاينة.
     * عند انقطاع الاتصال تُحفظ الكتابة في كاش Firestore وتُرسل عند عودته (لا تُعاد يدوياً كي لا تتضاعف العدّادات).
     */
    suspend fun sendReply(ticket: SupportTicket, messageId: String, text: String, previewOverride: String? = null): AppResult<Unit> = safeApiCall {
        require(TicketLifecycle.canReply(ticket.status)) { "Ticket is ${ticket.status}" }
        val uid = requireAdminUid()
        val now = SupportTime.nowIso()
        val next = TicketLifecycle.statusAfterAdminReply(ticket.status)
        val ref = tickets.document(ticket.id)
        val batch = firestore.batch()
        batch.set(
            ref.collection("messages").document(messageId),
            mapOf("messageId" to messageId, "sender" to "ADMIN", "message" to text, "createdAt" to now, "messageType" to "TEXT")
        )
        batch.update(
            ref,
            mapOf(
                "status" to next.name,
                "updatedAt" to now,
                "lastMessageAt" to now,
                "lastMessagePreview" to (previewOverride ?: text.preview()),
                "lastMessageSender" to "ADMIN",
                "unreadByAdmin" to 0,
                "unreadByCustomer" to FieldValue.increment(1),
                "messageCount" to FieldValue.increment(1)
            )
        )
        batch.set(ref.collection("history").document(UUID.randomUUID().toString()), historyMap("REPLIED", ticket.status.name, next.name, uid, now))
        commit(batch)
    }

    /** تغيير الحالة (الانتقالات المسموحة فقط). الإغلاق وإعادة الفتح يضيفان رسالة نظام يراها العميل. */
    suspend fun changeStatus(ticket: SupportTicket, to: TicketStatus): AppResult<Unit> = safeApiCall {
        check(TicketLifecycle.canTransition(ticket.status, to)) { "Illegal transition ${ticket.status} -> $to" }
        val uid = requireAdminUid()
        val now = SupportTime.nowIso()
        val ref = tickets.document(ticket.id)
        val batch = firestore.batch()
        val reopen = TicketLifecycle.isReopen(ticket.status, to)
        val action = when {
            to == TicketStatus.CLOSED -> "CLOSED"
            reopen -> "REOPENED"
            else -> "STATUS_CHANGED"
        }
        val updates = mutableMapOf<String, Any>("status" to to.name, "updatedAt" to now)
        if (action == "CLOSED" || action == "REOPENED") {
            val sid = UUID.randomUUID().toString()
            batch.set(
                ref.collection("messages").document(sid),
                mapOf(
                    "messageId" to sid, "sender" to "ADMIN", "messageType" to "SYSTEM", "createdAt" to now,
                    "message" to if (action == "CLOSED") "أُغلق الطلب من الإدارة" else "أُعيد فتح الطلب من الإدارة"
                )
            )
            updates["messageCount"] = FieldValue.increment(1)
        }
        batch.update(ref, updates)
        batch.set(ref.collection("history").document(UUID.randomUUID().toString()), historyMap(action, ticket.status.name, to.name, uid, now))
        commit(batch)
    }

    suspend fun markRead(ticketId: String): AppResult<Unit> = safeApiCall {
        tickets.document(ticketId).update("unreadByAdmin", 0).await()
        Unit
    }

    // ───────────── تعديل/حذف رسالة وحذف طلب كلياً ─────────────

    /** تعديل نص رسالة كتبتها الإدارة (لا تُعدَّل كلمات العميل ولا رسائل النظام). يُحدَّث معاينة التذكرة إن كانت هي الأخيرة. */
    suspend fun editMessage(ticket: SupportTicket, message: SupportMessage, newText: String): AppResult<Unit> = safeApiCall {
        require(message.sender == MessageSender.ADMIN && message.type == SupportMessageType.TEXT) { "Only admin text messages can be edited" }
        val text = newText.trim()
        require(text.isNotEmpty() && text.length <= MAX_MESSAGE_CHARS) { "Invalid message length" }
        val uid = requireAdminUid()
        val now = SupportTime.nowIso()
        val ref = tickets.document(ticket.id)
        val batch = firestore.batch()
        batch.update(ref.collection("messages").document(message.id), mapOf("message" to text, "editedAt" to now))
        if (message.createdAt >= ticket.lastMessageAt) batch.update(ref, mapOf("lastMessagePreview" to text.preview(), "updatedAt" to now))
        batch.set(ref.collection("history").document(UUID.randomUUID().toString()), historyMap("MESSAGE_EDITED", null, null, uid, now))
        commit(batch)
    }

    /**
     * حذف رسالة من المحادثة. إن كانت الأخيرة يُعاد ضبط آخر رسالة في التذكرة من السابقة لها
     * (معاينة رسالة إدارة سابقة تُترك فارغة: قد تكون حاوية على كلمة مرور خُبّئت معاينتها وقت الإرسال).
     */
    suspend fun deleteMessage(ticket: SupportTicket, message: SupportMessage): AppResult<Unit> = safeApiCall {
        val uid = requireAdminUid()
        val now = SupportTime.nowIso()
        val ref = tickets.document(ticket.id)
        val updates = mutableMapOf<String, Any>("messageCount" to FieldValue.increment(-1), "updatedAt" to now)
        if (message.createdAt >= ticket.lastMessageAt) {
            val prev = ref.collection("messages").orderBy("createdAt", Query.Direction.DESCENDING).limit(2).get().await()
                .documents.firstOrNull { it.id != message.id }?.toMessage()
            if (prev != null) {
                updates["lastMessageAt"] = prev.createdAt
                updates["lastMessageSender"] = prev.sender.name
                updates["lastMessagePreview"] = if (prev.sender == MessageSender.CUSTOMER && prev.type == SupportMessageType.TEXT) prev.message.preview() else ""
            }
        }
        val batch = firestore.batch()
        batch.delete(ref.collection("messages").document(message.id))
        batch.update(ref, updates)
        batch.set(ref.collection("history").document(UUID.randomUUID().toString()), historyMap("MESSAGE_DELETED", null, null, uid, now))
        commit(batch)
    }

    /**
     * حذف التذكرة كلياً من السحابة: الرسائل ثم السجل (إن سمحت القواعد) ثم مستند التذكرة آخراً،
     * فانقطاع العملية في المنتصف يُبقي التذكرة ظاهرة لإعادة المحاولة. لا تراجع بعد النجاح.
     */
    suspend fun deleteTicket(ticketId: String): AppResult<Unit> = safeApiCall {
        requireAdminUid()
        val ref = tickets.document(ticketId)
        // لا نحذف المستند الأب إذا تعذّر تنظيف أي مجموعة فرعية؛ حذف الأب لا يحذف subcollections في Firestore.
        deleteAll(ref.collection("messages"))
        deleteAll(ref.collection("history"))
        withTimeoutOrNull(DELETE_WAIT_MS) { ref.delete().await() } ?: throw java.util.concurrent.TimeoutException("delete ticket")
    }

    private suspend fun deleteAll(col: CollectionReference) {
        repeat(MAX_DELETE_ROUNDS) {
            val docs = col.limit(DELETE_PAGE.toLong()).get().await().documents
            if (docs.isEmpty()) return
            val batch = firestore.batch()
            docs.forEach { batch.delete(it.reference) }
            val committed = withTimeoutOrNull(DELETE_WAIT_MS) { batch.commit().await() }
            if (committed == null) throw java.util.concurrent.TimeoutException("delete subcollection page")
        }
        // لا نعتبر التنظيف ناجحاً لمجرد استنفاد عدد الدفعات؛ تحقّق من عدم بقاء مستندات.
        val remaining = col.limit(1).get().await().documents
        check(remaining.isEmpty()) { "Support subcollection cleanup limit reached" }
    }

    private suspend fun commit(batch: com.google.firebase.firestore.WriteBatch) {
        // لا ننتظر تأكيد الخادم بلا حد: دون اتصال تبقى الكتابة في الكاش وتُرسل لاحقاً (الواجهة تراها فوراً)
        withTimeoutOrNull(COMMIT_WAIT_MS) { batch.commit().await() }
    }

    private fun historyMap(action: String, from: String?, to: String?, uid: String, now: String) =
        mapOf("action" to action, "fromStatus" to from, "toStatus" to to, "adminUid" to uid, "createdAt" to now)

    // ───────────── التحويل ─────────────

    private fun String.preview(): String = replace(Regex("\\s+"), " ").take(80)

    private fun DocumentSnapshot.toTicket(): SupportTicket? {
        if (!exists()) return null
        return SupportTicket(
            id = id,
            type = enumOr(getString("type"), TicketType.PROBLEM),
            username = getString("username").orEmpty(),
            contact = getString("contact").orEmpty(),
            description = getString("description").orEmpty(),
            status = enumOr(getString("status"), TicketStatus.NEW),
            createdAt = getString("createdAt").orEmpty(),
            updatedAt = getString("updatedAt").orEmpty(),
            lastMessageAt = getString("lastMessageAt").orEmpty(),
            lastMessagePreview = getString("lastMessagePreview").orEmpty(),
            lastMessageSender = enumOr(getString("lastMessageSender"), MessageSender.CUSTOMER),
            unreadByAdmin = getLong("unreadByAdmin")?.toInt() ?: 0,
            unreadByCustomer = getLong("unreadByCustomer")?.toInt() ?: 0,
            messageCount = getLong("messageCount")?.toInt() ?: 0
        )
    }

    private fun DocumentSnapshot.toMessage(): SupportMessage? {
        if (!exists()) return null
        return SupportMessage(
            id = id,
            sender = enumOr(getString("sender"), MessageSender.CUSTOMER),
            message = getString("message").orEmpty(),
            createdAt = getString("createdAt").orEmpty(),
            type = enumOr(getString("messageType"), SupportMessageType.TEXT),
            editedAt = getString("editedAt")
        )
    }

    private inline fun <reified E : Enum<E>> enumOr(raw: String?, default: E): E =
        runCatching { enumValueOf<E>(raw.orEmpty()) }.getOrDefault(default)

    private companion object {
        const val COLLECTION = "support_tickets"
        const val HISTORY_LIMIT = 50L
        const val COMMIT_WAIT_MS = 8_000L
        const val DELETE_WAIT_MS = 20_000L
        const val DELETE_PAGE = 400
        const val MAX_DELETE_ROUNDS = 200
        const val MAX_MESSAGE_CHARS = 2000
    }
}
