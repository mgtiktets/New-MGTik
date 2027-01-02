package ps.mgtik.hotspot.data.network

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.domain.firewall.FirewallAnalyzer
import ps.mgtik.hotspot.domain.firewall.FirewallTransaction
import ps.mgtik.hotspot.domain.model.RouterConfig
import javax.inject.Inject

private const val FILTER = "/ip/firewall/filter"
private const val GUARD = "/system/scheduler"
private val FIREWALL_TABLES = setOf("filter", "nat", "mangle", "raw")
private val FIREWALL_TAG = Regex("mgtik-fw[0-9]{1,16}")
private val FIREWALL_TX_TAG = Regex("mgtik-fwtx[0-9a-f]{12}")
private val READ_ONLY_RULE_FIELDS = setOf(".id", "bytes", "packets", "dynamic", "invalid", "running", "disabled-time")

class FirewallSource @Inject constructor(private val manager: RouterConnectionManager) {
    private suspend fun RouterApi.rows(path: String) = print(path).map { o ->
        o.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()
    }

    suspend fun read(config: RouterConfig) = manager.execute(config) { api ->
        listOf(FILTER, "/ip/firewall/nat", "/ip/firewall/mangle", "/ip/firewall/address-list", "/ip/service",
            "/ip/firewall/raw", "/ip/firewall/layer7-protocol", "/ip/firewall/connection/tracking", "/interface",
            "/ip/firewall/service-port", "/interface/list", "/interface/list/member", "/ip/address", GUARD)
            .associateWith { api.rows(it) }
    }

    /**
     * Adds rules behind a RouterOS-side watchdog. The watchdog removes only rules carrying this
     * operation tag; it remains active if the Android process or connection disappears.
     */
    suspend fun apply(config: RouterConfig, tag: String, rules: List<Map<String, String>>, table: String = "filter") =
        manager.execute(config) { api ->
            require(table in FIREWALL_TABLES) { "جدول Firewall غير مسموح" }
            require(FIREWALL_TAG.matches(tag)) { "معرّف عملية الحماية غير صالح" }
            require(rules.isNotEmpty()) { "لا توجد قواعد للتطبيق" }
            require(rules.all { it["comment"]?.matches(Regex("${Regex.escape(tag)}:[0-9]{1,4}")) == true }) {
                "تعليق إحدى القواعد لا يطابق معرّف العملية"
            }
            ensureNoPending(api)
            val path = "/ip/firewall/$table"
            val current = api.rows(path)
            val new = FirewallAnalyzer.missing(rules, current)
            check(new.isNotEmpty()) { "كل القواعد موجودة مسبقاً" }

            api.command("/system/backup/save", mapOf("name" to tag))
            val event = "/ip firewall $table remove [find where comment~\"^${tag}:\"]; /system scheduler remove [find where name=\"$tag\"]"
            armGuard(api, tag, event)
            try {
                new.forEach { rule ->
                    val before = if (table == "filter") FirewallAnalyzer.insertBefore(rule["chain"], current) else null
                    api.command("$path/add", if (before == null) rule else rule + ("place-before" to before))
                }
                val added = api.rows(path).filter { it["comment"].orEmpty().startsWith("$tag:") }
                check(added.size == new.size && added.none { it["invalid"] == "true" }) { "لم تتحقق القواعد" }
            } catch (failure: Exception) {
                withContext(NonCancellable) { runCatching { api.drop(tag) } }
                throw failure
            }
        }

    /**
     * Stages an enable/disable operation. If the operator does not confirm it, RouterOS restores
     * the complete pre-change row after five minutes, even if the app is no longer running.
     */
    suspend fun setDisabled(
        config: RouterConfig,
        table: String,
        id: String,
        disabled: Boolean,
        tag: String
    ) = manager.execute(config) { api ->
        require(table in FIREWALL_TABLES) { "جدول Firewall غير مسموح" }
        require(FIREWALL_TX_TAG.matches(tag)) { "معرّف المعاملة غير صالح" }
        ensureNoPending(api)
        val path = "/ip/firewall/$table"
        val before = api.rows(path).firstOrNull { it[".id"] == id }
            ?: error("قاعدة Firewall لم تعد موجودة؛ حدّث القائمة")
        check(before["dynamic"] != "true") { "لا يمكن تعديل قاعدة ديناميكية" }
        armRestore(api, table, id, before, tag)
        api.set(path, id, mapOf("disabled" to disabled))
        val after = api.rows(path).firstOrNull { it[".id"] == id }
            ?: error("اختفت القاعدة بعد التعديل؛ بقي حارس الاستعادة فعالاً")
        check((after["disabled"] == "true" || after["disabled"] == "yes") == disabled) {
            "لم يؤكد الراوتر حالة القاعدة؛ بقي حارس الاستعادة فعالاً"
        }
    }

