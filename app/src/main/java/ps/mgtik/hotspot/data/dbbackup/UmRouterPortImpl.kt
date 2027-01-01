package ps.mgtik.hotspot.data.dbbackup

import kotlinx.coroutines.CancellationException
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.UmGeneration
import ps.mgtik.hotspot.data.userman.UserManDialect
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.domain.dbbackup.*
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject
import javax.inject.Singleton

/**
 * منفذ الراوتر: يمرّ حصراً عبر [UserManSource.withDialect] (قناة الاتصال المعتمدة وكشف الجيل v6/v7) دون أي مسار بديل.
 * لا نشترط حالة CONNECTED المخزَّنة (قد تتأخر أثناء إعادة تشغيل الخدمة بعد load): نحاول فعلياً ونصنّف الخطأ.
 */
@Singleton
class UmRouterPortImpl @Inject constructor(
    private val userMan: UserManSource,
    private val routerState: IRouterStateManager
) : UmRouterPort {

    override fun host(): String = routerState.status.value.config.host

    private fun config(): RouterConfig {
        val c = routerState.status.value.config
        if (c.host.isBlank()) throw DbBackupException(DbErr.NOT_CONNECTED, "router is not configured")
        return c
    }

    private suspend fun <T> op(kind: RouterOpKind = RouterOpKind.STANDARD, block: suspend (RouterApi, UserManDialect) -> T): T =
        when (val r = userMan.withDialect(config(), kind, block)) {
            is AppResult.Success -> r.data
            is AppResult.Error -> throw DbBackupException(
                if (r.error.retryable) DbErr.NOT_CONNECTED else DbErr.ROUTER, r.error.message, r.error.retryable
            )
            is AppResult.Loading -> throw DbBackupException(DbErr.ROUTER, "router busy", retryable = true)
        }

    override suspend fun probe(): RouterProbe = op(RouterOpKind.BULK) { api, d ->
        val res = api.print("/system/resource").firstOrNull()
        val version = res?.string("version").orEmpty()
        val gen = if (d.generation == UmGeneration.V7) UmGen.V7 else UmGen.V6
        RouterProbe(gen, version, config().host, d.databaseInfo(api), UmDbCapabilities.forGeneration(gen))
    }

    override suspend fun fileSize(fileName: String): Long? = op { api, _ ->
        api.print("/file", query = mapOf("name" to fileName), props = listOf("name", "size"))
            .firstOrNull { it.string("name") == fileName }?.string("size")?.toLongOrNull()
    }

    override suspend fun saveDatabase(name: String, overwrite: Boolean) = op(RouterOpKind.BULK) { api, d -> d.saveDatabase(api, name, overwrite) }

    override suspend fun loadDatabase(name: String) = op(RouterOpKind.BULK) { api, d -> d.loadDatabase(api, name) }

    override suspend fun optimizeDatabase(): Boolean = op(RouterOpKind.BULK) { api, d -> d.optimizeDatabase(api) }

    override suspend fun removeFile(fileName: String): Boolean = op { api, _ -> api.remove("/file", fileName) }
}
