package ps.mgtik.hotspot.domain.support

import ps.mgtik.hotspot.domain.model.SupportTicket
import ps.mgtik.hotspot.domain.model.TicketStatus

/**
 * BulkPlanner - يجهّز خطة إرسال جماعي قبل أي كتابة: رسالة مخصصة لكل تذكرة، مع استبعاد غير المناسب وبيان السبب.
 * قواعد الأمان: قالب يحتوي متغيراً حساساً (كلمة مرور) **مرفوض كلياً** في الجماعي، ولا تُمرَّر أي قيمة حساسة للمحرك أصلاً.
 */
object BulkPlanner {
    enum class Reason { NOT_REPLIABLE, MISSING_VARIABLES, DUPLICATE }

    sealed interface Entry {
        val ticketId: String
        data class Send(override val ticketId: String, val text: String, val preview: String) : Entry
        data class Skip(override val ticketId: String, val reason: Reason, val detail: String? = null) : Entry
    }

    sealed interface Plan {
        /** القالب نفسه ممنوع جماعياً (يحمل متغيراً حساساً). */
        data class Blocked(val sensitiveVariables: List<String>) : Plan
        data class Ready(val entries: List<Entry>) : Plan {
            val sends: List<Entry.Send> get() = entries.filterIsInstance<Entry.Send>()
            val skips: List<Entry.Skip> get() = entries.filterIsInstance<Entry.Skip>()
        }
    }

    /** [valuesOf] قيم غير حساسة لكل تذكرة (اسم العميل، اسم المستخدم…)؛ تُنزع منها المفاتيح الحساسة دفاعياً. */
    fun plan(body: String, tickets: List<SupportTicket>, valuesOf: (SupportTicket) -> Map<String, String?>): Plan {
        val sens = TemplateEngine.variablesOf(body).filter { it in TemplateEngine.SENSITIVE }
        if (sens.isNotEmpty()) return Plan.Blocked(sens)
        val seen = hashSetOf<String>()
        val entries = tickets.map { t ->
            when {
                !seen.add(t.id) -> Entry.Skip(t.id, Reason.DUPLICATE)
                !TicketLifecycle.canReply(t.status) -> Entry.Skip(t.id, Reason.NOT_REPLIABLE, t.status.name)
                else -> {
                    val values = valuesOf(t).filterKeys { it !in TemplateEngine.SENSITIVE }
                    val r = TemplateEngine.render(body, values)
                    if (r.complete) Entry.Send(t.id, r.text, TemplateEngine.safePreview(r))
                    else Entry.Skip(t.id, Reason.MISSING_VARIABLES, r.missing.joinToString(","))
                }
            }
        }
        return Plan.Ready(entries)
    }

    /** معرّف رسالة ثابت لكل (دفعة، تذكرة): إعادة الكتابة تستبدل المستند نفسه فلا تتكرر الرسالة. صالح كمعرّف مستند Firestore. */
    fun messageId(batchId: String, ticketId: String): String = "bulk_${batchId}_$ticketId"
}

/**
 * BulkStatusPlanner - خطة تغيير حالة جماعي قبل أي كتابة: تُستبعد التذكرة بالحالة نفسها أو التي لا يسمح [TicketLifecycle] بانتقالها إلى
 * الوجهة أو المكررة، مع سبب كل استبعاد. لا تعتمد على أي حالة بعينها: كل القواعد من [TicketLifecycle] (مصدر الحقيقة الوحيد).
 */
object BulkStatusPlanner {
    enum class Reason { SAME_STATUS, ILLEGAL_TRANSITION, DUPLICATE }

    data class Skip(val ticketId: String, val reason: Reason, val from: TicketStatus)

    data class Plan(val to: TicketStatus, val apply: List<SupportTicket>, val skips: List<Skip>)

    fun plan(tickets: List<SupportTicket>, to: TicketStatus): Plan {
        val seen = hashSetOf<String>()
        val apply = ArrayList<SupportTicket>()
        val skips = ArrayList<Skip>()
        for (t in tickets) when {
            !seen.add(t.id) -> skips += Skip(t.id, Reason.DUPLICATE, t.status)
            t.status == to -> skips += Skip(t.id, Reason.SAME_STATUS, t.status)
            !TicketLifecycle.canTransition(t.status, to) -> skips += Skip(t.id, Reason.ILLEGAL_TRANSITION, t.status)
            else -> apply += t
        }
        return Plan(to, apply, skips)
    }

    /** الحالات التي يمكن نقل تذكرة واحدة على الأقل من المحدد إليها (ما عداها لا يُعرض خياراً). */
    fun targets(tickets: List<SupportTicket>): List<TicketStatus> =
        TicketStatus.entries.filter { to -> tickets.any { it.status != to && TicketLifecycle.canTransition(it.status, to) } }

    /** هل الانتقال يرسل رسالة نظام يراها العميل (إغلاق/إعادة فتح)؟ لتنبيه الموظف قبل التأكيد. */
    fun notifiesCustomer(from: TicketStatus, to: TicketStatus): Boolean = to == TicketStatus.CLOSED || TicketLifecycle.isReopen(from, to)
}
