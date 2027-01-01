package ps.mgtik.hotspot.domain.advertising

import kotlinx.coroutines.flow.Flow

/** السجل المحلي + آخر حالة تركيب معروفة (تُحدَّث بالاكتشاف والعمليات، وليست بديلاً عن قراءة الراوتر). */
data class StoredAd(
    val record: AdRecord,
    val installStatus: AdInstallStatus,
    val loginPath: String?,
    val lastCheckedAt: Long?
)

interface AdRecordStore {
    fun observe(routerKey: String): Flow<List<StoredAd>>
    suspend fun find(routerKey: String, id: String): StoredAd?
    suspend fun save(ad: StoredAd)
    suspend fun delete(routerKey: String, id: String)
}

/** قوالب المستخدم (عامة لكل الرواترات). القوالب المدمجة في الكود [AdTemplates] ولا تُخزَّن. */
interface AdTemplateStore {
    fun observe(): Flow<List<AdTemplate>>
    suspend fun find(id: String): AdTemplate?
    suspend fun save(t: AdTemplate)
    suspend fun delete(id: String)
}
