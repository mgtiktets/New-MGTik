package ps.mgtik.hotspot.data.switching

import ps.mgtik.hotspot.data.userman.Snapshot
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterApiException
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.ReadTag
import ps.mgtik.hotspot.data.userman.RouterReadCoordinator
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.switching.Row
import ps.mgtik.hotspot.domain.switching.SwitchRaw
import ps.mgtik.hotspot.domain.switching.TableRead
import javax.inject.Inject
import javax.inject.Singleton

/**
 * قراءة طبقة Switching للراوتر الرئيسي فوق الاتصال المركزي الحالي. قراءة فقط (print / monitor once).
 * القراءة الحية (حالة وحركة) أسرع دورة من الجداول (MAC / VLAN / STP).
 */
@Singleton
class SwitchSource @Inject constructor(
    private val manager: RouterConnectionManager,
    private val coordinator: RouterReadCoordinator
) {
    suspend fun read(config: RouterConfig, force: Boolean = false): AppResult<SwitchRaw> {
        val tables = cached(config, "tables", TABLES_AGE_MS, force) { readTables(it) }
        if (tables !is AppResult.Success) return tables
        val live = cached(config, "live", LIVE_AGE_MS, force) { readLive(it) }
        if (live !is AppResult.Success) return live
        return AppResult.Success(
            tables.data.copy(
                ethernet = live.data.ethernet,
                interfaces = live.data.interfaces,
                monitor = live.data.monitor,
                traffic = live.data.traffic
            )
        )
    }

    /** عدّادات الواجهات وحدها (أمر `/interface` واحد) لعرض الترافيك، بالذاكرة المؤقتة والاتصال نفسهما. */
    suspend fun readCounters(config: RouterConfig): AppResult<Snapshot<SwitchRaw>> =
        cachedSnapshot(config, "counters", LIVE_AGE_MS, false) { api -> SwitchRaw(interfaces = table { api.print("/interface") }) }

    private suspend fun cached(
        config: RouterConfig, part: String, maxAgeMs: Long, force: Boolean, fetch: suspend (RouterApi) -> SwitchRaw
    ): AppResult<SwitchRaw> = when (val result = cachedSnapshot(config, part, maxAgeMs, force, fetch)) {
        is AppResult.Success -> AppResult.Success(result.data.data)
        is AppResult.Error -> AppResult.Error(result.error)
        AppResult.Loading -> AppResult.Loading
    }

    private suspend fun cachedSnapshot(
        config: RouterConfig, part: String, maxAgeMs: Long, force: Boolean, fetch: suspend (RouterApi) -> SwitchRaw
    ): AppResult<Snapshot<SwitchRaw>> {
        val key = "${config.host}:${config.apiPort}|switching|$part"
        return coordinator.read<SwitchRaw>(key, maxAgeMs = maxAgeMs, force = force, tags = setOf(ReadTag.NETWORK)) {
            manager.execute(config, kind = RouterOpKind.STANDARD) { api -> fetch(api) }
        }
    }

    private suspend fun readLive(api: RouterApi): SwitchRaw {
        val ethernet = table { api.print("/interface/ethernet") }
        val names = ethernet.data.mapNotNull { it["name"] }.joinToString(",")
        fun none() = names.isEmpty()
        return SwitchRaw(
            ethernet = ethernet,
            interfaces = table { api.print("/interface") },
            monitor = if (none()) TableRead.NotTried else table {
                api.raw("/interface/ethernet/monitor", attrs = mapOf("numbers" to names, "once" to ""))
            },
            traffic = if (none()) TableRead.NotTried else table {
                api.raw("/interface/monitor-traffic", attrs = mapOf("interface" to names, "once" to ""))
            }
        )
    }

    private suspend fun readTables(api: RouterApi): SwitchRaw {
        suspend fun rows(path: String) = table { api.print(path) }
        suspend fun monitor(path: String, items: TableRead): TableRead {
            val ids = items.data.mapNotNull { it[".id"] }.joinToString(",")
            return if (ids.isEmpty()) TableRead.NotTried else table { api.raw(path, attrs = mapOf("numbers" to ids, "once" to "")) }
        }
        val bridges = rows("/interface/bridge")
        val bridgePorts = rows("/interface/bridge/port")
        return SwitchRaw(
            resource = rows("/system/resource"),
            routerboard = rows("/system/routerboard"),
            switchChip = rows("/interface/ethernet/switch"),
            bridges = bridges,
            bridgeMonitor = monitor("/interface/bridge/monitor", bridges),
            bridgePorts = bridgePorts,
            bridgePortMonitor = monitor("/interface/bridge/port/monitor", bridgePorts),
            hosts = rows("/interface/bridge/host"),
            vlans = rows("/interface/bridge/vlan"),
            neighbors = rows("/ip/neighbor"),
            leases = rows("/ip/dhcp-server/lease"),
            arp = rows("/ip/arp"),
            // المفتاح العام فقط: لا تُقرأ /snmp/community أبداً لأن اسمها هو السر
            snmp = table { api.print("/snmp", props = listOf("enabled")) }
        )
    }

    /** أخطاء الأمر الواحد لا تُفشل القراءة كلها؛ انقطاع الاتصال يبقى فشلاً. */
    private suspend fun table(block: suspend () -> List<JsonObject>): TableRead = try {
        TableRead.Ok(block().map { it.toRow() })
    } catch (e: RouterCommandRejected) {
        TableRead.Unsupported
    } catch (e: RouterApiException) {
        if (e.error.code == ApiError.CODE_ROUTER_PERMISSION_DENIED) TableRead.Denied else throw e
    } catch (e: UnsupportedOperationException) {
        TableRead.NotTried // REST لا يوفّر raw بعد
    }

    private fun JsonObject.toRow(): Row =
        entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()

    private companion object {
        const val LIVE_AGE_MS = 12_000L
        const val TABLES_AGE_MS = 40_000L
    }
}
