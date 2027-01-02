package ps.mgtik.hotspot.data.userman

import ps.mgtik.hotspot.core.network.RouterApi
import ps.mgtik.hotspot.core.network.RouterApiException
import ps.mgtik.hotspot.core.network.RouterCommandRejected
import ps.mgtik.hotspot.core.network.RouterConfig
import ps.mgtik.hotspot.core.network.RouterOpKind
import ps.mgtik.hotspot.core.network.RouterConnectionManager
import ps.mgtik.hotspot.core.network.WriteTrackingApi
import ps.mgtik.hotspot.core.network.string
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.core.result.map
import ps.mgtik.hotspot.domain.generation.CreateOutcome
import ps.mgtik.hotspot.domain.generation.RouterTags
import ps.mgtik.hotspot.domain.generation.SagaError
import ps.mgtik.hotspot.domain.model.RouterDisableState
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.model.UserManConfig
import ps.mgtik.hotspot.domain.model.UserManMode
import ps.mgtik.hotspot.domain.repository.ISettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.domain.usecase.UserEditRules
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * UserManSource - المصدر الوحيد للتعامل مع مستخدمي وباقات الراوتر. يحل محل RouterUserDataSource وRouterProfileDataSource
 * (لا حسابات ولا باقات على الراوتر خارجه). يختار اللهجة (v6 أو v7) من إصدار RouterOS ويخفيها عن بقية التطبيق.
 * `/ip/hotspot/active` (الجلسات) و`/ip/hotspot` (السيرفرات) ليسا مستخدمين ويبقيان خارج هذا الصنف.
 */
