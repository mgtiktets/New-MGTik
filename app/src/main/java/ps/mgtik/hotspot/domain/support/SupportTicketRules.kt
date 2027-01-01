package ps.mgtik.hotspot.domain.support

import ps.mgtik.hotspot.domain.model.SupportTicket

enum class SupportSort { LATEST_ACTIVITY, OLDEST, UNREAD_FIRST }

enum class SupportDateRange(val days: Int?) { ALL(null), TODAY(1), LAST_7(7), LAST_30(30) }

/** تصفية/ترتيب القائمة المحمّلة (ما لا يمكن فرضه على الخادم دون فهارس إضافية: البحث، غير المقروء، التاريخ). */
object SupportTicketRules {

    /** @param sinceIso أقدم createdAt مقبول (ISO) أو null. */
    fun apply(
        tickets: List<SupportTicket>,
        query: String,
        unreadOnly: Boolean,
        sinceIso: String?,
        sort: SupportSort
    ): List<SupportTicket> {
        val q = query.trim()
        val filtered = tickets.filter { t ->
            (!unreadOnly || t.unreadByAdmin > 0) &&
                (sinceIso == null || t.createdAt >= sinceIso) &&
                (q.isEmpty() || t.username.contains(q, ignoreCase = true) || t.contact.contains(q, ignoreCase = true) ||
                    t.id.contains(q, ignoreCase = true) || t.description.contains(q, ignoreCase = true) ||
                    t.lastMessagePreview.contains(q, ignoreCase = true))
        }
        return when (sort) {
            SupportSort.LATEST_ACTIVITY -> filtered.sortedByDescending { it.lastMessageAt }
            SupportSort.OLDEST -> filtered.sortedBy { it.createdAt }
            SupportSort.UNREAD_FIRST -> filtered.sortedWith(
                compareByDescending<SupportTicket> { it.unreadByAdmin > 0 }.thenByDescending { it.lastMessageAt }
            )
        }
    }
}
