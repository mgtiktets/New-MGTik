package ps.mgtik.hotspot.domain.repository

import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.usecase.UmLogQuery
import ps.mgtik.hotspot.domain.usecase.UmLogSearchResult
import ps.mgtik.hotspot.domain.model.UserActivityAnalysis

/**
 * IUmLogRepository - قراءة سجلات User Manager الفعلية من الراوتر (قراءة فقط) عبر اتصال User Manager المعتمد.
 * لا سجلات محلية ولا بيانات بديلة: تعذّر القراءة = خطأ صريح.
 */
interface IUmLogRepository {
    /**
     * بحث في السجل بالمعايير [query]. لا يُستدعى إلا بضغط «بحث» (لا قراءة تلقائية). النتائج المحدّثة (أقل من 30 ثانية) لنفس مرشحات
     * الراوتر تُعاد دون قراءة جديدة، و[forceRefresh] = true يتجاوزها. فشل قابل لإعادة المحاولة يُعاد مرة واحدة.
     */
    suspend fun search(query: UmLogQuery, forceRefresh: Boolean = false): AppResult<UmLogSearchResult>

    /** تحليل نشاط مستخدم واحد من UM Log وجلساته الفعلية، بربط صارم بالمستخدم. */
    suspend fun readUserActivity(username: String, forceRefresh: Boolean = false): AppResult<UserActivityAnalysis>
}
