package ps.mgtik.hotspot.data.network

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterApiException
import ps.mgtik.hotspot.core.network.printSingle
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.routing.RoutingCommandDialect
import ps.mgtik.hotspot.domain.routing.RouterOsMajorVersion
import ps.mgtik.hotspot.domain.routing.RoutingTemplates
import javax.inject.Inject

private const val SCHEDULER = "/system/scheduler"
private val OWNED_V6 = listOf("/ip/route/rule", "/ip/route")
private val OWNED_V7 = listOf("/routing/rule", "/ip/route", "/routing/table")
private val READ_PATHS = listOf(
    "/ip/address", "/ip/arp", "/ip/pool",
    "/ip/route", "/ip/route/rule", "/routing/rule", "/routing/table", "/ip/route/vrf",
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

    private suspend fun RouterApi.routingVersion(): RouterOsMajorVersion {
        val raw = (printSingle("/system/resource")["version"] as? JsonPrimitive)
            ?.content?.trim().orEmpty()
        return when {
            Regex("^6\\.").containsMatchIn(raw) -> RouterOsMajorVersion.V6
            Regex("^7\\.").containsMatchIn(raw) -> RouterOsMajorVersion.V7
            else -> error("إصدار RouterOS غير معروف أو غير مدعوم: $raw")
        }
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

        val version = api.routingVersion()
        val plan = RoutingCommandDialect.adapt(items, version, tag)
        val owned = if (version == RouterOsMajorVersion.V6) OWNED_V6 else OWNED_V7
        require(plan.all { item ->
            item.path in owned && item.attrs["comment"]?.startsWith("$tag:") == true
        }) { "تحتوي الخطة على مسار أو معرّف غير مصرح به" }

        check(api.rows(SCHEDULER).none { it["name"] == tag }) { "معرّف العملية مستخدم مسبقاً" }
        check(api.rows(SCHEDULER).none { it["name"].orEmpty().startsWith("mgtik-rt") }) {
            "يوجد تطبيق بانتظار التثبيت"
        }

        val tableName = if (version == RouterOsMajorVersion.V7) {
            plan.firstOrNull { it.path == "/routing/table" }?.attrs?.get("name")
        } else null
        if (tableName != null) {
            check(api.rows("/routing/table").none { it["name"] == tableName }) {
                "جدول التوجيه $tableName موجود مسبقاً؛ لن يتم استخدامه أو حذفه"
            }
        }

        val defaults = plan.filter { it.path == "/ip/route" && it.attrs["dst-address"] == "0.0.0.0/0" }
        if (defaults.isNotEmpty()) {
            check(api.rows("/ip/firewall/mangle").none {
                it["disabled"] != "true" &&
                    (!it["per-connection-classifier"].isNullOrBlank() || !it["nth"].isNullOrBlank())
            }) { "توجد موازنة مزودين مفعّلة؛ لا تدمج قالباً عاماً معها" }
        }

        val routes = api.rows("/ip/route").filter { it["disabled"] != "true" }
        plan.filter { it.path == "/ip/route" }.forEach { item ->
            val attrs = item.attrs
            val tableKey = if (version == RouterOsMajorVersion.V7) "routing-table" else "routing-mark"
            check(routes.none {
                it["dst-address"] == attrs["dst-address"] &&
                    it[tableKey].orEmpty() == attrs[tableKey].orEmpty() &&
                    (it["distance"] ?: "1") == (attrs["distance"] ?: "1")
            }) { "يوجد مسار لنفس الهدف ${attrs["dst-address"]} وبالمسافة نفسها" }
        }

        val script = RoutingCommandDialect.rollbackScript(version, tag, tableName)
        // Install the rollback guard first. If this fails, no route has been changed.
        api.add(SCHEDULER, mapOf(
            "name" to tag,
            "interval" to "00:05:00",
            "on-event" to script
        ))
        val guard = api.rows(SCHEDULER).firstOrNull { it["name"] == tag }
        if (!rollbackGuardArmed(guard)) {
            guard?.get(".id")?.let { api.remove(SCHEDULER, it) }
            error("تعذر التحقق من تفعيل حارس التراجع؛ لم تُضف أي مسارات")
        }

        try {
            plan.forEach { api.add(it.path, it.attrs) }
            val added = owned.flatMap { api.rows(it) }.count { it["comment"].orEmpty().startsWith("$tag:") }
            check(added == plan.size) { "لم يطابق عدد المسارات المضافة الخطة؛ سيبدأ التراجع" }
        } catch (e: Exception) {
            // Preserve the original apply failure; a rollback failure is attached for diagnosis.
            try {
                withContext(NonCancellable) { api.drop(tag, version, tableName) }
            } catch (rollbackFailure: Exception) {
                e.addSuppressed(rollbackFailure)
            }
            throw e
        }
    }

    suspend fun confirm(config: RouterConfig, tag: String) = manager.execute(config) { api ->
        require(Regex("mgtik-rt[A-Za-z0-9_-]{1,40}").matches(tag)) { "معرّف العملية غير صالح" }
        val guard = checkNotNull(api.rows(SCHEDULER).firstOrNull { it["name"] == tag }) {
            "انتهت مهلة الحماية أو لم تعد العملية موجودة"
        }
        val id = checkNotNull(guard[".id"]) { "تعذر تحديد حارس التراجع على الراوتر" }
        api.remove(SCHEDULER, id)
    }

    suspend fun rollback(config: RouterConfig, tag: String) = manager.execute(config) { api ->
        require(Regex("mgtik-rt[A-Za-z0-9_-]{1,40}").matches(tag)) { "معرّف العملية غير صالح" }
        val version = api.routingVersion()
        val tableName = if (version == RouterOsMajorVersion.V7) "$tag-table" else null
        api.drop(tag, version, tableName)
    }

    private fun rollbackGuardArmed(row: Map<String, String>?): Boolean =
        row != null &&
            !row["next-run"].isNullOrEmpty() &&
            (row["run-count"] ?: "0") == "0" &&
            row["disabled"] != "true" &&
            row["disabled"] != "yes"

    private suspend fun RouterApi.drop(
        tag: String,
        version: RouterOsMajorVersion,
        tableName: String?
    ) {
        val rulePath = if (version == RouterOsMajorVersion.V6) "/ip/route/rule" else "/routing/rule"
        listOf(rulePath, "/ip/route").forEach { path ->
            rows(path).filter { it["comment"].orEmpty().startsWith("$tag:") }
                .forEach { row ->
                    val id = row[".id"] ?: return@forEach
                    remove(path, id)
                }
        }
        if (version == RouterOsMajorVersion.V7 && tableName != null) {
            val stillUsedByRoutes = rows("/ip/route").any { it["routing-table"] == tableName }
            val stillUsedByRules = rows("/routing/rule").any { it["table"] == tableName }
            if (!stillUsedByRoutes && !stillUsedByRules) {
                rows("/routing/table").filter { it["name"] == tableName && it["comment"].orEmpty().startsWith("$tag:") }
                    .forEach { row ->
                        row[".id"]?.let { remove("/routing/table", it) }
                    }
            }
        }
        rows(SCHEDULER).filter { it["name"] == tag }.forEach { row ->
            val id = row[".id"] ?: return@forEach
            remove(SCHEDULER, id)
        }
    }
}
