package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.DiscoveryRecord
import ps.mgtik.hotspot.domain.model.LocalUserRecord
import ps.mgtik.hotspot.domain.model.UserUsageSnapshot
import ps.mgtik.hotspot.domain.model.UserUsageState

/**
 * قواعد البحث والفرز لقائمة المستخدمين (دوال نقية بلا شبكة ولا واجهة). كانت مضمّنة في الشاشة؛ نقلها هنا يجعل
 * القاعدة واحدة وقابلة للاختبار، والشاشة تعرض نتيجتها فقط. السلوك مطابق لما كان.
 */
object UserListRules {

    /**
     * المستخدمون المُدارون بعد البحث والتصفية. كل مجموعة فارغة = لا تصفية بها.
     * - [statusNames] أسماء وسوم الحالة؛ [labelOf] يعيد وسم المستخدم (null = بلا وسم فلا يطابق تصفية صريحة).
     * - البحث (غير حساس لحالة الأحرف) في اسم المستخدم على الراوتر ومعرّف المالك واسم المالك إن عُرف.
     */
    fun filterManaged(
        users: List<LocalUserRecord>,
        query: String,
        classNames: Set<String>,
        statusNames: Set<String>,
        ownerIds: Set<String>,
        labelOf: (LocalUserRecord) -> String?,
        ownerNames: Map<String, String>
    ): List<LocalUserRecord> {
        val q = query.trim()
        return users.filter { u ->
            (statusNames.isEmpty() || labelOf(u) in statusNames) &&
                (classNames.isEmpty() || u.systemClass.name in classNames) &&
                (ownerIds.isEmpty() || u.ownerId in ownerIds) &&
                (q.isEmpty() ||
                    u.routerUsername.contains(q, ignoreCase = true) ||
                    u.ownerId.contains(q, ignoreCase = true) ||
                    ownerNames[u.ownerId]?.contains(q, ignoreCase = true) == true)
        }
    }

    /** مستخدمو Null (موجودون على الراوتر بلا سجل): البحث في اسم المستخدم فقط. */
    fun filterNull(users: List<DiscoveryRecord>, query: String): List<DiscoveryRecord> {
        val q = query.trim()
        return users.filter { it.routerUsername.contains(q, ignoreCase = true) }
    }

    /**
     * فلتر بطاقات الاستهلاك ([statKey] = EXPIRED | ACTIVE | UNUSED | ACTIVE_TODAY؛ null = بلا فلتر).
     * لا لقطة ناجحة ([snapshot] = null) ⇒ لا دليل للتصفية فلا يُخفى أحد (القائمة لا تفرغ بسبب فشل قراءة؛ الشريط العلوي يعرض حالة الخطأ).
     */
    fun matchesStat(statKey: String?, username: String, snapshot: UserUsageSnapshot?): Boolean {
        if (statKey == null || snapshot == null) return true
        val key = username.trim().lowercase()
        return when (statKey) {
            "EXPIRED" -> snapshot.states[key] == UserUsageState.EXPIRED
            "ACTIVE" -> snapshot.states[key] == UserUsageState.ACTIVE
            "UNUSED" -> snapshot.states[key] == UserUsageState.UNUSED
            "ACTIVE_TODAY" -> snapshot.activeToday?.contains(key) == true
            else -> true
        }
    }

    /** الترتيب: بالاسم تصاعدياً، أو الأحدث إنشاءً أولاً. */
    fun sort(users: List<LocalUserRecord>, byName: Boolean): List<LocalUserRecord> =
        if (byName) users.sortedBy { it.routerUsername.lowercase() } else users.sortedByDescending { it.createdAt }
}
