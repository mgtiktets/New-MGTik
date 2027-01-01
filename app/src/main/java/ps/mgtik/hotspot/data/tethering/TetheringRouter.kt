package ps.mgtik.hotspot.data.tethering

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.repository.ISettingsRepository
import ps.mgtik.hotspot.domain.tethering.*
import javax.inject.Inject
import javax.inject.Singleton

enum class RouterRules { ABSENT, IN_SYNC, OUT_OF_SYNC }

/** عدادات قواعد الراوتر منذ تثبيتها أو تشغيله: دليل أن الرصد والمنع ينطبقان فعلاً. */
data class RouterStatusInfo(
    val rules: RouterRules,
    val fastTrack: Boolean,
    val seenPackets: Long,
    val droppedPackets: Long,
    val limitedPackets: Long
)

data class LiveUser(
    val sessionId: String,
    val user: UserRef,
    val ip: String,
    val mac: String,
    val profile: String?,
    val evidence: TetherEvidence,
    /** العنوان موجود الآن في قائمة المنع على الراوتر. */
    val blockedOnRouter: Boolean
)

/** مشاركة مستمرة رصدها السكربت خلال يوم، ولو كان التطبيق مغلقاً. */
data class RouterEvent(val user: UserRef, val ip: String, val profile: String? = null, val action: TetherAction? = null)

data class TetherScan(val users: List<LiveUser>, val events: List<RouterEvent>)

