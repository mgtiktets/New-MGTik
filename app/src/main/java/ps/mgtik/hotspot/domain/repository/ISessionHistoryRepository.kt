package ps.mgtik.hotspot.domain.repository

import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.TrackedSession
import ps.mgtik.hotspot.domain.model.UserSessionStats

/**
 * سجل جلسات المستخدم وإحصاءاته التراكمية، يُقرآن **من الراوتر (User Manager)** عند الطلب فقط.
 * لا تُخزَّن الجلسات في Firestore ولا Room (سياسة التخزين): التاريخ هو ما يحتفظ به User Manager نفسه،
 * فتنظيفه على الراوتر يقصّر السجل المعروض هنا بالضرورة.
 */
interface ISessionHistoryRepository {
    /** null = لا جلسات مغلقة مسجَّلة على الراوتر لهذا الحساب (غير متاحة، وليست صفراً). */
    suspend fun getUserStats(username: String): AppResult<UserSessionStats?>

    /** الجلسات المُغلقة للحساب، الأحدث أولاً. تُحمَّل عند الطلب فقط. */
    suspend fun getSessionHistory(username: String, limit: Int = 30): AppResult<List<TrackedSession>>
}