@Singleton
class UserManSource @Inject constructor(
    private val connectionManager: RouterConnectionManager,
    private val settingsRepository: ISettingsRepository,
    /** منسّق القراءات المشتركة (دمج الطلبات المتطابقة + TTL قصير + إبطال بعد الكتابة). افتراضي للاختبارات. */
    val reads: RouterReadCoordinator = RouterReadCoordinator(),
    /** ما أثبتته الفحوص على هذا الراوتر (عدّادات/استعلام زمني)؛ الافتراضي ذاكرة فارغة = لا إثبات = السلوك الآمن. */
    val capabilities: UmCapabilityStore = UmCapabilityStore()
) {
    private val dialects = ConcurrentHashMap<String, UserManDialect>()
    private val versions = ConcurrentHashMap<String, String>()
    @Volatile private var cachedConfig: UserManConfig? = null

    // المستخدم جزء من المفتاح: تغيير الحساب/الراوتر على نفس العنوان لا يعيد استعمال لهجة أو إصدار راوتر آخر
    private fun keyOf(config: RouterConfig) = "${config.host}:${config.port}:${config.username}"
    private fun readPrefix(config: RouterConfig) = keyOf(config) + "|"
    /** مفتاح كاش قراءة مشتركة لهذا الراوتر (يحمل هويته فلا تختلط نتائج راوترين). */
    fun readKey(config: RouterConfig, name: String) = readPrefix(config) + name

    /** ما ثبت من قدرات لهذا الراوتر (انتهت صلاحيته أو لم يُفحص ⇒ لا شيء مثبت). */
    fun capabilitiesOf(config: RouterConfig): UmCapabilities = capabilities.get(keyOf(config))

    /**
     * إعداد User Manager المحفوظ (جيل/عميل/RADIUS). يُقرأ من السحابة مرة ويُخزَّن؛ تعذّر القراءة (مهلة/عطل) يعيد الافتراضي
     * دون تخزينه فتُعاد المحاولة في الطلب التالي. [applyConfig] يستبدله فور الحفظ.
     */
    suspend fun currentConfig(): UserManConfig {
        cachedConfig?.let { return it }
        val loaded = try {
            withTimeoutOrNull(CONFIG_LOAD_TIMEOUT_MS) { settingsRepository.getUserManConfig().first() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
        return loaded?.also { cachedConfig = it } ?: UserManConfig()
    }

    /** يعتمد إعداداً جديداً فوراً ويُسقط اللهجات المخزَّنة لتُبنى من جديد بالإعداد الجديد. */
    fun applyConfig(config: UserManConfig) {
        cachedConfig = config
        dialects.clear()
    }

    /** يُسقط كل ما خُزِّن (إعداد ولهجات وإصدارات) فيُعاد الاكتشاف من الراوتر في الطلب التالي (مثلاً بعد ترقية RouterOS). */
    fun invalidate() {
        cachedConfig = null
        dialects.clear()
        versions.clear()
    }

    private suspend fun versionFor(config: RouterConfig, api: RouterApi, refresh: Boolean = false): String {
        if (!refresh) versions[keyOf(config)]?.let { return it }
        val v = api.print("/system/resource").firstOrNull()?.string("version").orEmpty()
        // لا افتراض v6: إصدار غير مقروء/غير مفهوم = خطأ صريح ولا يُخزَّن، فيُعاد الاكتشاف في الطلب التالي
        if (majorOf(v) == null) {
            versions.remove(keyOf(config))
            throw RouterApiException(ApiError(ERR_ROUTER_VERSION_UNKNOWN, "Cannot determine the RouterOS version from /system/resource (got '${v.take(40)}')", retryable = true))
        }
        versions[keyOf(config)] = v
        return v
    }

    /** يحدد اللهجة: من الإعداد إن فُرض جيل، وإلا من إصدار RouterOS (الرئيسي ≥ 7 ← v7، وإلا v6)؛ ويحفظها لكل راوتر. */
    suspend fun dialectFor(config: RouterConfig, api: RouterApi): UserManDialect {
        dialects[keyOf(config)]?.let { return it }
        val cfg = currentConfig()
        val d = when (cfg.mode) {
            UserManMode.V6 -> UserManV6Dialect(cfg.customer)
            UserManMode.V7 -> UserManV7Dialect()
            UserManMode.AUTO -> dialectForVersion(versionFor(config, api), cfg.customer)
                ?: throw RouterApiException(ApiError(ERR_ROUTER_VERSION_UNKNOWN, "Unrecognised RouterOS version", retryable = true))
        }
        dialects[keyOf(config)] = d
        return d
    }

    private suspend fun <T> run(
        config: RouterConfig,
        kind: RouterOpKind = RouterOpKind.STANDARD,
        block: suspend (RouterApi, UserManDialect) -> T
    ): AppResult<T> =
        connectionManager.execute(config, kind = kind) { rawApi ->
            // أي كتابة تُبطل القراءات التي تعتمد على ما تغيّر (وسوم اللهجة)، قبلها وبعدها: القراءة المتزامنة معها لا تُخزَّن كحديثة
            val prefix = readPrefix(config)
            val written = HashSet<String>()
            val api = WriteTrackingApi(rawApi) { path -> written += path; invalidateForWrite(config, prefix, path) }
            try { runWithDialect(config, api, block) } finally { written.forEach { invalidateForWrite(config, prefix, it) } }
        }

    /** لهجة غير محلولة بعد أو مسار مجهول = إبطال كل مفاتيح الراوتر (الأمان). */
    private fun invalidateForWrite(config: RouterConfig, prefix: String, path: String) {
        val tags = dialects[keyOf(config)]?.writeTags(path)
        if (tags == null) reads.invalidatePrefix(prefix) else reads.invalidateTags(prefix, tags)
    }

    private suspend fun <T> runWithDialect(
        config: RouterConfig,
        api: RouterApi,
        block: suspend (RouterApi, UserManDialect) -> T
    ): T {
            val d = dialectFor(config, api)
            return try {
                block(api, d)
            } catch (e: RouterCommandRejected) {
                // عدم تطابق مسار (القائمة غير موجودة): نعيد قراءة الإصدار من /system/resource فقط (لا تبديل عشوائي للهجة).
                // نُعيد التنفيذ مرة واحدة وفقط إذا تبيّن أن الجيل الفعلي مختلف عمّا خُزِّن؛ وإلا يُرمى الخطأ الأصلي.
                if (!looksLikePathMismatch(e.routerMessage) || currentConfig().mode != UserManMode.AUTO) throw e
                dialects.remove(keyOf(config)); versions.remove(keyOf(config))
                val fresh = dialectFor(config, api)
                if (fresh.generation == d.generation) throw e
                block(api, fresh)
            }
    }

    /** مسار RouterOS محلي صريح لا يستدعي إعدادات User Manager من Firestore. */
    private suspend fun <T> runLocal(
        config: RouterConfig,
        kind: RouterOpKind = RouterOpKind.STANDARD,
        block: suspend (RouterApi, UserManDialect) -> T
    ): AppResult<T> = connectionManager.execute(config, kind = kind) { rawApi ->
        val prefix = readPrefix(config)
        val written = HashSet<String>()
        val api = WriteTrackingApi(rawApi) { path -> written += path; invalidateForWrite(config, prefix, path) }
        try {
            // هذا المسار مخصص للتوليد/العمليات المحلية ولا يجوز أن يخمّن إعداد العميل عند غياب الإعداد المحمّل.
            // لا نقرأ Firestore هنا ولا ننفّذ باستخدام admin/AUTO افتراضياً؛ يجب أن يمر الإعداد الصريح عبر applyConfig أولاً.
            val cfg = cachedConfig ?: throw RouterApiException(
                ApiError(
                    code = "ERR_UM_CONFIG_NOT_LOADED",
                    message = "User Manager settings are not loaded. Load or apply the saved router configuration before running a local operation.",
                    retryable = true
                )
            )
            val dialect = dialects[keyOf(config)] ?: when (cfg.mode) {
                UserManMode.V6 -> UserManV6Dialect(cfg.customer)
                UserManMode.V7 -> UserManV7Dialect()
                UserManMode.AUTO -> dialectForVersion(versionFor(config, api), cfg.customer)
                    ?: throw RouterApiException(ApiError(ERR_ROUTER_VERSION_UNKNOWN, "Unrecognised RouterOS version", retryable = true))
            }.also { dialects[keyOf(config)] = it }
            block(api, dialect)
        } finally {
            written.forEach { invalidateForWrite(config, prefix, it) }
        }
    }

    suspend fun <T> withLocalDialect(
        config: RouterConfig,
        kind: RouterOpKind = RouterOpKind.STANDARD,
        block: suspend (RouterApi, UserManDialect) -> T
    ): AppResult<T> = runLocal(config, kind, block)

    /** للمستدعين الذين يدمجون عدة عمليات في اتصال واحد (مثل منفّذ الاشتراكات). */
    suspend fun <T> withDialect(
        config: RouterConfig,
        kind: RouterOpKind = RouterOpKind.STANDARD,
        block: suspend (RouterApi, UserManDialect) -> T
    ): AppResult<T> = run(config, kind, block)

    /** إعدادات الباقة التشغيلية للمقارنة مع Cloud: tx = تنزيل، rx = رفع. null = الباقة غير موجودة. */
    suspend fun getProfileSettings(config: RouterConfig, name: String): AppResult<ps.mgtik.hotspot.domain.usecase.RouterProfileSettings?> =
        run(config) { api, d ->
            val um = d.listProfiles(api).firstOrNull { it.name == name }
            d.listPackages(api).firstOrNull { it.name == name }?.let {
                ps.mgtik.hotspot.domain.usecase.RouterProfileSettings(
                    downloadKbps = it.txKbps, uploadKbps = it.rxKbps, sharedUsers = it.sharedUsers,
                    uptimeSeconds = it.uptimeSeconds, transferBytes = it.transferBytes,
                    limitsKnown = true, limitationLinked = !it.limitationOrphaned, sharedUnlimited = it.sharedUnlimited,
                    startMode = um?.startMode?.let { m -> if (m == UmStartMode.ON_ASSIGN) "assigned" else "first_auth" },
                    validitySeconds = um?.validitySeconds, validityUnlimited = um?.validityUnlimited == true,
                    validityKnown = um != null
                )
            }
        }

    suspend fun usage(config: RouterConfig, name: String): AppResult<UmUsage> = run(config) { api, d -> d.usage(api, name) }

    /** قراءة دفعية واحدة (قراءة فقط) لتصنيف حالات كل المستخدمين وتحديد نشاط اليوم (S16). */
    suspend fun usageOverview(config: RouterConfig, force: Boolean = false): AppResult<UmUsageOverview> =
        usageOverviewSnapshot(config, force).map { it.data }

    /** كالسابق مع عمر القراءة ومصدرها (كاش/راوتر) ليُحسب Fresh/Stale. TTL قصير: يدمج استعلامات متزامنة من شاشات متعددة. */
    suspend fun usageOverviewSnapshot(
        config: RouterConfig,
        force: Boolean = false,
        priority: ReadPriority = ReadPriority.VISIBLE
    ): AppResult<Snapshot<UmUsageOverview>> {
        // قراءتان مستقلتان (كاش وTTL ووسوم لكلٍّ منهما) تُركَّبان هنا لا داخل المنسّق: التركيب داخل رحلة جلب يحجز ممرين.
        // الجزء الخفيف يُجدَّد وحده بعد تغيّر باقة أو مستخدم دون إعادة تنزيل الجلسات حين لا تتأثر.
        val users = usersOverviewSnapshot(config, force, priority)
        if (users is AppResult.Error) return AppResult.Error(users.error)
        val sessions = sessionsOverviewSnapshot(config, force, priority)
        if (sessions is AppResult.Error) return AppResult.Error(sessions.error)
        val u = (users as AppResult.Success).data
        val s = (sessions as AppResult.Success).data
        // readAtMillis = وقت قراءة ساعة الراوتر (مرجع حساب «اليوم» في المستدعي)؛ الجلسات أحدث منها أو أقدم بحدود TTL الجلسات
        return AppResult.Success(Snapshot(u.data.withSessions(s.data), u.readAtMillis, u.fromCache && s.fromCache, u.version))
    }

    /** الجزء الخفيف: مستخدمون + باقات + فترات + ساعة الراوتر (بلا جلسات). يكفي لـ [UmUserStatus.usersOnly]. */
    suspend fun usersOverviewSnapshot(
        config: RouterConfig,
        force: Boolean = false,
        priority: ReadPriority = ReadPriority.VISIBLE
    ): AppResult<Snapshot<UmUsersOverview>> =
        reads.read(readKey(config, ReadPolicy.OVERVIEW_USERS), ReadPolicy.ttlMs(ReadPolicy.OVERVIEW_USERS), force, priority,
            tags = ReadTags.OVERVIEW_USERS, sizeOf = { it.users.size }) {
            run(config, RouterOpKind.BULK) { api, d -> d.usersOverview(api) }
        }

    /** الجزء الثقيل: سجل الجلسات بحقول التصنيف فقط. لا يُقرأ إلا لما يحتاج الجلسات ([UsageStat.needsSessionHistory]). */
    suspend fun sessionsOverviewSnapshot(
        config: RouterConfig,
        force: Boolean = false,
        priority: ReadPriority = ReadPriority.VISIBLE
    ): AppResult<Snapshot<List<UmSession>>> =
        reads.read(readKey(config, ReadPolicy.OVERVIEW_SESSIONS), ReadPolicy.ttlMs(ReadPolicy.OVERVIEW_SESSIONS), force, priority,
            tags = ReadTags.OVERVIEW_SESSIONS, sizeOf = { it.size }) {
            run(config, RouterOpKind.BULK) { api, d -> d.sessionsOverview(api) }
        }

    // ───── قراءات القوائم المشتركة (للعرض والتحقق السابق للكتابة؛ لا للتحقق بعد الكتابة) ─────

    /** الباقات عبر المنسّق (دمج + TTL + إبطال بوسم PROFILES). التحقق بعد الكتابة يستعمل [listPackages] المباشرة. */
    suspend fun listPackagesShared(config: RouterConfig, force: Boolean = false, priority: ReadPriority = ReadPriority.VISIBLE): AppResult<List<UmPackage>> =
        reads.read(readKey(config, ReadPolicy.PACKAGES), ReadPolicy.ttlMs(ReadPolicy.PACKAGES), force, priority,
            tags = setOf(ReadTag.PROFILES), sizeOf = { it.size }) { listPackages(config) }.map { it.data }

    /**
     * الحالة العامة لكل المستخدمين من كل إسنادات الباقات (قراءة واحدة عبر المنسّق، تُبطلها كتابة المستخدمين/الباقات).
     * null (داخل النجاح) = لا مصدر إسنادات موثوق على هذا الراوتر: الفلاتر المبنية عليها لا تُعرض ولا تُخمَّن.
     */
    suspend fun assignmentAggregatesShared(config: RouterConfig, force: Boolean = false): AppResult<ps.mgtik.hotspot.domain.umengine.AssignmentAggregates?> =
        reads.read(readKey(config, ReadPolicy.ASSIGNMENTS), ReadPolicy.ttlMs(ReadPolicy.ASSIGNMENTS), force, tags = setOf(ReadTag.USERS, ReadTag.PROFILES)) {
            run(config, RouterOpKind.BULK) { api, d ->
                AggregatesBox(d.allAssignmentRows(api)?.let { ps.mgtik.hotspot.domain.umengine.AssignmentAggregates.from(it, System.currentTimeMillis()) })
            }
        }.map { it.data.value }

    /** الحدود عبر المنسّق. */
    suspend fun listLimitationsShared(config: RouterConfig, force: Boolean = false, priority: ReadPriority = ReadPriority.VISIBLE): AppResult<List<UmLimitation>> =
        reads.read(readKey(config, ReadPolicy.LIMITATIONS), ReadPolicy.ttlMs(ReadPolicy.LIMITATIONS), force, priority,
            tags = setOf(ReadTag.PROFILES), sizeOf = { it.size }) { listLimitations(config) }.map { it.data }

    /**
     * المستخدمون على الراوتر بصفحات من **لقطة محلية** ([RouterReadCoordinator.readPage]): الراوتر لا يوفّر ترقيماً،
     * فتُقرأ القائمة كاملة مرة واحدة والصفحات التالية تُقدَّم من الذاكرة بلا طلبات. [token] = null للصفحة الأولى.
     * [ReadErrors.PAGE_CURSOR_EXPIRED] = أعد القراءة من الصفحة الأولى.
     */
    suspend fun listUsersPage(
        config: RouterConfig,
        pageSize: Int = ps.mgtik.hotspot.core.network.PageWindow.DEFAULT_PAGE_SIZE,
        token: PageToken? = null,
        force: Boolean = false,
        priority: ReadPriority = ReadPriority.VISIBLE
    ): AppResult<ReadPage<UmUser>> =
        reads.readPage(readKey(config, ReadPolicy.USERS_LIST), ReadPolicy.ttlMs(ReadPolicy.USERS_LIST), pageSize, token, force, priority,
            tags = setOf(ReadTag.USERS, ReadTag.PROFILES)) { listUsers(config) }

    /** كل جلسات مستخدم واحد (حية ومنتهية) بلا تكرار والأحدث أولاً، مع ساعة الراوتر وقت قراءتها. المستدعون يقتطعون حدّهم؛ ولقطة المستخدم تحسب منها الاستهلاك الكلي. */
    data class UserSessionsRead(val sessions: List<UmSession>, val routerClockSeconds: Long?)
    private data class UserSessionsBox(val value: UserSessionsRead)
    private data class AggregatesBox(val value: ps.mgtik.hotspot.domain.umengine.AssignmentAggregates?)

    /**
     * قراءة واحدة مشتركة لجلسات مستخدم: تحليل النشاط وإحصائيات الحساب وسجل الجلسات تفتح المستخدم نفسه في اللحظة نفسها،
     * فتتشارك استعلاماً واحداً للراوتر ([RouterReadCoordinator]) بدل ثلاثة متطابقة. أي كتابة على الجلسات/المستخدمين تُبطلها.
     * كل مستدعٍ يقتطع منها ما يحتاجه (الحد/التصفية/الترتيب) على الجهاز. [force] = تجاوز النتيجة الحديثة (زر التحديث).
     */
    suspend fun userSessionsShared(config: RouterConfig, username: String, force: Boolean = false): AppResult<UserSessionsRead> =
        reads.read(readKey(config, ReadPolicy.USER_SESSIONS + "|" + username.trim()), USER_SESSIONS_TTL_MS, force, tags = ReadTags.USER_SESSIONS) {
            run(config, RouterOpKind.BULK) { api, d ->
                UserSessionsBox(UserSessionsRead(d.sessionHistory(api, username, Int.MAX_VALUE), d.readRouterClock(api)))
            }
        }.map { it.data.value }

    private data class UserRowStatsBox(val value: UmUserRowStats?)

    /** عدّادات المستخدم التراكمية من صفه (طلب مرشَّح واحد مشترك). null داخل النجاح = غير مدعوم/غير موجود. */
    suspend fun userRowStatsShared(config: RouterConfig, username: String, force: Boolean = false): AppResult<UmUserRowStats?> =
        reads.read(readKey(config, ReadPolicy.USER_STATS + "|" + username.trim().lowercase()), ReadPolicy.ttlMs(ReadPolicy.USER_STATS), force, tags = ReadTags.USER_SESSIONS) {
            run(config, RouterOpKind.BULK) { api, d -> UserRowStatsBox(d.userRowStats(api, username)) }
        }.map { it.data.value }

    /**
     * جلسات مستخدم واحد التي بدأت خلال آخر [windowDays] يوماً، مرشَّحة **على الراوتر** (مقارنة حقل البدء). تُستعمل فقط حين
     * [UmCapabilities.timeFilterTrusted] (أثبت الفحص الصيغة على هذا الراوتر)؛ المفتاح يشمل المستخدم والنافذة فلا يخلط نتيجتي نافذتين.
     * ساعة الراوتر غير مقروءة ⇒ قراءة المستخدم الكاملة بدل نافذة مجهولة (لا نتيجة ناقصة بصمت).
     */
    suspend fun userSessionsWindowShared(
        config: RouterConfig, username: String, startKey: String, windowDays: Int, force: Boolean = false
    ): AppResult<UserSessionsRead> =
        reads.read(
            readKey(config, ReadPolicy.USER_SESSIONS_WINDOW + "|" + username.trim().lowercase() + "|" + windowDays),
            ReadPolicy.ttlMs(ReadPolicy.USER_SESSIONS_WINDOW), force, tags = ReadTags.USER_SESSIONS
        ) {
            run(config, RouterOpKind.BULK) { api, d ->
                val clock = d.readRouterClock(api)
                val rows = if (clock == null) d.sessionHistory(api, username, Int.MAX_VALUE)
                else d.sessionsSince(api, username, startKey, clock - windowDays * 86_400L)
                UserSessionsBox(UserSessionsRead(rows, clock))
            }
        }.map { it.data.value }

    /** سجل مستخدم واحد عبر المنسّق (دمج الطلبات الجارية + TTL + إبطال بالوسوم + تنظيف) بدل كاش خاص بالمستودع. */
    suspend fun readUserLogShared(config: RouterConfig, username: String, force: Boolean = false): AppResult<Snapshot<ps.mgtik.hotspot.domain.model.UmLogRaw>> =
        reads.read(
            readKey(config, ReadPolicy.USER_LOG + "|" + username.trim().lowercase()),
            ReadPolicy.ttlMs(ReadPolicy.USER_LOG), force, tags = ReadTags.USER_SESSIONS
        ) { readUserLog(config, username) }

    /**
     * بحث في سجل UM عبر المنسّق (دمج الطلبات الجارية + TTL + إبطال بالوسوم). المفتاح يحمل قيمتي المساواة حرفياً
     * (طولاً وقيمة) فلا تختلط نتيجتا بحثين. لا تُستدعى إلا من ضغط «بحث».
     */
    suspend fun searchLogShared(config: RouterConfig, username: String?, rawType: String?, force: Boolean = false): AppResult<Snapshot<ps.mgtik.hotspot.domain.model.UmLogRaw>> {
        val u = username?.trim().orEmpty(); val t = rawType?.trim().orEmpty()
        return reads.read(
            readKey(config, ReadPolicy.LOG_SEARCH + "|" + u.length + ":" + u + "|" + t.length + ":" + t),
            ReadPolicy.ttlMs(ReadPolicy.LOG_SEARCH), force, tags = ReadTags.USER_SESSIONS
        ) { run(config, RouterOpKind.BULK) { api, d -> d.searchLog(api, u.ifEmpty { null }, t.ifEmpty { null }) } }
    }

    /**
     * إجمالي سجلات UM Log لمؤشر Overview. تُقرأ الصفوف على الراوتر ويُحفظ **العدد فقط** في كاش المنسّق (الصفوف الخام تُهمل فوراً)،
     * بأولوية خلفية ونافذة صلاحية طويلة ([ReadPolicy.LOG_COUNT]) كي لا تزاحم قراءات الشاشات المرئية؛ والكتابات تُبطلها بالوسوم كغيرها.
     */
    suspend fun logCountShared(
        config: RouterConfig,
        force: Boolean = false,
        priority: ReadPriority = ReadPriority.BACKGROUND
    ): AppResult<Snapshot<Int>> =
        reads.read(
            readKey(config, ReadPolicy.LOG_COUNT), ReadPolicy.ttlMs(ReadPolicy.LOG_COUNT), force, priority,
            tags = ReadTags.USER_SESSIONS
        ) { run(config, RouterOpKind.BULK) { api, d -> d.readLog(api).rows.size } }

    /** كلمة مرور حساب واحد من صفه (طلب مرشَّح واحد) دون لقطة الاستهلاك ولا الجلسات. null = لا كلمة/غير موجود. */
    suspend fun getUserPassword(config: RouterConfig, name: String): AppResult<String?> =
        run(config, RouterOpKind.STANDARD) { api, d -> d.findUser(api, name)?.password?.takeIf { it.isNotBlank() } }

    /**
     * فحص قدرات الاستعلام على مستخدم واحد (قراءة فقط) وحفظ الحكم لهذا الراوتر. مباشر لا عبر الكاش (يجب أن يقيس الراوتر فعلاً).
     * المستخدم المناسب: له 3 جلسات منتهية على الأقل بأوقات بدء مختلفة، وإلا يعود الحكم «غير قاطع» ولا يُفعَّل شيء.
     */
    suspend fun probeCapabilities(config: RouterConfig, username: String): AppResult<UmProbeReport> =
        run(config, RouterOpKind.BULK) { api, d -> d.probeSessions(api, username.trim()) }
            .map { raw ->
                val report = UmProbeJudge.report(username.trim(), raw)
                capabilities.put(keyOf(config), report.toCapabilities(System.currentTimeMillis()))
                report
            }

    /** تدقيق مصادر بيانات User Manager لمستخدم واحد على الراوتر الحقيقي (قراءة فقط): تقرير نصي للنسخ والمراجعة. مباشر لا عبر الكاش. */
    suspend fun schemaAudit(config: RouterConfig, username: String): AppResult<String> =
        run(config, RouterOpKind.BULK) { api, d -> UmSchemaAudit.run(api, d, username.trim()) }

    /** تدقيق قدرات التسجيل (قراءة فقط): تقرير نصي للنسخ. مباشر لا عبر الكاش؛ قراءة /log كاملة بأولوية BULK لمرة واحدة بطلب المستخدم. */
    suspend fun loggingAudit(config: RouterConfig): AppResult<String> =
        run(config, RouterOpKind.BULK) { api, d -> LoggingAudit.run(api, d) }

    /** جلسات مستخدم واحد لشاشة تحليل النشاط (قراءة فقط)؛ من القراءة المشتركة [userSessionsShared]. */
    suspend fun userSessions(config: RouterConfig, username: String, force: Boolean = false): AppResult<List<ps.mgtik.hotspot.domain.model.UserSessionRaw>> =
        userSessionsShared(config, username, force).map { read ->
            read.sessions.take(USER_SESSIONS_LIMIT).map { s ->
                ps.mgtik.hotspot.domain.model.UserSessionRaw(
                    acctSessionId = s.acctSessionId,
                    startedRaw = s.startedRaw,
                    endedRaw = s.endedRaw,
                    lastAccountingRaw = s.lastAccountingRaw,
                    uptimeSeconds = s.uptimeSeconds,
                    uploadBytes = s.uploadBytes,
                    downloadBytes = s.downloadBytes,
                    live = s.isLive
                )
            }
        }

    /** سجل User Manager لمستخدم واحد (قراءة فقط) لتحليل نشاطه: مرشَّح على الراوتر حيث تسمح اللهجة. */
    suspend fun readUserLog(config: RouterConfig, username: String): AppResult<ps.mgtik.hotspot.domain.model.UmLogRaw> =
        run(config, RouterOpKind.BULK) { api, d -> d.readUserLog(api, username) }

    /** صفوف UM Log الخام (قراءة فقط) لوحدة Logs. */
    suspend fun readLog(config: RouterConfig): AppResult<ps.mgtik.hotspot.domain.model.UmLogRaw> =
        run(config, RouterOpKind.BULK) { api, d -> d.readLog(api) }

    /**
     * تحقق دفعي بعد الإنشاء: قراءة User Manager مرة واحدة (لا قراءة لكل مستخدم) ومطابقة كل اسم من [names] مع الباقة [packageName].
     * يعيد (اسم ← سبب الفشل) لمن لم يتحقق فقط: غير موجود، أو بلا الباقة المطلوبة، أو معطَّل.
     */
    suspend fun verifyCreatedUsers(config: RouterConfig, names: Collection<String>, packageName: String): AppResult<Map<String, String>> =
        run(config, RouterOpKind.BULK) { api, d ->
            val byName = d.listUsers(api).associateBy { it.name.lowercase() }
            val v6 = d.generation == UmGeneration.V6
            val blank = if (v6) names.filter { n -> byName[n.lowercase()]?.packageName == null && byName[n.lowercase()] != null } else emptyList()
            // v6 تقرأ الباقة من actual-profile (الجارية الآن فقط). الفراغ مشروع لباقة تبدأ عند أول دخول، وعندها المرجع صفوف الإسناد؛
            // أما باقة تبدأ عند الإسناد فالفراغ فيها = لم تُسند. مصدر الإسناد غير مكتشف/مبتور = غير قابل للتحقق (لا نحذف حساباً سليماً).
            val onAssign = blank.isNotEmpty() && d.listProfiles(api).firstOrNull { it.name == packageName }?.startMode == UmStartMode.ON_ASSIGN
            val bulk = if (blank.isNotEmpty() && !onAssign) d.allAssignmentRows(api) else null
            fun blankReason(n: String): String? {
                if (onAssign) return "profile=none"
                val b = bulk ?: return null
                val assigned = b.byUser[n.lowercase()].orEmpty().any { it.profile == packageName }
                return if (assigned || !b.complete) null else "profile=none"
            }
            buildMap {
                for (n in names) {
                    val u = byName[n.lowercase()]
                    when {
                        u == null -> put(n, "missing")
                        u.packageName == null && v6 -> {
                            val reason = blankReason(n)
                            if (reason != null) put(n, reason) else if (u.disabled) put(n, "disabled")
                        }
                        u.packageName != packageName -> put(n, "profile=${u.packageName ?: "none"}")
                        u.disabled -> put(n, "disabled")
                    }
                }
            }
        }

    /**
     * أسماء من [expected] (اسم ← كلمة المرور المحفوظة) يحمل حسابها على الراوتر تعليقاً غير [comment] أو كلمة مرور مختلفة:
     * أي حساب لا نملكه (اسم مأخوذ لمستخدم آخر) أو كرت كلمة مروره لن تعمل. كلمة مرور غير مقروءة (null/فارغة) = غير قابلة
     * للتحقق فلا تُعدّ فشلاً. الاسم غير الموجود لا يُعدّ هنا (يلتقطه [verifyCreatedUsers]). قراءة دفعية واحدة، ولا تعديل.
     */
    suspend fun credentialMismatches(config: RouterConfig, expected: Map<String, String>, comment: String): AppResult<Set<String>> =
        run(config, RouterOpKind.BULK) { api, d ->
            val byName = d.listUsers(api).associateBy { it.name.lowercase() }
            expected.filter { (name, password) ->
                val u = byName[name.lowercase()] ?: return@filter false
                u.comment.orEmpty().trim() != comment.trim() ||
                    (!u.password.isNullOrBlank() && u.password != password)
            }.keys.toSet()
        }

    // ---------------- الجاهزية ----------------

    suspend fun generation(config: RouterConfig): AppResult<UmGeneration> = run(config) { _, d -> d.generation }

    // ---------------- الباقات ----------------

    suspend fun listPackages(config: RouterConfig): AppResult<List<UmPackage>> = run(config, RouterOpKind.BULK) { api, d -> d.listPackages(api) }

    suspend fun upsertPackage(config: RouterConfig, spec: UmPackageSpec, log: UmOpLog = UmOpLog()): AppResult<Unit> =
        run(config) { api, d -> d.upsertPackage(api, spec, log) }

    /** يدفع سعر التجزئة لحقل price على Profile قائم ويعيد ما قرأه بعد الكتابة (null = الباقة غير موجودة، لم يُكتب شيء). */
    suspend fun setProfilePrice(config: RouterConfig, name: String, priceMinor: Long): AppResult<UmProfile?> =
        run(config) { api, d -> d.setProfilePrice(api, name, priceMinor) }

    /** قراءة بعد الكتابة: ما على الراوتر الآن مقابل [spec] (لا نعتمد Room/Firestore دليلاً على النجاح). */
    suspend fun verifyPackage(config: RouterConfig, spec: UmPackageSpec): AppResult<UmVerification> =
        run(config) { api, d -> d.verifyPackage(api, spec) }

    // ---------------- Profiles وLimitations كمكونات مستقلة ----------------

    suspend fun readGraph(config: RouterConfig): AppResult<UmGraph> = run(config, RouterOpKind.BULK) { api, d -> d.readGraph(api) }
    suspend fun listProfiles(config: RouterConfig): AppResult<List<UmProfile>> = run(config, RouterOpKind.BULK) { api, d -> d.listProfiles(api) }
    suspend fun listLimitations(config: RouterConfig): AppResult<List<UmLimitation>> = run(config, RouterOpKind.BULK) { api, d -> d.listLimitations(api) }
    suspend fun createLimitation(config: RouterConfig, spec: UmLimitationSpec): AppResult<Unit> = run(config) { api, d -> d.createLimitation(api, spec) }
    suspend fun updateLimitation(config: RouterConfig, spec: UmLimitationSpec): AppResult<Boolean> = run(config) { api, d -> d.updateLimitation(api, spec) }
    suspend fun renameLimitation(config: RouterConfig, old: String, new: String): AppResult<Boolean> = run(config) { api, d -> d.renameLimitation(api, old, new) }
    suspend fun removeLimitation(config: RouterConfig, name: String): AppResult<Boolean> = run(config) { api, d -> d.removeLimitation(api, name) }
    suspend fun createProfile(config: RouterConfig, spec: UmProfileSpec): AppResult<Unit> = run(config) { api, d -> d.createProfile(api, spec) }
    suspend fun updateProfile(config: RouterConfig, spec: UmProfileSpec): AppResult<Boolean> = run(config) { api, d -> d.updateProfile(api, spec) }
    suspend fun renameProfile(config: RouterConfig, old: String, new: String, syncNameForUsers: Boolean = false): AppResult<Boolean> =
        run(config) { api, d -> d.renameProfile(api, old, new, syncNameForUsers) }
    suspend fun removeProfile(config: RouterConfig, name: String): AppResult<Boolean> = run(config) { api, d -> d.removeProfile(api, name) }
    suspend fun setProfileLimitations(config: RouterConfig, profile: String, names: List<String>): AppResult<UmLinkChange> =
        run(config) { api, d -> d.setProfileLimitations(api, profile, names) }
    suspend fun linkLimitation(config: RouterConfig, profile: String, limitation: String): AppResult<Boolean> = run(config) { api, d -> d.linkLimitation(api, profile, limitation) }
    suspend fun unlinkLimitation(config: RouterConfig, profile: String, limitation: String): AppResult<Boolean> = run(config) { api, d -> d.unlinkLimitation(api, profile, limitation) }
    suspend fun restoreSnapshot(config: RouterConfig, snapshot: UmSnapshot): AppResult<List<String>> = run(config, RouterOpKind.BULK) { api, d -> d.restoreSnapshot(api, snapshot) }

    suspend fun deletePackage(config: RouterConfig, name: String): AppResult<Unit> =
        run(config) { api, d -> d.deletePackage(api, name); Unit }

    suspend fun renamePackage(config: RouterConfig, oldName: String, newName: String): AppResult<Boolean> =
        run(config) { api, d -> d.renamePackage(api, oldName, newName) }

    // ---------------- المستخدمون ----------------

    suspend fun usersOnPackage(config: RouterConfig, packageName: String): AppResult<List<String>> =
        run(config, RouterOpKind.BULK) { api, d -> d.usersOnPackage(api, packageName) }

    suspend fun listUsers(config: RouterConfig): AppResult<List<UmUser>> = run(config, RouterOpKind.BULK) { api, d -> d.listUsers(api) }

    suspend fun findUser(config: RouterConfig, name: String): AppResult<UmUser?> = run(config) { api, d -> d.findUser(api, name) }

    /**
     * تعديل كلمة المرور والتعليق فقط. لا يغيّر الباقة أو حالة الاشتراك؛ تغيير الباقة يمر بمسار تجديد/إسناد مستقل.
     * يُعاد فحص وجود المستخدم والتعليق بعد الكتابة؛ لا نطلب من الراوتر إعادة كلمة المرور لأنه قد لا يعرض الأسرار.
     */
    suspend fun updateUserDetails(
        config: RouterConfig, name: String, password: String?, comment: String?
    ): AppResult<Boolean> = run(config) { api, d ->
        val before = d.findUser(api, name) ?: return@run false
        val normalizedPassword = password?.takeIf { it.isNotBlank() }
        val normalizedComment = comment?.trim()
        if (normalizedPassword == null && normalizedComment == null) return@run true
        if (!d.updateUserDetails(api, name, normalizedPassword, normalizedComment)) return@run false
        val after = d.findUser(api, name) ?: return@run false
        normalizedComment == null || after.comment.orEmpty() == normalizedComment
    }

    suspend fun exists(config: RouterConfig, name: String): AppResult<Boolean> =
        run(config) { api, d -> d.findUser(api, name) != null }

    suspend fun createUser(
        config: RouterConfig, name: String, password: String, comment: String, packageName: String?, disabled: Boolean
    ): AppResult<Unit> {
        val result = run(config) { api, d ->
            d.createUser(api, name, password, comment, packageName, disabled)
            Unit
        }
        // انقطاع الرد بعد إرسال أمر الإنشاء لا يعني أن الراوتر لم ينشئ الحساب.
        // نتحقق من الحساب قبل إرجاع فشل قد يدفع المستخدم لإعادة الإنشاء يدوياً.
        if (result is AppResult.Error && UserOperationVerifier.isAmbiguousSendError(result.error.code)) {
            val check = run(config) { api, d -> d.findUser(api, name) }
            if (check is AppResult.Success &&
                UserOperationVerifier.isSameUser(check.data, comment, password, packageName, disabled, requirePassword = false)
            ) return AppResult.Success(Unit)
        }
        return result
    }

    /**
     * إنشاء مصنّف النتيجة لمسار التوليد: Created، أو AlreadyExists (اسم مأخوذ)، أو Rejected (رفض الراوتر)،
     * أو Transient/Fatal للأخطاء العابرة والنهائية. نفس عقد المصدر القديم حتى لا يتغير منطق الـ Saga.
     */
    suspend fun createUserClassified(
        config: RouterConfig, name: String, password: String, comment: String, packageName: String?, disabled: Boolean
    ): CreateOutcome {
        val result = run(config) { api, d ->
            try {
                d.createUser(api, name, password, comment, packageName, disabled)
                CreateOutcome.Created
            } catch (e: RouterCommandRejected) {
                if (e.routerMessage.contains("already have", ignoreCase = true) ||
                    e.routerMessage.contains("already exists", ignoreCase = true)
                ) {
                    // إنشاء جزئي سابق (الحساب أُضيف وفشل إسناد الباقة): نكمل الإسناد بدل إعلانه «موجود» دون باقة.
                    // لا نلمس إلا حساباً بلا باقة وبتعليقنا نفسه، كي لا نُسند باقة لحساب غريب يحمل الاسم نفسه.
                    var existing = d.findUser(api, name)
                    if (packageName != null && existing != null && existing.packageName.isNullOrBlank() &&
                        existing.comment.orEmpty().trim() == comment.trim()
                    ) {
                        d.activatePackage(api, name, packageName)
                        existing = d.findUser(api, name)
                    }
                    // «تحقق قبل إعادة التنفيذ»: الحساب الموجود هو حسابنا نفسه (اسم+تعليق+كلمة مرور+باقة+حالة) فمحاولة سابقة
                    // انقطع ردّها نجحت؛ نعتمد النتيجة دون تكرار ولا نعلنه تصادم اسم
                    if (UserOperationVerifier.isSameUser(existing, comment, password, packageName, disabled, requirePassword = true)) {
                        CreateOutcome.Created
                    } else CreateOutcome.AlreadyExists
                }
                else CreateOutcome.Rejected(e.routerMessage.take(160).ifBlank { "Rejected by router" })
            }
        }
        // انقطع الاتصال أثناء الطلب: ربما نفّذه الراوتر وضاع الرد. نفحص حالة الراوتر أولاً ولا نعيد الإنشاء مباشرة
        if (result is AppResult.Error && UserOperationVerifier.isAmbiguousSendError(result.error.code)) {
            val check = run(config) { api, d -> d.findUser(api, name) }
            if (check is AppResult.Success &&
                UserOperationVerifier.isSameUser(check.data, comment, password, packageName, disabled, requirePassword = false)
            ) return CreateOutcome.Created
        }
        return when (result) {
            is AppResult.Success -> result.data
            is AppResult.Error -> if (result.error.retryable ||
                result.error.code == ApiError.CODE_NETWORK_UNAVAILABLE || result.error.code == ApiError.CODE_TIMEOUT
            ) CreateOutcome.Transient(SagaError(result.error.code, result.error.message, true))
            else CreateOutcome.Fatal(SagaError(result.error.code, result.error.message, false))
            else -> CreateOutcome.Transient(SagaError("ERR_UNEXPECTED", "Unexpected loading state", true))
        }
    }

    /** أسماء المستخدمين مع تعليقاتهم (لأوسمة الدفعات MGTIK-...). */
    suspend fun getUsernamesWithComments(config: RouterConfig): AppResult<List<Pair<String, String>>> =
        run(config, RouterOpKind.BULK) { api, d -> d.listUserNames(api) }

    suspend fun deleteByComment(config: RouterConfig, tag: String): AppResult<Int> = run(config, RouterOpKind.BULK) { api, d ->
        val names = d.listUserNames(api).filter { RouterTags.matches(it.second, tag) }.map { it.first }
        names.forEach { d.deleteUser(api, it) }
        names.size
    }

    suspend fun deleteByUsernames(config: RouterConfig, usernames: Collection<String>): AppResult<Int> = run(config, RouterOpKind.BULK) { api, d ->
        val wanted = usernames.map { it.lowercase() }.toHashSet()
        val names = d.listUserNames(api).map { it.first }.filter { it.lowercase() in wanted }
        names.forEach { d.deleteUser(api, it) }
        names.size
    }

    /**
     * حذف مع تحقق بقراءة ثانية. إذا انقطع الرد بعد إرسال الحذف، نتحقق من غياب الحساب قبل
     * إرجاع الخطأ حتى لا ندفع الواجهة إلى إعادة عملية ربما نجحت بالفعل.
     */
    suspend fun deleteAndVerify(config: RouterConfig, name: String): AppResult<Boolean> {
        val result = run(config) { api, d ->
            if (d.findUser(api, name) == null) return@run false
            d.deleteUser(api, name)
            if (d.findUser(api, name) != null) {
                throw RouterApiException(ApiError(UserEditRules.ERR_ROUTER_DELETE_UNVERIFIED, "User $name still exists on the router after delete", retryable = true))
            }
            true
        }
        if (result is AppResult.Error && UserOperationVerifier.isAmbiguousSendError(result.error.code)) {
            val check = run(config) { api, d -> d.findUser(api, name) }
            if (check is AppResult.Success && check.data == null) return AppResult.Success(true)
        }
        return result
    }

    /** يفرض حالة التعطيل (disabled) ويتحقق منها. false = المستخدم غير موجود. */
    suspend fun enforceDisabledState(config: RouterConfig, name: String, disabled: Boolean): AppResult<Boolean> = run(config) { api, d ->
        val existing = d.findUser(api, name) ?: return@run false
        if (existing.disabled != disabled) d.setDisabled(api, name, disabled)
        if (d.findUser(api, name)?.disabled != disabled) {
            throw RouterApiException(ApiError(UserEditRules.ERR_STATE_UNVERIFIED, "User $name did not reach disabled=$disabled on the router", retryable = true))
        }
        true
    }

    /** الأرشفة: تعطيل مع تحقق. ABSENT إن لم يكن المستخدم موجوداً. */
    suspend fun disableAndVerify(config: RouterConfig, name: String): AppResult<RouterDisableState> = run(config) { api, d ->
        val existing = d.findUser(api, name) ?: return@run RouterDisableState.ABSENT
        if (!existing.disabled) d.setDisabled(api, name, true)
        val after = d.findUser(api, name) ?: return@run RouterDisableState.ABSENT
        if (!after.disabled) {
            throw RouterApiException(ApiError(UserEditRules.ERR_ARCHIVE_ROUTER_UNVERIFIED, "User $name is still enabled on the router after disable", retryable = true))
        }
        RouterDisableState.DISABLED
    }

    /**
     * التجديد/تغيير الباقة: إسناد باقة (فترة) جديدة فوق ما سبق (لا حذف لإسنادات المستخدم السابقة).
     * [renew] = تجديد صريح: يُضاف إسناد حتى لو كانت الباقة جارية نفسها (تجديد مبكر).
     * انقطاع الرد بعد وصول الأمر: إن صار المستخدم يحمل الباقة ولم يكن يحملها قبلاً فالتفعيل نجح (لا إعادة تنفيذ).
     * وفي التجديد على v6 لا وسيلة لقراءة الإسنادات (actual-profile = الجاري فقط) فيُعاد خطأ غير قابل للإعادة التلقائية
     * ([ERR_RENEW_UNVERIFIED]) بدل إعادة قد تُكرّر الإسناد؛ v7 آمن لأن تخطّي الإسناد المنتظر يمنع التكرار فتبقى الإعادة تلقائية.
     */
    suspend fun activatePackage(config: RouterConfig, name: String, packageName: String, renew: Boolean = false): AppResult<Unit> {
        // null = لم نصل لقراءة الحالة (العملية لم تُرسل بعد)؛ false = لم يكن يحمل الباقة قبل المحاولة
        var hadPackageBefore: Boolean? = null
        var generation: UmGeneration? = null
        val result = run(config) { api, d ->
            val existing = d.findUser(api, name) ?: throw RouterCommandRejected("no such user on the router: $name")
            hadPackageBefore = existing.packageName == packageName
            generation = d.generation
            d.activatePackage(api, name, packageName, renew)
        }
        if (result is AppResult.Error && UserOperationVerifier.isAmbiguousSendError(result.error.code) && hadPackageBefore == false) {
            val check = run(config) { api, d -> d.findUser(api, name) }
            if (check is AppResult.Success && check.data?.packageName == packageName) return AppResult.Success(Unit)
        }
        if (renew && result is AppResult.Error && UserOperationVerifier.isAmbiguousSendError(result.error.code) && generation == UmGeneration.V6) {
            return AppResult.Error(ApiError(ERR_RENEW_UNVERIFIED, "Connection lost after sending the renewal to $name; verify on the router before retrying", retryable = false))
        }
        return result
    }

    /** لقطة المستخدم: الباقة وحدودها من الباقة المُسندة، والاستهلاك مجمّع من جلسات UserMan. */
    suspend fun getUserSnapshot(config: RouterConfig, name: String): AppResult<RouterUserSnapshot?> = getUserSnapshot(config, name, null)

    /**
     * [knownPackages]: قائمة باقات جاهزة (من القراءة المشتركة) فلا تُقرأ جداول الباقات الثلاثة من الراوتر مع كل مستخدم.
     * العملية BULK: تتضمن عدة قراءات متتالية (مستخدم + استهلاك فترة + إجمالي + نهاية فترة)، ومهلة STANDARD (30ث) لا تكفي راوتر v6 بطيئاً.
     */
    private suspend fun getUserSnapshot(
        config: RouterConfig, name: String, knownPackages: List<UmPackage>?, knownSessions: List<UmSession>? = null,
        rowStats: UmUserRowStats? = null
    ): AppResult<RouterUserSnapshot?> = run(config, RouterOpKind.BULK) { api, d ->
        val u = d.findUser(api, name) ?: return@run null
        val pkg = u.packageName?.let { n -> (knownPackages ?: d.listPackages(api)).firstOrNull { it.name == n } }
        // عدّادات الصف الكاملة (مثبتة على هذا الراوتر) تغني عن جلب كل جلسات المستخدم لجمعها؛ ناقصة ⇒ المسار السابق
        val counters = rowStats?.takeIf { it.uptimeSeconds != null && it.downloadBytes != null && it.uploadBytes != null }
            ?.let { UmUsage(it.uptimeSeconds!!, it.uploadBytes!!, it.downloadBytes!!, periodKnown = false) }
        val (usage, total) = if (counters != null) counters to counters else d.periodAndTotalUsage(api, name, knownSessions)
        // نهاية الفترة اختيارية: فشل قراءتها لا يُسقط اللقطة (تبقى الصلاحية تُحسب من أول استخدام)
        val periodEnd = try { d.currentPeriodEnd(api, name) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        // كل إسنادات البروفايل اختيارية للعرض: فشل قراءتها لا يُسقط اللقطة. v6 (أو فراغ) ⇒ الباقة الجارية وحدها كنشطة
        val assignments = try { d.profileAssignments(api, name) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
        // حدود كل باقة من تعريفها هي (لا من باقة المستخدم الجارية): كل إسناد يحمل حدوده وقيوده
        val allPackages = knownPackages ?: try { d.listPackages(api) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
        fun withLimits(a: ps.mgtik.hotspot.domain.model.UserProfileAssignment): ps.mgtik.hotspot.domain.model.UserProfileAssignment {
            val p = allPackages.firstOrNull { it.name == a.profile } ?: return a
            return a.copy(
                limitUptimeSeconds = p.uptimeSeconds, limitTransferBytes = p.transferBytes,
                limitDownloadBytes = p.downloadBytes, limitUploadBytes = p.uploadBytes,
                limitationNames = p.limitationNames, limitationsResolved = true
            )
        }
        val snap = RouterUserSnapshot(
            password = u.password?.takeIf { it.isNotBlank() },
            profile = u.packageName,
            comment = u.comment?.takeIf { it.isNotBlank() },
            disabled = u.disabled,
            limitUptimeSeconds = pkg?.uptimeSeconds,
            limitTransferBytes = pkg?.transferBytes,
            limitDownloadBytes = pkg?.downloadBytes,
            limitUploadBytes = pkg?.uploadBytes,
            usedDownloadBytes = usage.downloadBytes,
            usedUploadBytes = usage.uploadBytes,
            usedUptimeSeconds = usage.uptimeSeconds,
            usedBytes = usage.uploadBytes + usage.downloadBytes,
            totalUptimeSeconds = total.uptimeSeconds,
            totalBytes = total.uploadBytes + total.downloadBytes,
            periodEndEpochSeconds = periodEnd?.let { System.currentTimeMillis() / 1000 + (it.endRouterSeconds - it.routerNowSeconds) },
            periodValiditySeconds = pkg?.validitySeconds?.takeIf { it > 0 },
            usageIsAllTime = !usage.periodKnown,
            limitationNames = pkg?.limitationNames.orEmpty(),
            // v6: عميل الصف نفسه إن عرضه الراوتر (المالك الفعلي)، وإلا عميل الإعداد
            customer = if (d.generation == UmGeneration.V6) (u.extras["customer"]?.takeIf { it.isNotBlank() } ?: currentConfig().customer.takeIf { it.isNotBlank() }) else null,
            packageResolved = pkg != null,
            profileAssignments = assignments.map(::withLimits),
            profilesCurrentOnly = d.generation == UmGeneration.V6 && assignments.isEmpty(),
            assignmentsRead = assignments.isNotEmpty(),
            routerFields = u.extras
        )
        // v6 (أو أي لهجة بلا سجل إسنادات): البروفايل الجاري وحده بحالة مشتقة من الحدود والاستهلاك
        if (assignments.isNotEmpty()) snap
        else snap.copy(profileAssignments = listOfNotNull(u.packageName?.takeIf { it.isNotBlank() }?.let {
            withLimits(ps.mgtik.hotspot.domain.model.UserProfileAssignment(it, ps.mgtik.hotspot.domain.usecase.UserDetailRules.currentProfileState(snap)))
        }))
    }

    /** غلاف يسمح بتخزين «المستخدم غير موجود» (null) في المنسّق الذي لا يقبل قيماً فارغة. */
    private data class UserSnapshotBox(val value: RouterUserSnapshot?)

    /**
     * لقطة المستخدم للعرض عبر [reads]: الشاشات التي تفتح المستخدم نفسه في اللحظة نفسها (تفاصيل المستخدم + تحليل النشاط)
     * تتشارك قراءة واحدة بدل قراءتين متطابقتين، وأي كتابة على الراوتر تُبطلها. [force] = تجاوز النتيجة الحديثة (زر التحديث).
     * التحقق بعد الكتابة (الإنشاء/التجديد) يستعمل [getUserSnapshot] المباشرة لا هذه.
     */
    suspend fun getUserSnapshotShared(config: RouterConfig, name: String, force: Boolean = false): AppResult<RouterUserSnapshot?> {
        // الباقات من القراءة المشتركة (تُقرأ مرة لكل TTL لكل المستخدمين) ومن خارج رحلة اللقطة (لا تداخل read داخل fetch).
        // انتهاء مهلة قراءة الباقات لا يُكرَّر داخل اللقطة: تُعرض اللقطة بلا حدود باقة (packageResolved=false) بدل الانتظار مرتين.
        val pk = listPackagesShared(config, force, ReadPriority.USER_ACTION)
        val known: List<UmPackage>? = when (pk) {
            is AppResult.Success -> pk.data
            is AppResult.Error -> if (pk.error.code == ApiError.CODE_OPERATION_TIMEOUT || pk.error.code == ApiError.CODE_TIMEOUT) emptyList() else null
            else -> null
        }
        // مثبتة على هذا الراوتر (فحص القدرات): الاستهلاك من عدّادات صف المستخدم (طلب واحد مشترك مع الإحصاءات) فلا تُنقل كل جلساته لفتح التفاصيل.
        // غير مثبتة أو العدّادات غير متاحة ⇒ جلسات المستخدم من القراءة المشتركة كما كان (تحليل النشاط والإحصائيات وسجل الجلسات)؛ وخارج fetch لعدم تداخل read
        val rowStats: UmUserRowStats? =
            if (capabilitiesOf(config).countersTrusted) (userRowStatsShared(config, name, force) as? AppResult.Success)?.data else null
        val rowUsable = rowStats != null && rowStats.uptimeSeconds != null && rowStats.downloadBytes != null && rowStats.uploadBytes != null
        val sessions: List<UmSession>? = if (rowUsable) null else when (val ss = userSessionsShared(config, name, force)) {
            is AppResult.Success -> ss.data.sessions
            is AppResult.Error -> return AppResult.Error(ss.error)
            else -> null
        }
        return reads.read(readKey(config, ReadPolicy.USER + "|" + name.trim().lowercase()), USER_SNAPSHOT_TTL_MS, force, tags = ReadTags.USER) {
            getUserSnapshot(config, name, known, sessions, if (rowUsable) rowStats else null).map { UserSnapshotBox(it) }
        }.map { it.data.value }
    }

    // ---------------- تشخيص القراءات (S32) ----------------

    /**
     * يقرأ الباقات والحدود والمستخدمين والجلسات كلاً على حدة ويعيد نتيجة كل قراءة (قراءة فقط)،
     * فيُعرض أيها فشل وبأي سبب بدل رسالة عامة. تتابع القراءات: فشل إحداها لا يمنع الباقي.
     */
    suspend fun readChecks(config: RouterConfig): List<UmReadCheck> = listOf(
        UmReadKind.PACKAGES to suspend { listPackages(config) },
        UmReadKind.LIMITATIONS to suspend { listLimitations(config) },
        UmReadKind.USERS to suspend { listUsers(config) },
        UmReadKind.SESSIONS to suspend { run(config, RouterOpKind.BULK) { api, d -> d.liveSessions(api) } }
    ).map { (kind, read) ->
        when (val r = read()) {
            is AppResult.Success -> UmReadCheck(kind, ok = true)
            is AppResult.Error -> UmReadCheck(kind, ok = false, errorCode = r.error.code)
            else -> UmReadCheck(kind, ok = false, errorCode = null)
        }
    }

    // ---------------- الحالة والتهيئة والصيانة ----------------

    /** لقطة حالة User Manager (قراءة فقط). [umConfig] الافتراضي = المحفوظ؛ [refreshVersion] يعيد قراءة إصدار RouterOS. */
    suspend fun status(config: RouterConfig, umConfig: UserManConfig? = null, refreshVersion: Boolean = false): AppResult<UmStatus> =
        connectionManager.execute(config) { api ->
            if (refreshVersion) dialects.remove(keyOf(config))
            val version = versionFor(config, api, refresh = refreshVersion)
            dialectFor(config, api).inspect(api, umConfig ?: currentConfig(), version)
        }

    /** فحص User Manager محلياً عبر RouterOS دون تحميل إعدادات سحابية. */
    suspend fun statusLocal(config: RouterConfig, umConfig: UserManConfig? = null, refreshVersion: Boolean = false): AppResult<UmStatus> {
        if (refreshVersion) dialects.remove(keyOf(config))
        return runLocal(config, RouterOpKind.BULK) { api, dialect ->
            val version = versionFor(config, api, refresh = refreshVersion)
            dialect.inspect(api, umConfig ?: cachedConfig ?: UserManConfig(), version)
        }
    }


    /**
     * يقرأ عدادات كل مدخل RADIUS من الراوتر مباشرة. أمر monitor once قراءة فقط؛ لا يرسل Access-Request
     * ولا يصطنع مصادقة. تُرجع لقطة مستقلة لكل مدخل حتى لا تختلط خوادم RADIUS المتعددة.
     */
    suspend fun radiusRuntime(config: RouterConfig): AppResult<List<UmRadiusClientSnapshot>> =
        connectionManager.execute(config, kind = RouterOpKind.BULK) { api ->
            val clients = api.print("/radius")
            val capturedAt = System.currentTimeMillis()
            clients.mapNotNull { client ->
                val id = client.string(".id")?.takeIf(String::isNotBlank) ?: return@mapNotNull null
                val monitor = api.commandRows(
                    "/radius/monitor",
                    mapOf("numbers" to id, "once" to true)
                ).firstOrNull() ?: return@mapNotNull UmRadiusClientSnapshot(
                    id = id,
                    address = client.string("address"),
                    services = client.string("service"),
                    enabled = client.string("disabled")?.let { it != "true" },
                    stats = UmRadiusRuntimeStats(state = UmRadiusMonitorState.NO_DATA),
                    capturedAtEpochMs = capturedAt
                )
                val values = monitor.mapValues { (_, value) ->
                    value.toString().trim('"').takeIf { it.isNotBlank() }
                }
                val stats = UmRadiusRuntimeStats.fromRow(values)
                UmRadiusClientSnapshot(
                    id = id,
                    address = client.string("address"),
                    services = client.string("service"),
                    enabled = client.string("disabled")?.let { it != "true" },
                    stats = stats,
                    challenges = values["challenges"]?.toLongOrNull(),
                    accountingResponses = values["accounting-responses"]?.toLongOrNull(),
                    otherReplies = values["other-replies"]?.toLongOrNull(),
                    capturedAtEpochMs = capturedAt
                )
            }
        }

    suspend fun backupDatabase(config: RouterConfig, name: String): AppResult<Unit> =
        run(config, RouterOpKind.BULK) { api, d -> d.backupDatabase(api, name) }

    /** true = نُفّذ التحسين، false = الجيل لا يدعمه (v6). */
    suspend fun optimizeDatabase(config: RouterConfig): AppResult<Boolean> =
        run(config, RouterOpKind.BULK) { api, d -> d.optimizeDatabase(api) }

    suspend fun findOrphanLimitations(config: RouterConfig): AppResult<List<String>> =
        run(config) { api, d -> d.orphanLimitations(api) }

    suspend fun removeOrphanLimitations(config: RouterConfig, names: Collection<String>): AppResult<Int> =
        run(config) { api, d -> d.removeLimitations(api, names) }

    companion object {
        private const val CONFIG_LOAD_TIMEOUT_MS = 4_000L
        /** عمر قراءة النظرة العامة المسموح إعادة استعمالها بلا طلب جديد للراوتر. */
        val OVERVIEW_TTL_MS: Long get() = ReadPolicy.ttlMs(ReadPolicy.OVERVIEW_USERS)
        /** الجلسات الحية أسرع تغيّراً: نافذة دمج قصيرة فقط. */
        val LIVE_TTL_MS: Long get() = ReadPolicy.ttlMs(ReadPolicy.LIVE)
        /** عمر لقطة المستخدم المسموح إعادة استعمالها للعرض (تفاصيل المستخدم + تحليل النشاط يفتحانه معاً). */
        val USER_SNAPSHOT_TTL_MS: Long get() = ReadPolicy.ttlMs(ReadPolicy.USER)
        /** عمر جلسات المستخدم المسموح إعادة استعمالها (تفاصيل المستخدم + النشاط + الإحصائيات تفتحه معاً). */
        val USER_SESSIONS_TTL_MS: Long get() = ReadPolicy.ttlMs(ReadPolicy.USER_SESSIONS)
        /** سقف جلسات المستخدم في القراءة المشتركة (= حد تحليل النشاط السابق). */
        const val USER_SESSIONS_LIMIT = 1000

        /** انقطع الرد بعد إرسال تجديد على v6 ولا تحقق ممكن: لا إعادة تلقائية (تُراجَع حالة المستخدم على الراوتر أولاً). */
        const val ERR_RENEW_UNVERIFIED = ps.mgtik.hotspot.domain.usecase.UserRenewRules.ERR_UNVERIFIED

        /** تعذّر تحديد إصدار RouterOS من /system/resource (فارغ أو غير مفهوم). */
        const val ERR_ROUTER_VERSION_UNKNOWN = "ERR_ROUTER_VERSION_UNKNOWN"

        internal fun looksLikePathMismatch(message: String): Boolean =
            message.contains("no such command", ignoreCase = true) || message.contains("bad command name", ignoreCase = true)

        /** رقم الإصدار الرئيسي، أو null إن لم يكن النص يبدأ برقم. */
        internal fun majorOf(version: String): Int? = Regex("^\\s*(\\d+)").find(version)?.groupValues?.get(1)?.toIntOrNull()

        /** "7.14.1 (stable)" ← v7؛ "6.49.10 (long-term)" ← v6؛ نص غير مفهوم ← null (لا افتراض). */
        fun dialectForVersion(version: String, customer: String = UserManConfig.DEFAULT_CUSTOMER): UserManDialect? {
            val major = majorOf(version) ?: return null
            return if (major >= 7) UserManV7Dialect() else UserManV6Dialect(customer)
        }
    }
}