    /**
     * Edits or deletes a static rule under the same watchdog. A delete is recoverable because the
     * scheduler re-creates the captured row if it is still absent when the deadline expires.
     */
    suspend fun edit(
        config: RouterConfig,
        table: String,
        id: String,
        values: Map<String, String>?,
        tag: String
    ) = manager.execute(config) { api ->
        require(table in FIREWALL_TABLES) { "جدول Firewall غير مسموح" }
        require(FIREWALL_TX_TAG.matches(tag)) { "معرّف المعاملة غير صالح" }
        ensureNoPending(api)
        val path = "/ip/firewall/$table"
        val before = api.rows(path).firstOrNull { it[".id"] == id }
            ?: error("قاعدة Firewall لم تعد موجودة؛ حدّث القائمة")
        check(before["dynamic"] != "true") { "لا يمكن تعديل قاعدة ديناميكية" }
        if (values != null) {
            require(values.isNotEmpty()) { "لم يتم تغيير أي حقل" }
            require(values.keys.all { it.matches(Regex("[A-Za-z][A-Za-z0-9-]*")) && it !in READ_ONLY_RULE_FIELDS }) {
                "تحتوي التعديلات على حقل غير مسموح"
            }
        }
        armRestore(api, table, id, before, tag)
        if (values == null) {
            check(api.remove(path, id)) { "تعذر حذف القاعدة؛ بقي حارس الاستعادة فعالاً" }
            check(api.rows(path).none { it[".id"] == id }) { "لم يؤكد الراوتر حذف القاعدة؛ بقي حارس الاستعادة فعالاً" }
        } else {
            api.set(path, id, values)
            val after = api.rows(path).firstOrNull { it[".id"] == id }
                ?: error("اختفت القاعدة بعد التعديل؛ بقي حارس الاستعادة فعالاً")
            check(values.all { (key, value) -> after[key] == value }) {
                "لم يؤكد الراوتر جميع التعديلات؛ بقي حارس الاستعادة فعالاً"
            }
        }
    }

    /** Opens a fresh API connection to verify the management service after staged firewall rules. */
    suspend fun testConnection(config: RouterConfig) = run {
        manager.reset()
        manager.execute(config, bypassGate = true) { api -> api.rows("/system/identity").size }
    }

    suspend fun connections(config: RouterConfig) = manager.execute(config) { api ->
        api.print("/ip/firewall/connection", emptyMap(), listOf("src-address", "dst-address", "protocol", "tcp-state", "timeout"))
            .map { o -> o.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap() }
    }

    suspend fun confirm(config: RouterConfig, tag: String) = manager.execute(config) { api ->
        require(FIREWALL_TAG.matches(tag) || FIREWALL_TX_TAG.matches(tag)) { "معرّف العملية غير صالح" }
        val guard = api.rows(GUARD).firstOrNull { it["name"] == tag }
        checkNotNull(guard) { "انتهت مهلة العملية أو لم تعد موجودة" }
        check(api.remove(GUARD, guard[".id"] ?: error("حارس الاستعادة بلا معرّف"))) {
            "تعذر تثبيت العملية؛ حارس الاستعادة ما زال فعالاً"
        }
        check(api.rows(GUARD).none { it["name"] == tag }) { "لم يؤكد الراوتر إزالة حارس الاستعادة" }
    }

