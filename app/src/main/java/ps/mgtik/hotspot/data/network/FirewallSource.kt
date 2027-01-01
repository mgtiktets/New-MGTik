package ps.mgtik.hotspot.data.network

import ps.mgtik.hotspot.domain.firewall.FirewallAnalyzer
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.domain.model.RouterConfig
import javax.inject.Inject

private const val FILTER = "/ip/firewall/filter"
private const val GUARD = "/system/scheduler"
private val FIREWALL_TABLES = setOf("filter", "nat", "mangle", "raw")
private val FIREWALL_TAG = Regex("mgtik-fw[0-9]{1,16}")

class FirewallSource @Inject constructor(private val manager: RouterConnectionManager) {
    private suspend fun RouterApi.rows(path: String) = print(path).map { o ->
        o.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()
    }

    suspend fun read(config: RouterConfig) = manager.execute(config) { api ->
        listOf(FILTER, "/ip/firewall/nat", "/ip/firewall/mangle", "/ip/firewall/address-list", "/ip/service",
            "/ip/firewall/raw", "/ip/firewall/layer7-protocol", "/ip/firewall/connection/tracking", "/interface", "/ip/firewall/service-port", "/interface/list", "/interface/list/member", "/ip/address", GUARD)
            .associateWith { api.rows(it) }
    }

    /** يضيف حارساً يحذف القواعد بعد 5 دقائق ما لم يؤكدها المشغل، ثم القواعد. */
    suspend fun apply(config: RouterConfig, tag: String, rules: List<Map<String, String>>, table: String = "filter") = manager.execute(config) { api ->
        require(table in FIREWALL_TABLES) { "جدول Firewall غير مسموح" }
        require(FIREWALL_TAG.matches(tag)) { "معرّف عملية الحماية غير صالح" }
        require(rules.isNotEmpty()) { "لا توجد قواعد للتطبيق" }
        require(rules.all { it["comment"]?.matches(Regex("${Regex.escape(tag)}:[0-9]{1,4}")) == true }) {
            "تعليق إحدى القواعد لا يطابق معرّف العملية"
        }
        val path = "/ip/firewall/$table"
        check(api.rows(GUARD).none { it["name"].orEmpty().startsWith("mgtik-fw") }) { "يوجد تطبيق بانتظار التأكيد" }
        val new = FirewallAnalyzer.missing(rules, api.rows(path))
        check(new.isNotEmpty()) { "كل القواعد موجودة مسبقاً" }
        // نقطة استعادة على الراوتر قبل أي إضافة
        api.command("/system/backup/save", mapOf("name" to tag))
        api.command("$GUARD/add", mapOf("name" to tag, "interval" to "00:05:00",
            "on-event" to "/ip firewall $table remove [find comment~\"^$tag:\"]; /system scheduler remove [find name=\"$tag\"]"))
        try {
            val current = if (table == "filter") api.rows(path) else emptyList()
            new.forEach { r ->
                val before = FirewallAnalyzer.insertBefore(r["chain"], current)
                api.command("$path/add", if (before == null) r else r + ("place-before" to before))
            }
            val added = api.rows(path).filter { it["comment"].orEmpty().startsWith("$tag:") }
            check(added.size == new.size && added.none { it["invalid"] == "true" }) { "لم تتحقق القواعد" }
        } catch (e: Exception) {
            withContext(NonCancellable) { api.drop(tag) }
            throw e
        }
    }

    suspend fun setDisabled(config: RouterConfig, table: String, id: String, disabled: Boolean) = manager.execute(config) { api ->
        api.command("/ip/firewall/$table/set", mapOf(".id" to id, "disabled" to if (disabled) "yes" else "no"))
    }

    suspend fun edit(config: RouterConfig, table: String, id: String, values: Map<String, String>?) = manager.execute(config) { api ->
        if (values == null) api.command("/ip/firewall/$table/remove", mapOf(".id" to id))
        else api.command("/ip/firewall/$table/set", values + (".id" to id))
    }

    /** يغلق الجلسة ثم يفتح اتصالاً جديداً ليمر على القواعد الجديدة. */
    suspend fun testConnection(config: RouterConfig) = run {
        manager.reset()
        manager.execute(config, bypassGate = true) { api -> api.rows("/system/identity").size }
    }

    suspend fun connections(config: RouterConfig) = manager.execute(config) { api ->
        api.print("/ip/firewall/connection", emptyMap(), listOf("src-address", "dst-address", "protocol", "tcp-state", "timeout"))
            .map { o -> o.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap() }
    }

    suspend fun confirm(config: RouterConfig, tag: String) = manager.execute(config) { api ->
        val guard = api.rows(GUARD).firstOrNull { it["name"] == tag }
        checkNotNull(guard) { "انتهت المهلة وحُذفت القواعد" }
        api.command("$GUARD/remove", mapOf(".id" to guard[".id"]))
    }

    suspend fun rollback(config: RouterConfig, tag: String) = manager.execute(config) { api -> api.drop(tag) }

    private suspend fun RouterApi.drop(tag: String) {
        listOf("filter", "nat", "mangle", "raw").forEach { table ->
            rows("/ip/firewall/$table").filter { it["comment"].orEmpty().startsWith("$tag:") }
                .forEach { command("/ip/firewall/$table/remove", mapOf(".id" to it[".id"])) }
        }
        rows(GUARD).filter { it["name"] == tag }.forEach { command("$GUARD/remove", mapOf(".id" to it[".id"])) }
    }
}
