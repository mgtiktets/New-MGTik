package ps.mgtik.hotspot.data.router

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.printSingle
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.routerhealth.HardwareInfo
import ps.mgtik.hotspot.domain.routerhealth.Reading
import ps.mgtik.hotspot.domain.routerhealth.ReadState
import ps.mgtik.hotspot.domain.routerhealth.ResourceInfo
import ps.mgtik.hotspot.domain.routerhealth.Row
import ps.mgtik.hotspot.domain.routerhealth.RouterHealthParser
import ps.mgtik.hotspot.domain.routerhealth.RouterHealthSnapshot
import ps.mgtik.hotspot.domain.routerhealth.ServiceKey
import ps.mgtik.hotspot.domain.routerhealth.ServiceState
import ps.mgtik.hotspot.domain.routerhealth.SystemInfo
import javax.inject.Inject
import javax.inject.Singleton

/**
 * قراءة «صحة الراوتر ومعلومات النظام» عند الطلب فقط (فتح القسم/تحديث يدوي/تحديث تلقائي اختياري)، فوق الاتصال المركزي الحالي.
 * قراءات فقط (print) في اتصال واحد، وكل قسم معزول: فشل قسم أو عدم دعمه لا يُسقط بقية الأقسام. لا تُكتب أي قيمة افتراضية.
 * الأقسام تُصنَّف بصدق: رفض الراوتر للمسار = غير متاح في هذا الإصدار، وعدم وجود صف/مفتاح = الجهاز لا يدعمه، وغير ذلك = فشل قراءة.
 */
@Singleton
class RouterHealthSource @Inject constructor(private val manager: RouterConnectionManager) {

    suspend fun read(config: RouterConfig, nowMs: Long = System.currentTimeMillis()): AppResult<RouterHealthSnapshot> =
        manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            val resource: Reading<Row> = section { Reading.ok(api.printSingle("/system/resource").toRow()) }
            val health = try {
                RouterHealthParser.health(api.print("/system/health").map { it.toRow() })
            } catch (e: CancellationException) { throw e }
            catch (e: RouterCommandRejected) { Reading.unavailableInVersion<Double>(e.routerMessage) to Reading.unavailableInVersion<Double>(e.routerMessage) }
            catch (e: Exception) { Reading.failed<Double>(e.message) to Reading.failed<Double>(e.message) }

            val hardware: Reading<HardwareInfo> = try {
                RouterHealthParser.hardware(api.print("/system/routerboard").firstOrNull()?.toRow())
            } catch (e: CancellationException) { throw e }
            catch (e: RouterCommandRejected) { Reading.unsupported(e.routerMessage) }   // مثل CHR: لا routerboard
            catch (e: Exception) { Reading.failed(e.message) }

            val ifaces = section { Reading.ok(RouterHealthParser.interfaces(api.print("/interface", props = listOf("name", "running", "disabled")).map { it.toRow() })) }
            val services = linkedMapOf<ServiceKey, Reading<ServiceState>>(
                ServiceKey.BRIDGE to table(api, "/interface/bridge", listOf("name", "disabled")),
                ServiceKey.DHCP_SERVER to table(api, "/ip/dhcp-server", listOf("name", "disabled", "invalid")),
                ServiceKey.DNS to section { Reading.ok(RouterHealthParser.dns(api.printSingle("/ip/dns").toRow())) },
                ServiceKey.HOTSPOT to table(api, "/ip/hotspot", listOf("name", "disabled", "invalid")),
                ServiceKey.RADIUS to table(api, "/radius", listOf("disabled"))
            )
            RouterHealthSnapshot(
                readAtMs = nowMs,
                system = resource.mapValue { RouterHealthParser.system(it) },
                resources = resource.mapValue { RouterHealthParser.resources(it) },
                temperatureC = health.first, voltageV = health.second,
                interfaces = ifaces, services = services, hardware = hardware
            )
        }

    private suspend fun table(api: ps.mgtik.hotspot.core.network.RouterApi, path: String, props: List<String>): Reading<ServiceState> =
        section { Reading.ok(RouterHealthParser.tableService(api.print(path, props = props).map { it.toRow() })) }

    private suspend fun <T> section(block: suspend () -> Reading<T>): Reading<T> = try {
        block()
    } catch (e: CancellationException) { throw e }
    catch (e: RouterCommandRejected) { Reading.unavailableInVersion(e.routerMessage) }
    catch (e: Exception) { Reading.failed(e.message ?: e.javaClass.simpleName) }

    private fun <A, B> Reading<A>.mapValue(f: (A) -> B): Reading<B> =
        if (state == ReadState.AVAILABLE && value != null) Reading.ok(f(value)) else Reading(state, null, note)

    private fun JsonObject.toRow(): Row = entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()
}
