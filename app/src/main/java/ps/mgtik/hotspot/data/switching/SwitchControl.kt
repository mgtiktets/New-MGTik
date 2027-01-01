package ps.mgtik.hotspot.data.switching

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
import ps.mgtik.hotspot.domain.switching.PortControl
import ps.mgtik.hotspot.domain.switching.PortControl.isTrue
import ps.mgtik.hotspot.domain.switching.Row
import ps.mgtik.hotspot.domain.switching.SwitchPort
import javax.inject.Inject
import javax.inject.Singleton

/**
 * المسار الوحيد لتعديل منافذ السويتش: وصف المنفذ وتعطيله وتفعيله.
 * كل تعديل: قراءة الحالة الحالية ← تنفيذ ← إعادة قراءة للتحقق.
 */
@Singleton
class SwitchControl @Inject constructor(
    private val manager: RouterConnectionManager,
    private val coordinator: RouterReadCoordinator
) {
    enum class Reason {
        PORT_NOT_FOUND, STATE_CHANGED, MANAGEMENT_PORT, PATH_UNKNOWN, PENDING_REVERT,
        NAME_UNSAFE, GUARD_FAILED, PERMISSION, REJECTED, NOT_APPLIED
    }

    sealed interface Outcome {
        /** guardLeft: طُبّق التغيير لكن تعذّر إلغاء مهمة الاسترجاع، فسيُلغيه الراوتر. */
        data class Done(val guardLeft: Boolean = false) : Outcome
        data class Refused(val reason: Reason, val detail: String = "") : Outcome
        /** انقطع الاتصال أثناء التنفيذ. guarded: مهمة الاسترجاع مثبتة على الراوتر. */
        data class Lost(val guarded: Boolean, val detail: String) : Outcome
    }

    data class Check(val isManagement: Boolean, val pathKnown: Boolean, val risks: List<PortControl.Risk>)

    /** فحص قبل عرض التأكيد. يُعاد فحص مسار الإدارة عند التنفيذ. */
    suspend fun check(config: RouterConfig, port: SwitchPort): AppResult<Check> =
        manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            val path = PortControl.managementPath(config.username, pathTables(api))
            val risks = PortControl.risks(
                port.name, port,
                routes = api.optional("/ip/route"),
                addresses = api.optional("/ip/address"),
                dhcpClients = api.optional("/ip/dhcp-client"),
                pppoeClients = api.optional("/interface/pppoe-client"),
                dhcpServers = api.optional("/ip/dhcp-server"),
                vlanInterfaces = api.optional("/interface/vlan")
            )
            Check(path?.contains(port.name) == true, path != null, risks)
        }

    suspend fun setComment(config: RouterConfig, port: String, expected: String, comment: String): Outcome =
        run(config, armed = { false }) { api ->
            val row = api.port(port) ?: return@run Outcome.Refused(Reason.PORT_NOT_FOUND)
            if (row["comment"].orEmpty() != expected) return@run Outcome.Refused(Reason.STATE_CHANGED)
            api.set(ETHERNET, row.getValue(".id"), mapOf("comment" to comment))
            if (api.port(port)?.get("comment").orEmpty() == comment) Outcome.Done() else Outcome.Refused(Reason.NOT_APPLIED)
        }

    /**
     * قبل التغيير تُثبَّت مهمة على الراوتر تعيد الحالة السابقة بعد دقيقتين، ولا تُلغى إلا بعد قراءة
     * الحالة الجديدة عبر الاتصال نفسه. إن انقطع الاتصال بقيت المهمة واسترجع الراوتر وحده.
     */
    suspend fun setDisabled(config: RouterConfig, port: String, disable: Boolean): Outcome {
        var armed = false
        return run(config, armed = { armed }) { api ->
            val row = api.port(port) ?: return@run Outcome.Refused(Reason.PORT_NOT_FOUND)
            val previous = isTrue(row["disabled"])
            if (previous == disable) return@run Outcome.Refused(Reason.STATE_CHANGED)
            if (disable) {
                val path = PortControl.managementPath(config.username, pathTables(api))
                    ?: return@run Outcome.Refused(Reason.PATH_UNKNOWN)
                if (port in path) return@run Outcome.Refused(Reason.MANAGEMENT_PORT)
            }
            if (api.rows(SCHEDULER).any { it["name"].orEmpty().startsWith(PortControl.GUARD_PREFIX) }) {
                return@run Outcome.Refused(Reason.PENDING_REVERT)
            }
            val guard = PortControl.GUARD_PREFIX + System.currentTimeMillis()
            val script = PortControl.revertScript(row, previous, guard) ?: return@run Outcome.Refused(Reason.NAME_UNSAFE)
            api.add(
                SCHEDULER,
                mapOf("name" to guard, "interval" to GUARD_INTERVAL, "on-event" to script, "policy" to "read,write")
            )
            val installed = api.rows(SCHEDULER).firstOrNull { it["name"] == guard }
            if (!PortControl.guardArmed(installed)) {
                installed?.get(".id")?.let { api.remove(SCHEDULER, it) }
                return@run Outcome.Refused(Reason.GUARD_FAILED)
            }
            val guardId = installed!!.getValue(".id")
            armed = true
            try {
                api.set(ETHERNET, row.getValue(".id"), mapOf("disabled" to disable))
            } catch (e: RouterCommandRejected) {
                api.remove(SCHEDULER, guardId)
                armed = false
                throw e
            }
            val applied = isTrue(api.port(port)?.get("disabled")) == disable
            val removed = try {
                api.remove(SCHEDULER, guardId)
                api.rows(SCHEDULER).none { it["name"] == guard }
            } catch (e: RouterCommandRejected) {
                false
            }
            if (!applied) Outcome.Refused(Reason.NOT_APPLIED) else Outcome.Done(guardLeft = !removed)
        }
    }

    private suspend fun run(config: RouterConfig, armed: () -> Boolean, block: suspend (RouterApi) -> Outcome): Outcome {
        val result = manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            try {
                block(api)
            } catch (e: RouterCommandRejected) {
                Outcome.Refused(Reason.REJECTED, e.routerMessage)
            } catch (e: RouterApiException) {
                if (e.error.code != ApiError.CODE_ROUTER_PERMISSION_DENIED) throw e
                Outcome.Refused(Reason.PERMISSION)
            }
        }
        coordinator.invalidateTags("${config.host}:${config.apiPort}|", setOf(ReadTag.NETWORK))
        return when (result) {
            is AppResult.Success -> result.data
            is AppResult.Error -> Outcome.Lost(armed(), result.error.message)
            AppResult.Loading -> Outcome.Lost(armed(), "")
        }
    }

    private suspend fun pathTables(api: RouterApi) = PortControl.Tables(
        sessions = api.rows("/user/active"),
        arp = api.rows("/ip/arp"),
        interfaces = api.rows("/interface"),
        hosts = api.optional("/interface/bridge/host"),
        vlans = api.optional("/interface/vlan"),
        bonds = api.optional("/interface/bonding")
    )

    private suspend fun RouterApi.port(name: String): Row? = rows(ETHERNET).firstOrNull { it["name"] == name }

    private suspend fun RouterApi.rows(path: String): List<Row> = print(path).map { it.toRow() }

    /** جدول قد لا يوجد على هذا الجهاز (حزمة غير مثبتة). */
    private suspend fun RouterApi.optional(path: String): List<Row> = try {
        rows(path)
    } catch (e: RouterCommandRejected) {
        emptyList()
    }

    private fun JsonObject.toRow(): Row =
        entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()

    private companion object {
        const val ETHERNET = "/interface/ethernet"
        const val SCHEDULER = "/system/scheduler"
        const val GUARD_INTERVAL = "00:02:00"
    }
}
