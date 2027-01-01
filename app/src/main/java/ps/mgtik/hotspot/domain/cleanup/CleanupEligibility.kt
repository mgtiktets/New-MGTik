package ps.mgtik.hotspot.domain.cleanup

import ps.mgtik.hotspot.domain.umengine.ProfileState

/** دليل اشتراك مستخدم User Manager من حالات كل تعييناته. RUNNING وWAITING اشتراك صالح لا يُحذف. */
enum class SubscriptionEvidence {
    RUNNING, WAITING, ENDED, NONE, UNKNOWN;

    val allowsDelete: Boolean get() = this == ENDED || this == NONE

    companion object {
        /** [states] = null أي تعذّرت القراءة؛ [complete] = false أي قُصّت القائمة. أي دليل ناقص ⇒ UNKNOWN. */
        fun of(states: List<ProfileState>?, complete: Boolean = true): SubscriptionEvidence = when {
            states == null -> UNKNOWN
            states.any { it == ProfileState.ACTIVE || it == ProfileState.RUNNING } -> RUNNING
            states.any { it == ProfileState.WAITING } -> WAITING
            !complete || states.any { it == ProfileState.UNKNOWN } -> UNKNOWN
            states.isEmpty() -> NONE
            else -> ENDED
        }
    }
}

/** التنفيذ غير المراقب (جدولة/تشغيل الآن) لا يحذف «غير المستخدم»: لا تاريخ إنشاء يميّز الكرت الجديد غير المباع. */
object UnattendedPolicy {
    fun allows(item: CleanupItem): Boolean =
        item.state(CleanupField.USER_STATE) != "UNUSED" && item.state(CleanupField.HS_USER_STATE) != "UNUSED"
}
