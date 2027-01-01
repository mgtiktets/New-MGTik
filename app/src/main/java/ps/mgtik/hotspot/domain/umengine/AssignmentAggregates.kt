package ps.mgtik.hotspot.domain.umengine

/** كل تعيينات الراوتر مجمّعة بالمستخدم (اسمه بحروف صغيرة) بصفوف خام؛ [complete] false إن بُتر الناتج بسقف الحجم. */
data class UmAssignmentBulk(
    val byUser: Map<String, List<RawAssignmentRow>>,
    val complete: Boolean,
    val sourcePath: String? = null,
    val userField: String? = null
)

/**
 * الحالة العامة لكل مستخدم من [UserAggregateResolver] لفلاتر القائمة: المصدر الوحيد للحالة فلا تُحسب في الشاشات.
 * مستخدم غائب عن المصدر: NO_PROFILE إن اكتملت القراءة، وإلا NEEDS_REVIEW (لا نحكم بعدم وجود تعيين من قراءة مبتورة).
 */
data class AssignmentAggregates(val byUser: Map<String, AggregateState>, val complete: Boolean) {
    fun stateOf(username: String): AggregateState =
        byUser[username.trim().lowercase()] ?: if (complete) AggregateState.NO_PROFILE else AggregateState.NEEDS_REVIEW

    companion object {
        fun from(bulk: UmAssignmentBulk, nowMs: Long): AssignmentAggregates = AssignmentAggregates(
            bulk.byUser.mapValues { (user, rows) -> UserAggregateResolver.resolve(AssignmentFactory.build(user, rows, nowMs), bulk.complete).state },
            bulk.complete
        )
    }
}
