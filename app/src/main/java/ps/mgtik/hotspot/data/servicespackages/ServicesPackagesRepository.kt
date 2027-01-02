package ps.mgtik.hotspot.data.servicespackages

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.servicespackages.ChangeWarning
import ps.mgtik.hotspot.domain.servicespackages.Inventory
import ps.mgtik.hotspot.domain.servicespackages.ServiceChange
import ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies
import ps.mgtik.hotspot.domain.servicespackages.UpdateInfo
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsTelemetry
import ps.mgtik.hotspot.ops.data.OpsEventDao
import ps.mgtik.hotspot.ops.data.toModel
import javax.inject.Inject
import javax.inject.Singleton

/** يربط المحرك بالاتصال المركزي وبسجل العمليات الحالي (لا اتصال ولا قاعدة بيانات جديدة). */
@Singleton
class ServicesPackagesRepository @Inject constructor(
    private val manager: RouterConnectionManager,
    private val events: OpsEventDao
) {
    val engine = ServicesPackagesEngine(record = OpsTelemetry::record)

    fun session(config: RouterConfig) = object : RouterSession {
        override val useSsl: Boolean = config.useSsl
        override suspend fun <T> run(longRunning: Boolean, block: suspend (RouterApi) -> T): AppResult<T> =
            manager.execute(config, kind = if (longRunning) RouterOpKind.BULK else RouterOpKind.STANDARD, block = block)

        override suspend fun <T> probe(block: suspend (RouterApi) -> T): AppResult<T> {
            manager.reset()
            return manager.execute(config, bypassGate = true, kind = RouterOpKind.PROBE, block = block)
        }
    }

    suspend fun inventory(config: RouterConfig): AppResult<Inventory> = engine.readInventory(session(config))

    suspend fun apply(config: RouterConfig, change: ServiceChange, confirmed: Set<ChangeWarning>): ChangeResult =
        engine.applyServiceChange(session(config), change, confirmed)

    suspend fun checkUpdates(config: RouterConfig): AppResult<UpdateInfo> = engine.checkUpdates(session(config))

    suspend fun managePackage(
        config: RouterConfig,
        name: String,
        action: PackageAction,
        confirmedAssessment: RouterFeatureDependencies.ChangeAssessment
    ): AppResult<List<ps.mgtik.hotspot.domain.servicespackages.RouterPackage>> =
        engine.managePackage(session(config), name, action, confirmedAssessment)


    /** عمليات هذه الوحدة من سجل العمليات المحلي، الأحدث أولاً. */
    fun activity(limit: Int = 200): Flow<List<OpsEvent>> =
        events.observeTimeline(
            since = 0, minSeverity = 0, sources = listOf(OpsSource.ROUTEROS.name),
            q = ServicesPackagesEngine.OP_PREFIX, qExact = null, qBodies = null, limit = limit
        ).map { rows -> rows.map { it.toModel() } }
}
