package ps.mgtik.hotspot.data.network

import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.queue.SpeedSources
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.domain.model.RouterConfig
import ps.mgtik.hotspot.domain.queue.QueueDiagnostics
import ps.mgtik.hotspot.domain.queue.QueueTemplates
import javax.inject.Inject
import ps.mgtik.hotspot.core.result.RuleViolation
import java.util.UUID
import ps.mgtik.hotspot.data.local.dao.AuditLogDao
import ps.mgtik.hotspot.data.local.entity.AuditLogEntity
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

class QueueSource @Inject constructor(private val manager: RouterConnectionManager, private val audit: AuditLogDao) {
    data class Snapshot(val queues: List<Map<String, String>>, val report: QueueDiagnostics.Report,
        val tree: List<Map<String, String>>, val types: List<Map<String, String>>,
        val hotspot: List<Map<String, String>>, val ppp: List<Map<String, String>>,
        val resource: Map<String, String>,
        val limitations: List<Map<String, String>>, val packages: List<Map<String, String>>,
        val subscribers: List<SpeedSources.Subscriber>)
    data class Group(val name: String, val target: String, val totalUp: String, val totalDown: String, val userUp: String, val userDown: String)

    private suspend fun RouterApi.rows(path: String) = print(path).map { o: JsonObject ->
        o.entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()
    }

    /** الحزمة غير المفعّلة ترفض المسار، فيظهر القسم فارغاً. */
    private suspend fun optional(api: RouterApi, path: String) =
        try { api.rows(path) } catch (e: RouterCommandRejected) { emptyList() }

