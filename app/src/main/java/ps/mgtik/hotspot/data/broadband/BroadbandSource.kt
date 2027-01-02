package ps.mgtik.hotspot.data.broadband

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.userman.UmGeneration
import ps.mgtik.hotspot.data.userman.UmPackage
import ps.mgtik.hotspot.data.userman.UmSession
import ps.mgtik.hotspot.data.userman.UmUnits
import ps.mgtik.hotspot.data.userman.UmUsageOverview
import ps.mgtik.hotspot.data.userman.UmUser
import ps.mgtik.hotspot.data.userman.UmUserStatus
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.domain.broadband.Broadband as B
import ps.mgtik.hotspot.domain.broadband.ExpiryJob
import ps.mgtik.hotspot.domain.broadband.SubscriptionTag
import ps.mgtik.hotspot.domain.model.LogSeverity
import ps.mgtik.hotspot.domain.model.UserUsageState
import ps.mgtik.hotspot.domain.network.Row
import ps.mgtik.hotspot.domain.servicespackages.InventoryParser
import ps.mgtik.hotspot.domain.servicespackages.RouterPackage
import ps.mgtik.hotspot.domain.servicespackages.RouterFeatureDependencies
import ps.mgtik.hotspot.domain.repository.IAuditRepository
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class BroadbandData(
    val accounts: List<B.Account>, val sessions: List<B.Session>, val traffic: Map<String, B.Traffic>,
    val profiles: List<Row>, val pools: List<Row>, val umPackages: List<UmPackage>, val umUnlinked: List<String>,
    val umSessions: Map<String, List<UmSession>>, val umAvailable: Boolean, val book: Book,
    /** الراوتر الذي قُرئت منه البيانات (host:port). */
    val router: String = "",
    /** حسابات عطّلتها هذه القراءة لانتهاء مدتها. */
    val expiredNow: List<String> = emptyList(),
    /** جلسات RADIUS لحسابات لا يديرها المركز. */
    val externalSessions: Int = 0,
    /** مهمة انتهاء الاشتراكات على الراوتر. */
    val expiry: ExpiryJob.Status = ExpiryJob.Status(ExpiryJob.State.UNKNOWN),
    val conflicts: List<SubscriptionSync.Conflict> = emptyList(),
    /** سبب عدم توفر User Manager، للتمييز بين غيابه وفشل الاتصال به. */
    val umIssue: String? = null,
    /** عمليات تعطيل الاشتراكات المنتهية التي لم تنجح أثناء هذه القراءة. */
    val expiryErrors: List<String> = emptyList(),
    /** قائمة حزم RouterOS نفسها، مشتركة مع مركز الحزم. */
    val routerPackages: List<RouterPackage>? = null,
    val routerSystemVersion: String? = null
) {
    val packageReadiness get() = RouterFeatureDependencies.evaluateAll(routerPackages, routerSystemVersion)
}

