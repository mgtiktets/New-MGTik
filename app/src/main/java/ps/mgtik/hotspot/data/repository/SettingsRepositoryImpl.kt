package ps.mgtik.hotspot.data.repository

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.emitAll
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.data.cloud.source.CloudSettingsDataSource
import ps.mgtik.hotspot.data.local.prefs.UserManConfigLocalStore
import ps.mgtik.hotspot.domain.model.NetworkCompanyInfo
import ps.mgtik.hotspot.domain.model.UserManConfig
import ps.mgtik.hotspot.domain.repository.ISettingsRepository
import javax.inject.Inject
import javax.inject.Singleton

/**
 * SettingsRepositoryImpl - تطبيق مستودع الإعدادات.
 */
@Singleton
class SettingsRepositoryImpl @Inject constructor(
    private val cloudDataSource: CloudSettingsDataSource,
    private val userManConfigStore: UserManConfigLocalStore
) : ISettingsRepository {

    override fun getCompanyInfo(): Flow<NetworkCompanyInfo> =
        cloudDataSource.getCompanyInfo()

    override suspend fun updateCompanyInfo(info: NetworkCompanyInfo, idempotencyKey: String): AppResult<Unit> {
        return cloudDataSource.saveCompanyInfo(info, idempotencyKey).let { 
            if (it is AppResult.Success) AppResult.Success(Unit) 
            else AppResult.Error((it as AppResult.Error).error)
        }
    }

    override fun getRouterConfig(): Flow<RouterConfig> =
        cloudDataSource.getRouterConfig()

    override suspend fun updateRouterConfig(config: RouterConfig, idempotencyKey: String): AppResult<Unit> {
        return cloudDataSource.saveRouterConfig(config, idempotencyKey).let {
            if (it is AppResult.Success) AppResult.Success(Unit)
            else AppResult.Error((it as AppResult.Error).error)
        }
    }

    /**
     * إعداد User Manager محلي بعد الترحيل الأول. نقرأ Firestore مرة واحدة فقط عندما لا توجد نسخة محلية،
     * ثم تصبح كل القراءات والتعديلات محلية؛ فشل السحابة لا يبدّل الإعداد المحفوظ ولا يمنع تشغيل RouterOS.
     */
    override fun getUserManConfig(): Flow<UserManConfig> = flow {
        if (userManConfigStore.hasStoredConfig() && userManConfigStore.loadError() != null) {
            throw IllegalStateException("Saved local User Manager configuration could not be decrypted", userManConfigStore.loadError())
        }
        if (!userManConfigStore.hasStoredConfig()) {
            val legacyResult = cloudDataSource.fetchLegacyUserManConfigFromServer()
            val legacy = (legacyResult as? AppResult.Success)?.data
                ?: throw IllegalStateException(
                    (legacyResult as? AppResult.Error)?.error?.message
                        ?: "User Manager settings have not been migrated yet; connect once or configure them locally."
                )
            if (!userManConfigStore.save(legacy)) {
                throw IllegalStateException("Could not persist User Manager settings locally")
            }
        }
        emitAll(userManConfigStore.config.filterNotNull())
    }

    /** لا تُرسل إعدادات User Manager إلى Firestore؛ تُحفظ محلياً والسر يُشفّر بمفتاح Android Keystore. */
    override suspend fun updateUserManConfig(config: UserManConfig): AppResult<Unit> =
        if (userManConfigStore.save(config)) AppResult.Success(Unit)
        else AppResult.Error(ApiError.mapThrowable(IllegalStateException("Could not securely save User Manager settings locally")))

    override suspend fun pingCloud(): AppResult<Long> = cloudDataSource.pingCloud()
}
