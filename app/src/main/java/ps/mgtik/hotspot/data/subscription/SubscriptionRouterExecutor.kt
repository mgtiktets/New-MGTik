package ps.mgtik.hotspot.data.subscription

import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.domain.broadband.Broadband
import ps.mgtik.hotspot.domain.broadband.SubscriptionTag
import ps.mgtik.hotspot.domain.model.AccountSource
import ps.mgtik.hotspot.domain.subscription.AccountRules
import ps.mgtik.hotspot.domain.subscription.PppAccount
import java.time.ZoneId
import ps.mgtik.hotspot.data.userman.UmUser
import ps.mgtik.hotspot.data.userman.UserManDialect
import ps.mgtik.hotspot.data.userman.UserManSource
import ps.mgtik.hotspot.data.repository.RouterRepositoryImpl
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.Subscription
import ps.mgtik.hotspot.domain.model.SubscriptionOp
import ps.mgtik.hotspot.domain.subscription.RouterIntent
import ps.mgtik.hotspot.domain.subscription.SubscriptionRules
import javax.inject.Inject
import javax.inject.Singleton

/** ما قُرئ من الراوتر بعد تنفيذ الأمر (للتحقق وللتسجيل). */
data class RouterObservation(
    val routerUserId: String,
    val userExists: Boolean,
    val disabled: Boolean,
    val uptime: String,
    val bytesIn: Long,
    val bytesOut: Long,
    val activeSessions: Int
)

data class DiscoveredRouterAccount(
    val source: AccountSource,
    val name: String,
    val profile: String = "",
    val disabled: Boolean = false
)

data class RouterDirectory(
    val pppProfiles: List<String> = emptyList(),
    val hotspotProfiles: List<String> = emptyList(),
    val pppAccounts: List<PppAccount> = emptyList(),
    val accounts: List<DiscoveredRouterAccount> = emptyList()
)

/** نتيجة الأمر: تحقّق النتيجة المطلوبة أم رفضه الراوتر لهذا الحساب بعينه. */
sealed class ExecutionOutcome {
    data class Applied(val observed: RouterObservation) : ExecutionOutcome()
    data class Rejected(val message: String) : ExecutionOutcome()
}

/**
 * SubscriptionRouterExecutor - ينفّذ أمراً إدارياً واحداً على حساب الاشتراك (User Manager أو PPP Secret أو Hotspot User
 * حسب [Subscription.source]) ثم يقرأ الحالة الفعلية للتحقق منها.
 * يعمل على RouterOS 6.x و7.x عبر RouterApi، ويعيد استعمال RouterConnectionManager (لا اتصال موازٍ).
 *
 * الربط بالحساب: باسم الدخول؛ ولا يُكتب أي تعليق على الحساب. حسابات قديمة تحمل التعليق
 * `MGTIK-SUB:<subscriptionId>` تُوجد به أولاً (توافقاً مع ما أُنشئ سابقاً). معرّف الراوتر الداخلي (.id) يُقرأ ويُحدَّث عند كل مزامنة.
 *
 * التعطيل: disabled=yes ثم قطع الجلسات النشطة لهذا الحساب (تعطيل الحساب وحده لا ينهي جلسة قائمة)،
 * ثم قراءة الحالة والتحقق من انعدام الجلسات.
 */
