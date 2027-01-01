package ps.mgtik.hotspot.data.network

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterApiException
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.routing.RoutingTemplates
import javax.inject.Inject

private const val SCHEDULER = "/system/scheduler"
private val OWNED = listOf("/ip/route/rule", "/ip/route")
private val READ_PATHS = listOf(
    "/ip/address", "/ip/arp", "/ip/pool",
    "/ip/route", "/ip/route/rule", "/ip/route/vrf",
    "/interface", "/interface/vlan", "/interface/bridge",
    "/routing/ospf/neighbor", "/routing/bgp/peer", SCHEDULER
)

data class RoutingSnapshot(
    val rows: Map<String, List<Map<String, String>>>,
    /** Unsupported RouterOS paths are errors, not evidence of empty tables. */
    val errors: Map<String, String>
)

class RoutingSource @Inject constructor(private val manager: RouterConnectionManager) {
    private suspend fun RouterApi.rows(path: String) = print(path).map { o ->
        o.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()
    }

    suspend fun read(config: RouterConfig) = manager.execute(config) { api ->
        val rows = linkedMapOf<String, List<Map<String, String>>>()
        val errors = linkedMapOf<String, String>()
        READ_PATHS.forEach { path ->
            try {
                rows[path] = api.rows(path)
            } catch (e: RouterCommandRejected) {
                rows[path] = emptyList()
                errors[path] = e.routerMessage.ifBlank { "رفض الراوتر قراءة هذا المسار" }
            } catch (e: RouterApiException) {
                if (e.error.code != ApiError.CODE_ROUTER_PERMISSION_DENIED) throw e
                rows[path] = emptyList()
                errors[path] = "حساب الراوتر لا يملك صلاحية قراءة هذا القسم"
            } catch (e: UnsupportedOperationException) {
                rows[path] = emptyList()
                errors[path] = e.message ?: "المسار غير مدعوم عبر وسيلة الاتصال الحالية"
            }
        }
        RoutingSnapshot(rows, errors)
    }

    /** The scheduler guard removes only this operation's tagged entries after five minutes. */
    suspend fun apply(config: RouterConfig, tag: String, items: List<RoutingTemplates.Item>) = manager.execute(config) { api ->
        require(Regex("mgtik-rt[A-Za-z0-9_-]{1,40}").matches(tag)) { "معرّف عملية التوجيه غير صالح" }
        require(items.isNotEmpty()) { "لا توجد تغييرات لتطبيقها" }
        require(items.all { item ->
            item.path in OWNED && item.attrs["comment"]?.startsWith("$tag:") == true
        }) { "تحتوي الخطة على مسار أو معرّف غير مصرح به" }

        check(api.rows(SCHEDULER).none { it["name"] == tag }) { "معرّف العملية مستخدم مسبقاً" }
        check(api.rows(SCHEDULER).none { it["name"].orEmpty().startsWith("mgtik-rt") }) {
            "يوجد تطبيق بانتظار التثبيت"
        }

        val defaults = items.filter { it.path == "/ip/route" && it.attrs["dst-address"] == "0.0.0.0/0" }
        if (defaults.isNotEmpty()) {
            check(api.rows("/ip/firewall/mangle").none {
                it["disabled"] != "true" &&
                    (!it["per-connection-classifier"].isNullOrBlank() || !it["nth"].isNullOrBlank())
            }) { "توجد موازنة مزودين مفعّلة؛ لا تدمج قالباً عاماً معها" }
        }

        val routes = api.rows("/ip/route").filter { it["disabled"] != "true" }
        items.filter { it.path == "/ip/route" }.forEach { item ->
            val attrs = item.attrs
            check(routes.none {
                it["dst-address"] == attrs["dst-address"] &&
                    it["routing-mark"].orEmpty() == attrs["routing-mark"].orEmpty() &&
                    (it["distance"] ?: "1") == (attrs["distance"] ?: "1")
            }) { "يوجد مسار لنفس الهدف ${attrs["dst-address"]} وبالمسافة نفسها" }
        }

        val find = """[find comment~"^$tag:"]"""
        // Install the rollback guard first. If this fails, no route has been changed.
        api.command("$SCHEDULER/add", mapOf(
            "name" to tag,
            "interval" to "00:05:00",
            "on-event" to """/ip route rule remove $find; /ip route remove $find; /system scheduler remove [find name="$tag"]"""
        ))
        // Fail closed: never add routes until the router confirms that the rollback task is armed.
        val guard = api.rows(SCHEDULER).firstOrNull { it["name"] == tag }
        if (!rollbackGuardArmed(guard)) {
            guard?.get(".id")?.let { api.command("$SCHEDULER/remove", mapOf(".id" to it)) }
            error("تعذر التحقق من تفعيل حارس التراجع؛ لم تُضف أي مسارات")
        }

        try {
            items.forEach { api.command("${it.path}/add", it.attrs) }
            val added = OWNED.flatMap { api.rows(it) }.count { it["comment"].orEmpty().startsWith("$tag:") }
            check(added == items.size) { "لم يطابق عدد المسارات المضافة الخطة؛ سيبدأ التراجع" }
        } catch (e: Exception) {
            withContext(NonCancellable) { api.drop(tag) }
            throw e
        }
    }

    suspend fun confirm(config: RouterConfig, tag: String) = manager.execute(config) { api ->
        require(Regex("mgtik-rt[A-Za-z0-9_-]{1,40}").matches(tag)) { "معرّف العملية غير صالح" }
        val guard = checkNotNull(api.rows(SCHEDULER).firstOrNull { it["name"] == tag }) {
            "انتهت مهلة الحماية أو لم تعد العملية موجودة"
        }
        val id = checkNotNull(guard[".id"]) { "تعذر تحديد حارس التراجع على الراوتر" }
        api.command("$SCHEDULER/remove", mapOf(".id" to id))
    }

    suspend fun rollback(config: RouterConfig, tag: String) = manager.execute(config) { api ->
        require(Regex("mgtik-rt[A-Za-z0-9_-]{1,40}").matches(tag)) { "معرّف العملية غير صالح" }
        api.drop(tag)
    }

    private fun rollbackGuardArmed(row: Map<String, String>?): Boolean =
        row != null &&
            !row["next-run"].isNullOrEmpty() &&
            (row["run-count"] ?: "0") == "0" &&
            row["disabled"] != "true" &&
            row["disabled"] != "yes"

    private suspend fun RouterApi.drop(tag: String) {
        OWNED.forEach { path ->
            rows(path).filter { it["comment"].orEmpty().startsWith("$tag:") }
                .forEach { row ->
                    val id = row[".id"] ?: return@forEach
                    command("$path/remove", mapOf(".id" to id))
                }
        }
        rows(SCHEDULER).filter { it["name"] == tag }.forEach { row ->
            val id = row[".id"] ?: return@forEach
            command("$SCHEDULER/remove", mapOf(".id" to id))
        }
    }
}