/** فوق [RouterConnectionManager] الحالي؛ لا اتصال مستقل. لم يُختبر على راوتر بعد. */
@Singleton
class TetheringRouter @Inject constructor(
    private val connections: RouterConnectionManager,
    private val settingsRepository: ISettingsRepository
) {
    private suspend fun <T> onRouter(kind: RouterOpKind = RouterOpKind.STANDARD, block: suspend (RouterApi) -> T): AppResult<T> {
        val config = settingsRepository.getRouterConfig().first()
        if (config.host.isBlank()) return AppResult.Error(ApiError.routerNotConfigured())
        return connections.execute(config, kind = kind, block = block)
    }

    /** توقيت انتهاء السياسات يُكتب بساعة الراوتر لا الهاتف. */
    suspend fun clockZone(): AppResult<java.util.TimeZone> = onRouter { api ->
        val clock = api.print("/system/clock").first()
        val stamp = checkNotNull(ps.mgtik.hotspot.domain.access.AccessRules.expiry(
            clock.string("date").orEmpty(), clock.string("time").orEmpty(), 0)) { "Unreadable router clock" }
        RouterScriptCompiler.routerZone(stamp, System.currentTimeMillis())
    }

    suspend fun status(body: String, hops: Int): AppResult<RouterStatusInfo> = onRouter { api ->
        val script = api.print(SCRIPT, mapOf("name" to NAME)).firstOrNull()
        val rules = when {
            script == null -> RouterRules.ABSENT
            !complete(api, hops) -> RouterRules.OUT_OF_SYNC
            normalize(script.string("source").orEmpty()) == normalize(body) -> RouterRules.IN_SYNC
            else -> RouterRules.OUT_OF_SYNC
        }
        val fastTrack = api.print("/ip/firewall/filter", mapOf("action" to "fasttrack-connection"))
            .any { it.string("disabled") != "true" }
        val counted = ownRules(api, EnforcementPlanner.RAW) + ownRules(api, EnforcementPlanner.MANGLE)
        fun packets(prefix: String) = counted
            .filter { it.string("comment").orEmpty().startsWith("${EnforcementPlanner.TAG}:$prefix") }
            .sumOf { it.string("packets")?.toLongOrNull() ?: 0L }
        // «seen» يشمل رصد الاتصال المباشر 64/128، فلا يُحسب إلا قيم الأجهزة الخلفية
        val shared = EnforcementPlanner.sharedTtls(hops).sumOf { packets("seen$it") }
        RouterStatusInfo(rules, fastTrack, shared, packets("drop"), packets("ttl1"))
    }

    /** تثبيت كامل، أو استبدال نص السكربت فقط إن كانت القواعد مثبتة. أي رفض يعيد الوضع السابق. */
    suspend fun publish(body: String, hops: Int): AppResult<Unit> = onRouter(RouterOpKind.BULK) { api ->
        val old = api.print(SCRIPT, mapOf("name" to NAME)).firstOrNull()
        val update = old != null && complete(api, hops)
        try {
            if (update) {
                api.set(SCRIPT, old!!.string(".id")!!, mapOf("source" to body))
            } else {
                removeAll(api, keepHistory = true)
                addRules(api, hops)
                api.add(SCRIPT, mapOf("name" to NAME, "policy" to "read,write", "source" to body))
                api.add(SCHEDULER, mapOf("name" to NAME, "interval" to "30s", "policy" to "read,write",
                    "on-event" to "/system script run $NAME"))
            }
            val id = api.print(SCRIPT, mapOf("name" to NAME)).first().string(".id")!!
            api.action(SCRIPT, "run", id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching {
                if (update) api.set(SCRIPT, old!!.string(".id")!!, mapOf("source" to old.string("source").orEmpty()))
                else removeAll(api, keepHistory = true)
            }
            throw e
        }
    }

    suspend fun remove(): AppResult<Unit> = onRouter(RouterOpKind.BULK) { removeAll(it, keepHistory = false) }

    /** قراءة واحدة عند الطلب: الجلسات وباقاتها ومؤشرات TTL وعدد الاتصالات. */
    suspend fun scan(): AppResult<TetherScan> = onRouter(RouterOpKind.BULK) { api ->
        val active = api.print("/ip/hotspot/active")
        val hotspot = active.filter { it.string("radius") != "true" }
        val hsProfiles = if (hotspot.isEmpty()) emptyMap() else
            api.print("/ip/hotspot/user", props = listOf("name", "profile"))
                .associate { it.string("name").orEmpty() to it.string("profile") }
        val umProfiles = if (hotspot.size == active.size) emptyMap() else optional {
            api.print("/tool/user-manager/user", props = listOf("username", "actual-profile"))
                .associate { it.string("username").orEmpty() to it.string("actual-profile") }
        } ?: optional {
            // v7 can have multiple historical/waiting assignments. Resolve only a single running
            // assignment; ambiguous profile identity stays unknown so profile policies fail safe.
            api.print("/user-manager/user-profile", props = listOf("user", "profile", "state"))
                .groupBy { it.string("user").orEmpty() }
                .mapNotNull { (user, rows) ->
                    val current = rows.filter { it.string("state") in setOf("running", "running-active") }.singleOrNull()
                    current?.string("profile")?.let { user to it }
                }.toMap()
        }.orEmpty()
        val watched = api.print(SCHEDULER, mapOf("name" to NAME)).isNotEmpty()
        val hits = if (watched) api.print(ADDRESS, mapOf("list" to EnforcementPlanner.TTL_HIT_LIST)).mapNotNull { it.string("address") }.toSet() else emptySet()
        val direct = if (watched) api.print(ADDRESS, mapOf("list" to EnforcementPlanner.DIRECT_HIT_LIST)).mapNotNull { it.string("address") }.toSet() else emptySet()
        val watch = if (watched) api.print(ADDRESS, mapOf("list" to EnforcementPlanner.WATCH_LIST)).mapNotNull { it.string("address") }.toSet() else emptySet()
        val blocked = api.print(ADDRESS, mapOf("list" to EnforcementPlanner.BLOCK_LIST)).mapNotNull { it.string("address") }.toSet()
        val events = api.print(ADDRESS, mapOf("list" to EnforcementPlanner.EVENT_LIST)).mapNotNull { row ->
            val comment = row.string("comment").orEmpty()
            val fields = comment.split('|', limit = 4)
            val name = fields.getOrNull(1).orEmpty()
            val ip = row.string("address")
            if (name.isEmpty() || ip == null) null else RouterEvent(
                user = UserRef(if (fields.firstOrNull() == "U") AccountSource.USER_MANAGER else AccountSource.HOTSPOT, name),
                ip = ip,
                profile = fields.getOrNull(2)?.ifBlank { null },
                action = when (fields.getOrNull(3)) {
                    "B" -> TetherAction.BLOCK
                    "M" -> TetherAction.MONITOR
                    "A" -> TetherAction.ALLOW
                    "E" -> TetherAction.EXCLUDE
                    else -> null
                }
            )
        }
        val conns = optional {
            api.print("/ip/firewall/connection", props = listOf("src-address"))
                .groupingBy { it.string("src-address").orEmpty().substringBefore(':') }.eachCount()
        }
        TetherScan(active.map { row ->
            val radius = row.string("radius") == "true"
            val name = row.string("user").orEmpty()
            val ip = row.string("address").orEmpty()
            val seen = ip in watch
            LiveUser(
                sessionId = row.string(".id").orEmpty(),
                user = UserRef(if (radius) AccountSource.USER_MANAGER else AccountSource.HOTSPOT, name),
                ip = ip,
                mac = row.string("mac-address").orEmpty(),
                profile = (if (radius) umProfiles[name] else hsProfiles[name])?.ifBlank { null },
                evidence = TetherEvidence(if (seen) ip in hits else null, if (seen) ip in direct else null, conns?.get(ip)),
                blockedOnRouter = ip in blocked
            )
        }, events)
    }

    suspend fun disconnect(sessionId: String): AppResult<Boolean> = onRouter { it.remove("/ip/hotspot/active", sessionId) }

    /** أسماء المستخدمين أو الباقات للاختيار منها في السياسة. */
    suspend fun names(source: AccountSource, profiles: Boolean): AppResult<List<String>> = onRouter(RouterOpKind.BULK) { api ->
        suspend fun read(path: String, key: String) = api.print(path, props = listOf(key)).mapNotNull { it.string(key) }
        val found = if (source == AccountSource.HOTSPOT) {
            read(if (profiles) "/ip/hotspot/user/profile" else "/ip/hotspot/user", "name")
        } else if (profiles) {
            optional { read("/tool/user-manager/profile", "name") } ?: read("/user-manager/profile", "name")
        } else {
            optional { read("/tool/user-manager/user", "username") } ?: read("/user-manager/user", "name")
        }
        found.sorted()
    }

    private suspend fun <T> optional(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    private suspend fun ownRules(api: RouterApi, path: String) =
        api.print(path).filter { it.string("comment").orEmpty().startsWith("${EnforcementPlanner.TAG}:") }

    /**
     * ضع قواعد الرصد/الإسقاط في بداية السلسلة، قبل أي raw accept عام موجود مسبقاً.
     * نضيف بالعكس إلى نفس أول قاعدة كي يبقى ترتيب detect قبل drop.
     */
    private suspend fun addRules(api: RouterApi, hops: Int) {
        val rules = EnforcementPlanner.rules(hops)
        listOf(EnforcementPlanner.RAW, EnforcementPlanner.MANGLE).forEach { path ->
            val group = rules.filter { it.path == path }
            val first = api.print(path).firstOrNull()?.string(".id")
            if (first == null) group.forEach { api.add(it.path, it.attrs) }
            else group.asReversed().forEach { api.add(it.path, it.attrs + ("place-before" to first)) }
        }
    }

    /** تحقق من وجود القواعد بالقيم المطلوبة فعلياً، لا بمجرد تطابق التعليق. */
    private suspend fun complete(api: RouterApi, hops: Int): Boolean {
        val wanted = EnforcementPlanner.rules(hops)
        for (path in listOf(EnforcementPlanner.RAW, EnforcementPlanner.MANGLE)) {
            val present = ownRules(api, path)
            val expected = wanted.filter { it.path == path }
            if (present.size != expected.size) return false
            for (rule in expected) {
                val row = present.firstOrNull { it.string("comment") == rule.attrs["comment"] } ?: return false
                if (rule.attrs.any { (key, value) -> row.string(key) != value }) return false
            }
        }
        // إزالة قواعد accept القديمة التي كانت تسبق FastTrack وتؤثر في بقية firewall.
        if (ownRules(api, EnforcementPlanner.FILTER).isNotEmpty()) return false
        return api.print(SCHEDULER, mapOf("name" to NAME)).isNotEmpty()
    }

    private suspend fun removeAll(api: RouterApi, keepHistory: Boolean) {
        suspend fun drop(path: String, rows: List<kotlinx.serialization.json.JsonObject>) =
            rows.forEach { row -> row.string(".id")?.let { api.remove(path, it) } }
        drop(SCHEDULER, api.print(SCHEDULER, mapOf("name" to NAME)))
        drop(SCRIPT, api.print(SCRIPT, mapOf("name" to NAME)))
        listOf(EnforcementPlanner.RAW, EnforcementPlanner.MANGLE, EnforcementPlanner.FILTER).forEach { drop(it, ownRules(api, it)) }
        EnforcementPlanner.allLists.filter { !keepHistory || it != EnforcementPlanner.EVENT_LIST }
            .forEach { drop(ADDRESS, api.print(ADDRESS, mapOf("list" to it))) }
    }

    private fun normalize(s: String) = s.replace("\r", "").trim()

    private companion object {
        const val NAME = RouterScriptCompiler.NAME
        const val SCRIPT = "/system/script"
        const val SCHEDULER = "/system/scheduler"
        const val ADDRESS = "/ip/firewall/address-list"
    }
}