@Singleton
class SubscriptionRouterExecutor @Inject constructor(
    private val userMan: UserManSource,
    private val manager: RouterConnectionManager
) {
    suspend fun apply(config: RouterConfig, sub: Subscription, op: SubscriptionOp): AppResult<ExecutionOutcome> =
        if (sub.source != AccountSource.USER_MANAGER) applyLocal(config, sub, op) else userMan.withDialect(config) { api, d ->
            try {
                when (SubscriptionRules.intentOf(op)) {
                    RouterIntent.ENABLE -> enable(api, d, sub, op)
                    RouterIntent.DISABLE -> disable(api, d, sub)
                    RouterIntent.NONE -> ExecutionOutcome.Applied(observe(api, d, sub, existing = find(api, d, sub)))
                }
            } catch (e: RouterCommandRejected) {
                ExecutionOutcome.Rejected(e.routerMessage.take(160).ifBlank { "Rejected by router" })
            }
        }

    /** يقرأ الحالة الفعلية فقط (مزامنة/كشف تعارض) دون أي تغيير. */
    suspend fun observeOnly(config: RouterConfig, sub: Subscription): AppResult<RouterObservation> =
        if (sub.source != AccountSource.USER_MANAGER) manager.execute(config) { api -> observeLocal(api, sub) }
        else userMan.withDialect(config) { api, d -> observe(api, d, sub, existing = find(api, d, sub)) }

    /** أي المصادر تحمل هذا الاسم الآن. خطأ الاتصال يعيد Error (لا يُعامل كـ«غير موجود»). */
    suspend fun sourcesOf(config: RouterConfig, username: String): AppResult<Set<AccountSource>> {
        val local = manager.execute(config) { api ->
            buildSet {
                if (rowsNamed(api, Broadband.SECRET, username).isNotEmpty()) add(AccountSource.PPP)
                if (rowsNamed(api, HOTSPOT_USER, username).isNotEmpty()) add(AccountSource.HOTSPOT)
            }
        }
        if (local !is AppResult.Success) return local
        return when (val um = userMan.exists(config, username)) {
            is AppResult.Success -> AppResult.Success(if (um.data) local.data + AccountSource.USER_MANAGER else local.data)
            // رفض الأمر = User Manager غير مثبت
            is AppResult.Error -> if (um.error.code == ApiError.CODE_ROUTER_REJECTED) local else AppResult.Error(um.error)
            else -> local
        }
    }

    /** قراءة مستقلة لحسابات المصادر الثلاثة؛ أي فشل في مصدر يجعل النتيجة فاشلة ولا يُعرض كقائمة فارغة. */
    suspend fun directory(config: RouterConfig): AppResult<RouterDirectory> {
        val local = manager.execute(config) { api ->
            suspend fun names(path: String) = api.print(path).mapNotNull { it.string("name") }.filter { it.isNotBlank() }
            val pppRows = api.print(Broadband.SECRET)
                .filter { it.string("service").orEmpty() in listOf("pppoe", "any", "") }
            val hotspotRows = api.print(HOTSPOT_USER)
            RouterDirectory(
                pppProfiles = names(Broadband.PROFILE),
                hotspotProfiles = names("/ip/hotspot/user/profile"),
                pppAccounts = pppRows.map { PppAccount(it.string("name").orEmpty(), it.string("profile").orEmpty(), it.string("disabled") == "true") }
                    .filter { it.name.isNotBlank() },
                accounts = pppRows.map { DiscoveredRouterAccount(AccountSource.PPP, it.string("name").orEmpty(), it.string("profile").orEmpty(), it.string("disabled") == "true") }
                    .filter { it.name.isNotBlank() } +
                    hotspotRows.map { DiscoveredRouterAccount(AccountSource.HOTSPOT, it.string("name").orEmpty(), it.string("profile").orEmpty(), it.string("disabled") == "true") }
                        .filter { it.name.isNotBlank() }
            )
        }
        if (local !is AppResult.Success) return local
        return when (val um = userMan.listUsers(config)) {
            is AppResult.Success -> AppResult.Success(local.data.copy(accounts = local.data.accounts +
                um.data.map { DiscoveredRouterAccount(AccountSource.USER_MANAGER, it.name, it.packageName.orEmpty(), it.disabled) }
                    .filter { it.name.isNotBlank() }))
            is AppResult.Error -> if (um.error.code == ApiError.CODE_ROUTER_REJECTED) local else AppResult.Error(um.error)
            else -> local
        }
    }

    // ───────────── PPP Secret و Hotspot User ─────────────

    private suspend fun rowsNamed(api: RouterApi, path: String, name: String) =
        api.print(path, query = mapOf("name" to name)).filter { it.string("name") == name }

    private suspend fun row(api: RouterApi, sub: Subscription) =
        rowsNamed(api, pathOf(sub.source), sub.customerUsername).firstOrNull()

    private fun marked(sub: Subscription, comment: String) =
        if (sub.source == AccountSource.PPP) SubscriptionTag.parse(comment)?.id == AccountRules.tagId(sub.id)
        else tagOf(sub.id) in comment

    private suspend fun applyLocal(config: RouterConfig, sub: Subscription, op: SubscriptionOp): AppResult<ExecutionOutcome> =
        manager.execute(config) { api ->
            try {
                when (SubscriptionRules.intentOf(op)) {
                    RouterIntent.ENABLE -> enableLocal(api, sub, op)
                    RouterIntent.DISABLE -> disableLocal(api, sub, op)
                    RouterIntent.NONE -> ExecutionOutcome.Applied(observeLocal(api, sub))
                }
            } catch (e: RouterCommandRejected) {
                ExecutionOutcome.Rejected(e.routerMessage.take(160).ifBlank { "Rejected by router" })
            }
        }

    private suspend fun enableLocal(api: RouterApi, sub: Subscription, op: SubscriptionOp): ExecutionOutcome {
        val ppp = sub.source == AccountSource.PPP
        val path = pathOf(sub.source)
        val profile = sub.routerProfileName
        val existing = row(api, sub)
        if (existing == null) {
            if (sub.linkedExisting) return ExecutionOutcome.Rejected("Linked account is no longer on the router")
            val attrs = buildMap<String, Any?> {
                put("name", sub.customerUsername)
                put("password", sub.routerPassword)
                if (profile.isNotBlank()) put("profile", profile)
                if (ppp) {
                    put("service", "pppoe")
                    put("comment", AccountRules.tagFor(sub, "", false, nowSeconds(), zone()).text())
                } else {
                    put("comment", tagOf(sub.id))
                    sub.limitUptimeSeconds?.takeIf { it > 0 }?.let { put("limit-uptime", it.toString()) }
                    sub.limitTransferBytes?.takeIf { it > 0 }?.let { put("limit-bytes-total", it.toString()) }
                }
            }
            api.add(path, attrs)
        } else {
            val id = existing.string(".id").orEmpty()
            val comment = existing.string("comment").orEmpty()
            if (ppp && existing.string("service").orEmpty().let { it != "pppoe" && it != "any" && it.isNotEmpty() }) {
                return ExecutionOutcome.Rejected("The PPP account belongs to another service")
            }
            if (!AccountRules.owns(sub, marked(sub, comment), sub.routerUserId == id)) {
                return ExecutionOutcome.Rejected("A router account with this name already exists and is not linked")
            }
            val renewing = SubscriptionRules.resetsCounters(op)
            val profileChanged = profile.isNotBlank() && existing.string("profile") != profile
            val attrs = buildMap<String, Any?> {
                put("disabled", "no")
                if (profileChanged) put("profile", profile)
                if (ppp) {
                    // تعليق بترميز لا يُقرأ لا يُعاد كتابته؛ يبقى الإيقاف من التطبيق
                    if (SubscriptionTag.writable(comment)) {
                        put("comment", SubscriptionTag.apply(comment, AccountRules.tagFor(sub, comment, false, nowSeconds(), zone())))
                    }
                } else {
                    sub.limitUptimeSeconds?.takeIf { it > 0 }?.let { put("limit-uptime", it.toString()) }
                    sub.limitTransferBytes?.takeIf { it > 0 }?.let { put("limit-bytes-total", it.toString()) }
                }
            }
            api.set(path, id, attrs)
            if (!ppp && renewing) api.action(path, "reset-counters", id)
            // الجلسة القائمة تحتفظ بسرعة البروفايل القديم حتى تُعاد
            if (profileChanged) disconnectLocal(api, sub)
        }
        if (row(api, sub) == null) return ExecutionOutcome.Rejected("Router user was not found after creation")
        return ExecutionOutcome.Applied(observeLocal(api, sub))
    }

    private suspend fun disableLocal(api: RouterApi, sub: Subscription, op: SubscriptionOp): ExecutionOutcome {
        val existing = row(api, sub)
        if (existing != null) {
            val id = existing.string(".id").orEmpty()
            val comment = existing.string("comment").orEmpty()
            // لا يُمس حساب لا يخص الاشتراك (مثلاً إلغاء اشتراك رُفض تفعيله): بالنسبة لهذا الاشتراك لا حساب له
            if (!AccountRules.owns(sub, marked(sub, comment), sub.routerUserId == id)) return notOurs()
            val attrs = buildMap<String, Any?> {
                put("disabled", "yes")
                if (sub.source == AccountSource.PPP && SubscriptionTag.writable(comment)) {
                    val hold = op == SubscriptionOp.SUSPEND || op == SubscriptionOp.CANCEL
                    put("comment", SubscriptionTag.apply(comment, AccountRules.tagFor(sub, comment, hold, nowSeconds(), zone())))
                }
            }
            api.set(pathOf(sub.source), id, attrs)
        }
        val remaining = disconnectLocal(api, sub)
        return ExecutionOutcome.Applied(observeLocal(api, sub).copy(activeSessions = remaining))
    }

    private suspend fun activeRows(api: RouterApi, sub: Subscription) =
        if (sub.source == AccountSource.PPP) api.print(Broadband.ACTIVE).filter { it.string("name") == sub.customerUsername }
        else api.print(HOTSPOT_ACTIVE).filter { it.string("user") == sub.customerUsername }

    /** يقطع جلسات الحساب ويعيد ما بقي منها. */
    private suspend fun disconnectLocal(api: RouterApi, sub: Subscription): Int {
        val path = if (sub.source == AccountSource.PPP) Broadband.ACTIVE else HOTSPOT_ACTIVE
        val own = activeRows(api, sub)
        own.forEach { r -> r.string(".id")?.let { api.remove(path, it) } }
        return if (own.isEmpty()) 0 else activeRows(api, sub).size
    }

    private suspend fun observeLocal(api: RouterApi, sub: Subscription): RouterObservation {
        val existing = row(api, sub)
        val sessions = activeRows(api, sub).size
        if (existing == null || !AccountRules.owns(sub, marked(sub, existing.string("comment").orEmpty()),
                sub.routerUserId == existing.string(".id"))
        ) return RouterObservation("", false, true, "", 0L, 0L, sessions)
        return RouterObservation(
            routerUserId = existing.string(".id").orEmpty(),
            userExists = true,
            disabled = existing.string("disabled") == "true",
            uptime = existing.string("uptime").orEmpty(),
            bytesIn = existing.string("bytes-in")?.toLongOrNull() ?: 0L,
            bytesOut = existing.string("bytes-out")?.toLongOrNull() ?: 0L,
            activeSessions = sessions
        )
    }

    private fun pathOf(source: AccountSource) = if (source == AccountSource.PPP) Broadband.SECRET else HOTSPOT_USER
    private fun nowSeconds() = System.currentTimeMillis() / 1000
    private fun zone() = ZoneId.systemDefault()

    /**
     * التفعيل: مستخدم جديد ← إنشاء مع إسناد الباقة؛ موجود ← تفعيل (disabled=no)، وعند التجديد يُسند فترة/باقة جديدة
     * (فتبدأ فترة جديدة بحدودها بدل تصفير عدّادات قديمة). حدود الوقت والبيانات والسرعة تأتي من الباقة وليست من الاشتراك.
     */
    private suspend fun enable(api: RouterApi, d: UserManDialect, sub: Subscription, op: SubscriptionOp): ExecutionOutcome {
        val existing = find(api, d, sub)
        val pkg = sub.routerProfileName.takeIf { it.isNotBlank() }
        if (existing == null) {
            if (sub.linkedExisting) return ExecutionOutcome.Rejected("Linked account is no longer on the router")
            d.createUser(api, sub.customerUsername, sub.routerPassword, tagOf(sub.id), pkg, disabled = false)
        } else {
            if (!ownsUm(sub, existing)) {
                return ExecutionOutcome.Rejected("A User Manager account with this name already exists and is not linked")
            }
            if (existing.disabled) d.setDisabled(api, existing.name, false)
            if (pkg != null && (SubscriptionRules.resetsCounters(op) || existing.packageName != pkg)) {
                d.activatePackage(api, existing.name, pkg, renew = SubscriptionRules.resetsCounters(op))
            }
        }
        val after = find(api, d, sub) ?: return ExecutionOutcome.Rejected("Router user was not found after creation")
        return ExecutionOutcome.Applied(observe(api, d, sub, existing = after))
    }

    private suspend fun disable(api: RouterApi, d: UserManDialect, sub: Subscription): ExecutionOutcome {
        val existing = find(api, d, sub)
        if (existing != null && !ownsUm(sub, existing)) return notOurs()
        if (existing != null) d.setDisabled(api, existing.name, true)
        // قطع الجلسات الحية على NAS: التعطيل في User Manager يمنع الدخول التالي لكنه لا ينهي جلسة قائمة.
        // الجلسات المتبقية تُقاس على NAS نفسه (لا من سجل User Manager الذي يتأخر إغلاقه حتى وصول حزمة المحاسبة)
        var remaining = RouterRepositoryImpl.disconnectOnNas(api, sub.customerUsername).remaining
        // حساب User Manager قد يكون متصلاً عبر PPPoE أيضاً
        val ppp = api.print(Broadband.ACTIVE).filter { it.string("name") == sub.customerUsername }
        ppp.forEach { r -> r.string(".id")?.let { api.remove(Broadband.ACTIVE, it) } }
        if (ppp.isNotEmpty()) remaining += api.print(Broadband.ACTIVE).count { it.string("name") == sub.customerUsername }
        return ExecutionOutcome.Applied(observe(api, d, sub, existing = find(api, d, sub), nasSessions = remaining))
    }

    private fun ownsUm(sub: Subscription, user: UmUser) =
        AccountRules.owns(sub, tagOf(sub.id) in user.comment.orEmpty(), sub.routerUserId == user.id)

    private fun notOurs(): ExecutionOutcome = ExecutionOutcome.Applied(RouterObservation("", false, true, "", 0L, 0L, 0))

    /** البحث بوسم الاشتراك أولاً ثم بالاسم (نفس منطق الإصدار السابق). */
    private suspend fun find(api: RouterApi, d: UserManDialect, sub: Subscription): UmUser? =
        d.listUserNames(api).firstOrNull { it.second == tagOf(sub.id) }?.let { d.findUser(api, it.first) } ?: d.findUser(api, sub.customerUsername)

    /** [nasSessions] = ما بقي على NAS بعد قطع صريح؛ غير ذلك تُحسب الجلسات الحيّة من User Manager. */
    private suspend fun observe(api: RouterApi, d: UserManDialect, sub: Subscription, existing: UmUser?, nasSessions: Int? = null): RouterObservation {
        val sessions = nasSessions ?: d.liveSessions(api).count { it.username.equals(sub.customerUsername, ignoreCase = true) }
        if (existing == null || !ownsUm(sub, existing)) return RouterObservation("", false, true, "", 0L, 0L, sessions)
        val usage = d.usage(api, existing.name)
        return RouterObservation(
            routerUserId = existing.id,
            userExists = true,
            disabled = existing.disabled,
            uptime = if (usage.uptimeSeconds > 0) "${usage.uptimeSeconds}s" else "",
            bytesIn = usage.uploadBytes,
            bytesOut = usage.downloadBytes,
            activeSessions = sessions
        )
    }

    companion object {
        private const val HOTSPOT_USER = "/ip/hotspot/user"
        private const val HOTSPOT_ACTIVE = "/ip/hotspot/active"

        fun tagOf(subscriptionId: String) = "MGTIK-SUB:$subscriptionId"

        /**
         * التحقق من أن الحالة المقروءة تطابق نية الأمر. نقي لسهولة الاختبار.
         * ENABLE: الحساب موجود ومفعّل. DISABLE: الحساب غير موجود أو معطّل، ولا جلسات نشطة له.
         */
        fun mismatch(intent: RouterIntent, o: RouterObservation): String? = when (intent) {
            RouterIntent.ENABLE -> when {
                !o.userExists -> "VERIFY_MISMATCH: router user is missing"
                o.disabled -> "VERIFY_MISMATCH: router user is still disabled"
                else -> null
            }
            RouterIntent.DISABLE -> when {
                o.userExists && !o.disabled -> "VERIFY_MISMATCH: router user is still enabled"
                o.activeSessions > 0 -> "VERIFY_MISMATCH: ${o.activeSessions} active session(s) remain"
                else -> null
            }
            RouterIntent.NONE -> null
        }
    }
}
