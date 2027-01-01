package ps.mgtik.hotspot.domain.usecase

import ps.mgtik.hotspot.domain.model.ActiveSession
import ps.mgtik.hotspot.domain.model.ActiveSessionKind
import ps.mgtik.hotspot.domain.model.LiveSession
import ps.mgtik.hotspot.domain.usecase.LiveSessionRules.SortBy

/**
 * قواعد نقية (بلا Android) لقائمة المتصلين الموحّدة: Hotspot + User Manager.
 *
 * العدد الإجمالي = عدد عناصر [merge] نفسها؛ شاشة الجلسات النشطة وبطاقة Overview تقرآن القائمة ذاتها فلا يختلف الرقمان.
 */
object ActiveSessionRules {

    /** مرشّح نوع الاتصال في الشاشة. */
    enum class KindFilter { ALL, HOTSPOT, USER_MANAGER }

    /**
     * يدمج جلسات User Manager مع صفوف Hotspot النشطة بلا عدّ مزدوج.
     *
     * مستخدم User Manager المُوثَّق عبر Hotspot يظهر في `/ip/hotspot/active` أيضاً، وهو الاتصال نفسه لا اتصالان. لذلك يُسقَط من
     * Hotspot كل صف يطابق جلسة User Manager بالقاعدة نفسها المستعملة في تأكيد NAS ([LiveSessionRules.classify]): المستخدم دون
     * حساسية للأحرف، ثم MAC إن توفر على الطرفين، وإلا العنوان إن توفر، وإلا يكفي المستخدم. كل صف يطابق جلسة واحدة فقط.
     * ما بقي من صفوف Hotspot فهو اتصال Hotspot محلي مستقل.
     *
     * [hotspot] = null يعني تعذّر قراءة Hotspot كلياً: تُعاد جلسات User Manager وحدها (والواجهة تُعلِن أن الرقم جزئي).
     */
    fun merge(um: List<LiveSession>, hotspot: List<ActiveSession>?): List<ActiveSession> {
        val umActive = um.map { ActiveSession.fromUserMan(it) }
        if (hotspot == null) return umActive
        val free = hotspot.filter { it.kind == ActiveSessionKind.HOTSPOT }.toMutableList()
        for (s in um) {
            val idx = free.indexOfFirst { h -> sameConnection(s, h) }
            if (idx >= 0) free.removeAt(idx)
        }
        return umActive + free
    }

    fun sameConnection(um: LiveSession, h: ActiveSession): Boolean =
        h.username.equals(um.username, ignoreCase = true) && when {
            um.macAddress.isNotBlank() && h.macAddress.isNotBlank() -> h.macAddress.equals(um.macAddress, ignoreCase = true)
            um.address.isNotBlank() && h.address.isNotBlank() -> h.address == um.address
            else -> true
        }

    /** عدد كل نوع من القائمة الكاملة (قبل البحث والتصفية)؛ مجموعهما = العدد الإجمالي. */
    fun count(all: List<ActiveSession>, kind: ActiveSessionKind): Int = all.count { it.kind == kind }

    fun matchesQuery(s: ActiveSession, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return s.username.contains(q, true) || s.address.contains(q, true) || s.macAddress.contains(q, true)
    }

    /** نوع الاتصال ثم البحث ثم الباقة (الباقة المجهولة لا تطابق أي باقة محددة) ثم الترتيب. */
    fun apply(
        sessions: List<ActiveSession>,
        kind: KindFilter = KindFilter.ALL,
        query: String = "",
        profile: String? = null,
        sortBy: SortBy = SortBy.UPTIME
    ): List<ActiveSession> {
        val filtered = sessions.filter {
            when (kind) {
                KindFilter.ALL -> true
                KindFilter.HOTSPOT -> it.kind == ActiveSessionKind.HOTSPOT
                KindFilter.USER_MANAGER -> it.kind == ActiveSessionKind.USER_MANAGER
            } && matchesQuery(it, query) && (profile == null || it.profile == profile)
        }
        return when (sortBy) {
            SortBy.UPTIME -> filtered.sortedWith(compareByDescending<ActiveSession> { it.uptimeSeconds ?: -1L }.thenBy { it.username.lowercase() }.thenBy { it.key })
            SortBy.TRAFFIC -> filtered.sortedWith(compareByDescending<ActiveSession> { it.totalBytes }.thenBy { it.username.lowercase() }.thenBy { it.key })
            SortBy.NAME -> filtered.sortedWith(compareBy<ActiveSession> { it.username.lowercase() }.thenBy { it.key })
        }
    }
}