/** قراءة وتنفيذ مركز PPPoE فوق الاتصال المركزي وخدمة User Manager وسجل التدقيق الموجودة. */
@Singleton
class BroadbandSource @Inject constructor(
    private val manager: RouterConnectionManager,
    private val userMan: UserManSource,
    private val audit: IAuditRepository,
    @ApplicationContext context: Context
) {
    private val store = BroadbandStore(context.filesDir)
    private val lock = Mutex()
    fun key(config: RouterConfig) = "${config.host}:${config.apiPort}"

    /** خطأ اتصال (ليس رفضاً لأمر بعينه): يوقف الدفعة كلها. */
    private class Unreachable(message: String) : Exception(message)

    private fun <T> AppResult<T>.value(): T = when (this) {
        is AppResult.Success -> data
        is AppResult.Error -> if (error.code == ApiError.CODE_ROUTER_REJECTED) throw OpFailed(error.message)
            else throw Unreachable(error.message)
        else -> throw Unreachable("")
    }

    private suspend fun <T> router(config: RouterConfig, kind: RouterOpKind = RouterOpKind.STANDARD, block: suspend (RouterApi) -> T): T =
        manager.execute(config, kind = kind) { block(it) }.value()

    /** [managed] حسابات تملكها اشتراكات (انتهاؤها من المحرك وحده)؛ null = غير معروفة فلا يُعطَّل شيء الآن. */
    suspend fun read(config: RouterConfig, force: Boolean = false, managed: Set<String>? = emptySet()): AppResult<BroadbandData> = lock.withLock {
        try {
            AppResult.Success(readAll(config, force, managed))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppResult.Error(ApiError.mapThrowable(e))
        }
    }

    suspend fun run(config: RouterConfig, ops: List<Op>): OpsResult = lock.withLock { ops(config, routerId(config)).run(ops) }

    /** الرقم التسلسلي، أو معرّف الترخيص للأجهزة الافتراضية. فارغ إن تعذر. */
    private suspend fun routerId(config: RouterConfig): String = router(config, RouterOpKind.PROBE) { api ->
        suspend fun first(path: String, vararg keys: String): String? = try {
            rows(api, path).firstOrNull()?.let { row -> keys.firstNotNullOfOrNull { row[it]?.takeIf(String::isNotBlank) } }
        } catch (e: RouterCommandRejected) {
            null
        }
        first("/system/routerboard", "serial-number") ?: first("/system/license", "software-id", "system-id") ?: ""
    }

    private suspend fun expiryStatus(config: RouterConfig): ExpiryJob.Status = router(config, RouterOpKind.PROBE) { api ->
        try {
            ExpiryJob.status(rows(api, "/system/script"), rows(api, "/system/scheduler"),
                rows(api, "/system/clock").firstOrNull(), LocalDate.now().toEpochDay())
        } catch (e: RouterCommandRejected) {
            ExpiryJob.Status(ExpiryJob.State.UNKNOWN)
        }
    }

    /** كلمات المرور تُقرأ للتصدير فقط ولا تُحفظ. لا نصدر ملفاً ناقصاً عند تعذر قراءة UM. */
    suspend fun passwords(config: RouterConfig): Map<String, String> {
        val um = when (val result = userMan.listUsers(config)) {
            is AppResult.Success -> result.data.associate { it.name to it.password.orEmpty() }
            is AppResult.Error -> if (result.error.code == ApiError.CODE_ROUTER_REJECTED) emptyMap()
                else throw Unreachable("تعذرت قراءة كلمات مرور User Manager: ${result.error.message}")
            else -> throw Unreachable("لم تكتمل قراءة كلمات مرور User Manager")
        }
        val local = router(config, RouterOpKind.PROBE) { api -> rows(api, B.SECRET) }
            .associate { it["name"].orEmpty() to it["password"].orEmpty() }
        return um + local
    }

    private fun ops(config: RouterConfig, routerId: String) = key(config).let { id ->
        BroadbandOps(object : RouterIo {
            override suspend fun print(path: String) = router(config) { rows(it, path) }
            override suspend fun add(path: String, values: Map<String, String>) = router(config) { it.add(path, values) }
            override suspend fun set(path: String, id: String, values: Map<String, String>) = router(config) { it.set(path, id, values) }
            override suspend fun remove(path: String, id: String) { router(config) { it.remove(path, id) } }
            override suspend fun command(path: String, values: Map<String, String>) = router(config) { it.command(path, values) }
        }, umPort(config), load = { store.load(id, routerId) }, save = { store.save(id, it) }, audit = { events ->
            events.forEach { audit.logAction("PPPOE_${it.type.uppercase()}", "${it.user} ${it.text}".trim(), LogSeverity.INFO) }
        })
    }

    private fun UmUser.row() = B.UmRow(id, name, disabled, packageName.orEmpty(), comment.orEmpty())

    private fun umPort(config: RouterConfig) = object : UmPort {
        override suspend fun find(name: String): B.UmRow? = when (val r = userMan.findUser(config, name)) {
            is AppResult.Success -> r.data?.row()
            // رفض الأمر = User Manager غير مثبت؛ خطأ الاتصال لا يُعامل كـ«غير موجود»
            is AppResult.Error -> if (r.error.code == ApiError.CODE_ROUTER_REJECTED) null else throw Unreachable(r.error.message)
            else -> throw Unreachable("")
        }
        override suspend fun create(name: String, password: String, profile: String?) =
            userMan.createUser(config, name, password, B.UM_TAG, profile, false).value()
        override suspend fun setPassword(name: String, password: String) = userMan.withDialect(config) { api, dialect ->
            val user = dialect.findUser(api, name) ?: throw RouterCommandRejected("no such user: $name")
            val path = if (dialect.generation == UmGeneration.V6) "/tool/user-manager/user" else "/user-manager/user"
            api.set(path, user.id, mapOf("password" to password))
        }.value()
        override suspend fun setDisabled(name: String, disabled: Boolean) {
            if (!userMan.enforceDisabledState(config, name, disabled).value()) throw OpFailed("الحساب غير موجود في User Manager")
        }
        override suspend fun delete(name: String) { userMan.deleteAndVerify(config, name).value() }
        override suspend fun activate(name: String, profile: String, renew: Boolean) =
            userMan.activatePackage(config, name, profile, renew).value()
    }

    /** مستخدمو UM مع استهلاكهم وحالتهم بقواعد المشروع نفسها ([UmUserStatus]). */
    private fun umRows(o: UmUsageOverview): List<B.UmRow> {
        val states = UmUserStatus.classify(o)
        val sessions = o.sessions.groupBy { it.username.lowercase() }
        return o.users.map { u ->
            val key = u.name.lowercase()
            val end = UmUnits.parseRouterDateTime(o.periods[key]?.endRaw)
            val now = o.routerNowSeconds
            val own = sessions[key].orEmpty()
            u.row().copy(
                up = own.sumOf { it.uploadBytes }, down = own.sumOf { it.downloadBytes },
                expired = states[key] == UserUsageState.EXPIRED,
                daysLeft = if (end != null && now != null && end > now) (end - now) / 86_400 else null
            )
        }
    }

    private suspend fun readAll(config: RouterConfig, force: Boolean, managed: Set<String>?): BroadbandData {
        val id = key(config)
        val serial = routerId(config)
        class Ppp(val secrets: List<Row>, val profiles: List<Row>, val pools: List<Row>, val sessions: List<B.Session>, val packages: List<RouterPackage>?, val version: String?)
        suspend fun ppp() = router(config, RouterOpKind.PROBE) { api ->
            val packages = try { InventoryParser.packages(rows(api, "/system/package")) } catch (e: RouterCommandRejected) { null }
            val version = try { rows(api, "/system/resource").firstOrNull()?.get("version") } catch (e: RouterCommandRejected) { null }
            Ppp(rows(api, B.SECRET).map { it - "password" }, rows(api, B.PROFILE), rows(api, B.POOL),
                B.sessions(rows(api, B.ACTIVE)), packages, version)
        }
        var state = ppp()
        val umResult = userMan.usageOverview(config, force)
        val overview = (umResult as? AppResult.Success)?.data
        val umIssue = (umResult as? AppResult.Error)?.let { result ->
            if (result.error.code == ApiError.CODE_ROUTER_REJECTED)
                "User Manager غير متاح على الراوتر أو أن خدمته غير مثبتة"
            else "تعذرت قراءة User Manager: ${result.error.message}"
        }
        val um = overview?.let(::umRows).orEmpty()
        val today = LocalDate.now().toEpochDay()
        val time = LocalDateTime.now().withNano(0).toString()
        fun load() = store.load(id, serial, state.secrets.map { it["name"].orEmpty() }.toSet())
        val expiry = expiryStatus(config)
        // الراوتر هو مرجع حالة الاشتراك: نعتمدها، وننقل إليه تواريخ قديمة إن كانت المهمة مفعّلة
        val sync = SubscriptionSync.reconcile(state.secrets, load(), expiry.active, System.currentTimeMillis() / 1000, time) {
            UUID.randomUUID().toString().take(8)
        }
        var book = sync.book
        store.save(id, book)
        if (sync.writes.isNotEmpty()) {
            router(config) { api -> sync.writes.forEach { api.set(B.SECRET, it.secretId, mapOf("comment" to it.comment)) } }
            book = book.copy(subs = book.subs + sync.writes.associate { it.name to it.meta })
            store.save(id, book)
        }
        var accounts = B.merge(state.secrets, um, state.sessions, book.subs)

        // ما دامت مهمة الراوتر غير مفعّلة يعطل التطبيق المنتهي عند فتحه؛ وبعد تفعيلها لا يتدخل
        // ومعها: يعطل ما لا تراه المهمة (بلا وسم، مثل تعليق لا يمكن تعديله)
        val tagged = state.secrets.filter { SubscriptionTag.parse(it["comment"].orEmpty()) != null }
            .map { it["name"].orEmpty() }.toSet()
        val overdue = BroadbandSync.overdue(accounts, book, today)
            .filter { a -> sync.conflicts.none { it.name == a.name && it.kind != SubscriptionSync.Kind.UNWRITABLE_COMMENT } }
            .filter { !expiry.active || it.name !in tagged }
            .filter { managed != null && it.name !in managed }
        var expiredNow = emptyList<String>()
        var expiryErrors = emptyList<String>()
        if (overdue.isNotEmpty()) {
            expiryErrors = ops(config, serial).run(overdue.map { Op.Expire(it.name) }).errors
            state = ppp()
            accounts = B.merge(state.secrets, um, state.sessions, load().subs)
            expiredNow = overdue.map { it.name }.filter { n -> accounts.any { it.name == n && it.disabled } }
        }

        val traffic = router(config, RouterOpKind.PROBE) { api -> traffic(api, accounts, state.sessions) }
        val observed = BroadbandSync.observe(load(), accounts, state.sessions, traffic, today, time)
        store.save(id, observed)
        val linked = accounts.map { it.name }.toSet() + state.secrets.mapNotNull { it["name"] }
        val own = accounts.filter { it.source == B.Source.USER_MANAGER }.map { it.name.lowercase() }.toSet()
        return BroadbandData(
            accounts, state.sessions.filter { s -> accounts.any { it.name == s.name } }, traffic, state.profiles, state.pools,
            overview?.packages?.values?.sortedBy { it.name }.orEmpty(), um.map { it.name }.filter { it !in linked }.sorted(),
            overview?.sessions.orEmpty().filter { it.username.lowercase() in own }.groupBy { it.username.lowercase() },
            overview != null, observed, id, expiredNow, state.sessions.count { s -> accounts.none { it.name == s.name } },
            expiry, sync.conflicts, umIssue, expiryErrors, state.packages, state.version
        )
    }

    private suspend fun traffic(api: RouterApi, accounts: List<B.Account>, sessions: List<B.Session>): Map<String, B.Traffic> {
        val interfaces = rows(api, B.INTERFACE)
        val byName = interfaces.associateBy { it["name"].orEmpty() }
        val names = accounts.map { it.name }.toSet()
        val own = sessions.map { it.name }.distinct().associateWith { B.interfacesOf(it, byName.keys.toList(), names) }
            .filterValues { it.isNotEmpty() }
        // السرعة الحالية لأول 100 واجهة فقط حتى لا يُثقل الراوتر
        val rates = HashMap<String, Row>()
        own.values.flatten().take(100).chunked(25).forEach { chunk ->
            try {
                api.raw("/interface/monitor-traffic", mapOf("interface" to chunk.joinToString(","), "once" to ""))
                    .map { it.toRow() }.forEach { rates[it["name"].orEmpty()] = it }
            } catch (e: UnsupportedOperationException) {
                // وسيلة النقل لا تدعم monitor: السرعة غير متاحة
            } catch (e: RouterCommandRejected) {
                // واجهة اختفت أثناء القراءة: تبقى سرعتها غير متاحة
            }
        }
        return own.mapValues { (_, list) ->
            fun sum(key: String) = list.sumOf { byName[it]?.get(key)?.toLongOrNull() ?: 0L }
            fun rate(key: String) = list.mapNotNull { rates[it]?.get(key)?.toLongOrNull() }.takeIf { it.isNotEmpty() }?.sum()
            B.Traffic(sum("rx-byte"), sum("tx-byte"), rate("rx-bits-per-second"), rate("tx-bits-per-second"))
        }
    }

    private suspend fun rows(api: RouterApi, path: String): List<Row> = api.print(path).map { it.toRow() }

    private fun JsonObject.toRow(): Row =
        entries.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }.toMap()
}
