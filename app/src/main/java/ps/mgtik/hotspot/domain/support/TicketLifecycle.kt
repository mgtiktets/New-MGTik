package ps.mgtik.hotspot.domain.support

import ps.mgtik.hotspot.domain.model.TicketStatus
import ps.mgtik.hotspot.domain.model.TicketStatus.*

/**
 * TicketLifecycle - قواعد انتقال حالة التذكرة (مصدر الحقيقة الوحيد في التطبيق). دوال نقية قابلة للاختبار.
 * نسخة العميل (صفحة الهوتسبوت) تنفّذ فقط: رسالة العميل على REPLIED/WAITING_CUSTOMER/RESOLVED/CLOSED ⇒ REVIEWING.
 */
object TicketLifecycle {

    private val adminTransitions: Map<TicketStatus, Set<TicketStatus>> = mapOf(
        NEW to setOf(REVIEWING, REPLIED, RESOLVED, CLOSED),
        REVIEWING to setOf(REPLIED, WAITING_CUSTOMER, RESOLVED, CLOSED),
        REPLIED to setOf(WAITING_CUSTOMER, REVIEWING, RESOLVED, CLOSED),
        WAITING_CUSTOMER to setOf(REVIEWING, RESOLVED, CLOSED),
        RESOLVED to setOf(CLOSED, REVIEWING),
        CLOSED to setOf(REVIEWING)
    )

    /** الانتقالات التي يستطيع المدير اختيارها من [from] (بلا الحالة نفسها). */
    fun allowedTransitions(from: TicketStatus): Set<TicketStatus> = adminTransitions[from].orEmpty()

    fun canTransition(from: TicketStatus, to: TicketStatus): Boolean = to in allowedTransitions(from)

    /** الرد النصي مسموح ما لم تكن التذكرة معالَجة/مغلقة (تُعاد فتحها أولاً). */
    fun canReply(status: TicketStatus): Boolean = status != RESOLVED && status != CLOSED

    /** الحالة بعد رد الإدارة: NEW/REVIEWING ⇒ REPLIED، وغيرها تبقى كما هي. */
    fun statusAfterAdminReply(status: TicketStatus): TicketStatus = when (status) {
        NEW, REVIEWING -> REPLIED
        else -> status
    }

    /** الحالة بعد رسالة العميل: الرد/الانتظار/المعالجة/الإغلاق ⇒ REVIEWING (إعادة فتح عند المعالجة/الإغلاق). */
    fun statusAfterCustomerMessage(status: TicketStatus): TicketStatus = when (status) {
        REPLIED, WAITING_CUSTOMER, RESOLVED, CLOSED -> REVIEWING
        else -> status
    }

    fun isReopen(from: TicketStatus, to: TicketStatus): Boolean =
        (from == RESOLVED || from == CLOSED) && to == REVIEWING
}