    suspend fun read(config: RouterConfig) = manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
        val simple = api.rows("/queue/simple")
        val tree = api.rows("/queue/tree")
        val types = api.rows("/queue/type")
        Snapshot(simple, QueueDiagnostics.analyze(simple, tree, types,
            api.rows("/ip/firewall/mangle"), api.rows("/ip/firewall/filter")), tree, types, optional(api, "/ip/hotspot/user/profile"), optional(api, "/ppp/profile"),
            optional(api, "/system/resource").firstOrNull().orEmpty(),
            optional(api, "/tool/user-manager/profile/limitation"), optional(api, "/tool/user-manager/profile/profile-limitation"),
            SpeedSources.analyze(optional(api, "/ip/hotspot/active"), optional(api, "/ppp/active"), simple))
    }

    /** إضافة (id = null) أو تعديل. يعيد معرّف العنصر بعد التحقق من وجوده. */
    /** يضيف عناصر الخطة بالترتيب، وعند الفشل يزيل ما أضافه بعكس الترتيب. يعيد (المسار، المعرّف). */
    private suspend fun applyPlanNow(config: RouterConfig, items: List<QueueTemplates.Item>) =         manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            fun key(a: Map<String, String>) = a["comment"] ?: a["name"]
            items.groupBy { it.path }.forEach { (path, list) ->
                val used = api.rows(path).mapNotNull { key(it) }.toSet()
                rule(list.none { key(it.attrs) in used }) { "الاسم مستخدم في $path" }
            }
            rule(items.all { it.path == "/queue/type" } || api.rows("/ip/firewall/filter")
                .none { it["action"] == "fasttrack-connection" && it["disabled"] != "true" }) { "FastTrack مفعّل" }
            if (items.any { it.path == "/ip/firewall/mangle" }) {
                rule(api.rows("/ip/firewall/mangle").none { it["action"] == "mark-packet" && it["disabled"] != "true" }) {
                    "توجد قواعد mark-packet مفعّلة، راجعها أولاً"
                }
            }
            val made = mutableListOf<Pair<String, String>>()
            try {
                items.forEach { item ->
                    api.command("${item.path}/add", item.attrs)
                    val row = api.rows(item.path).first { key(it) == key(item.attrs) }
                    made += item.path to row.getValue(".id")
                    rule(row["invalid"] != "true") { "عنصر غير صالح: ${key(item.attrs)}" }
                }
            } catch (e: Exception) {
                withContext(NonCancellable) { made.asReversed().forEach { (p, id) -> api.command("$p/remove", mapOf(".id" to id)) } }
                throw e
            }
            made.toList()
        }

    private suspend fun removeAllNow(config: RouterConfig, made: List<Pair<String, String>>) =         manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            made.asReversed().forEach { (p, id) -> api.command("$p/remove", mapOf(".id" to id)) }
        }

    private suspend fun setManyNow(config: RouterConfig, path: String, ids: List<String>, disabled: Boolean) =         manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            api.command("$path/set", mapOf(".id" to ids.joinToString(","), "disabled" to if (disabled) "yes" else "no"))
        }

    private suspend fun saveNow(config: RouterConfig, path: String, id: String?, values: Map<String, String>) =         manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            if (id == null) api.command("$path/add", values) else api.command("$path/set", values + (".id" to id))
            checkNotNull(api.rows(path).firstOrNull { if (id == null) it["name"] == values["name"] else it[".id"] == id }) {
                "لم يتحقق التغيير"
            }
        }

    /** لا يتراجع إن تغيرت القيم بعد تعديلنا. */
    private suspend fun revertNow(config: RouterConfig, path: String, after: Map<String, String>, restore: Map<String, String>) =         manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            val id = after.getValue(".id")
            val now = api.rows(path).first { it[".id"] == id }
            rule(restore.keys.all { now[it] == after[it] }) { "تغير العنصر بعد التعديل، راجعه يدوياً" }
            api.command("$path/set", restore + (".id" to id))
        }

    private suspend fun removeNow(config: RouterConfig, path: String, id: String) =         manager.execute(config, kind = RouterOpKind.STANDARD) { api -> api.command("$path/remove", mapOf(".id" to id)) }

    /** ينشئ طابور المجموعة ثم يربط البروفايلات به. لا يغيّر rate-limit ولا بروفايلاً له أب. */
    suspend fun applyUnified(config: RouterConfig, path: String, g: Group, ids: List<String>): AppResult<Unit> {
        val group = applyGroup(config, g)
        if (group !is AppResult.Success) return group
        val linked = manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            fun parents(rows: List<Map<String, String>>) = rows.filter { it[".id"] in ids }.map { it["parent-queue"] ?: "none" }
            val before = parents(api.rows(path))
            check(before.size == ids.size && before.all { it == "none" }) { "تغيرت البروفايلات، أعد المعاينة" }
            try {
                ids.forEach { api.command("$path/set", mapOf(".id" to it, "parent-queue" to g.name)) }
                check(parents(api.rows(path)).all { it == g.name }) { "لم يتحقق ربط البروفايلات" }
            } catch (e: Exception) {
                withContext(NonCancellable) {
                    ids.forEach { api.command("$path/set", mapOf(".id" to it, "parent-queue" to "none")) }
                }
                throw e
            }
        }
        if (linked !is AppResult.Success) removeUnified(config, path, g.name, emptyList())
        return linked
    }

    /** يفك الربط الذي ما زال يطابق هذه السياسة فقط، ويرفض حذف موارد أصبحت مستخدمة. */
    suspend fun removeUnified(config: RouterConfig, path: String, name: String, ids: List<String>) =
        manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            val profiles = api.rows(path).filter { it[".id"] in ids }
            rule(profiles.size == ids.size) { "بعض البروفايلات لم تعد موجودة؛ لم يُحذف شيء" }
            rule(profiles.all { (it["parent-queue"] ?: "none") == name || (it["parent-queue"] ?: "none") == "none" }) {
                "تغير ربط أحد البروفايلات؛ أوقف التراجع وراجع الإعدادات يدوياً"
            }
            profiles.filter { it["parent-queue"] == name }.forEach {
                api.command("$path/set", mapOf(".id" to it.getValue(".id"), "parent-queue" to "none"))
            }

            val remainingProfiles = api.rows(path).any { it["parent-queue"] == name }
            rule(!remainingProfiles) { "ما زالت بروفايلات أخرى تستخدم السياسة؛ لم يُحذف طابور المجموعة" }

            val simple = api.rows("/queue/simple")
            val group = simple.filter { it["name"] == name }
            rule(group.none { row -> simple.any { it["parent"] == name && it[".id"] != row[".id"] } }) {
                "ما زالت طوابير أخرى أبناء لهذه السياسة؛ لم يُحذف الطابور"
            }
            group.forEach { api.command("/queue/simple/remove", mapOf(".id" to it.getValue(".id"))) }

            val allSimple = api.rows("/queue/simple")
            for (typeName in listOf("$name-up", "$name-down")) {
                val inUse = allSimple.any { row ->
                    row["queue"].orEmpty().split('/').any { it.trim() == typeName }
                }
                if (!inUse) {
                    api.rows("/queue/type").filter { it["name"] == typeName }.forEach {
                        api.command("/queue/type/remove", mapOf(".id" to it.getValue(".id")))
                    }
                }
            }
        }

    /** يضع طوابير ثابتة بلا أب تحت أب واحد بسقف مشترك، ويتراجع عند الفشل. */
    suspend fun share(config: RouterConfig, name: String, limit: String, ids: List<String>) =
        manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
            val rows = api.rows("/queue/simple")
            val children = rows.filter { it[".id"] in ids && it["dynamic"] != "true" && (it["parent"] ?: "none") == "none" }
            check(children.size == ids.size && ids.size > 1) { "تغيرت الطوابير، أعد المعاينة" }
            check(rows.none { it["name"] == name }) { "الاسم مستخدم" }
            val target = children.joinToString(",") { it["target"].orEmpty() }
            api.command("/queue/simple/add", mapOf("name" to name, "target" to target, "max-limit" to limit))
            try {
                ids.forEach { api.command("/queue/simple/set", mapOf(".id" to it, "parent" to name)) }
                val after = api.rows("/queue/simple").filter { it[".id"] in ids }
                check(after.all { it["parent"] == name && it["invalid"] != "true" }) { "لم يتحقق الربط" }
            } catch (e: Exception) {
                withContext(NonCancellable) { api.detach(name, ids) }
                throw e
            }
        }

    suspend fun unshare(config: RouterConfig, name: String, ids: List<String>) =
        manager.execute(config, kind = RouterOpKind.STANDARD) { api -> api.detach(name, ids) }

    private suspend fun RouterApi.detach(name: String, ids: List<String>) {
        val current = rows("/queue/simple")
        val selected = current.filter { it[".id"] in ids }
        rule(selected.size == ids.size && selected.all { (it["parent"] ?: "none") == name || (it["parent"] ?: "none") == "none" }) {
            "تغير أحد الطوابير المحددة؛ لم يُنفذ التراجع"
        }
        selected.filter { it["parent"] == name }.forEach {
            command("/queue/simple/set", mapOf(".id" to it.getValue(".id"), "parent" to "none"))
        }

        val remaining = rows("/queue/simple")
        if (remaining.none { it["parent"] == name }) {
            remaining.filter { it["name"] == name }.forEach {
                command("/queue/simple/remove", mapOf(".id" to it.getValue(".id")))
            }
        }
    }

    /** يعيد الفحص قبل الإضافة، ويحذف ما أنشأه فقط إذا فشلت أي خطوة أو لم يظهر الطابور. */
    private suspend fun applyGroupNow(config: RouterConfig, g: Group) = manager.execute(config, kind = RouterOpKind.STANDARD) { api ->
        val up = "${g.name}-up"
        val down = "${g.name}-down"
        val simple = api.rows("/queue/simple")
        rule(simple.none { it["name"] == g.name || it["target"] == g.target }) { "يوجد طابور بالاسم أو الهدف نفسه" }
        rule(api.rows("/queue/type").none { it["name"] == up || it["name"] == down }) { "اسم نوع PCQ مستخدم" }
        rule(api.rows("/ip/firewall/filter").none { it["action"] == "fasttrack-connection" && it["disabled"] != "true" }) {
            "FastTrack مفعّل وسيتجاوز الطابور"
        }
        try {
            api.command("/queue/type/add", mapOf("name" to up, "kind" to "pcq", "pcq-classifier" to "src-address", "pcq-rate" to g.userUp))
            api.command("/queue/type/add", mapOf("name" to down, "kind" to "pcq", "pcq-classifier" to "dst-address", "pcq-rate" to g.userDown))
            api.command("/queue/simple/add", mapOf("name" to g.name, "target" to g.target,
                "max-limit" to "${g.totalUp}/${g.totalDown}", "queue" to "$up/$down"))
            rule(api.rows("/queue/simple").any { it["name"] == g.name && it["invalid"] != "true" }) { "لم يتحقق الطابور" }
        } catch (e: Exception) {
            withContext(NonCancellable) {
                for ((path, names) in listOf("/queue/simple" to listOf(g.name), "/queue/type" to listOf(up, down))) {
                    api.rows(path).filter { it["name"] in names }.forEach { row ->
                        api.command("$path/remove", mapOf(".id" to row[".id"]))
                    }
                }
            }
            throw e
        }
    }

    suspend fun save(config: RouterConfig, path: String, id: String?, values: Map<String, String>) =
        logged("حفظ", "${config.host} $path $id $values") { saveNow(config, path, id, values) }

    suspend fun revert(config: RouterConfig, path: String, after: Map<String, String>, restore: Map<String, String>) =
        logged("تراجع", "${config.host} $path $after $restore") { revertNow(config, path, after, restore) }

    suspend fun remove(config: RouterConfig, path: String, id: String) =
        logged("حذف", "${config.host} $path $id") { removeNow(config, path, id) }

    suspend fun applyPlan(config: RouterConfig, items: List<QueueTemplates.Item>) =
        logged("تطبيق خطة", "${config.host} $items") { applyPlanNow(config, items) }

    suspend fun removeAll(config: RouterConfig, made: List<Pair<String, String>>) =
        logged("إزالة خطة", "${config.host} $made") { removeAllNow(config, made) }

    suspend fun setMany(config: RouterConfig, path: String, ids: List<String>, disabled: Boolean) =
        logged("تغيير جماعي", "${config.host} $path $ids $disabled") { setManyNow(config, path, ids, disabled) }

    suspend fun applyGroup(config: RouterConfig, g: Group) =
        logged("قالب PCQ", "${config.host} $g") { applyGroupNow(config, g) }

    /** رسالة RuleViolation تصل إلى المشغل كما هي. */
    private fun rule(ok: Boolean, reason: () -> String) { if (!ok) throw RuleViolation("QUEUE_RULE", reason()) }

    private suspend fun <T> logged(action: String, detail: String, block: suspend () -> AppResult<T>): AppResult<T> {
        val result = block()
        val ok = result is AppResult.Success
        audit.insertLog(AuditLogEntity(UUID.randomUUID().toString(), System.currentTimeMillis(), "queue: $action",
            (if (ok) "Synced " else "Failed ") + detail.take(500), "queue-center", if (ok) "INFO" else "ERROR"))
        return result
    }
}
