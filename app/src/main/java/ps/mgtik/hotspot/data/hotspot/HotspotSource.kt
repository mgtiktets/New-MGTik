package ps.mgtik.hotspot.data.hotspot

import kotlinx.serialization.json.JsonObject
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.bool
import ps.mgtik.hotspot.core.network.long
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.domain.model.RouterConfig
import javax.inject.Inject
import javax.inject.Singleton

/** مستخدم Hotspot محلي في RouterOS (`/ip/hotspot/user`). */
data class HotspotUser(
    val id: String,
    val name: String,
    val profile: String,
    val disabled: Boolean,
    val comment: String,
    val uptime: String,
    val bytesIn: Long,
    val bytesOut: Long,
    val limitUptime: String,
    val limitBytesTotal: Long,
    val server: String,
    val password: String,
    val address: String,
    val macAddress: String,
    val email: String,
    val limitBytesIn: Long,
    val limitBytesOut: Long
)

/** ملف تعريف مستخدمي Hotspot (`/ip/hotspot/user/profile`). */
data class HotspotUserProfile(
    val id: String,
    val name: String,
    val rateLimit: String,
    val sharedUsers: String,
    val sessionTimeout: String,
    val idleTimeout: String,
    val addressPool: String,
    val keepaliveTimeout: String,
    val statusAutorefresh: String,
    val macCookieTimeout: String,
    val addMacCookie: String,
    val transparentProxy: String,
    val onLogin: String,
    val onLogout: String
)

/** جلسة Hotspot نشطة (`/ip/hotspot/active`). */
data class HotspotSession(
    val id: String,
    val user: String,
    val address: String,
    val macAddress: String,
    val uptime: String,
    val bytesIn: Long,
    val bytesOut: Long,
    val server: String,
    val loginBy: String,
    val idleTime: String,
    val sessionTimeLeft: String,
    val rxRate: String,
    val txRate: String
)

/** Hotspot server (`/ip/hotspot`) يمكن ربط المستخدمين به. */
data class HotspotServer(val name: String, val interfaceName: String)

/** مستخدم لم يُنشأ مع سبب الفشل كما أعاده الراوتر. */
data class HotspotAddFailure(val username: String, val reason: String)

/**
 * نتيجة إضافة دفعة مولَّدة بالتفصيل: [added] ما أُنشئ فعلاً، [failures] ما رُفض (مع السبب)،
 * [notAttempted] ما لم يُجرَّب لانقطاع العملية ([abortReason])؛ لا تُعدّ العملية ناجحة كاملة إلا إن كانا فارغين.
 */
data class HotspotAddOutcome(
    val added: List<String>,
    val failures: List<HotspotAddFailure>,
    val notAttempted: List<String>,
    val abortReason: String?
) {
    val complete: Boolean get() = failures.isEmpty() && notAttempted.isEmpty()
}

/** هدف عملية جماعية: معرّف الراوتر واسم العرض (للتقرير بالاسم عند الفشل). */
data class HotspotBulkTarget(val id: String, val name: String)

/** نتيجة عملية جماعية: [done] ما نُفّذ (يشمل ما اختفى قبل الأمر)، [failures] ما رُفض مع السبب، [notAttempted] ما لم يُجرَّب لانقطاع العملية. */
data class HotspotBulkOpResult(val done: Int, val failures: List<HotspotAddFailure>, val notAttempted: Int, val abortReason: String?) {
    val complete: Boolean get() = failures.isEmpty() && notAttempted == 0
}

/** خصائص مشتركة لكل مستخدم في الدفعة (خصائص Hotspot user فقط). القيم الفارغة لا تُرسل. */
data class HotspotGenAttrs(val profile: String, val comment: String, val server: String, val limitUptime: String, val limitBytesTotal: Long?)

