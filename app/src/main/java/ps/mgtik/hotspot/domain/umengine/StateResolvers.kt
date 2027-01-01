package ps.mgtik.hotspot.domain.umengine

/** Actual Profile: التعيين الذي يثبت من حالته أنه قيد الاستخدام الآن. لا يُختار بالاسم ولا بالترتيب ولا بتاريخ الإنشاء. */
sealed interface ActualProfile {
    data class Single(val assignment: UserProfileAssignment) : ActualProfile
    /** أكثر من تعيين ACTIVE: تعارض يُحتفظ بكل سجلاته. */
    data class Conflict(val assignments: List<UserProfileAssignment>) : ActualProfile
    /** لا دليل كافٍ لتحديده (قراءة ناقصة أو حالات غير معروفة)؛ لا تُختار «أول باقة». */
    data class Undetermined(val reason: Reason) : ActualProfile
    /** القراءة كاملة وكل الحالات معروفة ولا ACTIVE: لا باقة قيد الاستخدام. */
    data object None : ActualProfile

    enum class Reason { READ_INCOMPLETE, UNKNOWN_STATES }
}

object ActualProfileResolver {
    fun resolve(assignments: List<UserProfileAssignment>, readComplete: Boolean): ActualProfile {
        val active = assignments.filter { it.state == ProfileState.ACTIVE }
        return when {
            active.size == 1 -> ActualProfile.Single(active.single())
            active.size > 1 -> ActualProfile.Conflict(active)
            !readComplete -> ActualProfile.Undetermined(ActualProfile.Reason.READ_INCOMPLETE)
            assignments.any { it.state == ProfileState.UNKNOWN } -> ActualProfile.Undetermined(ActualProfile.Reason.UNKNOWN_STATES)
            else -> ActualProfile.None
        }
    }
}

enum class AggregateState { ACTIVE, WAITING, READY, EXPIRED, NO_PROFILE, NEEDS_REVIEW }

enum class ReviewReason { CONFLICTING_ACTIVE, READ_INCOMPLETE, UNRECOGNIZED_STATE }

data class UserAggregate(
    val state: AggregateState,
    val actual: ActualProfile,
    val reasons: Set<ReviewReason>,
    val counts: Map<ProfileState, Int>
)

/**
 * الحالة العامة للمستخدم من كل تعييناته، بأولوية ثابتة (الأول المنطبق يحسم):
 *  1. أكثر من ACTIVE ⇒ NEEDS_REVIEW (تعارض).
 *  2. ACTIVE واحد ⇒ ACTIVE (Used+Active=Active)، حتى لو القراءة ناقصة (الدليل الإيجابي كافٍ؛ الاكتمال في [UserAggregate.reasons]).
 *  3. قراءة غير مكتملة ⇒ NEEDS_REVIEW (لا Expired ولا No Profile من بيانات ناقصة).
 *  4. لا تعيينات ⇒ NO_PROFILE.
 *  5. أي حالة غير معروفة ⇒ NEEDS_REVIEW (قد تكون ACTIVE فلا نحكم بغيرها؛ قرار متحفظ).
 *  6. WAITING موجود ⇒ WAITING.   7. RUNNING موجود ⇒ READY (Used+Running=Ready).   8. الكل USED ⇒ EXPIRED.
 */
object UserAggregateResolver {
    fun resolve(assignments: List<UserProfileAssignment>, readComplete: Boolean): UserAggregate {
        val counts = ProfileState.entries.associateWith { s -> assignments.count { it.state == s } }
        val actual = ActualProfileResolver.resolve(assignments, readComplete)
        val reasons = buildSet {
            if (actual is ActualProfile.Conflict) add(ReviewReason.CONFLICTING_ACTIVE)
            if (!readComplete) add(ReviewReason.READ_INCOMPLETE)
            if (counts.getValue(ProfileState.UNKNOWN) > 0) add(ReviewReason.UNRECOGNIZED_STATE)
        }
        val state = when {
            actual is ActualProfile.Conflict -> AggregateState.NEEDS_REVIEW
            actual is ActualProfile.Single -> AggregateState.ACTIVE
            !readComplete -> AggregateState.NEEDS_REVIEW
            assignments.isEmpty() -> AggregateState.NO_PROFILE
            counts.getValue(ProfileState.UNKNOWN) > 0 -> AggregateState.NEEDS_REVIEW
            counts.getValue(ProfileState.WAITING) > 0 -> AggregateState.WAITING
            counts.getValue(ProfileState.RUNNING) > 0 -> AggregateState.READY
            else -> AggregateState.EXPIRED
        }
        return UserAggregate(state, actual, reasons, counts)
    }
}
