package ps.mgtik.hotspot.domain.repository

import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.NetworkCompanyInfo
import ps.mgtik.hotspot.domain.model.UserManConfig

/**
 * ISettingsRepository - عقد إدارة إعدادات النظام والهوية والاتصال (§6.15)
 * تم توحيد العقد لضمان فصل منطق التهيئة عن منطق القياسات الحيوية.
 */
interface ISettingsRepository {
    // --- معلومات الشركة والشبكة ---
    fun getCompanyInfo(): Flow<NetworkCompanyInfo>
    suspend fun updateCompanyInfo(info: NetworkCompanyInfo, idempotencyKey: String): AppResult<Unit>

    // --- إعدادات اتصال المايكروتك ---
    fun getRouterConfig(): Flow<RouterConfig>
    suspend fun updateRouterConfig(config: RouterConfig, idempotencyKey: String): AppResult<Unit>

    // --- إعداد User Manager: محلي للجهاز، مع ترحيل وحيد من وثيقة Firestore القديمة عند غياب النسخة المحلية ---
    /** الإعداد المحلي المحفوظ؛ لا يعتمد على جلسة Firebase بعد الترحيل الأول. */
    fun getUserManConfig(): Flow<UserManConfig>
    /** يحفظ الإعداد محلياً؛ سر RADIUS يُشفّر بمفتاح Android Keystore. */
    suspend fun updateUserManConfig(config: UserManConfig): AppResult<Unit>

    // --- تشخيص ---
    /** زمن استجابة الخادم (ms) من قراءة حقيقية، أو الخطأ. */
    suspend fun pingCloud(): AppResult<Long>
}