/** نتيجة تغيير حالة (تعطيل/تفعيل) مستخدمي Profile دفعة واحدة. [unchanged] = كانوا على الحالة المطلوبة أصلاً فلم يُلمسوا. */
data class HotspotBulkResult(val changed: Int, val unchanged: Int, val failed: Int, val firstError: String?)

/** قيمة abortReason عندما أوقف المستخدم الدفعة عمداً (لا خطأ): الباقي notAttempted ويمكن استئنافه بإعادة المحاولة. */
const val ADD_CANCELLED = "cancelled"

/**
 * HotspotSource - قراءة وعمليات موارد Hotspot المحلية فوق [RouterConnectionManager] الحالي (لا اتصال جديد).
 * المسارات نفسها في RouterOS 6 و7، و[ps.mgtik.hotspot.core.network.RouterApi] يخفي REST/API الثنائي.
 * منفصل تماماً عن [ps.mgtik.hotspot.data.userman.UserManSource]؛ لا يكتب إلا بطلب صريح من المستخدم (تعطيل/حذف/فصل).
 */
@Singleton
class HotspotSource @Inject constructor(
    private val connectionManager: RouterConnectionManager,
    private val archiver: HotspotArchiver
) {

    suspend fun listUsers(config: RouterConfig): AppResult<List<HotspotUser>> =
        connectionManager.execute(config) { api ->
            api.print(USER_PATH, props = USER_PROPS).map { it.toUser() }.filter { it.name.isNotBlank() }.sortedBy { it.name.lowercase() }
        }

    suspend fun listProfiles(config: RouterConfig): AppResult<List<HotspotUserProfile>> =
        connectionManager.execute(config) { api ->
            api.print(PROFILE_PATH, props = PROFILE_PROPS).map { it.toProfile() }.filter { it.name.isNotBlank() }.sortedBy { it.name.lowercase() }
        }

    suspend fun listSessions(config: RouterConfig): AppResult<List<HotspotSession>> =
        connectionManager.execute(config) { api ->
            api.print(ACTIVE_PATH, props = SESSION_PROPS).map { it.toHotspotSession() }
        }

    /** تعطيل/تفعيل مستخدم Hotspot بمعرّفه (.id). */
    suspend fun setUserDisabled(config: RouterConfig, id: String, disabled: Boolean): AppResult<Unit> =
        connectionManager.execute(config) { api ->
            api.set(USER_PATH, id, mapOf("disabled" to if (disabled) "yes" else "no"))
        }

    /** تصفير عدّادات مستخدم (`reset-counters`): الأمر موجود على `/ip/hotspot/user` في RouterOS 6 و7. */
    suspend fun resetUserCounters(config: RouterConfig, id: String): AppResult<Unit> =
        connectionManager.execute(config) { api -> api.action(USER_PATH, "reset-counters", id) }

    /**
     * RouterOS لا يملك خاصية `disabled` على `/ip/hotspot/user/profile` نفسه، فـ«تعطيل Profile» يُنفَّذ كتعطيل (أو تفعيل)
     * كل مستخدمي Hotspot المرتبطين بها فقط. لا يمسّ الجلسات الجارية (تُنهى من تبويب الجلسات) ولا يحذف شيئاً ولا يعدّل الـ Profile.
     * المطابقة بالاسم مطابقة تامة محلياً بعد القراءة، فلا اعتماد على مرشّح استعلام غير مثبت. رفض مستخدم بعينه لا يوقف الباقي.
     */
    suspend fun setProfileUsersDisabled(config: RouterConfig, profileName: String, disabled: Boolean): AppResult<HotspotBulkResult> =
        connectionManager.execute(config, kind = RouterOpKind.BULK) { api ->
            val targets = api.print(USER_PATH, props = PROFILE_USER_PROPS).map { it.toUser() }.filter { it.name.isNotBlank() && it.profile == profileName }
            var changed = 0
            var failed = 0
            var firstError: String? = null
            for (u in targets.filter { it.disabled != disabled }) {
                try {
                    api.set(USER_PATH, u.id, mapOf("disabled" to if (disabled) "yes" else "no"))
                    changed++
                } catch (e: RouterCommandRejected) {
                    failed++
                    if (firstError == null) firstError = e.routerMessage
                }
            }
            HotspotBulkResult(changed, targets.count { it.disabled == disabled }, failed, firstError)
        }

    /** حذف مستخدم بعد أرشفته؛ false = اختفى قبل الأمر. */
    suspend fun removeUser(config: RouterConfig, id: String, name: String): AppResult<Boolean> =
        connectionManager.execute(config) { api ->
            val row = api.print(USER_PATH, query = mapOf("name" to name)).firstOrNull { it.string("name") == name }
            if (row == null) {
                archiver.confirmGone(config.archiveKey(), id, name)
                false
            } else {
                if (row.string(".id") != id) throw RouterCommandRejected(USER_CHANGED)
                val profile = readHotspotProfiles(api)[row.string("profile") ?: "default"]
                try {
                    archiver.archiveAndRemove(api, config.archiveKey(), row, profile, ArchiveReason.SINGLE).second
                } catch (e: ArchiveFailedException) {
                    throw RouterCommandRejected(ArchiveFailedException.MESSAGE)
                }
            }
        }

    /** إنهاء جلسة نشطة بمعرّفها؛ false = اختفت قبل الأمر. */
    suspend fun disconnect(config: RouterConfig, id: String): AppResult<Boolean> =
        connectionManager.execute(config) { api -> api.remove(ACTIVE_PATH, id) }

    /** إضافة مستخدم واحد؛ القيم الفارغة لا تُرسل. رفض الراوتر (مثل اسم مكرر) يعود خطأً بنصه. */
    suspend fun addUser(config: RouterConfig, attrs: Map<String, String>): AppResult<Unit> =
        connectionManager.execute(config) { api ->
            // الحساب المحلي يحجب حساب PPP/User Manager بالاسم نفسه عند المصادقة: لا نكرره
            val name = attrs["name"].orEmpty()
            if (name.isNotBlank() && api.print("/ppp/secret", query = mapOf("name" to name)).any { it.string("name") == name }) {
                throw RouterCommandRejected("الاسم مستعمل في PPP Secrets")
            }
            api.add(USER_PATH, attrs.filterValues { it.isNotBlank() })
        }

    /** تعديل مستخدم: تُرسل القيم المعطاة كما هي؛ الواجهة تمرّر المتغيّر فقط ([ps.mgtik.hotspot.domain.usecase.FormEditEngine.payload]) بقيم مسح صالحة للراوتر. */
    suspend fun updateUser(config: RouterConfig, id: String, attrs: Map<String, String>): AppResult<Unit> =
        connectionManager.execute(config) { api -> api.set(USER_PATH, id, attrs) }

    /** Hotspot servers المعرَّفة على الراوتر (`/ip/hotspot`؛ المسار نفسه في v6 وv7). */
    suspend fun listServers(config: RouterConfig): AppResult<List<HotspotServer>> =
        connectionManager.execute(config) { api ->
            api.print(SERVER_PATH).map { HotspotServer(it.string("name").orEmpty(), it.string("interface").orEmpty()) }
                .filter { it.name.isNotBlank() }.sortedBy { it.name.lowercase() }
        }

    /**
     * إضافة المستخدمين المولَّدين: يقرأ أسماء الراوتر الحالية قبل البدء فلا يكرر ولا يستبدل مستخدماً موجوداً (يُسجَّل فشلاً بسببه)،
     * ثم يضيف واحداً واحداً مع [onProgress](المنجَز، الإجمالي). رفض مستخدم بعينه لا يوقف الباقي؛ وانقطاع غير متوقع يوقف الحلقة
     * وتبقى بقية الأسماء في notAttempted بدل ضياع ما أُنجز.
     */
    suspend fun addGenerated(
        config: RouterConfig, rows: List<Pair<String, String>>, attrs: HotspotGenAttrs,
        onItem: suspend (Int, Boolean, String?) -> Unit = { _, _, _ -> },
        /** إلغاء آمن: يُفحص قبل كل عنصر؛ ما أُضيف يبقى، والباقي يُسجَّل notAttempted (قابل للاستئناف) وabortReason = [ADD_CANCELLED]. */
        shouldStop: () -> Boolean = { false },
        onProgress: (Int, Int) -> Unit
    ): AppResult<HotspotAddOutcome> =
        connectionManager.execute(config, kind = RouterOpKind.BULK) { api ->
            val existing = api.print(USER_PATH, props = listOf("name")).mapNotNull { it.string("name")?.lowercase() }.toHashSet()
            val added = ArrayList<String>()
            val failures = ArrayList<HotspotAddFailure>()
            val notAttempted = ArrayList<String>()
            var abort: String? = null
            var stopped = false
            rows.forEachIndexed { i, (name, password) ->
                if (abort == null && !stopped && shouldStop()) stopped = true
                if (abort != null || stopped) { notAttempted.add(name); return@forEachIndexed }
                if (name.lowercase() in existing) {
                    failures.add(HotspotAddFailure(name, "already exists"))
                } else try {
                    api.add(USER_PATH, buildMap {
                        put("name", name); put("password", password); put("profile", attrs.profile)
                        if (attrs.comment.isNotBlank()) put("comment", attrs.comment)
                        if (attrs.server.isNotBlank()) put("server", attrs.server)
                        if (attrs.limitUptime.isNotBlank()) put("limit-uptime", attrs.limitUptime.trim())
                        attrs.limitBytesTotal?.let { put("limit-bytes-total", it.toString()) }
                    })
                    added.add(name); existing.add(name.lowercase())
                } catch (e: RouterCommandRejected) {
                    failures.add(HotspotAddFailure(name, e.routerMessage))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    abort = e.message ?: e.javaClass.simpleName
                    failures.add(HotspotAddFailure(name, abort!!))
                }
                // انقطاع غير متوقع: نتيجة هذا العنصر مجهولة فيبقى «غير مكتمل» لا «فاشل»
                if (abort == null) {
                    val failure = failures.lastOrNull()?.takeIf { it.username == name }
                    onItem(i, failure == null, failure?.reason)
                }
                onProgress(i + 1, rows.size)
            }
            HotspotAddOutcome(added, failures, notAttempted, abort ?: if (stopped) ADD_CANCELLED else null)
        }

    /** حلقة عمليات جماعية: رفض عنصر بعينه لا يوقف الباقي، وانقطاع غير متوقع يوقفها ويبقي المتبقي notAttempted. */
    private suspend fun runBulk(
        targets: List<HotspotBulkTarget>, onProgress: (Int, Int) -> Unit, op: suspend (String) -> Unit
    ): HotspotBulkOpResult {
        var done = 0
        val failures = ArrayList<HotspotAddFailure>()
        var notAttempted = 0
        var abort: String? = null
        targets.forEachIndexed { i, t ->
            if (abort != null) { notAttempted++; return@forEachIndexed }
            try { op(t.id); done++ }
            catch (e: RouterCommandRejected) { failures.add(HotspotAddFailure(t.name, e.routerMessage)) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { abort = e.message ?: e.javaClass.simpleName; failures.add(HotspotAddFailure(t.name, abort!!)) }
            onProgress(i + 1, targets.size)
        }
        return HotspotBulkOpResult(done, failures, notAttempted, abort)
    }

    suspend fun bulkSetDisabled(config: RouterConfig, targets: List<HotspotBulkTarget>, disabled: Boolean, onProgress: (Int, Int) -> Unit): AppResult<HotspotBulkOpResult> =
        connectionManager.execute(config, kind = RouterOpKind.BULK) { api ->
            runBulk(targets, onProgress) { id -> api.set(USER_PATH, id, mapOf("disabled" to if (disabled) "yes" else "no")) }
        }

    /** تعديل مستخدمين بخصائص خاصة بكل واحد (حدود، ملاحظات، تمديد): فشل عنصر لا يوقف الباقي. القيم تُرسل كما هي. */
    suspend fun bulkUpdateUsers(config: RouterConfig, items: List<Pair<HotspotBulkTarget, Map<String, String>>>, onProgress: (Int, Int) -> Unit): AppResult<HotspotBulkOpResult> =
        connectionManager.execute(config, kind = RouterOpKind.BULK) { api ->
            val attrs = items.associate { it.first.id to it.second }
            runBulk(items.map { it.first }, onProgress) { id -> api.set(USER_PATH, id, attrs.getValue(id)) }
        }

    suspend fun bulkSetProfile(config: RouterConfig, targets: List<HotspotBulkTarget>, profile: String, onProgress: (Int, Int) -> Unit): AppResult<HotspotBulkOpResult> =
        connectionManager.execute(config, kind = RouterOpKind.BULK) { api ->
            runBulk(targets, onProgress) { id -> api.set(USER_PATH, id, mapOf("profile" to profile)) }
        }

    /** حذف عدة Profiles بالتتابع؛ يرفض الراوتر المستعمل منها فيُبلَّغ عنه ويكمل الباقي. */
    suspend fun bulkRemoveProfiles(config: RouterConfig, targets: List<HotspotBulkTarget>, onProgress: (Int, Int) -> Unit): AppResult<HotspotBulkOpResult> =
        connectionManager.execute(config, kind = RouterOpKind.BULK) { api ->
            runBulk(targets, onProgress) { id -> api.remove(PROFILE_PATH, id) }
        }

    suspend fun bulkRemoveUsers(config: RouterConfig, targets: List<HotspotBulkTarget>, onProgress: (Int, Int) -> Unit): AppResult<HotspotBulkOpResult> =
        connectionManager.execute(config, kind = RouterOpKind.BULK) { api ->
            // لا نحتفظ بلقطة مستخدمين قديمة طوال الدفعة: اقرأ كل اسم ومعرّف مباشرة قبل أرشفته وحذفه.
            // فشل القراءة الأولى لأي عنصر يوقف بقية الدفعة عبر runBulk، ولا يُحذف مستخدم ببيانات قديمة.
            val profiles = readHotspotProfiles(api)
            val names = targets.associate { it.id to it.name }
            runBulk(targets, onProgress) { id ->
                val name = names.getValue(id)
                val namedRows = api.print(USER_PATH, query = mapOf("name" to name))
                    .filter { it.string("name") == name }
                val row = namedRows.firstOrNull { it.string(".id") == id }
                if (row == null) {
                    if (namedRows.isNotEmpty()) throw RouterCommandRejected(USER_CHANGED)
                    archiver.confirmGone(config.archiveKey(), id, name)
                } else {
                    try {
                        archiver.archiveAndRemove(api, config.archiveKey(), row, profiles[row.string("profile") ?: "default"], ArchiveReason.BULK)
                    } catch (e: ArchiveFailedException) {
                        throw RouterCommandRejected(ArchiveFailedException.MESSAGE)
                    }
                }
            }
        }

    /** إنهاء جلسات Hotspot النشطة (`/ip/hotspot/active`) فقط؛ جلسة اختفت قبل الأمر تُحتسب منتهية. */
    suspend fun bulkDisconnect(config: RouterConfig, targets: List<HotspotBulkTarget>, onProgress: (Int, Int) -> Unit): AppResult<HotspotBulkOpResult> =
        connectionManager.execute(config, kind = RouterOpKind.BULK) { api ->
            runBulk(targets, onProgress) { id -> api.remove(ACTIVE_PATH, id) }
        }

    /**
     * الاسترجاع = إنشاء مستخدم جديد من بيانات مؤرشفة. لا استبدال: اسم موجود أو Profile غير موجود يُرفض لذلك العنصر.
     * العدّادات (الاستهلاك) لا تُستعاد. [onRestored] يُستدعى بعد كل نجاح فعلي.
     */
    suspend fun restoreUsers(
        config: RouterConfig, drafts: List<RestoreDraft>, onRestored: suspend (String) -> Unit, onProgress: (Int, Int) -> Unit
    ): AppResult<HotspotBulkOpResult> =
        connectionManager.execute(config, kind = RouterOpKind.BULK) { api ->
            val existing = api.print(USER_PATH, props = listOf("name")).mapNotNull { it.string("name")?.lowercase() }.toHashSet()
            val profiles = api.print(PROFILE_PATH, props = listOf("name")).mapNotNull { it.string("name") }.toSet()
            val byKey = drafts.associateBy { it.archiveId }
            runBulk(drafts.map { HotspotBulkTarget(it.archiveId, it.name) }, onProgress) { id ->
                val d = byKey.getValue(id)
                when {
                    d.name.isBlank() -> throw RouterCommandRejected(RestoreDraft.NAME_REQUIRED)
                    d.name.lowercase() in existing -> throw RouterCommandRejected(RestoreDraft.NAME_EXISTS)
                    d.profile.isNotBlank() && d.profile !in profiles -> throw RouterCommandRejected(RestoreDraft.PROFILE_MISSING)
                    d.password == null -> throw RouterCommandRejected(RestoreDraft.PASSWORD_UNAVAILABLE)
                }
                api.add(USER_PATH, d.toAttrs())
                existing.add(d.name.lowercase())
                onRestored(id)
            }
        }

    suspend fun addProfile(config: RouterConfig, attrs: Map<String, String>): AppResult<Unit> =
        connectionManager.execute(config) { api -> api.add(PROFILE_PATH, attrs.filterValues { it.isNotBlank() }) }

    suspend fun updateProfile(config: RouterConfig, id: String, attrs: Map<String, String>): AppResult<Unit> =
        connectionManager.execute(config) { api -> api.set(PROFILE_PATH, id, attrs) }

    /** يرفض الراوتر حذف Profile مستعملة؛ رسالته تصل للمستخدم كما هي. */
    suspend fun removeProfile(config: RouterConfig, id: String): AppResult<Boolean> =
        connectionManager.execute(config) { api -> api.remove(PROFILE_PATH, id) }

    private fun JsonObject.toUser() = HotspotUser(
        id = string(".id").orEmpty(),
        name = string("name").orEmpty(),
        profile = string("profile") ?: "default",
        disabled = bool("disabled"),
        comment = string("comment").orEmpty(),
        uptime = string("uptime").orEmpty(),
        bytesIn = long("bytes-in") ?: 0L,
        bytesOut = long("bytes-out") ?: 0L,
        limitUptime = string("limit-uptime").orEmpty(),
        limitBytesTotal = long("limit-bytes-total") ?: 0L,
        server = string("server") ?: "all",
        password = string("password").orEmpty(),
        address = string("address").orEmpty(),
        macAddress = string("mac-address").orEmpty(),
        email = string("email").orEmpty(),
        limitBytesIn = long("limit-bytes-in") ?: 0L,
        limitBytesOut = long("limit-bytes-out") ?: 0L
    )

    private fun JsonObject.toProfile() = HotspotUserProfile(
        id = string(".id").orEmpty(),
        name = string("name").orEmpty(),
        rateLimit = string("rate-limit").orEmpty(),
        sharedUsers = string("shared-users").orEmpty(),
        sessionTimeout = string("session-timeout").orEmpty(),
        idleTimeout = string("idle-timeout").orEmpty(),
        addressPool = string("address-pool").orEmpty(),
        keepaliveTimeout = string("keepalive-timeout").orEmpty(),
        statusAutorefresh = string("status-autorefresh").orEmpty(),
        macCookieTimeout = string("mac-cookie-timeout").orEmpty(),
        addMacCookie = string("add-mac-cookie").orEmpty(),
        transparentProxy = string("transparent-proxy").orEmpty(),
        onLogin = string("on-login").orEmpty(),
        onLogout = string("on-logout").orEmpty()
    )

    private companion object {
        // RouterOS print لا يدعم ترقيم صفحات من الخادم؛ .proplist يقلل حجم الرد لكنه لا يقلل عدد الصفوف.
        // نطلب الحقول التي تحتاجها الشاشة فقط، مع .id اللازم لإجراءات التعديل والحذف.
        val USER_PROPS = listOf(
            ".id", "name", "profile", "disabled", "comment", "uptime", "bytes-in", "bytes-out",
            "limit-uptime", "limit-bytes-total", "server", "password", "address", "mac-address",
            "email", "limit-bytes-in", "limit-bytes-out"
        )
        val PROFILE_PROPS = listOf(
            ".id", "name", "rate-limit", "shared-users", "session-timeout", "idle-timeout",
            "address-pool", "keepalive-timeout", "status-autorefresh", "mac-cookie-timeout",
            "add-mac-cookie", "transparent-proxy", "on-login", "on-logout"
        )
        val PROFILE_USER_PROPS = listOf(".id", "name", "profile", "disabled")
        val SESSION_PROPS = listOf(
            ".id", "user", "address", "mac-address", "uptime", "bytes-in", "bytes-out",
            "server", "login-by", "idle-time", "session-time-left", "rx-rate", "tx-rate"
        )
        const val USER_CHANGED = "user changed on router; refresh and retry"
        const val USER_PATH = "/ip/hotspot/user"
        const val PROFILE_PATH = "/ip/hotspot/user/profile"
        const val ACTIVE_PATH = "/ip/hotspot/active"
        const val SERVER_PATH = "/ip/hotspot"
    }
}

/**
 * جلسة Hotspot كجلسة نشطة موحّدة (قراءة فقط): المدة من uptime الراوتر، وبلا وقت بدء ولا باقة (غير متوفرين في `/ip/hotspot/active`).
 * اتجاه الحركة من منظور المستخدم: bytes-in = ما أرسله العميل (رفع)، bytes-out = ما استقبله (تحميل)؛ كما في تبويب Sessions.
 */
fun HotspotSession.toActiveSession() = ps.mgtik.hotspot.domain.model.ActiveSession(
    key = "hs:$id", kind = ps.mgtik.hotspot.domain.model.ActiveSessionKind.HOTSPOT, sourceId = id,
    username = user, address = address, macAddress = macAddress, profile = null,
    uptimeSeconds = ps.mgtik.hotspot.domain.usecase.LiveSessionRules.parseUptimeSeconds(uptime),
    startedEpochSeconds = null, uploadBytes = bytesIn, downloadBytes = bytesOut,
    server = server, loginBy = loginBy
)

/** صف `/ip/hotspot/active` → [HotspotSession]؛ مشترك بين [HotspotSource] وقراءة الجلسات الحية الواحدة في المستودع. */
internal fun JsonObject.toHotspotSession() = HotspotSession(
    id = string(".id").orEmpty(),
    user = string("user").orEmpty(),
    address = string("address").orEmpty(),
    macAddress = string("mac-address").orEmpty(),
    uptime = string("uptime").orEmpty(),
    bytesIn = long("bytes-in") ?: 0L,
    bytesOut = long("bytes-out") ?: 0L,
    server = string("server").orEmpty(),
    loginBy = string("login-by").orEmpty(),
    idleTime = string("idle-time").orEmpty(),
    sessionTimeLeft = string("session-time-left").orEmpty(),
    rxRate = string("rx-rate").orEmpty(),
    txRate = string("tx-rate").orEmpty()
)