    suspend fun rollback(config: RouterConfig, tag: String) = manager.execute(config) { api ->
        when {
            FIREWALL_TAG.matches(tag) -> api.drop(tag)
            FIREWALL_TX_TAG.matches(tag) -> {
                val guard = api.rows(GUARD).firstOrNull { it["name"] == tag }
                    ?: error("حارس الاستعادة غير موجود؛ حدّث إعدادات الراوتر")
                val id = guard[".id"] ?: error("حارس الاستعادة بلا معرّف")
                val clock = api.rows("/system/clock").firstOrNull()
                    ?: error("ساعة الراوتر غير متاحة؛ بقي حارس الاستعادة فعالاً")
                val date = clock["date"] ?: error("تاريخ الراوتر غير متاح؛ بقي حارس الاستعادة فعالاً")
                val time = clock["time"] ?: error("وقت الراوتر غير متاح؛ بقي حارس الاستعادة فعالاً")
                val retryAt = java.util.Calendar.getInstance(
                    java.util.TimeZone.getTimeZone("UTC"), java.util.Locale.US
                ).apply {
                    this.time = parseRouterDateTime(date, time)
                    add(java.util.Calendar.SECOND, 5)
                }
                val retryDate = java.text.SimpleDateFormat("MMM/dd/yyyy", java.util.Locale.US).apply {
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }.format(retryAt.time).lowercase(java.util.Locale.US)
                val retryTime = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).apply {
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }.format(retryAt.time)
                api.set(GUARD, id, mapOf(
                    "start-date" to retryDate,
                    "start-time" to retryTime,
                    "interval" to "10s"
                ))
                // Give RouterOS time to run the scheduler once. If restoration fails, its 10s
                // interval remains active and it will retry without depending on this app.
                delay(7_000)
                check(api.rows(GUARD).none { it["name"] == tag }) {
                    "بدأ التراجع لكن حارس الاستعادة ما زال فعالاً وسيعيد المحاولة تلقائياً"
                }
            }
            else -> error("معرّف العملية غير صالح")
        }
    }

    private suspend fun ensureNoPending(api: RouterApi) {
        check(api.rows(GUARD).none { it["name"].orEmpty().startsWith("mgtik-fw") }) {
            "توجد عملية Firewall معلّقة؛ ثبّتها أو تراجع عنها أولاً"
        }
    }

    private suspend fun armRestore(
        api: RouterApi,
        table: String,
        id: String,
        snapshot: Map<String, String>,
        tag: String
    ) {
        val event = FirewallTransaction.restoreEvent(table, id, snapshot, tag)
        armGuard(api, tag, event)
    }

    private suspend fun armGuard(api: RouterApi, tag: String, event: String) {
        // The scheduler starts at the router-clock deadline, then retries every 10s until the
        // restore script succeeds and removes itself. A manual "rollback" can run it immediately.
        val clock = api.rows("/system/clock").firstOrNull()
            ?: error("ساعة الراوتر غير متاحة؛ لم يتم تنفيذ التغيير")
        val date = clock["date"] ?: error("تاريخ الراوتر غير متاح؛ لم يتم تنفيذ التغيير")
        val time = clock["time"] ?: error("وقت الراوتر غير متاح؛ لم يتم تنفيذ التغيير")
        val deadline = java.util.Calendar.getInstance(
            java.util.TimeZone.getTimeZone("UTC"), java.util.Locale.US
        ).apply {
            this.time = parseRouterDateTime(date, time)
            add(java.util.Calendar.MINUTE, 5)
        }
        val startDate = java.text.SimpleDateFormat("MMM/dd/yyyy", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(deadline.time).lowercase(java.util.Locale.US)
        val startTime = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(deadline.time)
        api.add(GUARD, mapOf(
            "name" to tag,
            "start-date" to startDate,
            "start-time" to startTime,
            "interval" to "10s",
            "on-event" to event,
            "policy" to "read,write,policy,test",
            "disabled" to false
        ))
        check(api.rows(GUARD).any { it["name"] == tag && it["disabled"] != "true" }) {
            "لم يتم حفظ حارس الاستعادة على الراوتر؛ أُلغيت العملية"
        }
    }
    private fun parseRouterDateTime(date: String, time: String): java.util.Date {
        for (pattern in listOf("MMM/dd/yyyy HH:mm:ss", "yyyy-MM-dd HH:mm:ss")) {
            val parsed = runCatching {
                java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply {
                    isLenient = false
                    timeZone = java.util.TimeZone.getTimeZone("UTC")
                }.parse("$date $time")
            }.getOrNull()
            if (parsed != null) return parsed
        }
        error("تنسيق ساعة الراوتر غير مدعوم: $date $time")
    }

    private suspend fun RouterApi.drop(tag: String) {
        // Keep the watchdog armed until every tagged rule is demonstrably gone.
        // A false remove result or a still-visible rule must leave the scheduler in place.
        listOf("filter", "nat", "mangle", "raw").forEach { table ->
            val path = "/ip/firewall/$table"
            val tagged = rows(path).filter { it["comment"].orEmpty().startsWith("$tag:") }
            tagged.forEach { row ->
                val id = row[".id"] ?: error("قاعدة موسومة بلا معرّف؛ بقي حارس الاستعادة فعالاً")
                check(remove(path, id)) { "تعذر حذف قاعدة جزئية؛ بقي حارس الاستعادة فعالاً" }
            }
            check(rows(path).none { it["comment"].orEmpty().startsWith("$tag:") }) {
                "ما زالت هناك قواعد من العملية؛ بقي حارس الاستعادة فعالاً"
            }
        }
        val guards = rows(GUARD).filter { it["name"] == tag }
        guards.forEach { row ->
            val id = row[".id"] ?: error("حارس الاستعادة بلا معرّف")
            check(remove(GUARD, id)) { "تعذر إزالة حارس الاستعادة" }
        }
        check(rows(GUARD).none { it["name"] == tag }) { "لم يؤكد الراوتر إزالة حارس الاستعادة" }
    }
}
